package com.paylens.app

// Mini QR identifies the transaction. Its CRC checks formatting, not settlement.
internal object SlipCheck {
    private fun fields(raw: String): Map<String, String>? {
        val result = linkedMapOf<String, String>()
        var i = 0
        while (i < raw.length) {
            if (i + 4 > raw.length || !raw.substring(i, i + 4).all { it in '0'..'9' }) return null
            val tag = raw.substring(i, i + 2)
            val length = raw.substring(i + 2, i + 4).toInt()
            i += 4
            if (length == 0 || i + length > raw.length || tag in result) return null
            result[tag] = raw.substring(i, i + length)
            i += length
        }
        return result
    }

    fun validQr(raw: String): Boolean {
        if (raw.length !in 30..128 || raw.any { it.code !in 32..126 }) return false
        val top = fields(raw) ?: return false
        if (top.keys.toList() != listOf("00", "51", "91") || top["51"] != "TH") return false
        val body = fields(top.getValue("00")) ?: return false
        if (body.keys != setOf("00", "01", "02") || body["00"] != "000001") return false
        if (!body.getValue("01").matches(Regex("[0-9]{3}")) ||
            body.getValue("02").isBlank() || body.getValue("02").length > 25) return false
        return top["91"]?.length == 4 && PromptPayQr.crc16(raw.dropLast(4)) == top["91"]
    }

    private val money = Regex("""(?<![0-9.,:/\-])([0-9]{1,3}(?:,[0-9]{3})+|[0-9]{1,8})\.([0-9]{2})(?![0-9.,:/\-])""")
    private val currency = Regex("""(?i)(?:\bTHB\b|฿|บาท)""")
    private val fee = Regex("""(?i)(?:\bfee\b|balance|ค่าธรรมเนียม|คงเหลือ)""")

    // Never search for the requested amount. Reject competing positive amounts.
    fun readSatang(lines: List<String>): Long? {
        val amounts = mutableSetOf<Long>()
        var plausible = false
        for (line in lines) {
            for (match in money.findAll(line)) {
                if (line.take(match.range.first).trimEnd().lastOrNull()?.isDigit() == true) return null
                val baht = match.groupValues[1].replace(",", "").toLongOrNull() ?: return null
                val value = baht * 100 + match.groupValues[2].toLong()
                if (value == 0L) continue
                if (fee.containsMatchIn(line)) return null
                amounts.add(value)
                val other = line.removeRange(match.range).trim()
                if (other.isEmpty() || (currency.containsMatchIn(other) && other.none { it.isDigit() })) {
                    plausible = true
                }
            }
        }
        return if (plausible) amounts.singleOrNull() else null
    }

    fun requireMatch(expected: Long, observed: Long) {
        if (expected <= 0 || observed != expected) {
            fun display(n: Long) = "%d.%02d".format(java.util.Locale.US, n / 100, n % 100)
            throw AmountMismatch("ยอดไม่ตรง · สลิป " + display(observed) + " บาท ต้องชำระ " + display(expected) + " บาท")
        }
    }

    /** Skips the check when the merchant has not configured a last-4. Otherwise the slip must show a matching one. */
    fun requireAccount(expected: String?, observed: String?) {
        if (expected == null) return
        if (observed == null) throw AccountMismatch("ไม่พบเลขท้ายบัญชีผู้รับบนสลิป")
        if (observed != expected) {
            throw AccountMismatch("บัญชีผู้รับไม่ตรง · สลิปลงท้าย " + observed + " ต้องเป็น " + expected)
        }
    }
}

internal open class AmountMismatch(message: String) : Exception(message)
internal class AccountMismatch(message: String) : AmountMismatch(message)

/** Sliding-window temporal consensus (at least two matching readings and 60% of the last five valid readings / 2s). */
internal class SlipFrames {
    private data class Reading(val qr: String, val amount: Long, val account: String, val time: Long)
    private val window = ArrayDeque<Reading>(5)

    fun accept(qr: String, amount: Long?, now: Long, account: String? = null, requireAccount: Boolean = false): Boolean {
        while (window.isNotEmpty() && now - window.first().time > 2000L) {
            window.removeFirst()
        }
        if (qr.isBlank() || amount == null) return false
        if (requireAccount && account == null) return false
        val acct = account.orEmpty()
        if (window.lastOrNull()?.qr != qr) window.clear()
        if (window.size >= 5) window.removeFirst()
        window.addLast(Reading(qr, amount, acct, now))
        val matches = window.count { it.amount == amount && it.account == acct }
        return matches >= 2 && matches * 5 >= window.size * 3
    }
}
