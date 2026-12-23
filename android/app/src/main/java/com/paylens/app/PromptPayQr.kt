package com.paylens.app

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

object PromptPayQr {

    fun crc16(input: String): String {
        var crc = 0xFFFF
        for (b in input.toByteArray(Charsets.UTF_8)) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xFFFF
                } else {
                    (crc shl 1) and 0xFFFF
                }
            }
        }
        return crc.toString(16).uppercase().padStart(4, '0')
    }

    private fun tlv(tag: String, value: String): String {
        val len = value.toByteArray(Charsets.UTF_8).size
        require(tag.length == 2 && tag.all { it.isDigit() } && len <= 99) {
            "ข้อมูล QR ไม่ถูกต้อง"
        }
        return tag + len.toString().padStart(2, '0') + value
    }

    fun normalizePromptPay(input: String?): String {
        val raw = (input ?: "").trim()
        require(Regex("""^[+\d ()-]+$""").matches(raw)) {
            "กรุณาระบุหมายเลขพร้อมเพย์ให้ถูกต้อง"
        }
        var id = raw.replace(Regex("""[ ()-]"""), "")
        if (Regex("""^\+66[689]\d{8}$""").matches(id)) {
            id = "0" + id.substring(3)
        }
        require(Regex("""^0[689]\d{8}$|^\d{13}$|^\d{15}$""").matches(id)) {
            "กรุณาระบุเบอร์มือถือ 10 หลัก หรือเลขพร้อมเพย์ 13 หรือ 15 หลัก"
        }
        return id
    }

    fun makeQrPayload(proxy: String, satang: Long): String {
        require(satang in 1L..99_999_999L) { "ยอดเงินไม่ถูกต้อง" }
        val id = normalizePromptPay(proxy)
        val (tag, value) = when {
            Regex("""^0[689]\d{8}$""").matches(id) -> "01" to ("0066" + id.substring(1))
            Regex("""^\d{13}$""").matches(id) -> "02" to id
            else -> "03" to id
        }
        val bahtStr = "%d.%02d".format(satang / 100L, satang % 100L)
        val fields = listOf(
            "00" to "01",
            "01" to "12",
            "29" to (tlv("00", "A000000677010111") + tlv(tag, value)),
            "53" to "764",
            "54" to bahtStr,
            "58" to "TH"
        )
        val body = fields.joinToString("") { (k, v) -> tlv(k, v) } + "6304"
        return body + crc16(body)
    }

    fun generateBitmap(content: String, sizePx: Int = 640): Bitmap {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 2,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val pixels = IntArray(sizePx * sizePx)
        for (y in 0 until sizePx) {
            val offset = y * sizePx
            for (x in 0 until sizePx) {
                pixels[offset + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
        }
    }
}
