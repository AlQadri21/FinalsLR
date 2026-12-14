package com.finals.lr.automation.bot

import android.graphics.Bitmap
import android.graphics.Rect
import com.finals.lr.automation.ocr.OcrEngine
import com.finals.lr.automation.ocr.OcrStatus
import com.finals.lr.domain.model.ScreenPoint

data class PixelBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left + 1).coerceAtLeast(0)
    val height: Int get() = (bottom - top + 1).coerceAtLeast(0)
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2

    fun centerPoint(): ScreenPoint = ScreenPoint(centerX, centerY)

    fun toRect(): Rect = Rect(left, top, right + 1, bottom + 1)
}

data class TermsCheckbox(
    val bounds: PixelBox,
    val center: ScreenPoint,
    val isChecked: Boolean,
)

data class TermsOfUseLayout(
    val headerBounds: PixelBox,
    val checkboxes: List<TermsCheckbox>,
    val agreeBounds: PixelBox?,
    val agreeCenter: ScreenPoint?,
) {
    val uncheckedCheckboxes: List<TermsCheckbox>
        get() = checkboxes.filter { !it.isChecked }
}

fun detectTermsOfUse(frame: Bitmap): TermsOfUseLayout? {
    if (frame.isRecycled || frame.width < MIN_FRAME_WIDTH || frame.height < MIN_FRAME_HEIGHT) {
        return null
    }
    val width = frame.width
    val height = frame.height
    val stripHeight = (height * HEADER_SCAN_FRACTION).toInt().coerceIn(1, height)
    val headerStrip = IntArray(width * stripHeight)
    frame.getPixels(headerStrip, 0, width, 0, 0, width, stripHeight)
    if (findLineGameHeader(headerStrip, width, totalHeight = height, availableRows = stripHeight) == null) {
        return null
    }
    val fullPixels = IntArray(width * height)
    frame.getPixels(fullPixels, 0, width, 0, 0, width, height)
    return analyzeTermsOfUsePixels(fullPixels, width, height)
}

internal fun analyzeTermsOfUsePixels(
    pixels: IntArray,
    width: Int,
    height: Int,
): TermsOfUseLayout? {
    if (width < MIN_FRAME_WIDTH || height < MIN_FRAME_HEIGHT || pixels.size < width * height) {
        return null
    }
    val headerBounds = findLineGameHeader(pixels, width, totalHeight = height) ?: return null
    if (!hasLightPageBackground(pixels, width, height, headerBounds.bottom)) {
        return null
    }
    val pills = findFullTextPills(pixels, width, height, headerBounds.bottom)
    if (pills.isEmpty()) {
        return null
    }
    val checkboxes = pills.map { pill ->
        findCheckboxAbovePill(pixels, width, height, headerBounds.bottom, pill)
    }
    val agreeBounds = findAgreeButton(pixels, width, height, pills.last().bottom)
    return TermsOfUseLayout(
        headerBounds = headerBounds,
        checkboxes = checkboxes,
        agreeBounds = agreeBounds,
        agreeCenter = agreeBounds?.centerPoint(),
    )
}

private fun findLineGameHeader(
    pixels: IntArray,
    width: Int,
    totalHeight: Int,
    availableRows: Int = totalHeight,
): PixelBox? {
    val maxY = minOf(availableRows, (totalHeight * HEADER_SCAN_FRACTION).toInt())
    if (maxY <= 0) return null
    val minHeaderHeight = (totalHeight * 0.024f).toInt().coerceAtLeast(14)
    val maxHeaderHeight = (totalHeight * 0.16f).toInt().coerceAtLeast(minHeaderHeight)
    val stepX = (width / 120).coerceAtLeast(1)

    var bandStart = -1
    var bandEnd = -1
    for (y in 0 until maxY) {
        val rowOffset = y * width
        var samples = 0
        var greenCount = 0
        var x = 0
        while (x < width) {
            samples++
            if (isLineHeaderGreen(pixels[rowOffset + x])) {
                greenCount++
            }
            x += stepX
        }
        val rowMatches = samples > 0 && greenCount * 100 >= samples * 65
        if (rowMatches) {
            if (bandStart < 0) bandStart = y
            bandEnd = y
        } else if (bandStart >= 0) {
            val bandHeight = bandEnd - bandStart + 1
            if (bandHeight in minHeaderHeight..maxHeaderHeight) {
                return PixelBox(0, bandStart, width - 1, bandEnd)
            }
            bandStart = -1
            bandEnd = -1
        }
    }
    if (bandStart >= 0) {
        val bandHeight = bandEnd - bandStart + 1
        if (bandHeight in minHeaderHeight..maxHeaderHeight) {
            return PixelBox(0, bandStart, width - 1, bandEnd)
        }
    }
    return null
}

private fun hasLightPageBackground(
    pixels: IntArray,
    width: Int,
    height: Int,
    headerBottom: Int,
): Boolean {
    val startY = (headerBottom + 8).coerceAtMost(height - 1)
    val endY = (height * 0.88f).toInt()
    if (endY <= startY) return false
    val startX = (width * 0.05f).toInt()
    val endX = (width * 0.95f).toInt()
    val stepX = (width / 45).coerceAtLeast(1)
    val stepY = (height / 60).coerceAtLeast(1)

    var total = 0
    var lightCount = 0
    var y = startY
    while (y < endY) {
        val rowOffset = y * width
        var x = startX
        while (x < endX) {
            total++
            if (isLightNeutralPixel(pixels[rowOffset + x])) {
                lightCount++
            }
            x += stepX
        }
        y += stepY
    }
    return total > 0 && lightCount * 100 >= total * 55
}

private fun findFullTextPills(
    pixels: IntArray,
    width: Int,
    height: Int,
    headerBottom: Int,
): List<PixelBox> {
    val startY = (headerBottom + 4).coerceAtMost(height - 1)
    val endY = (height * 0.94f).toInt()
    if (endY <= startY) return emptyList()

    val startX = (width * 0.56f).toInt()
    val minRowTeal = if (width > height) {
        (height * 0.015f).toInt().coerceAtLeast(10)
    } else {
        (width * 0.055f).toInt().coerceAtLeast(10)
    }
    val minPillHeight = (height * 0.012f).toInt().coerceAtLeast(8)
    val maxPillHeight = (height * 0.08f).toInt().coerceAtLeast(minPillHeight)
    val minPillWidth = if (width > height) {
        (height * 0.03f).toInt().coerceAtLeast(16)
    } else {
        (width * 0.07f).toInt().coerceAtLeast(16)
    }
    val maxPillWidth = (width * 0.35f).toInt().coerceAtLeast(minPillWidth)

    val pills = mutableListOf<PixelBox>()
    var activeTop = -1
    var activeBottom = -1
    var activeLeft = width
    var activeRight = -1

    fun flushActiveBand() {
        if (activeTop < 0) return
        val bh = activeBottom - activeTop + 1
        val bw = activeRight - activeLeft + 1
        if (bh in minPillHeight..maxPillHeight && bw in minPillWidth..maxPillWidth) {
            pills += PixelBox(activeLeft, activeTop, activeRight, activeBottom)
        }
        activeTop = -1
        activeBottom = -1
        activeLeft = width
        activeRight = -1
    }

    for (y in startY until endY) {
        val rowOffset = y * width
        var cnt = 0
        var rowMinX = width
        var rowMaxX = -1
        for (x in startX until width) {
            if (isFullTextTeal(pixels[rowOffset + x])) {
                cnt++
                if (x < rowMinX) rowMinX = x
                if (x > rowMaxX) rowMaxX = x
            }
        }
        if (cnt >= minRowTeal) {
            if (activeTop < 0) {
                activeTop = y
                activeBottom = y
                activeLeft = rowMinX
                activeRight = rowMaxX
            } else if (y <= activeBottom + 2) {
                activeBottom = y
                if (rowMinX < activeLeft) activeLeft = rowMinX
                if (rowMaxX > activeRight) activeRight = rowMaxX
            } else {
                flushActiveBand()
                activeTop = y
                activeBottom = y
                activeLeft = rowMinX
                activeRight = rowMaxX
            }
        } else if (activeTop >= 0 && y - activeBottom > 1) {
            flushActiveBand()
        }
    }
    flushActiveBand()
    return pills
}

private fun findCheckboxBoxInRect(
    pixels: IntArray,
    width: Int,
    height: Int,
    roiLeft: Int,
    roiRight: Int,
    roiTop: Int,
    roiBottom: Int,
    ph: Int,
): PixelBox? {
    if (roiLeft > roiRight || roiTop > roiBottom) return null
    var minX = width
    var maxX = -1
    var minY = height
    var maxY = -1
    for (y in roiTop..roiBottom) {
        val rowOffset = y * width
        for (x in roiLeft..roiRight) {
            val argb = pixels[rowOffset + x]
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            if (r < 232 || g < 232 || b < 232) {
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }
    }
    val minBoxDim = (ph * 0.45f).toInt().coerceAtLeast(8)
    val maxBoxDim = (ph * 1.55f).toInt().coerceAtLeast(minBoxDim)
    val detectedW = maxX - minX + 1
    val detectedH = maxY - minY + 1
    return if (maxX >= minX && maxY >= minY && detectedW in minBoxDim..maxBoxDim && detectedH in minBoxDim..maxBoxDim) {
        PixelBox(minX, minY, maxX, maxY)
    } else {
        null
    }
}

private fun findCheckboxAbovePill(
    pixels: IntArray,
    width: Int,
    height: Int,
    headerBottom: Int,
    pill: PixelBox,
): TermsCheckbox {
    val ph = pill.height.coerceAtLeast(8)
    val roiTop = (pill.top - (ph * 1.65f).toInt()).coerceAtLeast(headerBottom + 1)
    val roiBottom = (pill.top - (ph * 0.15f).toInt()).coerceIn(roiTop, height - 1)
    val roiLeft = (pill.right - (ph * 1.25f).toInt()).coerceAtLeast(0)
    val roiRight = (pill.right + (ph * 0.35f).toInt()).coerceAtMost(width - 1)

    val box = findCheckboxBoxInRect(pixels, width, height, roiLeft, roiRight, roiTop, roiBottom, ph)
        ?: if (width > height) {
            // Di landscape, ikon rotasi kadang menutupi sisi kanan pil sehingga
            // pil.right bergeser ke kiri; checkbox tetap di tepi kanan konten.
            findCheckboxBoxInRect(
                pixels,
                width,
                height,
                roiLeft = (width * 0.93f).toInt().coerceIn(0, width - 1),
                roiRight = (width * 0.99f).toInt().coerceIn(0, width - 1),
                roiTop = roiTop,
                roiBottom = roiBottom,
                ph = ph,
            )
        } else {
            null
        }
        ?: run {
            val rawCx = if (width > height) {
                (width * 0.963f).toInt()
            } else {
                pill.right - (ph * 0.30f).toInt()
            }
            val fallbackCx = rawCx.coerceIn(0, width - 1)
            val fallbackCy = (pill.top - (ph * 0.86f).toInt()).coerceIn((headerBottom + 1).coerceAtMost(height - 1), height - 1)
            val half = (ph * 0.45f).toInt().coerceAtLeast(4)
            PixelBox(
                left = (fallbackCx - half).coerceAtLeast(0),
                top = (fallbackCy - half).coerceAtLeast(0),
                right = (fallbackCx + half).coerceAtMost(width - 1),
                bottom = (fallbackCy + half).coerceAtMost(height - 1),
            )
        }

    val innerLeft = (box.left + (box.width * 0.25f).toInt()).coerceIn(0, width - 1)
    val innerRight = (box.right - (box.width * 0.25f).toInt()).coerceIn(innerLeft, width - 1)
    val innerTop = (box.top + (box.height * 0.25f).toInt()).coerceIn(0, height - 1)
    val innerBottom = (box.bottom - (box.height * 0.25f).toInt()).coerceIn(innerTop, height - 1)

    var totalCore = 0
    var markedPixels = 0
    for (y in innerTop..innerBottom) {
        val rowOffset = y * width
        for (x in innerLeft..innerRight) {
            totalCore++
            if (isCheckedMarkPixel(pixels[rowOffset + x])) {
                markedPixels++
            }
        }
    }

    val isChecked = totalCore > 0 && markedPixels * 100 >= totalCore * 6
    return TermsCheckbox(
        bounds = box,
        center = box.centerPoint(),
        isChecked = isChecked,
    )
}

private fun findAgreeButton(
    pixels: IntArray,
    width: Int,
    height: Int,
    lastPillBottom: Int,
): PixelBox? {
    val startY = (lastPillBottom + 4).coerceAtMost(height - 1)
    if (startY >= height) return null
    val searchRight = (width * 0.70f).toInt().coerceAtLeast(1)
    val shortSide = minOf(width, height)
    val minRowGreen = (shortSide * 0.08f).toInt().coerceAtLeast(16)
    val minBtnHeight = (height * 0.018f).toInt().coerceAtLeast(10)
    val maxBtnHeight = (height * 0.12f).toInt().coerceAtLeast(minBtnHeight)

    var bandTop = -1
    var bandBottom = -1
    var activeTop = -1
    var activeBottom = -1
    for (y in startY until height) {
        val rowOffset = y * width
        var greenCount = 0
        for (x in 0 until searchRight) {
            if (isLineHeaderGreen(pixels[rowOffset + x])) {
                greenCount++
            }
        }
        if (greenCount >= minRowGreen) {
            if (activeTop < 0) activeTop = y
            activeBottom = y
        } else if (activeTop >= 0) {
            val bh = activeBottom - activeTop + 1
            if (bh in minBtnHeight..maxBtnHeight) {
                bandTop = activeTop
                bandBottom = activeBottom
                break
            }
            activeTop = -1
            activeBottom = -1
        }
    }
    if (bandTop < 0 && activeTop >= 0) {
        val bh = activeBottom - activeTop + 1
        if (bh in minBtnHeight..maxBtnHeight) {
            bandTop = activeTop
            bandBottom = activeBottom
        }
    }
    if (bandTop < 0) return null

    val bh = bandBottom - bandTop + 1
    var bestLeft = -1
    var bestRight = -1
    var runLeft = -1
    var runRight = -1

    fun flushColumnRun() {
        if (runLeft < 0) return
        if (bestLeft < 0 || (runRight - runLeft) > (bestRight - bestLeft)) {
            bestLeft = runLeft
            bestRight = runRight
        }
        runLeft = -1
        runRight = -1
    }

    for (x in 0 until searchRight) {
        var colGreen = 0
        for (y in bandTop..bandBottom) {
            if (isLineHeaderGreen(pixels[y * width + x])) {
                colGreen++
            }
        }
        if (colGreen * 100 >= bh * 45) {
            if (runLeft < 0) runLeft = x
            runRight = x
        } else {
            flushColumnRun()
        }
    }
    flushColumnRun()

    val minRunWidth = (shortSide * 0.09f).toInt().coerceAtLeast(20)
    if (bestLeft < 0 || (bestRight - bestLeft + 1) < minRunWidth) {
        return null
    }
    return PixelBox(bestLeft, bandTop, bestRight, bandBottom)
}

internal fun isLineHeaderGreen(argb: Int): Boolean {
    val r = (argb ushr 16) and 0xFF
    val g = (argb ushr 8) and 0xFF
    val b = argb and 0xFF
    return g >= 145 && (g - r) >= 80 && (g - b) >= 65 && r <= 70
}

internal fun isFullTextTeal(argb: Int): Boolean {
    val r = (argb ushr 16) and 0xFF
    val g = (argb ushr 8) and 0xFF
    val b = argb and 0xFF
    return g in 150..238 && (g - r) >= 50 && (b - r) >= 20 && g >= b && r in 30..145
}

internal fun isLightNeutralPixel(argb: Int): Boolean {
    val r = (argb ushr 16) and 0xFF
    val g = (argb ushr 8) and 0xFF
    val b = argb and 0xFF
    val maxChannel = maxOf(r, g, b)
    val minChannel = minOf(r, g, b)
    return minChannel >= 215 && (maxChannel - minChannel) <= 20
}

internal fun isCheckedMarkPixel(argb: Int): Boolean {
    val r = (argb ushr 16) and 0xFF
    val g = (argb ushr 8) and 0xFF
    val b = argb and 0xFF
    val maxChannel = maxOf(r, g, b)
    val minChannel = minOf(r, g, b)
    return (maxChannel - minChannel) >= 25 || minChannel < 205
}

/**
 * Identitas stabil satu checkbox Terms dari posisi tengahnya, dipakai
 * bot utama dan PassiveTermsWatcher supaya tap, verifikasi, dan retry
 * selalu merujuk checkbox yang sama walau layout bergeser/scroll.
 * Grid 64px: checkbox Terms berjarak ratusan px satu sama lain.
 */
internal fun termsCheckboxKey(checkbox: TermsCheckbox): String =
    "${checkbox.center.x / 64}:${checkbox.center.y / 64}"

internal fun isTermsTitleText(text: String): Boolean {
    val normalized = text.lowercase()
    return TERMS_TITLE_KEYWORDS.any { normalized.contains(it) }
}

internal fun isAgreeButtonText(text: String): Boolean {
    val normalized = text.lowercase()
        .replace("disagree", " ")
        .replace("tidak setuju", " ")
    return AGREE_BUTTON_KEYWORDS.any { normalized.contains(it) }
}

internal suspend fun isTermsOfUseVerifiedByOcr(
    frame: Bitmap,
    layout: TermsOfUseLayout,
    ocr: OcrEngine,
): Boolean {
    if (frame.width <= 0 || frame.height <= 0) {
        val fullOcr = ocr.read(frame, null)
        val text = fullOcr.text.orEmpty()
        return fullOcr.status == OcrStatus.SUCCESS &&
            (isTermsTitleText(text) || isAgreeButtonText(text))
    }

    val firstCheckboxTop = layout.checkboxes.minOfOrNull { it.bounds.top }
        ?: (layout.headerBounds.bottom + (frame.height * 0.12f).toInt())
    val titleRegion = safeTermsOcrRegion(
        left = 0,
        top = layout.headerBounds.bottom,
        right = (frame.width * 0.85f).toInt(),
        bottom = minOf(
            firstCheckboxTop,
            layout.headerBounds.bottom + (frame.height * 0.10f).toInt(),
        ),
        frameWidth = frame.width,
        frameHeight = frame.height,
    )
    if (titleRegion != null) {
        val titleOcr = ocr.read(frame, titleRegion)
        if (titleOcr.status == OcrStatus.SUCCESS && isTermsTitleText(titleOcr.text.orEmpty())) {
            return true
        }
    }

    val headerTextRegion = safeTermsOcrRegion(
        left = (frame.width * 0.12f).toInt(),
        top = layout.headerBounds.top,
        right = (frame.width * 0.84f).toInt(),
        bottom = layout.headerBounds.bottom + 1,
        frameWidth = frame.width,
        frameHeight = frame.height,
    )
    if (headerTextRegion != null) {
        val headerOcr = ocr.read(frame, headerTextRegion)
        if (headerOcr.status == OcrStatus.SUCCESS && isTermsTitleText(headerOcr.text.orEmpty())) {
            return true
        }
    }

    val agreeBounds = layout.agreeBounds
    if (agreeBounds != null) {
        val agreeRegion = safeTermsOcrRegion(
            left = agreeBounds.left - 12,
            top = agreeBounds.top - 8,
            right = agreeBounds.right + 13,
            bottom = agreeBounds.bottom + 9,
            frameWidth = frame.width,
            frameHeight = frame.height,
        )
        if (agreeRegion != null) {
            val agreeOcr = ocr.read(frame, agreeRegion)
            if (agreeOcr.status == OcrStatus.SUCCESS && isAgreeButtonText(agreeOcr.text.orEmpty())) {
                return true
            }
        }
    }

    return false
}

private fun safeTermsOcrRegion(
    left: Int,
    top: Int,
    right: Int,
    bottom: Int,
    frameWidth: Int,
    frameHeight: Int,
): Rect? {
    val clampedLeft = left.coerceIn(0, frameWidth)
    val clampedTop = top.coerceIn(0, frameHeight)
    val clampedRight = right.coerceIn(0, frameWidth)
    val clampedBottom = bottom.coerceIn(0, frameHeight)
    if (clampedRight - clampedLeft < 8 || clampedBottom - clampedTop < 8) {
        return null
    }
    return Rect(clampedLeft, clampedTop, clampedRight, clampedBottom)
}

private const val MIN_FRAME_WIDTH = 120
private const val MIN_FRAME_HEIGHT = 180
private const val HEADER_SCAN_FRACTION = 0.22f

private val TERMS_TITLE_KEYWORDS = listOf(
    "terms of use",
    "terms and conditions",
    "line game",
    "privacy policy",
    "agreement regarding",
    "ketentuan penggunaan",
    "syarat dan ketentuan",
    "kebijakan privasi",
)

private val AGREE_BUTTON_KEYWORDS = listOf(
    "agree",
    "setuju",
    "accept",
    "同意",
    "동의",
)
