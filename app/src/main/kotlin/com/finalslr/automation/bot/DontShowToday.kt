package com.finals.lr.automation.bot

import com.finals.lr.automation.ocr.OcrResult
import com.finals.lr.automation.ocr.OcrStatus
import com.finals.lr.automation.ocr.OcrTextLine
import com.finals.lr.domain.model.ScreenPoint

/**
 * Deteksi checkbox "Don't show today" pada popup dari teks OCR.
 * Checkbox diasumsikan di kiri teks; posisi tap = kiri teks - offsetX,
 * vertikal di tengah baris teks. Tanpa template gambar.
 */
object DontShowToday {
    private val PHRASES = listOf(
        "don't show today",
        "dont show today",
        "don't show again today",
        "dont show again today",
        "do not show today",
        "do not show again today",
        "don't show again",
        "dont show again",
        "do not show again",
        "don't show for today",
        "jangan tampilkan lagi hari ini",
        "jangan tampilkan hari ini",
        "tidak tampilkan lagi hari ini",
        "jangan tampilkan lagi",
        "tidak tampilkan lagi",
    )

    fun normalize(text: String): String = text
        .lowercase()
        .replace('\u2019', '\'')
        .replace(Regex("[^a-z0-9' ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    fun matchesText(text: String): Boolean {
        val normalized = normalize(text)
        if (normalized.isEmpty()) return false
        return PHRASES.any { phrase -> normalized.contains(normalize(phrase)) }
    }

    fun findLine(result: OcrResult): OcrTextLine? {
        if (result.status != OcrStatus.SUCCESS && result.status != OcrStatus.AMBIGUOUS) return null
        return result.lines.firstOrNull { matchesText(it.text) }
    }

    fun checkboxPoint(
        line: OcrTextLine,
        offsetX: Int,
        frameWidth: Int,
        frameHeight: Int,
    ): ScreenPoint {
        val x = (line.left - offsetX).coerceIn(0, (frameWidth - 1).coerceAtLeast(0))
        val y = line.centerY.coerceIn(0, (frameHeight - 1).coerceAtLeast(0))
        return ScreenPoint(x, y)
    }

    /** Semua baris checkbox berbeda pada satu layar (mis. today + again). */
    fun findLines(result: OcrResult): List<OcrTextLine> {
        if (result.status != OcrStatus.SUCCESS && result.status != OcrStatus.AMBIGUOUS) {
            return emptyList()
        }
        return result.lines.filter { matchesText(it.text) }
            .distinctBy { normalize(it.text) to it.centerY / 40 }
    }

    fun findCheckboxPoints(
        result: OcrResult,
        offsetX: Int,
        frameWidth: Int,
        frameHeight: Int,
    ): List<ScreenPoint> = findLines(result).map { checkboxPoint(it, offsetX, frameWidth, frameHeight) }

    fun findCheckboxPoint(
        result: OcrResult,
        offsetX: Int,
        frameWidth: Int,
        frameHeight: Int,
    ): ScreenPoint? = findLine(result)?.let { checkboxPoint(it, offsetX, frameWidth, frameHeight) }
}
