package com.paylens.app

import android.graphics.Point
import android.graphics.Rect
import com.google.mlkit.vision.text.Text
import kotlin.math.hypot

/** Positions are measured in widths of the printed QR, in the unmirrored OCR frame. */
internal object SlipLayout {
    private val amount = Regex("""^(?:฿\s*)?([0-9]{1,3}(?:[.,][0-9]{3})|[0-9]{1,6})\.([0-9]{2})(?:\s*[^\d.,:/*+-]{1,8})?$""")
    fun isKBank(raw: String) = raw.startsWith("00060000010103004", 4)

    /** Computes a tight upright ROI around the slip amount anchored to the QR box for 3-6x faster OCR. */
    fun computeAmountRoi(raw: String, qr: Rect?, uprightW: Int, uprightH: Int): Rect? {
        if (qr == null || qr.isEmpty || uprightW <= 0 || uprightH <= 0) return null
        val unit = maxOf(qr.width(), qr.height()).toFloat()
        if (unit < 24f) return null
        val cx = qr.exactCenterX()
        val cy = qr.exactCenterY()
        val r = if (isKBank(raw)) {
            Rect(
                (cx - 4.9f * unit).toInt().coerceIn(0, uprightW - 1),
                (cy - 1.35f * unit).toInt().coerceIn(0, uprightH - 1),
                (cx - 0.35f * unit).toInt().coerceIn(1, uprightW),
                (cy + 0.55f * unit).toInt().coerceIn(1, uprightH)
            )
        } else {
            Rect(
                (cx - 4.5f * unit).toInt().coerceIn(0, uprightW - 1),
                (cy - 3.0f * unit).toInt().coerceIn(0, uprightH - 1),
                (cx + 3.0f * unit).toInt().coerceIn(1, uprightW),
                (cy + 1.5f * unit).toInt().coerceIn(1, uprightH)
            )
        }
        return r.takeIf { it.width() >= 48 && it.height() >= 32 }
    }

    fun read(
        raw: String,
        text: Text,
        qr: Rect?,
        corners: Array<Point>?,
        width: Int,
        roiOffsetX: Int = 0,
        roiOffsetY: Int = 0
    ): Long? {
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
            val rawBox = line.boundingBox ?: continue
            val b = if (roiOffsetX == 0 && roiOffsetY == 0) rawBox else Rect(
                rawBox.left + roiOffsetX,
                rawBox.top + roiOffsetY,
                rawBox.right + roiOffsetX,
                rawBox.bottom + roiOffsetY
            )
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
