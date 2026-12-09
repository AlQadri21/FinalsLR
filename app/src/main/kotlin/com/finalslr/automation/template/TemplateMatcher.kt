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
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

interface TemplateMatcher {
    fun find(
        frame: Bitmap,
        template: Template,
        minConfidence: Float = DEFAULT_MATCH_CONFIDENCE,
    ): MatchResult

    fun findInRegion(
        frame: Bitmap,
        template: Template,
        minConfidence: Float = DEFAULT_MATCH_CONFIDENCE,
        region: Rect? = null,
    ): MatchResult = find(frame, template, minConfidence)
}

class OpenCvTemplateMatcher(
    private val scaleFactors: List<Double> = DEFAULT_SCALE_FACTORS,
) : TemplateMatcher {
    init {
        require(scaleFactors.isNotEmpty() && scaleFactors.all { it.isFinite() && it > 0.0 }) {
            "Scale factors must be non-empty positive numbers"
        }
    }
    private data class CachedTemplate(
        val lastModified: Long,
        val fullWidth: Int,
        val fullHeight: Int,
        val grayHalf: Mat?,
        val grayFull: Mat,
    )

    private data class CachedFrame(
        val bitmapRef: WeakReference<Bitmap>,
        val width: Int,
        val height: Int,
        val generationId: Int,
        val grayFull: Mat,
        val grayHalf: Mat?,
    ) {
        fun release() {
            grayFull.release()
            grayHalf?.release()
        }
    }

    private val templateCache = ConcurrentHashMap<String, CachedTemplate>()
    private val frameLock = Any()
    private var cachedFrame: CachedFrame? = null

    @Volatile
    private var openCvReady = false

    override fun find(
        frame: Bitmap,
        template: Template,
        minConfidence: Float,
    ): MatchResult = findInRegion(frame, template, minConfidence, region = null)

    override fun findInRegion(
        frame: Bitmap,
        template: Template,
        minConfidence: Float,
        region: Rect?,
    ): MatchResult {
        require(minConfidence.isFinite() && minConfidence in 0f..1f) {
            "Minimum confidence must be between 0 and 1"
        }
        if (frame.isRecycled) return noMatch()
        val expectedWidth = template.displayProfile.substringBefore('x').toInt()
        val expectedHeight = template.displayProfile.substringAfter('x').toInt()
        if (frame.width != expectedWidth || frame.height != expectedHeight) return noMatch()
        if (!openCvReady) {
            if (!OpenCVLoader.initLocal()) {
                throw IllegalStateException("OpenCV initialization failed")
            }
            openCvReady = true
        }
        val cached = loadCachedTemplate(template.imagePath) ?: return noMatch()

        synchronized(frameLock) {
            val prepared = getOrPrepareFrame(frame)
            val useHalfScale = cached.grayHalf != null && prepared.grayHalf != null
            val searchFrame = if (useHalfScale) prepared.grayHalf!! else prepared.grayFull
            val baseTemplate = if (useHalfScale) cached.grayHalf!! else cached.grayFull
            val coordMultiplier = if (useHalfScale) 2.0 else 1.0

            var roiLeft = 0
            var roiTop = 0
            var roiMat: Mat? = null
            val matchSource: Mat
            if (region != null) {
                val clampedLeft = region.left.coerceIn(0, frame.width)
                val clampedTop = region.top.coerceIn(0, frame.height)
                val clampedRight = region.right.coerceIn(clampedLeft, frame.width)
                val clampedBottom = region.bottom.coerceIn(clampedTop, frame.height)
                if (clampedRight <= clampedLeft || clampedBottom <= clampedTop) return noMatch()

                roiLeft = floor(clampedLeft / coordMultiplier).toInt().coerceIn(0, searchFrame.cols())
                roiTop = floor(clampedTop / coordMultiplier).toInt().coerceIn(0, searchFrame.rows())
                val roiRight = ceil(clampedRight / coordMultiplier).toInt().coerceIn(roiLeft, searchFrame.cols())
                val roiBottom = ceil(clampedBottom / coordMultiplier).toInt().coerceIn(roiTop, searchFrame.rows())
                if (roiRight - roiLeft < 3 || roiBottom - roiTop < 3) return noMatch()

                roiMat = searchFrame.submat(roiTop, roiBottom, roiLeft, roiRight)
                matchSource = roiMat
            } else {
                matchSource = searchFrame
            }

            var resizedTemplate: Mat? = null
            val result = Mat()
            try {
                var bestConfidence = 0f
                var bestBounds: Rect? = null
                for (scale in scaleFactors) {
                    val templateToMatch = if (scale == 1.0) {
                        baseTemplate
                    } else {
                        val scaledWidth = (baseTemplate.cols() * scale).roundToInt()
                        val scaledHeight = (baseTemplate.rows() * scale).roundToInt()
                        if (scaledWidth < 3 || scaledHeight < 3 ||
                            scaledWidth > matchSource.cols() || scaledHeight > matchSource.rows()
                        ) {
                            continue
                        }
                        val target = resizedTemplate ?: Mat().also { resizedTemplate = it }
                        Imgproc.resize(
                            baseTemplate,
                            target,
                            Size(scaledWidth.toDouble(), scaledHeight.toDouble()),
                            0.0,
                            0.0,
                            if (scale < 1.0) Imgproc.INTER_AREA else Imgproc.INTER_CUBIC,
                        )
                        target
                    }
                    if (templateToMatch.cols() > matchSource.cols() ||
                        templateToMatch.rows() > matchSource.rows()
                    ) {
                        continue
                    }
                    val resultRows = matchSource.rows() - templateToMatch.rows() + 1
                    val resultCols = matchSource.cols() - templateToMatch.cols() + 1
                    result.create(resultRows, resultCols, CvType.CV_32FC1)
                    Imgproc.matchTemplate(matchSource, templateToMatch, result, Imgproc.TM_CCOEFF_NORMED)
                    val extrema = Core.minMaxLoc(result)
                    val score = extrema.maxVal.toFloat().coerceIn(0f, 1f)
                    if (score > bestConfidence) {
                        bestConfidence = score
                        val left = ((roiLeft + extrema.maxLoc.x) * coordMultiplier).roundToInt()
                        val top = ((roiTop + extrema.maxLoc.y) * coordMultiplier).roundToInt()
                        val width = (templateToMatch.cols() * coordMultiplier).roundToInt()
                        val height = (templateToMatch.rows() * coordMultiplier).roundToInt()
                        bestBounds = Rect(left, top, left + width, top + height)
                    }
                    // Early exit once we have a confident match (1.0 native scale is checked first).
                    if (bestConfidence >= minConfidence) {
                        break
                    }
                }
                val found = bestBounds != null && bestConfidence >= minConfidence
                return MatchResult(
                    found = found,
                    confidence = bestConfidence,
                    bounds = if (found) bestBounds else null,
                )
            } finally {
                roiMat?.release()
                resizedTemplate?.release()
                result.release()
            }
        }
    }

    private fun getOrPrepareFrame(frame: Bitmap): CachedFrame {
        val currentGeneration = frame.generationId
        val existing = cachedFrame
        if (existing != null &&
            existing.bitmapRef.get() === frame &&
            !frame.isRecycled &&
            existing.width == frame.width &&
            existing.height == frame.height &&
            existing.generationId == currentGeneration
        ) {
            return existing
        }

        existing?.release()
        cachedFrame = null

        val frameMat = Mat()
        val grayFull = Mat()
        var grayHalf: Mat? = null
        try {
            Utils.bitmapToMat(frame, frameMat)
            Imgproc.cvtColor(frameMat, grayFull, Imgproc.COLOR_RGBA2GRAY)
            if (grayFull.cols() >= MIN_HALF_FRAME_DIM && grayFull.rows() >= MIN_HALF_FRAME_DIM) {
                grayHalf = Mat().also { half ->
                    Imgproc.resize(
                        grayFull,
                        half,
                        Size(grayFull.cols() * HALF_SCALE, grayFull.rows() * HALF_SCALE),
                        0.0,
                        0.0,
                        Imgproc.INTER_AREA,
                    )
                }
            }
            return CachedFrame(
                bitmapRef = WeakReference(frame),
                width = frame.width,
                height = frame.height,
                generationId = currentGeneration,
                grayFull = grayFull,
                grayHalf = grayHalf,
            ).also { cachedFrame = it }
        } catch (error: Throwable) {
            grayFull.release()
            grayHalf?.release()
            throw error
        } finally {
            frameMat.release()
        }
    }

    private fun loadCachedTemplate(imagePath: String): CachedTemplate? {
        val file = File(imagePath)
        val lastModified = file.lastModified()
        val existing = templateCache[imagePath]
        if (existing != null && existing.lastModified == lastModified) {
            return existing
        }
        val bitmap = BitmapFactory.decodeFile(imagePath) ?: return null
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            bitmap.recycle()
            return null
        }
        val mat = Mat()
        val grayFull = Mat()
        var grayHalf: Mat? = null
        try {
            Utils.bitmapToMat(bitmap, mat)
            Imgproc.cvtColor(mat, grayFull, Imgproc.COLOR_RGBA2GRAY)
            if (grayFull.cols() >= MIN_HALF_TEMPLATE_DIM &&
                grayFull.rows() >= MIN_HALF_TEMPLATE_DIM
            ) {
                grayHalf = Mat().also { half ->
                    Imgproc.resize(
                        grayFull,
                        half,
                        Size(grayFull.cols() * HALF_SCALE, grayFull.rows() * HALF_SCALE),
                        0.0,
                        0.0,
                        Imgproc.INTER_AREA,
                    )
                }
            }
            val created = CachedTemplate(
                lastModified = lastModified,
                fullWidth = bitmap.width,
                fullHeight = bitmap.height,
                grayHalf = grayHalf,
                grayFull = grayFull,
            )
            templateCache.put(imagePath, created)?.let { old ->
                old.grayFull.release()
                old.grayHalf?.release()
            }
            return created
        } catch (error: Throwable) {
            grayFull.release()
            grayHalf?.release()
            throw error
        } finally {
            mat.release()
            bitmap.recycle()
        }
    }

    private fun noMatch() = MatchResult(found = false, confidence = 0f, bounds = null)

    companion object {
        private const val HALF_SCALE = 0.5
        private const val MIN_HALF_FRAME_DIM = 800
        private const val MIN_HALF_TEMPLATE_DIM = 24
        // Native 1.0 scale checked first for immediate early-exit on calibrated templates;
        // 0.75 and 1.25 retained at the end for scaled instrumentation coverage.
        val DEFAULT_SCALE_FACTORS: List<Double> = listOf(1.0, 0.95, 1.05, 0.85, 1.15, 0.75, 1.25)
        val SINGLE_SCALE_FACTORS: List<Double> = listOf(1.0)
    }
}
