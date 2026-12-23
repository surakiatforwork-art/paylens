package com.paylens.app

import android.graphics.Point
import android.graphics.Rect
import com.google.mlkit.vision.text.Text
import kotlin.math.hypot

/** Positions are measured in widths of the printed QR, in the unmirrored OCR frame. */
internal object SlipLayout {
    private val amount = Regex("""^(?:฿\s*)?([0-9]{1,3}(?:[.,][0-9]{3})|[0-9]{1,6})\.([0-9]{2})(?:\s*[^\d.,:/*+-]{1,8})?$""")
    fun isKBank(raw: String) = raw.startsWith("00060000010103004", 4)

    fun read(raw: String, text: Text, qr: Rect?, corners: Array<Point>?, width: Int): Long? {
        val lines = text.textBlocks.flatMap { it.lines }
        if (!isKBank(raw)) return SlipCheck.readSatang(lines.map { it.text })
        if (qr == null || qr.isEmpty) return null
        val edge = corners?.takeIf { it.size == 4 }
        val dx = if (edge == null) qr.width().toFloat() else (edge[1].x - edge[0].x).toFloat()
        val dy = if (edge == null) 0f else (edge[1].y - edge[0].y).toFloat()
        val unit = hypot(dx, dy)
        if (unit < 24f || dx < unit * .86f) return null
        val found = mutableListOf<Long>()
        for (line in lines) {
            val b = line.boundingBox ?: continue
            val x = b.exactCenterX() - qr.exactCenterX()
            val y = b.exactCenterY() - qr.exactCenterY()
            val u = (x * dx + y * dy) / (unit * unit)
            val v = (y * dx - x * dy) / (unit * unit)
            // Fee rows are below the main amount (+0.69 and +0.22 respectively).
            val make = u in -4.5f..-2.65f && v in -.43f..0.18f
            val plus = u in -2.65f..-.72f && v in -.95f..-.22f
            if (!make && !plus) continue
            val value = line.text.trim()
            if (value.none { it.isDigit() }) continue
            if (b.left < unit * .055f || b.right >= width - 2 || b.height() < unit * .15f) return null
            val match = amount.matchEntire(value) ?: return null
            val satang = match.groupValues[1].filter { it.isDigit() }.toLong() * 100 + match.groupValues[2].toLong()
            if (satang <= 0) return null
            found.add(satang)
        }
        return found.singleOrNull()
    }
}
