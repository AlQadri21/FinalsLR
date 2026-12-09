package com.finals.lr.automation

import com.finals.lr.automation.bot.analyzeTermsOfUsePixels
import com.finals.lr.automation.bot.isAgreeButtonText
import com.finals.lr.automation.bot.isTermsTitleText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TermsOfUseDetectorTest {
    @Test
    fun detectsAllThreeUncheckedBoxesAndAgreeButtonAt1080x2340And472x1024() {
        for ((w, h) in listOf(1080 to 1920, 472 to 1024)) {
            val canvas = TermsCanvas(w, h)
            val layout = analyzeTermsOfUsePixels(canvas.render(), w, h)

            assertNotNull("Expected layout for ${w}x${h}", layout)
            val resolved = layout!!
            assertEquals("Expected 3 checkboxes at ${w}x${h}", 3, resolved.checkboxes.size)
            assertEquals("Expected 3 unchecked boxes at ${w}x${h}", 3, resolved.uncheckedCheckboxes.size)

            resolved.checkboxes.forEachIndexed { idx, cb ->
                val expected = canvas.checkboxCenter(idx)
                assertTrue(
                    "Checkbox #$idx X center ${cb.center.x} far from ${expected.first}",
                    kotlin.math.abs(cb.center.x - expected.first) <= (w * 0.02f).toInt().coerceAtLeast(4),
                )
                assertTrue(
                    "Checkbox #$idx Y center ${cb.center.y} far from ${expected.second}",
                    kotlin.math.abs(cb.center.y - expected.second) <= (h * 0.02f).toInt().coerceAtLeast(4),
                )
            }

            val agreeCenter = resolved.agreeCenter
            assertNotNull("Expected Agree button at ${w}x${h}", agreeCenter)
            val expectedAgree = canvas.agreeCenter()
            assertTrue(
                "Agree X ${agreeCenter!!.x} far from ${expectedAgree.first} (must not lock onto Disagree)",
                kotlin.math.abs(agreeCenter.x - expectedAgree.first) <= (w * 0.03f).toInt(),
            )
            assertTrue(
                "Agree Y ${agreeCenter.y} far from ${expectedAgree.second}",
                kotlin.math.abs(agreeCenter.y - expectedAgree.second) <= (h * 0.02f).toInt(),
            )
        }
    }

    @Test
    fun distinguishesCheckedGreenAndDarkMarksFromUncheckedBoxes() {
        val canvas = TermsCanvas(
            width = 1080,
            height = 1920,
            checkboxStates = listOf(BoxState.GREEN_FILLED, BoxState.DARK_CHECKMARK, BoxState.UNCHECKED),
        )
        val layout = analyzeTermsOfUsePixels(canvas.render(), 1080, 1920)!!

        assertEquals(3, layout.checkboxes.size)
        assertTrue("Box 0 (green filled) should be checked", layout.checkboxes[0].isChecked)
        assertTrue("Box 1 (dark checkmark) should be checked", layout.checkboxes[1].isChecked)
        assertFalse("Box 2 (white interior) should be unchecked", layout.checkboxes[2].isChecked)
        assertEquals(listOf(layout.checkboxes[2]), layout.uncheckedCheckboxes)
    }

    @Test
    fun returnsCheckboxesWithNullAgreeWhenAgreeIsBelowFold() {
        val canvas = TermsCanvas(width = 1080, height = 1920, includeAgreeButton = false)
        val layout = analyzeTermsOfUsePixels(canvas.render(), 1080, 1920)

        assertNotNull(layout)
        assertEquals(3, layout!!.checkboxes.size)
        assertNull(layout.agreeBounds)
        assertNull(layout.agreeCenter)
    }

    @Test
    fun rejectsLandscapeGameFramesAndNonLineWhiteScreens() {
        val darkGamePixels = IntArray(1920 * 1080) { 0xFF1A2538.toInt() }
        assertNull(analyzeTermsOfUsePixels(darkGamePixels, 1920, 1080))

        val plainWhitePixels = IntArray(1080 * 1920) { 0xFFFFFFFF.toInt() }
        assertNull(analyzeTermsOfUsePixels(plainWhitePixels, 1080, 1920))

        // White page with green header only (no Full Text teal pills) must not trigger false positive.
        val headerOnly = TermsCanvas(1080, 1920, includePillsAndBoxes = false)
        assertNull(analyzeTermsOfUsePixels(headerOnly.render(), 1080, 1920))
    }

    @Test
    fun matchesExpectedTermsTitlesAndAgreeTextWhileIgnoringDisagree() {
        assertTrue(isTermsTitleText("Terms of Use"))
        assertTrue(isTermsTitleText("LINE GAME"))
        assertTrue(isTermsTitleText("Agreement Regarding Use of Information"))
        assertTrue(isTermsTitleText("Privacy Policy"))
        assertTrue(isTermsTitleText("Syarat dan Ketentuan"))
        assertFalse(isTermsTitleText("Network error. Please try again."))

        assertTrue(isAgreeButtonText("Agree"))
        assertTrue(isAgreeButtonText("Agree   Disagree"))
        assertTrue(isAgreeButtonText("Setuju"))
        assertTrue(isAgreeButtonText("동의"))
        assertFalse(isAgreeButtonText("Disagree"))
        assertFalse(isAgreeButtonText("Tidak Setuju"))
        assertFalse(isAgreeButtonText("Close"))
    }

    @Test
    fun detectsLandscapeTermsWithOccludedPillAndCompactAgreeButton() {
        val width = 2340
        val height = 1080
        val pixels = IntArray(width * height) { 0xFFFAFAFA.toInt() }
        val green = 0xFF00B900.toInt()
        val teal = 0xFF56C39C.toInt()
        val border = 0xFFE0E1E3.toInt()

        fun rect(l: Int, t: Int, r: Int, b: Int, c: Int) {
            for (y in t..b) {
                val row = y * width
                for (x in l..r) pixels[row + x] = c
            }
        }

        // LINE GAME green header (y=36..100)
        rect(0, 36, width - 1, 100, green)

        // Two cards: pills partially occluded on right -> teal visible only 2040..2095 (width 56px),
        // while checkbox sits at right content margin x=2236..2270 (center ~2253 = 0.963 * 2340).
        val pillTops = listOf(480, 910)
        val ph = 32
        val boxCentersY = mutableListOf<Int>()
        for ((idx, pTop) in pillTops.withIndex()) {
            rect(60, pTop - 60, 2300, pTop + ph + 20, 0xFFFFFFFF.toInt())
            rect(2040, pTop, 2095, pTop + ph - 1, teal)
            val boxB = pTop - 12
            val boxT = boxB - 33
            val boxL = 2236
            val boxR = 2270
            rect(boxL, boxT, boxR, boxT + 1, border)
            rect(boxL, boxB - 1, boxR, boxB, border)
            rect(boxL, boxT, boxL + 1, boxB, border)
            rect(boxR - 1, boxT, boxR, boxB, border)
            if (idx == 0) {
                rect(boxL + 3, boxT + 3, boxR - 3, boxB - 3, green)
            }
            boxCentersY += (boxT + boxB) / 2
        }

        // Compact landscape Agree button (width 135px, < 0.09*2340=210, >= 0.09*1080=97)
        rect(280, 985, 414, 1025, green)

        val layout = analyzeTermsOfUsePixels(pixels, width, height)
        assertNotNull("Expected landscape Terms layout at 2340x1080", layout)
        val resolved = layout!!
        assertEquals(2, resolved.checkboxes.size)
        assertTrue(resolved.checkboxes[0].isChecked)
        assertFalse(resolved.checkboxes[1].isChecked)
        assertEquals(1, resolved.uncheckedCheckboxes.size)
        assertTrue(
            "Landscape occluded checkbox X=${resolved.checkboxes[1].center.x} should snap near right margin (~2253)",
            kotlin.math.abs(resolved.checkboxes[1].center.x - 2253) <= 25,
        )
        assertTrue(
            "Landscape checkbox Y=${resolved.checkboxes[1].center.y} should be near ${boxCentersY[1]}",
            kotlin.math.abs(resolved.checkboxes[1].center.y - boxCentersY[1]) <= 10,
        )
        assertNotNull("Expected Agree button in landscape", resolved.agreeCenter)
        assertTrue(
            "Agree X=${resolved.agreeCenter!!.x} should be near 347",
            kotlin.math.abs(resolved.agreeCenter!!.x - 347) <= 15,
        )
    }

    @Test
    fun returnsLandscapeCheckboxesWithNullAgreeWhenAgreeBelowFold() {
        val width = 2340
        val height = 1080
        val pixels = IntArray(width * height) { 0xFFFAFAFA.toInt() }
        val green = 0xFF00B900.toInt()
        val teal = 0xFF56C39C.toInt()
        val border = 0xFFE0E1E3.toInt()
        for (y in 36..100) {
            val row = y * width
            for (x in 0 until width) pixels[row + x] = green
        }
        // Single narrow landscape pill at bottom (y=880..911), width=60px
        for (y in 880..911) {
            val row = y * width
            for (x in 2190..2249) pixels[row + x] = teal
        }
        for (y in 834..867) {
            val row = y * width
            for (x in 2218..2249) {
                if (y <= 835 || y >= 866 || x <= 2219 || x >= 2248) pixels[row + x] = border
            }
        }
        val layout = analyzeTermsOfUsePixels(pixels, width, height)
        assertNotNull(layout)
        assertEquals(1, layout!!.checkboxes.size)
        assertFalse(layout.checkboxes[0].isChecked)
        assertNull(layout.agreeCenter)
    }

    private enum class BoxState { UNCHECKED, GREEN_FILLED, DARK_CHECKMARK }

    private class TermsCanvas(
        private val width: Int,
        private val height: Int,
        private val checkboxStates: List<BoxState> = listOf(BoxState.UNCHECKED, BoxState.UNCHECKED, BoxState.UNCHECKED),
        private val includeAgreeButton: Boolean = true,
        private val includePillsAndBoxes: Boolean = true,
    ) {
        private val cardPillsY = listOf(0.215f, 0.415f, 0.505f)

        fun checkboxCenter(index: Int): Pair<Int, Int> {
            val pillTop = (height * cardPillsY[index]).toInt()
            val pillBottom = pillTop + pillHeight() - 1
            val pillRight = (width * 0.94f).toInt()
            val boxSize = (pillHeight() * 0.92f).toInt().coerceAtLeast(10)
            val boxRight = pillRight
            val boxLeft = boxRight - boxSize + 1
            val boxBottom = pillTop - (pillHeight() * 0.35f).toInt().coerceAtLeast(4)
            val boxTop = boxBottom - boxSize + 1
            return ((boxLeft + boxRight) / 2) to ((boxTop + boxBottom) / 2)
        }

        fun agreeCenter(): Pair<Int, Int> {
            val left = (width * 0.30f).toInt()
            val right = (width * 0.45f).toInt()
            val top = (height * 0.555f).toInt()
            val bottom = (height * 0.588f).toInt()
            return ((left + right) / 2) to ((top + bottom) / 2)
        }

        private fun pillHeight(): Int = (height * 0.023f).toInt().coerceAtLeast(12)

        fun render(): IntArray {
            val pixels = IntArray(width * height) { COLOR_PAGE_BG }

            // Header bar (#00B900)
            val hdrTop = (height * 0.033f).toInt()
            val hdrBottom = (height * 0.092f).toInt()
            fillRect(pixels, 0, hdrTop, width - 1, hdrBottom, COLOR_LINE_GREEN)

            // Green "Terms of Use" label band
            fillRect(pixels, (width * 0.05f).toInt(), (height * 0.122f).toInt(), (width * 0.25f).toInt(), (height * 0.128f).toInt(), COLOR_LINE_GREEN)

            if (includePillsAndBoxes) {
                cardPillsY.forEachIndexed { idx, pillYFrac ->
                    val pillTop = (height * pillYFrac).toInt()
                    val ph = pillHeight()
                    val pillBottom = pillTop + ph - 1
                    val pillRight = (width * 0.94f).toInt()
                    val pillLeft = (width * 0.785f).toInt()

                    // White card behind checkbox & pill
                    val cardTop = pillTop - (ph * 1.8f).toInt()
                    val cardBottom = pillBottom + (ph * 0.8f).toInt()
                    fillRect(pixels, (width * 0.03f).toInt(), cardTop.coerceAtLeast(hdrBottom + 2), (width * 0.97f).toInt(), cardBottom.coerceAtMost(height - 1), COLOR_WHITE)

                    // Teal "Full Text >" pill
                    fillRect(pixels, pillLeft, pillTop, pillRight, pillBottom, COLOR_TEAL_PILL)

                    // Checkbox right above right edge of pill
                    val boxSize = (ph * 0.92f).toInt().coerceAtLeast(10)
                    val boxRight = pillRight
                    val boxLeft = boxRight - boxSize + 1
                    val boxBottom = pillTop - (ph * 0.35f).toInt().coerceAtLeast(4)
                    val boxTop = boxBottom - boxSize + 1
                    drawStrokeBox(pixels, boxLeft, boxTop, boxRight, boxBottom, COLOR_BORDER_GREY)

                    when (checkboxStates.getOrElse(idx) { BoxState.UNCHECKED }) {
                        BoxState.UNCHECKED -> Unit
                        BoxState.GREEN_FILLED -> {
                            fillRect(pixels, boxLeft + 2, boxTop + 2, boxRight - 2, boxBottom - 2, COLOR_LINE_GREEN)
                            // White diagonal checkmark strokes inside green box
                            val cx = (boxLeft + boxRight) / 2
                            val cy = (boxTop + boxBottom) / 2
                            fillRect(pixels, cx - 2, cy - 2, cx + 2, cy + 2, COLOR_WHITE)
                        }
                        BoxState.DARK_CHECKMARK -> {
                            val pad = (boxSize * 0.22f).toInt().coerceAtLeast(2)
                            for (i in (boxLeft + pad)..(boxRight - pad)) {
                                val yDiag = (boxTop + boxBottom) / 2 + ((i - (boxLeft + boxRight) / 2) / 2)
                                fillRect(pixels, i, yDiag - 1, i, yDiag + 1, COLOR_LINE_GREEN)
                            }
                        }
                    }
                }
            }

            if (includeAgreeButton) {
                val aLeft = (width * 0.30f).toInt()
                val aRight = (width * 0.45f).toInt()
                val aTop = (height * 0.555f).toInt()
                val aBottom = (height * 0.588f).toInt()
                fillRect(pixels, aLeft, aTop, aRight, aBottom, COLOR_LINE_GREEN)

                // Thin green strokes simulating "Disagree" text to the right (must NOT match Agree button)
                val dLeft = (width * 0.58f).toInt()
                fillRect(pixels, dLeft, aTop + 4, dLeft + 3, aBottom - 4, COLOR_LINE_GREEN)
                fillRect(pixels, dLeft + 10, aTop + 6, dLeft + 12, aBottom - 4, COLOR_LINE_GREEN)
            }

            return pixels
        }

        private fun drawStrokeBox(pixels: IntArray, left: Int, top: Int, right: Int, bottom: Int, color: Int) {
            fillRect(pixels, left, top, right, top + 1, color)
            fillRect(pixels, left, bottom - 1, right, bottom, color)
            fillRect(pixels, left, top, left + 1, bottom, color)
            fillRect(pixels, right - 1, top, right, bottom, color)
        }

        private fun fillRect(pixels: IntArray, left: Int, top: Int, right: Int, bottom: Int, color: Int) {
            val l = left.coerceIn(0, width - 1)
            val r = right.coerceIn(0, width - 1)
            val t = top.coerceIn(0, height - 1)
            val b = bottom.coerceIn(0, height - 1)
            if (l > r || t > b) return
            for (y in t..b) {
                val row = y * width
                for (x in l..r) {
                    pixels[row + x] = color
                }
            }
        }

        private companion object {
            const val COLOR_PAGE_BG = 0xFFFAFAFA.toInt()
            const val COLOR_WHITE = 0xFFFFFFFF.toInt()
            const val COLOR_LINE_GREEN = 0xFF00B900.toInt()
            const val COLOR_TEAL_PILL = 0xFF56C39C.toInt()
            const val COLOR_BORDER_GREY = 0xFFE0E1E3.toInt()
        }
    }
}
