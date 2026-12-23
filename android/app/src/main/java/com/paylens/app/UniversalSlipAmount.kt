package com.paylens.app

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/** Pure integer rectangle so UniversalSlipAmount is 100% unit-testable on desktop JVM without Android stubs. */
internal data class BoxI(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
    val isEmpty: Boolean get() = width <= 0 || height <= 0
}

/** One OCR line converted to upright slip coordinates, plus its per-element word spans. */
internal data class OcrWordSpan(
    val text: String,
    val box: BoxI,
    val rawCropBox: BoxI,
    val confidence: Float
)

internal data class OcrLineSpan(
    val text: String,
    val box: BoxI,
    val rawCropBox: BoxI,
    val words: List<OcrWordSpan>
)

internal data class UniversalAmountMatch(
    val satang: Long,
    val box: BoxI
)

/**
 * Bank-agnostic offline Thai slip amount extractor using Font-Size Dominance,
 * Table-Row Geometry (Amount above 0.00/Fee), and Context Filtering.
 * Never looks at expected payment amount.
 */
internal object UniversalSlipAmount {
    private val moneyRegex = Regex(
        """(?<![0-9.,:/\-+])(?:(?:THB|฿)\s*)?([0-9]{1,3}(?:,[0-9]{3})+|[0-9]{1,7})\.([0-9]{2})(?![0-9.,:/\-])""",
        RegexOption.IGNORE_CASE
    )
    private val negativeLabelRegex = Regex(
        """(?i)(?:\b(?:fee|fees|charge|commission|balance|avail|available|remaining|vat|tax|point|points|discount|cashback|limit)\b|ค่าธรรมเนียม|ธรรมเนียม|คงเหลือ|ยอดคงเหลือ|ส่วนลด|ภาษี|คะแนน)"""
    )
    private val positiveCueRegex = Regex(
        """(?i)(?:\b(?:amount|total|net|transfer|paid|payment|thb|baht)\b|฿|บาท|จำนวน|ยอดโอน|ยอดเงิน|ยอดชำระ)"""
    )
    private val timeSuffixRegex = Regex("""(?i)^(?:น\.|[un]\.|am\b|pm\b|hrs?\b|hr\b)""")
    private val twoOrMoreDigits = Regex("""\d{2,}""")

    private data class Candidate(
        val satang: Long,
        val baht: Long,
        val cents: Int,
        val numBox: BoxI,
        val lineBox: BoxI,
        val u: Float,
        val v: Float,
        val hRatio: Float,
        val hasPositiveCue: Boolean,
        val hasShortCurrencySuffix: Boolean
    )

    fun selectAmount(
        lines: List<OcrLineSpan>,
        qrBox: BoxI?,
        qrTopEdgeDx: Float?,
        qrTopEdgeDy: Float?,
        frameWidth: Int,
        cropWidthScaled: Int
    ): UniversalAmountMatch? {
        if (qrBox == null || qrBox.isEmpty || frameWidth <= 0 || cropWidthScaled <= 0) return null
        val dx = qrTopEdgeDx ?: qrBox.width.toFloat()
        val dy = qrTopEdgeDy ?: 0f
        val unit = max(hypot(dx, dy), max(qrBox.width, qrBox.height).toFloat())
        if (unit < 20f || dx < unit * 0.80f) return null

        // Collect negative label boxes (e.g. standalone "Fee" / "Balance" label to the left of a number)
        val negativeLabelBoxes = mutableListOf<BoxI>()
        val feeOrZeroAnchors = mutableListOf<BoxI>()
        val positiveLabelBoxes = mutableListOf<BoxI>()

        for (line in lines) {
            val t = line.text.trim()
            if (t.isEmpty() || line.box.isEmpty) continue
            if (negativeLabelRegex.containsMatchIn(t) && !moneyRegex.containsMatchIn(t)) {
                negativeLabelBoxes.add(line.box)
            }
            if (positiveCueRegex.containsMatchIn(t) && !moneyRegex.containsMatchIn(t)) {
                positiveLabelBoxes.add(line.box)
            }
        }

        val candidates = mutableListOf<Candidate>()

        for (line in lines) {
            val lineText = line.text
            if (lineText.isBlank() || line.box.isEmpty) continue
            val lineHasNeg = negativeLabelRegex.containsMatchIn(lineText)

            for (match in moneyRegex.findAll(lineText)) {
                val intPart = match.groupValues[1].replace(",", "")
                val decPart = match.groupValues[2]
                val baht = intPart.toLongOrNull() ?: continue
                val cents = decPart.toIntOrNull() ?: continue
                val satang = baht * 100L + cents

                // Locate word spans overlapping the numeric portion
                val digitsToken = "${match.groupValues[1]}.${match.groupValues[2]}"
                val digitStartInLine = lineText.indexOf(digitsToken, match.range.first)
                    .takeIf { it >= 0 } ?: match.range.first
                val digitEndInLine = digitStartInLine + digitsToken.length

                val matchedWords = findMatchingWords(line, digitStartInLine, digitEndInLine)
                val digitWords = matchedWords.filter { w -> w.text.any { it.isDigit() } }
                if (line.words.isNotEmpty() && digitWords.isEmpty()) continue
                if (digitWords.any { it.confidence < 0.58f }) continue

                val numBox = unionBoxes(digitWords.map { it.box }) ?: line.box
                val rawNumBox = unionBoxes(digitWords.map { it.rawCropBox }) ?: line.rawCropBox

                // Anti-edge-clipping guard: never accept numbers touching crop border or physical camera edge
                // (prevents a truncated "1,250.00" at the left lens edge from reading as "250.00")
                val minFrameMargin = max(3, (unit * 0.055f).toInt())
                if (rawNumBox.left <= 1 || rawNumBox.right >= cropWidthScaled - 1) continue
                if (numBox.left < minFrameMargin || numBox.right > frameWidth - 3) continue

                val prefix = lineText.substring(0, match.range.first).trim()
                val suffix = lineText.substring(match.range.last + 1).trim()

                // Reject dates/timestamps/accounts where digits appear before the decimal token on the same line
                if (prefix.any { it.isDigit() }) continue
                // Reject explicit time suffixes ("14.29 น.", "14.29 PM") or trailing multi-digit numbers
                if (timeSuffixRegex.containsMatchIn(suffix)) continue
                if (twoOrMoreDigits.containsMatchIn(suffix)) continue
                // If suffix has 1 stray OCR digit (e.g. Thai "บาท" read by Latin OCR as "U7n"),
                // allow only if it's a short word (<= 5 chars) not starting with punctuation or digit.
                if (suffix.any { it.isDigit() }) {
                    val firstToken = suffix.split(Regex("""\s+""")).firstOrNull().orEmpty()
                    if (firstToken.length > 5 || firstToken.first().isDigit() || firstToken.endsWith('.')) {
                        continue
                    }
                }

                val sameRowNegLabel = negativeLabelBoxes.any { lbl ->
                    isSameRowLeftLabel(lbl, numBox, unit)
                }
                if (satang == 0L || lineHasNeg || sameRowNegLabel) {
                    feeOrZeroAnchors.add(numBox)
                    continue
                }

                // Compute QR-relative normalized coordinates (u, v)
                val rx = numBox.centerX - qrBox.centerX
                val ry = numBox.centerY - qrBox.centerY
                val u = (rx * dx + ry * dy) / (unit * unit)
                val v = (ry * dx - rx * dy) / (unit * unit)

                // Must lie inside plausible slip-card envelope relative to QR
                if (u !in -6.0f..5.0f || v !in -7.2f..6.0f) continue

                val hRatio = numBox.height.toFloat() / unit
                // Filter out microscopic ad-banner prices (< 0.145 * qrWidth) and huge artifacts
                if (hRatio !in 0.145f..1.30f) continue

                val sameRowPosLabel = positiveLabelBoxes.any { lbl ->
                    isSameRowLeftLabel(lbl, numBox, unit)
                }
                val hasPosCue = sameRowPosLabel ||
                    positiveCueRegex.containsMatchIn(lineText) ||
                    match.value.startsWith("฿") ||
                    match.value.startsWith("THB", ignoreCase = true)

                val suffixFirst = suffix.split(Regex("""\s+""")).firstOrNull().orEmpty()
                val hasShortSuffix = suffixFirst.length in 1..5 &&
                    !suffixFirst.endsWith('.') &&
                    suffixFirst.any { it.isLetter() }

                candidates.add(
                    Candidate(
                        satang = satang,
                        baht = baht,
                        cents = cents,
                        numBox = numBox,
                        lineBox = line.box,
                        u = u,
                        v = v,
                        hRatio = hRatio,
                        hasPositiveCue = hasPosCue,
                        hasShortCurrencySuffix = hasShortSuffix
                    )
                )
            }
        }

        if (candidates.isEmpty()) return null
        val maxH = candidates.maxOf { it.numBox.height.toFloat() }

        // Filter out standalone header timestamps like "14.29" that lack currency/fee/headline cues
        val filtered = candidates.filter { c ->
            val looksLikeClock = c.baht in 0L..23L && c.cents in 1..59 && !c.lineBox.let { false }
            if (!looksLikeClock) return@filter true
            val hasFeeBelow = feeOrZeroAnchors.any { fee -> isFeeRowBelow(c.numBox, fee, unit) }
            val isHeadlineFont = c.numBox.height >= maxH * 0.85f && c.hRatio >= 0.21f
            hasFeeBelow || c.hasPositiveCue || c.hasShortCurrencySuffix || isHeadlineFont
        }
        if (filtered.isEmpty()) return null

        val finalMaxH = filtered.maxOf { it.numBox.height.toFloat() }
        val scores = FloatArray(filtered.size)

        for (i in filtered.indices) {
            val c = filtered[i]
            var s = (c.numBox.height.toFloat() / finalMaxH) * 100f

            if (c.hasPositiveCue) s += 18f
            else if (c.hasShortCurrencySuffix) s += 8f

            // Bonus if 0.00 or explicit Fee row sits directly below this number
            if (feeOrZeroAnchors.any { fee -> isFeeRowBelow(c.numBox, fee, unit) }) {
                s += 26f
            }

            // Proximity to slip body core
            val dist = hypot(c.u, c.v)
            s += (1f - (dist / 9f).coerceIn(0f, 1f)) * 8f

            scores[i] = s
        }

        // Pairwise table-row check: when Amount and non-zero Fee sit in consecutive aligned rows
        // (e.g. Krungthai / BBL / BAAC table layout with 500.00 above 15.00 fee)
        for (i in filtered.indices) {
            for (j in filtered.indices) {
                if (i == j) continue
                val upper = filtered[i]
                val lower = filtered[j]
                if (isFeeRowBelow(upper.numBox, lower.numBox, unit) &&
                    lower.numBox.height <= upper.numBox.height * 1.08f &&
                    lower.satang <= 100_00L &&
                    upper.satang >= lower.satang
                ) {
                    scores[i] += 22f
                    scores[j] -= 30f
                }
            }
        }

        if (filtered.size == 1) {
            val only = filtered[0]
            val hasFeeBelow = feeOrZeroAnchors.any { fee -> isFeeRowBelow(only.numBox, fee, unit) }
            val plausible = only.hRatio >= 0.17f || only.hasPositiveCue || only.hasShortCurrencySuffix || hasFeeBelow
            return if (plausible) UniversalAmountMatch(only.satang, only.numBox) else null
        }

        val ranked = filtered.indices.sortedByDescending { scores[it] }
        val bestIdx = ranked[0]
        val secondIdx = ranked[1]
        // Require a clear winning margin (>= 18 pts) so ambiguous frames wait for a cleaner view
        if (scores[bestIdx] - scores[secondIdx] < 18f) return null

        val winner = filtered[bestIdx]
        return UniversalAmountMatch(winner.satang, winner.numBox)
    }

    private fun isSameRowLeftLabel(label: BoxI, num: BoxI, unit: Float): Boolean {
        val rowTol = max(num.height, label.height) * 0.75f
        return abs(label.centerY - num.centerY) <= rowTol &&
            label.right <= num.left + unit * 0.25f &&
            num.left - label.left <= unit * 5.0f
    }

    private fun isFeeRowBelow(upper: BoxI, lower: BoxI, unit: Float): Boolean {
        val dy = lower.centerY - upper.centerY
        if (dy < 0.16f * unit || dy > 1.80f * unit) return false
        val rightAligned = abs(lower.right - upper.right) <= 0.95f * unit
        val centerAligned = abs(lower.centerX - upper.centerX) <= 1.25f * unit
        return rightAligned || centerAligned
    }

    private fun findMatchingWords(line: OcrLineSpan, startIdx: Int, endIdx: Int): List<OcrWordSpan> {
        if (line.words.isEmpty()) return emptyList()
        val out = mutableListOf<OcrWordSpan>()
        var searchFrom = 0
        for (w in line.words) {
            val pos = line.text.indexOf(w.text, searchFrom).takeIf { it >= 0 } ?: continue
            val wEnd = pos + w.text.length
            searchFrom = wEnd
            if (wEnd > startIdx && pos < endIdx) {
                out.add(w)
            }
        }
        return out
    }

    private fun unionBoxes(boxes: List<BoxI>): BoxI? {
        if (boxes.isEmpty()) return null
        return BoxI(
            left = boxes.minOf { it.left },
            top = boxes.minOf { it.top },
            right = boxes.maxOf { it.right },
            bottom = boxes.maxOf { it.bottom }
        )
    }
}
