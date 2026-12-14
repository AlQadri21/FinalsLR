package com.finals.lr.automation

import com.finals.lr.automation.bot.PixelBox
import com.finals.lr.automation.bot.RerollJudge
import com.finals.lr.automation.bot.RerollVision
import com.finals.lr.automation.ocr.OcrResult
import com.finals.lr.automation.ocr.OcrStatus
import com.finals.lr.automation.ocr.OcrTextLine
import com.finals.lr.domain.model.ScreenPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RerollVisionAndJudgeTest {
    @Test
    fun rgbToOpenCvHsvMatchesOpenCvScale() {
        assertEquals(Triple(0, 255, 255), RerollVision.rgbToOpenCvHsv(0xFFFF0000.toInt()))
        assertEquals(Triple(30, 255, 255), RerollVision.rgbToOpenCvHsv(0xFFFFFF00.toInt()))
        assertEquals(Triple(60, 255, 255), RerollVision.rgbToOpenCvHsv(0xFF00FF00.toInt()))
        assertEquals(Triple(120, 255, 255), RerollVision.rgbToOpenCvHsv(0xFF0000FF.toInt()))
        assertEquals(Triple(0, 0, 255), RerollVision.rgbToOpenCvHsv(0xFFFFFFFF.toInt()))
    }

    @Test
    fun detectsTicketPullButtonAnd7dNewBadgeAndButtonBrightness() {
        val width = 2340
        val height = 1080
        val pixels = IntArray(width * height) { 0xFF181818.toInt() }

        // Blue ticket icon inside TICKET_BTN_ICON_ROI (766, 862, w=120, h=82)
        for (y in 880..910) {
            val row = y * width
            for (x in 780..810) {
                pixels[row + x] = 0xFF1E90FF.toInt()
            }
        }
        assertTrue(RerollVision.hasTicketPullButtonPixels(pixels, width, height))
        assertFalse(
            RerollVision.hasTicketPullButtonPixels(
                IntArray(width * height) { 0xFF181818.toInt() },
                width,
                height,
            ),
        )

        // Red "N" badge above-right of 7D center (2100, 350)
        val cx = 2100
        val cy = 350
        for (y in (cy - 90)..(cy - 50)) {
            val row = y * width
            for (x in (cx + 10)..(cx + 45)) {
                pixels[row + x] = 0xFFE51A1A.toInt()
            }
        }
        assertTrue(RerollVision.has7dNewBadgePixels(pixels, width, height, cx, cy))
        assertFalse(RerollVision.has7dNewBadgePixels(pixels, width, height, 600, 600))

        // Bright vs dimmed Go to Team button
        for (y in 880..920) {
            val row = y * width
            for (x in 1400..1600) {
                pixels[row + x] = 0xFFDCDEE2.toInt()
            }
        }
        assertTrue(RerollVision.isButtonBrightPixels(pixels, width, height, ScreenPoint(1500, 900)))
        assertFalse(RerollVision.isButtonBrightPixels(pixels, width, height, ScreenPoint(400, 500)))
    }

    @Test
    fun detectsBlankScreenAndLoadingSpinnerAccurately() {
        val width = 2340
        val height = 1080
        val blank = IntArray(width * height) { 0xFF000000.toInt() }
        // Status bar text at top (ignored)
        for (x in 100..200) blank[20 * width + x] = 0xFFFFFFFF.toInt()
        assertTrue(RerollVision.isBlankScreenPixels(blank, width, height, statusBarHeight = 60))

        val patterned = blank.clone()
        for (y in 200..600) {
            val row = y * width
            for (x in 500..1200) patterned[row + x] = 0xFF3388CC.toInt()
        }
        assertFalse(RerollVision.isBlankScreenPixels(patterned, width, height, statusBarHeight = 60))

        // Spinner at center of 1280x720 (box 88x88 around (640, 360))
        val sw = 1280
        val sh = 720
        val spinnerFrame = IntArray(sw * sh) { 0xFFAAAAAA.toInt() }
        val cx = sw / 2
        val cy = sh / 2
        for (dy in -44 until 44) {
            val row = (cy + dy) * sw
            for (dx in -44 until 44) {
                val dist2 = dx * dx + dy * dy
                spinnerFrame[row + cx + dx] = if (dist2 in 400..625 && dx + dy > 0) {
                    0xFFF0F0F0.toInt()
                } else {
                    0xFF383838.toInt()
                }
            }
        }
        assertTrue(RerollVision.hasLoadingSpinnerPixels(spinnerFrame, sw, sh))
        assertFalse(RerollVision.hasLoadingSpinnerPixels(IntArray(sw * sh) { 0xFFAAAAAA.toInt() }, sw, sh))

        // Extract exact 88x88 box around (cx, cy) to verify hasSpinnerBoxPixels parity
        val box = IntArray(88 * 88)
        for (by in 0 until 88) {
            System.arraycopy(spinnerFrame, (cy - 44 + by) * sw + (cx - 44), box, by * 88, 88)
        }
        assertTrue(RerollVision.hasSpinnerBoxPixels(box, 88, 88, scale = sh / 720f))
        assertFalse(RerollVision.hasSpinnerBoxPixels(IntArray(88 * 88) { 0xFFAAAAAA.toInt() }, 88, 88, scale = 1f))
    }

    @Test
    fun findsArrowTargetHighlightRingAndYellowCloseButton() {
        val width = 1280
        val height = 720
        val frame = IntArray(width * height) { 0xFF141414.toInt() }

        // Glowing button below arrow at (640, 560)
        for (y in 530..590) {
            val row = y * width
            for (x in 600..680) frame[row + x] = 0xFFEEEEEE.toInt()
        }
        val target = RerollVision.findArrowTargetPixels(
            frame,
            width,
            height,
            arrowCenter = ScreenPoint(640, 380),
            upward = false,
            fallbackOffsetY = 225,
        )
        assertTrue("Arrow target x=${target.x} near 640", kotlin.math.abs(target.x - 640) <= 30)
        assertTrue("Arrow target y=${target.y} near 585", kotlin.math.abs(target.y - 585) <= 45)

        // Yellow tutorial highlight ring at (920, 420)
        val ringFrame = IntArray(width * height) { 0xFF101010.toInt() }
        for (dy in -26..26) {
            val row = (420 + dy) * width
            for (dx in -26..26) {
                val d2 = dx * dx + dy * dy
                if (d2 in 324..676) {
                    ringFrame[row + 920 + dx] = 0xFFFFD800.toInt()
                }
            }
        }
        val highlight = RerollVision.detectTutorialHighlightPixels(
            ringFrame,
            width,
            height,
            minArea = 600,
            maxArea = 12_000,
            maxSide = 160,
        )
        assertNotNull(highlight)
        assertTrue(kotlin.math.abs(highlight!!.x - 920) <= 10)
        assertTrue(kotlin.math.abs(highlight.y - 420) <= 10)

        // Battle HUD filter rejects top-center character hair highlight
        val hairFrame = IntArray(width * height) { 0xFF101010.toInt() }
        for (y in 160..210) {
            val row = y * width
            for (x in 480..530) hairFrame[row + x] = 0xFFFFD800.toInt()
        }
        assertNull(
            RerollVision.detectTutorialHighlightPixels(
                hairFrame,
                width,
                height,
                minArea = 600,
                maxArea = 12_000,
                maxSide = 160,
                battleHudVisible = true,
            ),
        )

        // Yellow round X close button at (1210, 52) inside top-right ROI
        val popupFrame = IntArray(width * height) { 0xFF222222.toInt() }
        for (dy in -24..24) {
            val row = (52 + dy) * width
            for (dx in -24..24) {
                if (dx * dx + dy * dy <= 24 * 24) {
                    popupFrame[row + 1210 + dx] = 0xFFFFD500.toInt()
                }
            }
        }
        val close = RerollVision.findYellowCloseButtonPixels(
            popupFrame,
            width,
            height,
            roi = PixelBox(1040, 0, 1280, 120),
            minX = 1110,
            minArea = 1200,
            maxArea = 5000,
            minSide = 34,
            maxSide = 80,
        )
        assertNotNull(close)
        assertTrue(kotlin.math.abs(close!!.x - 1210) <= 5)
        assertTrue(kotlin.math.abs(close.y - 52) <= 5)
    }

    @Test
    fun judgeMatchesFuzzyTargetsFiltersNoiseAndClassifiesScreens() {
        val targets = listOf("izuku", "katsuki", "shoto")
        assertEquals("izuku", RerollJudge.matchTarget("1zuku", targets))
        assertEquals("izuku", RerollJudge.matchTarget("lzuku", targets))
        assertEquals("shoto", RerollJudge.matchTarget("Sh0to", targets))
        assertEquals("katsuki", RerollJudge.matchTarget("UA High 1-A Katsuki", targets))
        assertNull(RerollJudge.matchTarget("1/100", targets))
        assertNull(RerollJudge.matchTarget("Leonard", targets))

        val names = RerollJudge.extractRangerNames(
            listOf("IN USE", "Lv. 1/100", "918", "Mo", "CONY", "Cony", "Brown", "EXP UP"),
        )
        assertEquals(listOf("Cony", "Brown"), names)
        assertEquals("cony-brown", RerollJudge.sanitizeDiscardLabel(names))
        assertEquals("non-target", RerollJudge.sanitizeDiscardLabel(emptyList()))

        val ocr = OcrResult(
            status = OcrStatus.SUCCESS,
            text = "Close\nOK\nCancel",
            lines = listOf(
                OcrTextLine("Cancel", 100, 100, 200, 140),
                OcrTextLine("Close", 300, 100, 400, 140),
                OcrTextLine("OK", 500, 200, 620, 260),
            ),
        )
        val forward = RerollJudge.findForwardButton(ocr)
        assertNotNull(forward)
        assertEquals("OK", forward!!.first)
        assertEquals(ScreenPoint(560, 230), forward.second)

        val saveTitleVsButton = OcrResult(
            status = OcrStatus.SUCCESS,
            text = "Save\nSave",
            lines = listOf(
                OcrTextLine("Save", 1100, 390, 1280, 430), // dialog title at y=410
                OcrTextLine("Save", 1250, 700, 1460, 744), // action button at y=722
            ),
        )
        val pickedSave = RerollJudge.findForwardButton(saveTitleVsButton)
        assertNotNull(pickedSave)
        assertEquals(ScreenPoint(1355, 722), pickedSave!!.second)

        val zeroK = OcrResult(
            status = OcrStatus.SUCCESS,
            text = "0K",
            lines = listOf(OcrTextLine("0K", 1150, 900, 1260, 940)),
        )
        assertEquals(ScreenPoint(1205, 920), RerollJudge.findForwardButton(zeroK)!!.second)

        // Verify detectTutorialHighlightPixels with skipSpinnerCheck = true skips spinner gate
        val spinnerRing = IntArray(1280 * 720) { 0xFF101010.toInt() }
        val cx = 640
        val cy = 360
        for (dy in -44 until 44) {
            val row = (cy + dy) * 1280
            for (dx in -44 until 44) {
                val d2 = dx * dx + dy * dy
                spinnerRing[row + cx + dx] = if (d2 in 400..625 && dx + dy > 0) {
                    0xFFF0F0F0.toInt()
                } else {
                    0xFF383838.toInt()
                }
            }
        }
        for (dy in -26..26) {
            val row = (500 + dy) * 1280
            for (dx in -26..26) {
                if (dx * dx + dy * dy in 324..676) {
                    spinnerRing[row + 920 + dx] = 0xFFFFD800.toInt()
                }
            }
        }
        assertNull(
            RerollVision.detectTutorialHighlightPixels(
                spinnerRing, 1280, 720, minArea = 600, maxArea = 12_000, maxSide = 160, skipSpinnerCheck = false,
            ),
        )
        assertNotNull(
            RerollVision.detectTutorialHighlightPixels(
                spinnerRing, 1280, 720, minArea = 600, maxArea = 12_000, maxSide = 160, skipSpinnerCheck = true,
            ),
        )

        assertTrue(RerollJudge.isLiappAlert(setOf("liappalert", "ok")))
        assertTrue(RerollJudge.isAppleOauthScreen(setOf("appleaccount")))
        assertTrue(RerollJudge.isOauthOnlyLoginScreen(setOf("loginwithline", "signinwithapple")))
    }
}
