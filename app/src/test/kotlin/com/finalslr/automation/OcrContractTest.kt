package com.finals.lr.automation

import com.finals.lr.automation.ocr.OcrElementConfidence
import com.finals.lr.automation.ocr.OcrResult
import com.finals.lr.automation.ocr.ocrResultFromElements
import com.finals.lr.automation.ocr.OcrStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class OcrContractTest {
    @Test
    fun ambiguousTextIsExplicitAndNeverSuccess() {
        val result = OcrResult(
            status = OcrStatus.AMBIGUOUS,
            text = null,
            candidates = listOf("Claim", "Clalm"),
        )

        assertEquals(OcrStatus.AMBIGUOUS, result.status)
        assertEquals(null, result.text)
        assertEquals(2, result.candidates.size)
        assertEquals(false, result.isSuccess)
    }

    @Test
    fun oneLowConfidenceElementKeepsFullTextAsAmbiguous() {
        val result = ocrResultFromElements(
            fullText = "NEW PLAYERS Attendance Day 5",
            elements = listOf(
                OcrElementConfidence("NEW", 0.99f),
                OcrElementConfidence("PLAYERS", 0.98f),
                OcrElementConfidence("Attendance", 0.30f),
                OcrElementConfidence("Day", 0.95f),
            ),
        )
        assertEquals(OcrStatus.AMBIGUOUS, result.status)
        assertEquals("NEW PLAYERS Attendance Day 5", result.text)
        assertEquals(listOf("Attendance"), result.candidates)
        assertEquals(false, result.isSuccess)
    }

    @Test
    fun allConfidentElementsAreSuccessAndBlankIsEmpty() {
        val ok = ocrResultFromElements(
            "Already claimed",
            listOf(OcrElementConfidence("Already", 0.9f), OcrElementConfidence("claimed", 0.9f)),
        )
        assertEquals(OcrStatus.SUCCESS, ok.status)
        assertEquals("Already claimed", ok.text)
        assertEquals(OcrStatus.EMPTY, ocrResultFromElements("  ", emptyList()).status)
    }
}
