package com.paylens.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

data class PaymentRecord(
    val id: String,
    val amount: Long,
    val created: Long,
    val status: String, // pending, paid, cancelled
    val demo: Boolean,
    val proxy: String?,
    val ref: String?,
    val paid: Long?
)

class PaymentStore(context: Context) {
    private val prefs = context.getSharedPreferences("paylens_prefs", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_PROXY = "proxy"
        private const val KEY_DEMO = "demo"
        private const val KEY_USE_FRONT = "use_front_camera"
        private const val KEY_ACCOUNT_LAST4 = "account_last4"
        private const val KEY_PAYMENTS = "payments"
        private const val MAX_PAYMENTS = 100
    }

    fun getProxy(): String? = prefs.getString(KEY_PROXY, null)?.takeIf { it.isNotBlank() }

    fun saveSettings(proxyInput: String, demo: Boolean): String {
        val normalized = if (demo && proxyInput.isBlank()) {
            ""
        } else {
            PromptPayQr.normalizePromptPay(proxyInput)
        }
        prefs.edit()
            .putString(KEY_PROXY, normalized)
            .putBoolean(KEY_DEMO, demo)
            .apply()
        return normalized
    }

    fun isDemo(): Boolean = prefs.getBoolean(KEY_DEMO, true)

    /** Last four digits of the merchant's receiving bank account, or null when the check is off. */
    fun getAccountLast4(): String? = prefs.getString(KEY_ACCOUNT_LAST4, null)?.takeIf { it.length == 4 }

    fun saveAccountLast4(input: String): String? {
        val normalized = SlipAccount.normalizeExpected(input)
        prefs.edit().apply {
            if (normalized == null) remove(KEY_ACCOUNT_LAST4) else putString(KEY_ACCOUNT_LAST4, normalized)
        }.apply()
        return normalized
    }

    fun speechSpeed() = prefs.getFloat("speech_speed", 1.25f).coerceIn(.75f, 2f)

    fun setSpeechSpeed(speed: Float) {
        prefs.edit().putFloat("speech_speed", speed.coerceIn(.75f, 2f)).apply()
    }

    fun isUseFrontCamera(): Boolean = prefs.getBoolean(KEY_USE_FRONT, true)

    fun setUseFrontCamera(front: Boolean) {
        prefs.edit().putBoolean(KEY_USE_FRONT, front).apply()
    }

    private fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun listPayments(): List<PaymentRecord> {
        val raw = prefs.getString(KEY_PAYMENTS, "[]") ?: "[]"
        val arr = JSONArray(raw)
        val out = ArrayList<PaymentRecord>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                PaymentRecord(
                    id = o.optString("id"),
                    amount = o.optLong("amount"),
                    created = o.optLong("created"),
                    status = o.optString("status", "pending"),
                    demo = o.optBoolean("demo", false),
                    proxy = o.optString("proxy").takeIf { it.isNotEmpty() },
                    ref = o.optString("ref").takeIf { it.isNotEmpty() },
                    paid = if (o.has("paid") && !o.isNull("paid")) o.optLong("paid") else null
                )
            )
        }
        return out
    }

    private fun saveAll(list: List<PaymentRecord>) {
        val arr = JSONArray()
        for (p in list.take(MAX_PAYMENTS)) {
            val o = JSONObject()
                .put("id", p.id)
                .put("amount", p.amount)
                .put("created", p.created)
                .put("status", p.status)
                .put("demo", p.demo)
            if (p.proxy != null) o.put("proxy", p.proxy)
            if (p.ref != null) o.put("ref", p.ref)
            if (p.paid != null) o.put("paid", p.paid)
            arr.put(o)
        }
        prefs.edit().putString(KEY_PAYMENTS, arr.toString()).apply()
    }

    fun createPayment(amountSatang: Long, demo: Boolean): PaymentRecord {
        require(amountSatang in 1L..99_999_999L) { "ยอดเงินไม่ถูกต้อง" }
        val proxy = getProxy()
        require(demo || proxy != null) { "กรุณาตั้งค่าหมายเลขพร้อมเพย์ก่อนรับเงินจริง" }
        val p = PaymentRecord(
            id = UUID.randomUUID().toString(),
            amount = amountSatang,
            created = System.currentTimeMillis(),
            status = "pending",
            demo = demo,
            proxy = if (demo) null else proxy,
            ref = null,
            paid = null
        )
        val list = listPayments().toMutableList()
        list.add(0, p)
        saveAll(list)
        return p
    }

    fun simulatePayment(id: String): PaymentRecord {
        val list = listPayments().toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        require(idx >= 0) { "ไม่พบรายการ" }
        val p = list[idx]
        check(p.status == "pending") { "รายการนี้ปิดแล้ว" }
        check(p.demo) { "ใช้ได้เฉพาะรายการทดลอง" }
        val updated = p.copy(status = "paid", paid = System.currentTimeMillis())
        list[idx] = updated
        saveAll(list)
        return updated
    }

    fun scanSlip(id: String, rawPayload: String, observedSatang: Long, observedLast4: String? = null): PaymentRecord {
        val list = listPayments().toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        require(idx >= 0) { "ไม่พบรายการ" }
        val p = list[idx]
        check(p.status == "pending") { "รายการนี้ปิดแล้ว" }
        check(!p.demo) { "กรุณาใช้ปุ่มจำลองในโหมดทดลอง" }

        val payload = rawPayload.trim()
        if (!SlipCheck.validQr(payload)) throw WrongQrException("กรุณาแสดง Mini QR บนสลิปโอนเงิน")
        SlipCheck.requireMatch(p.amount, observedSatang)
        SlipCheck.requireAccount(getAccountLast4(), observedLast4)

        val ref = "scan:" + sha256Hex(payload)
        if (list.any { it.id != id && it.ref == ref }) {
            throw DuplicateSlipException("สลิปซ้ำ! QR นี้ถูกใช้กับรายการอื่นแล้ว")
        }

        val updated = p.copy(status = "paid", ref = ref, paid = System.currentTimeMillis())
        list[idx] = updated
        saveAll(list)
        return updated
    }

    fun cancelPayment(id: String) {
        val list = listPayments().toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return
        val p = list[idx]
        if (p.status == "pending" || p.status == "paid") {
            // Retain the slip reference to prevent reuse after a local cancellation.
            list[idx] = p.copy(status = "cancelled")
            saveAll(list)
        }
    }
}

class DuplicateSlipException(message: String) : Exception(message)
class WrongQrException(message: String) : Exception(message)
