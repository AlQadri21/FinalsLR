package com.finals.lr.automation.bot

import com.finals.lr.automation.ocr.OcrResult
import com.finals.lr.automation.ocr.OcrStatus
import com.finals.lr.automation.ocr.OcrTextLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DontShowTodayTest {
    @Test
    fun matchesDontShowTodayVariants() {
        assertTrue(DontShowToday.matchesText("Don't show today"))
        assertTrue(DontShowToday.matchesText("Don’t show today"))
        assertTrue(DontShowToday.matchesText("Do not show today"))
        assertTrue(DontShowToday.matchesText("Jangan tampilkan lagi hari ini"))
    }

    @Test
    fun matchesDontShowAgainVariants() {
        assertTrue(DontShowToday.matchesText("Don't show again"))
        assertTrue(DontShowToday.matchesText("Do not show again"))
        assertTrue(DontShowToday.matchesText("Jangan tampilkan lagi"))
    }

    @Test
    fun matchesCombinedVariant() {
        assertTrue(DontShowToday.matchesText("Don't show again today"))
    }

    @Test
    fun rejectsUnrelatedText() {
        assertFalse(DontShowToday.matchesText("Show today"))
        assertFalse(DontShowToday.matchesText("Don't show"))
        assertFalse(DontShowToday.matchesText(""))
    }

    @Test
    fun checkboxPointIsLeftOfTextCenteredVertically() {
        val line = OcrTextLine("Don't show today", left = 900, top = 800, right = 1300, bottom = 850)
        val point = DontShowToday.checkboxPoint(line, offsetX = 48, frameWidth = 2340, frameHeight = 1080)
        assertEquals(852, point.x)
        assertEquals(825, point.y)
    }

    @Test
    fun checkboxPointClampsToFrame() {
        val line = OcrTextLine("Don't show again", left = 20, top = 0, right = 300, bottom = 40)
        val point = DontShowToday.checkboxPoint(line, offsetX = 48, frameWidth = 2340, frameHeight = 1080)
        assertEquals(0, point.x)
        assertEquals(20, point.y)
    }

    @Test
    fun findsBothCheckboxesOnOneScreen() {
        val result = OcrResult(
            status = OcrStatus.SUCCESS,
            text = "Don't show today Don't show again",
            lines = listOf(
                OcrTextLine("Don't show today", 900, 780, 1300, 820),
                OcrTextLine("Don't show again", 900, 840, 1300, 880),
                OcrTextLine("Event banner", 900, 200, 1300, 260),
            ),
        )
        val points = DontShowToday.findCheckboxPoints(result, 48, 2340, 1080)
        assertEquals(2, points.size)
        assertEquals(800, points[0].y)
        assertEquals(860, points[1].y)
    }
}
