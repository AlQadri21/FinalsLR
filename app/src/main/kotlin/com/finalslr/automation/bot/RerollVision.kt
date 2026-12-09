package com.finals.lr.automation.bot

import android.graphics.Bitmap
import android.graphics.Rect
import com.finals.lr.domain.model.ScreenPoint
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Detektor visual tanpa template untuk mode REROLL: ikon tiket gacha, lencana 7D,
 * kecerahan tombol, layar kosong, spinner loading, target panah tutorial, sorot
 * cincin kuning, dan tombol tutup X bulat kuning.
 *
 * Seluruh logika memakai fungsi `*Pixels(IntArray, width, height, ...)` agar
 * dapat diuji di JVM tanpa dependensi native Bitmap/OpenCV.
 */
object RerollVision {
    fun rgbToOpenCvHsv(argb: Int): Triple<Int, Int, Int> {
        val packed = rgbToHsvPacked(argb)
        return Triple(
            (packed ushr 16) and 0xFF,
            (packed ushr 8) and 0xFF,
            packed and 0xFF,
        )
    }

    internal fun rgbToHsvPacked(argb: Int): Int {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val delta = max - min
        val v = max
        val s = if (max == 0) 0 else (delta * 255) / max
        val h = if (delta == 0) {
            0
        } else {
            val rawH = when (max) {
                r -> (30f * ((g - b).toFloat() / delta)).roundToInt()
                g -> 60 + (30f * ((b - r).toFloat() / delta)).roundToInt()
                else -> 120 + (30f * ((r - g).toFloat() / delta)).roundToInt()
            }
            val wrapped = rawH % 180
            if (wrapped < 0) wrapped + 180 else wrapped
        }
        return (h shl 16) or (s shl 8) or v
    }

    private fun luminance(argb: Int): Float {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return 0.299f * r + 0.587f * g + 0.114f * b
    }

    private fun isYellowRingHsv(packedHsv: Int): Boolean {
        val h = (packedHsv ushr 16) and 0xFF
        val s = (packedHsv ushr 8) and 0xFF
        val v = packedHsv and 0xFF
        return h in 18..38 && s >= 120 && v >= 180
    }

    private fun isYellowCloseHsv(packedHsv: Int): Boolean {
        val h = (packedHsv ushr 16) and 0xFF
        val s = (packedHsv ushr 8) and 0xFF
        val v = packedHsv and 0xFF
        return h in 18..38 && s >= 120 && v >= 170
    }

    fun hasTicketPullButton(
        frame: Bitmap,
        roi: Rect? = null,
        minBluePx: Int = DEFAULT_TICKET_MIN_BLUE_PX,
    ): Boolean = withFramePixels(frame) { pixels, width, height ->
        val box = rectToPixelBox(roi, width, height)
            ?: PixelBox(766, 862, 766 + 120, 862 + 82)
        hasTicketPullButtonPixels(pixels, width, height, box, minBluePx)
    } ?: false

    internal fun hasTicketPullButtonPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        roi: PixelBox = PixelBox(766, 862, 886, 944),
        minBluePx: Int = DEFAULT_TICKET_MIN_BLUE_PX,
    ): Boolean {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return false
        val x0 = roi.left.coerceIn(0, width)
        val y0 = roi.top.coerceIn(0, height)
        val x1 = roi.right.coerceIn(x0, width)
        val y1 = roi.bottom.coerceIn(y0, height)
        if (x1 <= x0 || y1 <= y0) return false

        var count = 0
        for (y in y0 until y1) {
            val rowOffset = y * width
            for (x in x0 until x1) {
                val hsv = rgbToHsvPacked(pixels[rowOffset + x])
                val h = (hsv ushr 16) and 0xFF
                val s = (hsv ushr 8) and 0xFF
                val v = hsv and 0xFF
                if (h in 95..125 && s >= 100 && v >= 100) {
                    count++
                    if (count >= minBluePx) return true
                }
            }
        }
        return false
    }

    fun has7dNewBadge(frame: Bitmap, cx: Int = -1, cy: Int = -1): Boolean =
        withFramePixels(frame) { pixels, width, height ->
            val resolvedCx = if (cx >= 0) cx else (width * 1227f / 1280f).roundToInt()
            val resolvedCy = if (cy >= 0) cy else (height * 337f / 720f).roundToInt()
            has7dNewBadgePixels(pixels, width, height, resolvedCx, resolvedCy)
        } ?: false

    internal fun has7dNewBadgePixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        cx: Int,
        cy: Int,
    ): Boolean {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return false
        val scale = height / 720f
        val x0 = cx.coerceIn(0, width)
        val x1 = (cx + (52f * scale).roundToInt()).coerceIn(0, width)
        val y0 = (cy - (72f * scale).roundToInt()).coerceIn(0, height)
        val y1 = (cy - (20f * scale).roundToInt()).coerceIn(0, height)
        val minSide = (20f * scale).roundToInt().coerceAtLeast(10)
        if (x1 - x0 < minSide || y1 - y0 < minSide) return false

        val minRedPx = (150f * scale * scale).roundToInt().coerceAtLeast(120)
        var count = 0
        for (y in y0 until y1) {
            val rowOffset = y * width
            for (x in x0 until x1) {
                val hsv = rgbToHsvPacked(pixels[rowOffset + x])
                val h = (hsv ushr 16) and 0xFF
                val s = (hsv ushr 8) and 0xFF
                val v = hsv and 0xFF
                if ((h <= 12 || h >= 168) && s >= 140 && v >= 140) {
                    count++
                    if (count >= minRedPx) return true
                }
            }
        }
        return false
    }

    fun isButtonBright(frame: Bitmap, center: ScreenPoint): Boolean =
        withFramePixels(frame) { pixels, width, height ->
            isButtonBrightPixels(pixels, width, height, center)
        } ?: false

    internal fun isButtonBrightPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        center: ScreenPoint,
    ): Boolean {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return false
        val scale = height / 720f
        val halfW = (90f * scale).roundToInt().coerceAtLeast(16)
        val halfH = (20f * scale).roundToInt().coerceAtLeast(6)
        val x0 = (center.x - halfW).coerceIn(0, width)
        val x1 = (center.x + halfW).coerceIn(x0, width)
        val y0 = (center.y - halfH).coerceIn(0, height)
        val y1 = (center.y + halfH).coerceIn(y0, height)
        if (x1 <= x0 || y1 <= y0) return false

        var sum = 0.0
        var count = 0
        for (y in y0 until y1) {
            val rowOffset = y * width
            for (x in x0 until x1) {
                sum += luminance(pixels[rowOffset + x])
                count++
            }
        }
        return count > 0 && (sum / count) > 65.0
    }

    fun isBlankScreen(frame: Bitmap, statusBarHeight: Int = -1): Boolean =
        withFramePixels(frame) { pixels, width, height ->
            val sb = if (statusBarHeight >= 0) statusBarHeight else (height * 40f / 720f).roundToInt()
            isBlankScreenPixels(pixels, width, height, sb)
        } ?: false

    internal fun isBlankScreenPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        statusBarHeight: Int = 60,
    ): Boolean {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return true
        if (height <= statusBarHeight) return true
        val stepX = (width / 160).coerceAtLeast(1)
        val stepY = ((height - statusBarHeight) / 90).coerceAtLeast(1)

        var sum = 0.0
        var sumSq = 0.0
        var count = 0
        var y = statusBarHeight
        while (y < height) {
            val rowOffset = y * width
            var x = 0
            while (x < width) {
                val lum = luminance(pixels[rowOffset + x]).toDouble()
                sum += lum
                sumSq += lum * lum
                count++
                x += stepX
            }
            y += stepY
        }
        if (count == 0) return true
        val mean = sum / count
        val variance = (sumSq / count - mean * mean).coerceAtLeast(0.0)
        return sqrt(variance) < 3.0
    }

    fun hasLoadingSpinner(frame: Bitmap): Boolean =
        withFramePixels(frame) { pixels, width, height ->
            hasLoadingSpinnerPixels(pixels, width, height)
        } ?: false

    internal fun hasLoadingSpinnerPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): Boolean {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return false
        val cyMiddle = height / 2
        val cyTitle = (height * 562f / 720f).roundToInt()
        return hasSpinnerAt(pixels, width, height, cyMiddle) ||
            hasSpinnerAt(pixels, width, height, cyTitle)
    }

    private fun hasSpinnerAt(
        pixels: IntArray,
        width: Int,
        height: Int,
        cy: Int,
    ): Boolean {
        val scale = height / 720f
        val half = (44f * scale).roundToInt().coerceAtLeast(22)
        val boxW = half * 2
        val boxH = half * 2
        val cx = width / 2
        val left = cx - half
        val top = cy - half
        if (left < 0 || top < 0 || left + boxW > width || top + boxH > height) return false

        val pIn = (6f * scale).roundToInt().coerceAtLeast(3)
        val pOut = (12f * scale).roundToInt().coerceAtLeast(pIn + 3)
        val cornerPatches = arrayOf(
            intArrayOf(left + pIn, top + pIn, left + pOut, top + pOut),
            intArrayOf(left + boxW - pOut, top + pIn, left + boxW - pIn, top + pOut),
            intArrayOf(left + pIn, top + boxH - pOut, left + pOut, top + boxH - pIn),
            intArrayOf(left + boxW - pOut, top + boxH - pOut, left + boxW - pIn, top + boxH - pIn),
        )
        var minCornerMean = Double.MAX_VALUE
        var maxCornerMean = Double.MIN_VALUE
        var maxCornerStd = 0.0
        for (patch in cornerPatches) {
            val stats = regionStats(pixels, width, patch[0], patch[1], patch[2], patch[3])
            if (stats.mean < minCornerMean) minCornerMean = stats.mean
            if (stats.mean > maxCornerMean) maxCornerMean = stats.mean
            if (stats.std > maxCornerStd) maxCornerStd = stats.std
        }
        if (minCornerMean < 25.0 || maxCornerMean > 85.0 || maxCornerStd > 9.0) return false

        val cOff = (10f * scale).roundToInt().coerceAtLeast(4)
        val centerStats = regionStats(pixels, width, cx - cOff, cy - cOff, cx + cOff, cy + cOff)
        if (centerStats.mean > 85.0 || centerStats.std > 11.0) return false

        val rInner = 14f * scale
        val rOuter = 32f * scale
        val rInnerSq = rInner * rInner
        val rOuterSq = rOuter * rOuter
        var bright = 0
        for (dy in -half until half) {
            val rowOffset = (cy + dy) * width
            val dy2 = dy * dy
            for (dx in -half until half) {
                val dist2 = (dx * dx + dy2).toFloat()
                if (dist2 in rInnerSq..rOuterSq && luminance(pixels[rowOffset + cx + dx]) > 180f) {
                    bright++
                }
            }
        }
        val minBright = (200f * scale * scale).roundToInt()
        val maxBright = (400f * scale * scale).roundToInt()
        return bright in minBright..maxBright
    }

    private data class RegionStats(val mean: Double, val std: Double)

    private fun regionStats(
        pixels: IntArray,
        stride: Int,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
    ): RegionStats {
        var sum = 0.0
        var sumSq = 0.0
        var count = 0
        for (y in y0 until y1) {
            val rowOffset = y * stride
            for (x in x0 until x1) {
                val lum = luminance(pixels[rowOffset + x]).toDouble()
                sum += lum
                sumSq += lum * lum
                count++
            }
        }
        if (count == 0) return RegionStats(0.0, 0.0)
        val mean = sum / count
        val variance = (sumSq / count - mean * mean).coerceAtLeast(0.0)
        return RegionStats(mean, sqrt(variance))
    }

    fun findArrowTarget(
        frame: Bitmap,
        arrowCenter: ScreenPoint,
        upward: Boolean = false,
        fallbackOffsetY: Int = 338,
    ): ScreenPoint = withFramePixels(frame) { pixels, width, height ->
        findArrowTargetPixels(pixels, width, height, arrowCenter, upward, fallbackOffsetY)
    } ?: ScreenPoint(
        arrowCenter.x,
        arrowCenter.y + if (upward) -fallbackOffsetY else fallbackOffsetY,
    )

    internal fun findArrowTargetPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        arrowCenter: ScreenPoint,
        upward: Boolean = false,
        fallbackOffsetY: Int = 338,
    ): ScreenPoint {
        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            return ScreenPoint(
                arrowCenter.x.coerceAtLeast(0),
                (arrowCenter.y + if (upward) -fallbackOffsetY else fallbackOffsetY).coerceAtLeast(0),
            )
        }
        val scale = height / 720f
        val minDy = (40f * scale).roundToInt()
        val maxDy = (270f * scale).roundToInt()
        val halfW = (140f * scale).roundToInt()
        val y0 = if (upward) {
            (arrowCenter.y - maxDy).coerceAtLeast(0)
        } else {
            (arrowCenter.y + minDy).coerceAtMost(height - 2)
        }
        val y1 = if (upward) {
            (arrowCenter.y - minDy).coerceIn(y0, height)
        } else {
            (arrowCenter.y + maxDy).coerceIn(y0, height)
        }
        val x0 = (arrowCenter.x - halfW).coerceAtLeast(0)
        val x1 = (arrowCenter.x + halfW).coerceAtMost(width)
        val bw = x1 - x0
        val bh = y1 - y0
        if (bw < 10 || bh < 10) {
            return ScreenPoint(
                arrowCenter.x.coerceIn(0, width - 1),
                (arrowCenter.y + if (upward) -fallbackOffsetY else fallbackOffsetY).coerceIn(5, height - 5),
            )
        }

        // Integral image pada band kecil untuk mencari pusat area paling terang (blur ~31x31 di 720p).
        val iw = bw + 1
        val integral = DoubleArray(iw * (bh + 1))
        for (by in 0 until bh) {
            val srcRow = (y0 + by) * width + x0
            val curRow = (by + 1) * iw
            val prevRow = by * iw
            var rowSum = 0.0
            for (bx in 0 until bw) {
                rowSum += luminance(pixels[srcRow + bx])
                integral[curRow + bx + 1] = integral[prevRow + bx + 1] + rowSum
            }
        }

        val radius = (15f * scale).roundToInt().coerceIn(3, minOf(bw, bh) / 2)
        var bestScore = -1.0
        var bestBx = bw / 2
        var bestBy = bh / 2
        for (by in 0 until bh) {
            val ry0 = (by - radius).coerceAtLeast(0)
            val ry1 = (by + radius + 1).coerceAtMost(bh)
            val topOffset = ry0 * iw
            val botOffset = ry1 * iw
            for (bx in 0 until bw) {
                val rx0 = (bx - radius).coerceAtLeast(0)
                val rx1 = (bx + radius + 1).coerceAtMost(bw)
                val area = ((rx1 - rx0) * (ry1 - ry0)).coerceAtLeast(1)
                val boxSum = integral[botOffset + rx1] -
                    integral[topOffset + rx1] -
                    integral[botOffset + rx0] +
                    integral[topOffset + rx0]
                val avg = boxSum / area
                if (avg > bestScore) {
                    bestScore = avg
                    bestBx = bx
                    bestBy = by
                }
            }
        }

        val shift = ((if (upward) -25f else 25f) * scale).roundToInt()
        val tx = (x0 + bestBx).coerceIn(0, width - 1)
        val ty = (y0 + bestBy + shift).coerceIn(5, height - 5)
        return ScreenPoint(tx, ty)
    }

    fun detectTutorialHighlight(
        frame: Bitmap,
        minArea: Int = DEFAULT_SOROT_MIN_AREA,
        maxArea: Int = DEFAULT_SOROT_MAX_AREA,
        maxSide: Int = DEFAULT_SOROT_MAX_SIDE,
        battleHudVisible: Boolean = false,
    ): ScreenPoint? = withFramePixels(frame) { pixels, width, height ->
        detectTutorialHighlightPixels(pixels, width, height, minArea, maxArea, maxSide, battleHudVisible)
    }

    internal fun detectTutorialHighlightPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        minArea: Int = DEFAULT_SOROT_MIN_AREA,
        maxArea: Int = DEFAULT_SOROT_MAX_AREA,
        maxSide: Int = DEFAULT_SOROT_MAX_SIDE,
        battleHudVisible: Boolean = false,
    ): ScreenPoint? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        if (height > width) return null
        if (hasLoadingSpinnerPixels(pixels, width, height)) return null

        val sampleStepX = (width / 160).coerceAtLeast(1)
        val sampleStepY = (height / 90).coerceAtLeast(1)
        var lumSum = 0.0
        var lumCount = 0
        var sy = 0
        while (sy < height) {
            val rowOffset = sy * width
            var sx = 0
            while (sx < width) {
                lumSum += luminance(pixels[rowOffset + sx])
                lumCount++
                sx += sampleStepX
            }
            sy += sampleStepY
        }
        if (lumCount > 0 && (lumSum / lumCount) > 75.0) return null

        val ds = if (width >= 640) 2 else 1
        val gw = (width / ds).coerceAtLeast(1)
        val gh = (height / ds).coerceAtLeast(1)
        val rawMask = BooleanArray(gw * gh)
        for (gy in 0 until gh) {
            val rowOffset = (gy * ds) * width
            val maskRow = gy * gw
            for (gx in 0 until gw) {
                if (isYellowRingHsv(rgbToHsvPacked(pixels[rowOffset + gx * ds]))) {
                    rawMask[maskRow + gx] = true
                }
            }
        }

        val closedMask = dilate3x3(rawMask, gw, gh)
        val best = findLargestComponent(closedMask, gw, gh) ?: return null
        val scaleSq = ds * ds
        val estArea = best.area * scaleSq
        val estW = best.width * ds
        val estH = best.height * ds
        if (estArea !in minArea..maxArea || estW > maxSide || estH > maxSide) return null

        val cx = (best.centroidX * ds).coerceIn(0, width - 1)
        val cy = (best.centroidY * ds).coerceIn(0, height - 1)
        if (battleHudVisible) {
            val sx = width / 1280f
            val syFactor = height / 720f
            val hairLeft = (270f * sx).roundToInt()
            val hairRight = (1010f * sx).roundToInt()
            val hairTop = (115f * syFactor).roundToInt()
            val hairBottom = (265f * syFactor).roundToInt()
            if (cx in hairLeft..hairRight && cy in hairTop..hairBottom) return null

            val fieldLeft = (400f * sx).roundToInt()
            val fieldRight = (900f * sx).roundToInt()
            val fieldTop = (280f * syFactor).roundToInt()
            val fieldBottom = (460f * syFactor).roundToInt()
            if (cx in fieldLeft..fieldRight && cy in fieldTop..fieldBottom) return null
        }

        return ScreenPoint(cx, cy)
    }

    fun findYellowCloseButton(
        frame: Bitmap,
        roi: Rect? = null,
        minX: Int = -1,
        minArea: Int = DEFAULT_CLOSE_MIN_AREA,
        maxArea: Int = DEFAULT_CLOSE_MAX_AREA,
        minSide: Int = DEFAULT_CLOSE_MIN_SIDE,
        maxSide: Int = DEFAULT_CLOSE_MAX_SIDE,
    ): ScreenPoint? = withFramePixels(frame) { pixels, width, height ->
        val resolvedRoi = rectToPixelBox(roi, width, height)
            ?: PixelBox(
                left = (width * 1700f / 2340f).roundToInt(),
                top = 0,
                right = width,
                bottom = (height * 220f / 1080f).roundToInt(),
            )
        val resolvedMinX = if (minX >= 0) minX else (width * 1913f / 2340f).roundToInt()
        findYellowCloseButtonPixels(
            pixels, width, height, resolvedRoi, resolvedMinX,
            minArea, maxArea, minSide, maxSide,
        )
    }

    internal fun findYellowCloseButtonPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        roi: PixelBox,
        minX: Int,
        minArea: Int = DEFAULT_CLOSE_MIN_AREA,
        maxArea: Int = DEFAULT_CLOSE_MAX_AREA,
        minSide: Int = DEFAULT_CLOSE_MIN_SIDE,
        maxSide: Int = DEFAULT_CLOSE_MAX_SIDE,
    ): ScreenPoint? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        if (height > width) return null
        val x0 = roi.left.coerceIn(0, width)
        val y0 = roi.top.coerceIn(0, height)
        val x1 = roi.right.coerceIn(x0, width)
        val y1 = roi.bottom.coerceIn(y0, height)
        val rw = x1 - x0
        val rh = y1 - y0
        if (rw <= 0 || rh <= 0) return null

        val rawMask = BooleanArray(rw * rh)
        for (ry in 0 until rh) {
            val srcRow = (y0 + ry) * width + x0
            val dstRow = ry * rw
            for (rx in 0 until rw) {
                if (isYellowCloseHsv(rgbToHsvPacked(pixels[srcRow + rx]))) {
                    rawMask[dstRow + rx] = true
                }
            }
        }
        val closed = morphClose(rawMask, rw, rh, radius = 3)
        val visited = BooleanArray(rw * rh)
        val queue = IntArray(rw * rh)
        val maxSquareDiff = (10f * height / 720f).roundToInt().coerceAtLeast(10)

        var bestArea = -1
        var bestPoint: ScreenPoint? = null

        for (i in closed.indices) {
            if (!closed[i] || visited[i]) continue
            var head = 0
            var tail = 0
            queue[tail++] = i
            visited[i] = true

            var area = 0
            var sumX = 0L
            var sumY = 0L
            var minRx = rw
            var maxRx = -1
            var minRy = rh
            var maxRy = -1

            while (head < tail) {
                val idx = queue[head++]
                val rx = idx % rw
                val ry = idx / rw
                area++
                sumX += rx
                sumY += ry
                if (rx < minRx) minRx = rx
                if (rx > maxRx) maxRx = rx
                if (ry < minRy) minRy = ry
                if (ry > maxRy) maxRy = ry

                val rStart = (ry - 1).coerceAtLeast(0)
                val rEnd = (ry + 1).coerceAtMost(rh - 1)
                val cStart = (rx - 1).coerceAtLeast(0)
                val cEnd = (rx + 1).coerceAtMost(rw - 1)
                for (ny in rStart..rEnd) {
                    val rowOff = ny * rw
                    for (nx in cStart..cEnd) {
                        val nIdx = rowOff + nx
                        if (closed[nIdx] && !visited[nIdx]) {
                            visited[nIdx] = true
                            queue[tail++] = nIdx
                        }
                    }
                }
            }

            val cw = maxRx - minRx + 1
            val ch = maxRy - minRy + 1
            if (area !in minArea..maxArea) continue
            if (cw !in minSide..maxSide || ch !in minSide..maxSide) continue
            if (abs(cw - ch) > maxSquareDiff) continue
            if (area < 0.55f * cw * ch) continue

            val cx = (x0 + (sumX / area).toInt()).coerceIn(0, width - 1)
            val cy = (y0 + (sumY / area).toInt()).coerceIn(0, height - 1)
            if (cx < minX) continue

            if (area > bestArea) {
                bestArea = area
                bestPoint = ScreenPoint(cx, cy)
            }
        }
        return bestPoint
    }

    private data class ComponentSummary(
        val area: Int,
        val width: Int,
        val height: Int,
        val centroidX: Int,
        val centroidY: Int,
    )

    private fun findLargestComponent(mask: BooleanArray, w: Int, h: Int): ComponentSummary? {
        val visited = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var best: ComponentSummary? = null

        for (i in mask.indices) {
            if (!mask[i] || visited[i]) continue
            var head = 0
            var tail = 0
            queue[tail++] = i
            visited[i] = true

            var area = 0
            var sumX = 0L
            var sumY = 0L
            var minX = w
            var maxX = -1
            var minY = h
            var maxY = -1

            while (head < tail) {
                val idx = queue[head++]
                val x = idx % w
                val y = idx / w
                area++
                sumX += x
                sumY += y
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y

                val yStart = (y - 1).coerceAtLeast(0)
                val yEnd = (y + 1).coerceAtMost(h - 1)
                val xStart = (x - 1).coerceAtLeast(0)
                val xEnd = (x + 1).coerceAtMost(w - 1)
                for (ny in yStart..yEnd) {
                    val rowOff = ny * w
                    for (nx in xStart..xEnd) {
                        val nIdx = rowOff + nx
                        if (mask[nIdx] && !visited[nIdx]) {
                            visited[nIdx] = true
                            queue[tail++] = nIdx
                        }
                    }
                }
            }

            if (best == null || area > best.area) {
                best = ComponentSummary(
                    area = area,
                    width = maxX - minX + 1,
                    height = maxY - minY + 1,
                    centroidX = (sumX / area).toInt(),
                    centroidY = (sumY / area).toInt(),
                )
            }
        }
        return best
    }

    private fun dilate3x3(mask: BooleanArray, w: Int, h: Int): BooleanArray {
        val out = BooleanArray(mask.size)
        for (y in 0 until h) {
            val yStart = (y - 1).coerceAtLeast(0)
            val yEnd = (y + 1).coerceAtMost(h - 1)
            val outRow = y * w
            for (x in 0 until w) {
                if (mask[outRow + x]) {
                    out[outRow + x] = true
                    continue
                }
                val xStart = (x - 1).coerceAtLeast(0)
                val xEnd = (x + 1).coerceAtMost(w - 1)
                var hit = false
                for (ny in yStart..yEnd) {
                    val srcRow = ny * w
                    for (nx in xStart..xEnd) {
                        if (mask[srcRow + nx]) {
                            hit = true
                            break
                        }
                    }
                    if (hit) break
                }
                out[outRow + x] = hit
            }
        }
        return out
    }

    private fun morphClose(mask: BooleanArray, w: Int, h: Int, radius: Int): BooleanArray {
        val dilated = BooleanArray(mask.size)
        // Separable horizontal then vertical dilation
        val horizD = BooleanArray(mask.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val xs = (x - radius).coerceAtLeast(0)
                val xe = (x + radius).coerceAtMost(w - 1)
                var hit = false
                for (nx in xs..xe) {
                    if (mask[row + nx]) {
                        hit = true
                        break
                    }
                }
                horizD[row + x] = hit
            }
        }
        for (y in 0 until h) {
            val ys = (y - radius).coerceAtLeast(0)
            val ye = (y + radius).coerceAtMost(h - 1)
            val outRow = y * w
            for (x in 0 until w) {
                var hit = false
                for (ny in ys..ye) {
                    if (horizD[ny * w + x]) {
                        hit = true
                        break
                    }
                }
                dilated[outRow + x] = hit
            }
        }
        // Separable erosion
        val horizE = BooleanArray(mask.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val xs = (x - radius).coerceAtLeast(0)
                val xe = (x + radius).coerceAtMost(w - 1)
                var all = true
                for (nx in xs..xe) {
                    if (!dilated[row + nx]) {
                        all = false
                        break
                    }
                }
                horizE[row + x] = all
            }
        }
        val eroded = BooleanArray(mask.size)
        for (y in 0 until h) {
            val ys = (y - radius).coerceAtLeast(0)
            val ye = (y + radius).coerceAtMost(h - 1)
            val outRow = y * w
            for (x in 0 until w) {
                var all = true
                for (ny in ys..ye) {
                    if (!horizE[ny * w + x]) {
                        all = false
                        break
                    }
                }
                eroded[outRow + x] = all
            }
        }
        return eroded
    }

    private fun rectToPixelBox(rect: Rect?, width: Int, height: Int): PixelBox? {
        rect ?: return null
        val l = rect.left
        val t = rect.top
        val r = rect.right
        val b = rect.bottom
        if (r <= l || b <= t || r <= 0 || b <= 0 || l >= width || t >= height) return null
        return PixelBox(l, t, r, b)
    }

    private inline fun <T> withFramePixels(frame: Bitmap, block: (IntArray, Int, Int) -> T): T? {
        if (frame.isRecycled) return null
        val width = frame.width
        val height = frame.height
        if (width <= 0 || height <= 0) return null
        val pixels = IntArray(width * height)
        frame.getPixels(pixels, 0, width, 0, 0, width, height)
        return block(pixels, width, height)
    }

    private const val DEFAULT_TICKET_MIN_BLUE_PX = 338
    private const val DEFAULT_SOROT_MIN_AREA = 1350
    private const val DEFAULT_SOROT_MAX_AREA = 27_000
    private const val DEFAULT_SOROT_MAX_SIDE = 240
    private const val DEFAULT_CLOSE_MIN_AREA = 2700
    private const val DEFAULT_CLOSE_MAX_AREA = 11_250
    private const val DEFAULT_CLOSE_MIN_SIDE = 51
    private const val DEFAULT_CLOSE_MAX_SIDE = 120
}
