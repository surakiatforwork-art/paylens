package com.paylens.app

import android.graphics.Point
import android.graphics.Rect
import com.google.mlkit.vision.text.Text
import kotlin.math.hypot

/**
 * Universal + Fast-Path Thai Slip Layout Engine.
 * - Uses bank code from Mini-QR (tag 01) ONLY as an optional fast-ROI hint when available.
 * - Falls back seamlessly to UniversalSlipAmount (Font-Size Dominance + Fee-Row Geometry + Context)
 *   so slips from ALL Thai banks and e-wallets work offline without hardcoded coordinates.
 */
internal object SlipLayout {
    private val amount = Regex("""^(?:฿\s*)?([0-9]{1,3}(?:[.,][0-9]{3})|[0-9]{1,6})\.([0-9]{2})(?:\s*[^\d.,:/*+-]{1,8})?$""")

    /** Extracts 3-digit BOT sending bank code from Mini-QR payload (e.g. "004" KBank, "014" SCB). */
    fun bankCode(raw: String): String? {
        if (!raw.startsWith("00060000010103", 4) || raw.length < 21) return null
        return raw.substring(18, 21).takeIf { it.all(Char::isDigit) }
    }

    fun isKBank(raw: String) = bankCode(raw) == "004"

    fun isKrungthai(raw: String) = bankCode(raw) == "006"

    fun isScb(raw: String) = bankCode(raw) == "014"

    fun magnification(qr: Rect?, roi: Rect): Int {
        val unit = qr?.let { maxOf(it.width(), it.height()) } ?: return 1
        val target = when {
            unit < 96 -> 3
            unit < 190 -> 2
            else -> 1
        }
        return (target downTo 2).firstOrNull { roi.width().toLong() * roi.height() * it * it <= 1200000L } ?: 1
    }

    /**
     * Computes a fast ROI crop around the slip amount anchored to the QR box.
     * If a slip uses a different variant (e.g. Krungthai normal transfer vs bill-pay, or any other bank),
     * CameraScannerPanel automatically falls back to full-frame universal OCR when the tight crop misses.
     */
    fun computeAmountRoi(raw: String, qr: Rect?, uprightW: Int, uprightH: Int): Rect? {
        if (qr == null || qr.isEmpty || uprightW <= 0 || uprightH <= 0) return null
        val unit = maxOf(qr.width(), qr.height()).toFloat()
        if (unit < 24f) return null
        val cx = qr.exactCenterX()
        val cy = qr.exactCenterY()
        val r = when {
            isKrungthai(raw) && cy < uprightH * 0.48f -> {
                // Krungthai bill-payment slip: QR upper-right, amount row near bottom
                Rect(
                    (cx - 1.35f * unit).toInt(),
                    (cy + 3.75f * unit).toInt(),
                    (cx + 1.00f * unit).toInt(),
                    (cy + 4.70f * unit).toInt()
                ).apply {
                    if (!intersect(0, 0, uprightW, uprightH)) return null
                }
            }
            isScb(raw) -> {
                Rect(
                    (cx - 2.6f * unit).toInt(),
                    (cy - 2.1f * unit).toInt(),
                    (cx + 1.5f * unit).toInt(),
                    (cy - 0.45f * unit).toInt()
                ).apply {
                    if (!intersect(0, 0, uprightW, uprightH)) return null
                }
            }
            isKBank(raw) -> {
                Rect(
                    (cx - 4.9f * unit).toInt().coerceIn(0, uprightW - 1),
                    (cy - 1.35f * unit).toInt().coerceIn(0, uprightH - 1),
                    (cx - 0.35f * unit).toInt().coerceIn(1, uprightW),
                    (cy + 0.55f * unit).toInt().coerceIn(1, uprightH)
                )
            }
            else -> {
                // Universal slip card ROI: covers amount above/left (when QR is bottom) or below (when QR is top)
                val qrInUpperHalf = cy < uprightH * 0.44f
                val topMul = if (qrInUpperHalf) -1.2f else -5.4f
                val botMul = if (qrInUpperHalf) 5.2f else 1.6f
                Rect(
                    (cx - 5.2f * unit).toInt().coerceIn(0, uprightW - 1),
                    (cy + topMul * unit).toInt().coerceIn(0, uprightH - 1),
                    (cx + 3.6f * unit).toInt().coerceIn(1, uprightW),
                    (cy + botMul * unit).toInt().coerceIn(1, uprightH)
                )
            }
        }
        // Keep within NativeSlipEngine's 1.2MP zero-copy buffer cap; otherwise let full-frame universal OCR handle it
        if (r.width().toLong() * r.height().toLong() > 1_200_000L) return null
        return r.takeIf { it.width() >= 48 && it.height() >= 32 }
    }

    private fun reliable(line: Text.Line): Boolean {
        val digits = line.elements.filter { e -> e.text.any { it in '0'..'9' } }
        return digits.isNotEmpty() && digits.all { it.confidence >= 0.58f }
    }

    private fun Rect.toBoxI() = BoxI(left, top, right, bottom)
    private fun BoxI.toRect() = Rect(left, top, right, bottom)

    /** Reads the receiving account's four visible digits from the same OCR text used for the amount. */
    fun readAccount(
        text: Text,
        width: Int,
        roiOffsetX: Int = 0,
        roiOffsetY: Int = 0,
        scale: Int = 1,
        cropWidth: Int = width - roiOffsetX
    ): String? {
        fun original(b: Rect) = Rect(
            b.left / scale + roiOffsetX,
            b.top / scale + roiOffsetY,
            (b.right + scale - 1) / scale + roiOffsetX,
            (b.bottom + scale - 1) / scale + roiOffsetY
        )
        val spans = text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            val rawLineBox = line.boundingBox ?: return@mapNotNull null
            val words = line.elements.mapNotNull { el ->
                val rawElBox = el.boundingBox ?: return@mapNotNull null
                OcrWordSpan(el.text, original(rawElBox).toBoxI(), rawElBox.toBoxI(), el.confidence)
            }
            OcrLineSpan(line.text, original(rawLineBox).toBoxI(), rawLineBox.toBoxI(), words)
        }
        return SlipAccount.receiverLast4(spans, width, cropWidth * scale)
    }

    fun read(
        raw: String,
        text: Text,
        qr: Rect?,
        corners: Array<Point>?,
        width: Int,
        roiOffsetX: Int = 0,
        roiOffsetY: Int = 0,
        scale: Int = 1,
        cropWidth: Int = width - roiOffsetX,
        onAmount: (Rect) -> Unit = {}
    ): Long? {
        fun original(b: Rect) = Rect(
            b.left / scale + roiOffsetX,
            b.top / scale + roiOffsetY,
            (b.right + scale - 1) / scale + roiOffsetX,
            (b.bottom + scale - 1) / scale + roiOffsetY
        )

        val lines = text.textBlocks.flatMap { it.lines }
        if (qr == null || qr.isEmpty) return null
        val edge = corners?.takeIf { it.size == 4 }
        val dx = if (edge == null) qr.width().toFloat() else (edge[1].x - edge[0].x).toFloat()
        val dy = if (edge == null) 0f else (edge[1].y - edge[0].y).toFloat()

        // 1. Fast geometric check for standard KBank/MAKE & Krungthai Bill-Pay templates (100% backwards-compatible)
        if (isKBank(raw) || isKrungthai(raw)) {
            val unit = hypot(dx, dy)
            if (unit >= 24f && dx >= unit * .86f) {
                val found = mutableListOf<Pair<Long, Rect>>()
                var templateAborted = false
                for (line in lines) {
                    val rawBox = line.boundingBox ?: continue
                    val b = original(rawBox)
                    val x = b.exactCenterX() - qr.exactCenterX()
                    val y = b.exactCenterY() - qr.exactCenterY()
                    val u = (x * dx + y * dy) / (unit * unit)
                    val v = (y * dx - x * dy) / (unit * unit)
                    val make = u in -4.5f..-2.65f && v in -.43f..0.18f
                    val plus = u in -2.65f..-.72f && v in -.95f..-.22f
                    val krungthai = u in -.76f..0.57f && v in 4.04f..4.48f
                    val inZone = if (isKrungthai(raw)) krungthai else (make || plus)
                    if (!inZone) continue
                    val value = line.text.trim()
                    if (value.none { it.isDigit() }) continue
                    if (b.left < unit * .055f || b.right >= width - 2 || b.height() < unit * .15f ||
                        rawBox.left <= 1 || rawBox.right >= cropWidth * scale - 1 || !reliable(line)
                    ) {
                        templateAborted = true
                        break
                    }
                    val match = amount.matchEntire(value)
                    if (match == null) {
                        templateAborted = true
                        break
                    }
                    val satang = match.groupValues[1].filter { it.isDigit() }.toLong() * 100 +
                        match.groupValues[2].toLong()
                    if (satang <= 0) {
                        templateAborted = true
                        break
                    }
                    found.add(satang to b)
                }
                if (!templateAborted && found.size == 1) {
                    onAmount(found[0].second)
                    return found[0].first
                }
            }
        }

        // 2. Universal Font-Size Dominance & Context Ranker (supports ALL Thai banks & alternate slip themes!)
        val spans = lines.mapNotNull { line ->
            val rawLineBox = line.boundingBox ?: return@mapNotNull null
            val origLineBox = original(rawLineBox).toBoxI()
            val words = line.elements.mapNotNull { el ->
                val rawElBox = el.boundingBox ?: return@mapNotNull null
                OcrWordSpan(
                    text = el.text,
                    box = original(rawElBox).toBoxI(),
                    rawCropBox = rawElBox.toBoxI(),
                    confidence = el.confidence
                )
            }
            OcrLineSpan(
                text = line.text,
                box = origLineBox,
                rawCropBox = rawLineBox.toBoxI(),
                words = words
            )
        }

        val match = UniversalSlipAmount.selectAmount(
            lines = spans,
            qrBox = qr.toBoxI(),
            qrTopEdgeDx = dx,
            qrTopEdgeDy = dy,
            frameWidth = width,
            cropWidthScaled = cropWidth * scale
        ) ?: return null

        onAmount(match.box.toRect())
        return match.satang
    }
}
