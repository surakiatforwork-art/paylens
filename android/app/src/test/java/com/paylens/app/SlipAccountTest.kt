package com.paylens.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SlipAccountTest {

    private fun line(text: String, left: Int, top: Int, right: Int, bottom: Int, conf: Float = 0.92f): OcrLineSpan {
        val tokens = text.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        val total = tokens.sumOf { it.length }.coerceAtLeast(1)
        val spanW = (right - left).coerceAtLeast(tokens.size * 4)
        var x = left
        val words = tokens.mapIndexed { i, tok ->
            val w = if (i == tokens.lastIndex) (right - x).coerceAtLeast(4) else ((spanW * tok.length) / total).coerceAtLeast(4)
            val b = BoxI(x, top, (x + w).coerceAtMost(right), bottom)
            x = (x + w + 4).coerceAtMost(right)
            OcrWordSpan(tok, b, b, conf)
        }
        val box = BoxI(left, top, right, bottom)
        return OcrLineSpan(text, box, box, words)
    }

    private fun receiver(lines: List<OcrLineSpan>) = SlipAccount.receiverLast4(lines, 1000, 1000)

    @Test
    fun parsesMaskedAccountFormatsFromDifferentBanks() {
        assertEquals("7399", SlipAccount.last4FromToken("xxx-x-x7399-x"))   // K PLUS
        assertEquals("1234", SlipAccount.last4FromToken("XXX-X-XX123-4"))   // SCB style
        assertEquals("1234", SlipAccount.last4FromToken("089-xxx-1234"))    // PromptPay phone
        assertEquals("5678", SlipAccount.last4FromToken("xxx-xxx-5678"))
        assertEquals("4321", SlipAccount.last4FromToken("***-*-*4321-*"))
    }

    @Test
    fun ignoresNumbersThatAreNotMaskedAccounts() {
        assertNull(SlipAccount.last4FromToken("20.00"))
        assertNull(SlipAccount.last4FromToken("016357142734BTF06743"))
        assertNull(SlipAccount.last4FromToken("14.29"))
        assertNull(SlipAccount.last4FromToken("1234"))
        assertNull(SlipAccount.last4FromToken("xx-12"))
        // Two separate 4-digit groups after masks are ambiguous.
        assertNull(SlipAccount.last4FromToken("xxx1234xxx5678"))
    }

    @Test
    fun picksReceiverAsLowestMaskedAccount() {
        val lines = listOf(
            line("นาย สุรเกียรติ ท", 330, 380, 560, 410),
            line("xxx-x-x6848-x", 330, 430, 520, 456),
            line("นาย สุรเกียรติ ทองดี", 330, 520, 600, 552),
            line("xxx-x-x7399-x", 330, 570, 520, 596),
            line("20.00 บาท", 400, 700, 600, 750)
        )
        assertEquals("7399", receiver(lines))
    }

    @Test
    fun singleMaskedAccountIsUsed() {
        assertEquals("1234", receiver(listOf(line("089-xxx-1234", 300, 500, 500, 530))))
        assertNull(receiver(listOf(line("20.00 บาท", 300, 500, 500, 530))))
    }

    @Test
    fun rejectsClippedOrLowConfidenceReadings() {
        // Touching the crop edge may have lost digits.
        assertNull(receiver(listOf(line("xxx-x-x7399-x", 0, 570, 200, 596))))
        assertNull(receiver(listOf(line("xxx-x-x7399-x", 300, 570, 520, 596, conf = 0.30f))))
    }

    @Test
    fun expectedDigitsAreValidated() {
        assertEquals("7399", SlipAccount.normalizeExpected(" 7399 "))
        assertNull(SlipAccount.normalizeExpected(""))
        assertThrows(IllegalArgumentException::class.java) { SlipAccount.normalizeExpected("739") }
        assertThrows(IllegalArgumentException::class.java) { SlipAccount.normalizeExpected("73a9") }
    }

    @Test
    fun accountCheckMatchesMissingAndWrongDigits() {
        SlipCheck.requireAccount(null, null)            // check disabled
        SlipCheck.requireAccount(null, "1111")
        SlipCheck.requireAccount("7399", "7399")
        assertThrows(AccountMismatch::class.java) { SlipCheck.requireAccount("7399", null) }
        assertThrows(AccountMismatch::class.java) { SlipCheck.requireAccount("7399", "6848") }
    }

    @Test
    fun votesRequireStableAmountAndAccount() {
        val votes = SlipFrames()
        assertFalse(votes.accept("qr", 2000L, 0L, "7399", true))
        assertFalse(votes.accept("qr", 2000L, 100L, null, true))   // account not visible yet
        assertTrue(votes.accept("qr", 2000L, 200L, "7399", true))
        // One misread frame is tolerated once two frames agree (2 of 3).
        val tolerant = SlipFrames()
        assertFalse(tolerant.accept("qr", 2000L, 0L, "7399", true))
        assertFalse(tolerant.accept("qr", 2000L, 100L, "7389", true))
        assertTrue(tolerant.accept("qr", 2000L, 200L, "7399", true))
        // Digits that keep changing never reach consensus.
        val unstable = SlipFrames()
        assertFalse(unstable.accept("qr", 2000L, 0L, "7399", true))
        assertFalse(unstable.accept("qr", 2000L, 100L, "7389", true))
        assertFalse(unstable.accept("qr", 2000L, 200L, "7379", true))
        assertFalse(unstable.accept("qr", 2000L, 300L, "7369", true))
    }

    @Test
    fun votesStillWorkWithoutAccountCheck() {
        val votes = SlipFrames()
        assertFalse(votes.accept("qr", 2000L, 0L))
        assertTrue(votes.accept("qr", 2000L, 100L))
    }
}
