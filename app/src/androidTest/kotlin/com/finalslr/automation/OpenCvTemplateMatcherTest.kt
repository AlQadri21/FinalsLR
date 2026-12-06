package com.finals.lr.automation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.finals.lr.automation.template.OpenCvTemplateMatcher
import com.finals.lr.automation.template.Template
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class OpenCvTemplateMatcherTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun findsExactSyntheticButtonAtItsShiftedLocation() {
        val templateBitmap = makePattern(12, 10, seed = 7)
        val frame = Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888).apply {
            eraseColor(0xff202020.toInt())
        }
        Canvas(frame).drawBitmap(templateBitmap, 23f, 17f, null)
        val file = saveTemplate(templateBitmap)
        try {
            val result = OpenCvTemplateMatcher().find(frame, Template("exact", "80x60", file.path))

            assertTrue(result.found)
            assertEquals(23, result.bounds!!.left)
            assertEquals(17, result.bounds!!.top)
            assertTrue(result.confidence >= 0.90f)
        } finally {
            frame.recycle()
            templateBitmap.recycle()
            file.delete()
        }
    }

    @Test
    fun findsScaledSyntheticButton() {
        val original = makePattern(12, 10, seed = 11)
        val scaled = Bitmap.createScaledBitmap(original, 15, 13, true)
        val frame = Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888).apply {
            eraseColor(0xff202020.toInt())
        }
        Canvas(frame).drawBitmap(scaled, 31f, 19f, null)
        val file = saveTemplate(original)
        try {
            val result = OpenCvTemplateMatcher().find(frame, Template("scaled", "80x60", file.path))

            assertTrue(result.found)
            assertTrue(kotlin.math.abs(result.bounds!!.left - 31) <= 1)
            assertTrue(kotlin.math.abs(result.bounds!!.top - 19) <= 1)
        } finally {
            frame.recycle()
            scaled.recycle()
            original.recycle()
            file.delete()
        }
    }

    @Test
    fun missingTemplateReturnsNotFound() {
        val frame = makePattern(40, 30, seed = 23)

        val result = OpenCvTemplateMatcher().find(
            frame,
            Template("missing", "40x30", File(context.cacheDir, "missing-template.png").path),
        )

        assertFalse(result.found)
        frame.recycle()
    }

    @Test
    fun frameFromDifferentDisplayProfileCannotMatch() {
        val frame = makePattern(40, 30, seed = 23)
        val file = saveTemplate(frame)
        try {
            val result = OpenCvTemplateMatcher().find(
                frame,
                Template("wrong-display", "1080x1920", file.path),
            )

            assertFalse(result.found)
        } finally {
            file.delete()
            frame.recycle()
        }
    }

    @Test
    fun unrelatedImageDoesNotReachDefaultConfidenceThreshold() {
        val template = makePattern(12, 10, seed = 31)
        val frame = makePattern(80, 60, seed = 89)
        val file = saveTemplate(template)
        try {
            val result = OpenCvTemplateMatcher().find(frame, Template("unrelated", "1080x1920", file.path))

            assertFalse(result.found)
            assertTrue(result.confidence < 0.90f)
        } finally {
            frame.recycle()
            template.recycle()
            file.delete()
        }
    }

    private fun makePattern(width: Int, height: Int, seed: Int): Bitmap {
        var state = seed
        val pixels = IntArray(width * height) {
            state = state * 1_103_515_245 + 12_345
            val channel = (state ushr 16) and 0xff
            (0xff shl 24) or (channel shl 16) or (((channel * 3) and 0xff) shl 8) or
                ((channel * 7) and 0xff)
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun saveTemplate(bitmap: Bitmap): File =
        File(context.cacheDir, "synthetic-template-${System.nanoTime()}.png").apply {
            outputStream().use { stream ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
            }
        }
}
