package com.paylens.app

import org.junit.Assert.assertEquals
import org.junit.Test

class UniversalSlipAmountTest {

    private fun line(
        text: String,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        conf: Float = 0.92f
    ): OcrLineSpan {
        val tokens = text.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        val totalChars = tokens.sumOf { it.length }.coerceAtLeast(1)
        val spanW = (right - left).coerceAtLeast(tokens.size * 4)
        var cursorX = left
        val words = tokens.mapIndexed { idx, tok ->
            val w = if (idx == tokens.lastIndex) (right - cursorX).coerceAtLeast(4)
            else ((spanW * tok.length) / totalChars).coerceAtLeast(4)
            val b = BoxI(cursorX, top, (cursorX + w).coerceAtMost(right), bottom)
            cursorX = (cursorX + w + 4).coerceAtMost(right)
            OcrWordSpan(tok, b, b, conf)
        }
        val box = BoxI(left, top, right, bottom)
        return OcrLineSpan(text, box, box, words)
    }

    private val frameW = 1000
    private val qrBottomRight = BoxI(680, 720, 820, 860) // unit = 140
    private val qrBottomCenter = BoxI(430, 760, 570, 900) // unit = 140
    private val qrTopRight = BoxI(680, 180, 820, 320) // unit = 140

    private fun assertSlip(qr: BoxI, lines: List<OcrLineSpan>, expected: Long?) {
        val got = UniversalSlipAmount.selectAmount(
            lines = lines,
            qrBox = qr,
            qrTopEdgeDx = qr.width.toFloat(),
            qrTopEdgeDy = 0f,
            frameWidth = frameW,
            cropWidthScaled = frameW
        )?.satang
        assertEquals(expected, got)
    }

    @Test
    fun supportsAllMajorThaiBanksAndRejectsNoise() {
        // 1. SCB Easy: hero bold amount above bottom-center QR + date/time header + 0.00 fee
        assertSlip(
            qrBottomCenter,
            listOf(
                line("23/12/69 14.29", 360, 220, 620, 244),
                line("350.00 Unn", 370, 520, 640, 576),
                line("0.00 Unn", 450, 600, 580, 626)
            ),
            350_00L
        )

        // 2. Bangkok Bank (Bualuang): garbled "Unn" + non-zero fee 15.00 in smaller font below
        assertSlip(
            qrBottomRight,
            listOf(
                line("1,250.50 Unn", 340, 540, 630, 594),
                line("15.00 Unn", 460, 625, 630, 656)
            ),
            1250_50L
        )

        // 3. Krungthai Bill-Payment: QR top-right, equal-height table rows at bottom (44.00 above 5.00 fee)
        assertSlip(
            qrTopRight,
            listOf(
                line("44.00 Unn", 620, 760, 810, 796),
                line("5.00 Unn", 640, 815, 810, 851)
            ),
            44_00L
        )

        // 4. Krungthai Regular Transfer: QR bottom-right, "U7n" OCR digit noise in "บาท" + 0.00 fee
        assertSlip(
            qrBottomRight,
            listOf(
                line("500.00 U7n", 320, 620, 560, 668),
                line("0.00 U7n", 400, 690, 560, 720)
            ),
            500_00L
        )

        // 5. K PLUS with microscopic BTS promo ad price (99.00) at bottom of phone screen
        assertSlip(
            qrBottomRight,
            listOf(
                line("20.00 Unn", 410, 660, 610, 704),
                line("0.00 Unn", 460, 735, 610, 762),
                line("99.00 THB", 350, 1080, 480, 1096)
            ),
            20_00L
        )

        // 6. Krungsri (KMA): "฿ 2,800.00" hero font + explicit "Balance 45,120.75"
        assertSlip(
            qrBottomRight,
            listOf(
                line("฿ 2,800.00", 300, 490, 620, 554),
                line("Balance 45,120.75", 300, 610, 620, 642)
            ),
            2800_00L
        )

        // 7. ttb touch: English slip "89.00 THB" + separate left label "Fee" + "10.00 THB"
        assertSlip(
            qrBottomRight,
            listOf(
                line("Amount", 140, 520, 260, 555),
                line("89.00 THB", 430, 515, 630, 562),
                line("Fee", 140, 590, 210, 620),
                line("10.00 THB", 450, 588, 630, 622)
            ),
            89_00L
        )

        // 8. GSB MyMo: middle hero amount + 0.00 fee
        assertSlip(
            qrBottomRight,
            listOf(
                line("150.00", 390, 540, 570, 592),
                line("0.00", 460, 620, 570, 648)
            ),
            150_00L
        )

        // 9. BAAC (ธ.ก.ส.): equal-height table rows 1,000.00 above 10.00 fee
        assertSlip(
            qrBottomRight,
            listOf(
                line("1,000.00", 390, 580, 590, 616),
                line("10.00", 450, 638, 590, 674)
            ),
            1000_00L
        )

        // 10. TrueMoney Wallet: large top-middle amount, QR bottom-center
        assertSlip(
            qrBottomCenter,
            listOf(
                line("45.00", 410, 340, 590, 412)
            ),
            45_00L
        )

        // 11. Clock-like valid transfer 14.25 THB with 0.00 fee below
        assertSlip(
            qrBottomRight,
            listOf(
                line("14.25 Unn", 420, 650, 610, 696),
                line("0.00 Unn", 460, 725, 610, 752)
            ),
            14_25L
        )

        // 12. Reject standalone Thai timestamp "14.29 u." when amount is off-screen
        assertSlip(
            qrBottomRight,
            listOf(
                line("14.29 u.", 160, 250, 290, 276)
            ),
            null
        )

        // 13. Reject left-edge-clipped amount ("250.00" at left=2)
        assertSlip(
            qrBottomRight,
            listOf(
                line("250.00", 2, 640, 180, 688)
            ),
            null
        )

        // 14. Reject two unrelated equal-size numbers far apart
        assertSlip(
            qrBottomCenter,
            listOf(
                line("100.00", 140, 480, 310, 530),
                line("200.00", 680, 480, 850, 530)
            ),
            null
        )
    }
}
