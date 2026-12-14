package com.finals.lr.automation

import android.graphics.Rect
import com.finals.lr.automation.template.MatchResult
import com.finals.lr.automation.template.OpenCvTemplateMatcher
import com.finals.lr.automation.template.TemplateAction
import com.finals.lr.domain.model.ScreenPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TemplateMatcherTest {
    @Test
    fun belowThresholdMatchCannotAuthorizeTap() {
        val action = TemplateAction(
            id = "daily-claim",
            templateId = "claim-button",
            tapOffset = ScreenPoint(0, 0),
            minConfidence = 0.90f,
            timeoutMs = 2_000,
            retryLimit = 1,
        )

        assertFalse(
            action.authorizesTap(
                MatchResult(found = true, confidence = 0.89f, bounds = Rect(0, 0, 10, 10)),
            ),
        )
    }

    @Test
    fun thresholdIsConfigurableAndExactBoundaryIsAccepted() {
        val action = TemplateAction(
            id = "daily-claim",
            templateId = "claim-button",
            tapOffset = ScreenPoint(0, 0),
            minConfidence = 0.75f,
            timeoutMs = 2_000,
            retryLimit = 1,
        )

        assertTrue(
            action.authorizesTap(
                MatchResult(found = true, confidence = 0.75f, bounds = Rect(0, 0, 10, 10)),
            ),
        )
        assertFalse(action.authorizesTap(MatchResult(found = false, confidence = 1.0f, bounds = null)))
    }

    @Test
    fun openCvTemplateMatcherValidatesScaleFactors() {
        assertEquals(listOf(1.0), OpenCvTemplateMatcher.SINGLE_SCALE_FACTORS)
        OpenCvTemplateMatcher(scaleFactors = OpenCvTemplateMatcher.SINGLE_SCALE_FACTORS)

        for (invalid in listOf(emptyList(), listOf(1.0, 0.0), listOf(-0.5), listOf(Double.NaN))) {
            assertTrue(
                "Expected IllegalArgumentException for $invalid",
                runCatching { OpenCvTemplateMatcher(scaleFactors = invalid) }.exceptionOrNull() is IllegalArgumentException,
            )
        }
    }
}
