package com.paylens.app

/**
 * Reads the masked receiving-account digits printed on a Thai transfer slip
 * (e.g. K PLUS "xxx-x-x7399-x", PromptPay phone "089-xxx-1234", SCB "XXX-X-XX123-4").
 * Pure Kotlin so it is unit-testable without Android.
 *
 * Only the four visible digits are read. They are compared with the merchant's configured
 * last-4 by SlipCheck.requireAccount, never used to pick which number to read.
 */
internal object SlipAccount {
    private const val MASK_CHARS = "xX*•×"
    private val digitRun = Regex("""\d+""")

    /** Returns the single 4-digit run that directly follows a mask character, or null. */
    fun last4FromToken(token: String): String? {
        val t = token.filterNot { it == '-' || it == '.' || it == ' ' || it == '_' }
        if (t.length < 5 || t.count { it in MASK_CHARS } < 3) return null
        val hits = digitRun.findAll(t).filter {
            it.value.length == 4 && it.range.first > 0 && t[it.range.first - 1] in MASK_CHARS
        }.toList()
        return hits.singleOrNull()?.value
    }

    /** Normalises user input to exactly four digits, or null when blank. Throws on invalid input. */
    fun normalizeExpected(input: String?): String? {
        val digits = input.orEmpty().filterNot { it.isWhitespace() }
        if (digits.isEmpty()) return null
        require(digits.length == 4 && digits.all { it in '0'..'9' }) { "เลขท้ายบัญชีต้องเป็นตัวเลข 4 หลัก" }
        return digits
    }

    private data class Hit(val last4: String, val box: BoxI)

    /**
     * Sender and receiver accounts both appear masked on most slips, sender first (higher) and
     * receiver below. In the upright slip frame the receiver is therefore the lowest masked account.
     */
    fun receiverLast4(lines: List<OcrLineSpan>, frameWidth: Int, cropWidthScaled: Int): String? {
        val hits = mutableListOf<Hit>()
        for (line in lines) {
            if (line.box.isEmpty) continue
            val parts = if (line.words.isNotEmpty()) {
                line.words.map { Triple(it.text, it, it.confidence) }
            } else {
                line.text.split(Regex("""\s+""")).filter { it.isNotEmpty() }.map {
                    Triple(it, OcrWordSpan(it, line.box, line.rawCropBox, 1f), 1f)
                }
            }
            for ((text, span, conf) in parts) {
                val last4 = last4FromToken(text) ?: continue
                if (conf < 0.55f) continue
                if (span.rawCropBox.left <= 1 || span.rawCropBox.right >= cropWidthScaled - 1) continue
                if (span.box.left < 3 || span.box.right > frameWidth - 3) continue
                hits.add(Hit(last4, span.box))
            }
        }
        return hits.maxByOrNull { it.box.centerY }?.last4
    }
}
