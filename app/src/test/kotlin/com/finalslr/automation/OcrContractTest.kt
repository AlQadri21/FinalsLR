package com.finals.lr.automation

import com.finals.lr.automation.ocr.OcrResult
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
}
