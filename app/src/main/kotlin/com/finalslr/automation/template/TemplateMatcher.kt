package com.finals.lr.automation.template

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.roundToInt

interface TemplateMatcher {
    fun find(
        frame: Bitmap,
        template: Template,
        minConfidence: Float = DEFAULT_MATCH_CONFIDENCE,
    ): MatchResult
}

class OpenCvTemplateMatcher : TemplateMatcher {
    override fun find(
        frame: Bitmap,
        template: Template,
        minConfidence: Float,
    ): MatchResult {
        require(minConfidence.isFinite() && minConfidence in 0f..1f) {
            "Minimum confidence must be between 0 and 1"
        }
        if (frame.isRecycled) return noMatch()
        val expectedWidth = template.displayProfile.substringBefore('x').toInt()
        val expectedHeight = template.displayProfile.substringAfter('x').toInt()
        if (frame.width != expectedWidth || frame.height != expectedHeight) return noMatch()
        val templateBitmap = BitmapFactory.decodeFile(template.imagePath) ?: return noMatch()
        if (templateBitmap.isRecycled || templateBitmap.width <= 0 || templateBitmap.height <= 0) {
            templateBitmap.recycle()
            return noMatch()
        }
        if (!OpenCVLoader.initLocal()) {
            templateBitmap.recycle()
            throw IllegalStateException("OpenCV initialization failed")
        }

        val frameMat = Mat()
        val templateMat = Mat()
        val frameGray = Mat()
        val templateGray = Mat()
        val resizedTemplate = Mat()
        val result = Mat()
        try {
            Utils.bitmapToMat(frame, frameMat)
            Utils.bitmapToMat(templateBitmap, templateMat)
            Imgproc.cvtColor(frameMat, frameGray, Imgproc.COLOR_RGBA2GRAY)
            Imgproc.cvtColor(templateMat, templateGray, Imgproc.COLOR_RGBA2GRAY)

            var bestConfidence = 0f
            var bestBounds: Rect? = null
            SCALE_FACTORS.forEach { scale ->
                val scaledWidth = (templateGray.cols() * scale).roundToInt()
                val scaledHeight = (templateGray.rows() * scale).roundToInt()
                if (scaledWidth < 3 || scaledHeight < 3 ||
                    scaledWidth > frameGray.cols() || scaledHeight > frameGray.rows()
                ) {
                    return@forEach
                }
                Imgproc.resize(
                    templateGray,
                    resizedTemplate,
                    Size(scaledWidth.toDouble(), scaledHeight.toDouble()),
                    0.0,
                    0.0,
                    if (scale < 1.0) Imgproc.INTER_AREA else Imgproc.INTER_CUBIC,
                )
                val resultRows = frameGray.rows() - resizedTemplate.rows() + 1
                val resultCols = frameGray.cols() - resizedTemplate.cols() + 1
                result.create(resultRows, resultCols, CvType.CV_32FC1)
                Imgproc.matchTemplate(frameGray, resizedTemplate, result, Imgproc.TM_CCOEFF_NORMED)
                val extrema = Core.minMaxLoc(result)
                val score = extrema.maxVal.toFloat().coerceIn(0f, 1f)
                if (score > bestConfidence) {
                    bestConfidence = score
                    val left = extrema.maxLoc.x.roundToInt()
                    val top = extrema.maxLoc.y.roundToInt()
                    bestBounds = Rect(left, top, left + scaledWidth, top + scaledHeight)
                }
            }
            val found = bestBounds != null && bestConfidence >= minConfidence
            return MatchResult(
                found = found,
                confidence = bestConfidence,
                bounds = if (found) bestBounds else null,
            )
        } finally {
            frameMat.release()
            templateMat.release()
            frameGray.release()
            templateGray.release()
            resizedTemplate.release()
            result.release()
            templateBitmap.recycle()
        }
    }

    private fun noMatch() = MatchResult(found = false, confidence = 0f, bounds = null)

    private companion object {
        val SCALE_FACTORS = listOf(0.75, 0.85, 0.95, 1.0, 1.05, 1.15, 1.25)
    }
}
