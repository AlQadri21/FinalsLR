package com.finals.lr.automation.ocr

import android.graphics.Bitmap
import android.graphics.Rect

interface OcrEngine {
    suspend fun read(frame: Bitmap, region: Rect? = null): OcrResult
}

enum class OcrStatus {
    SUCCESS,
    EMPTY,
    AMBIGUOUS,
    FAILED,
}

data class OcrTextLine(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val centerY: Int get() = (top + bottom) / 2
}

data class OcrResult(
    val status: OcrStatus,
    val text: String?,
    val candidates: List<String> = emptyList(),
    val lines: List<OcrTextLine> = emptyList(),
) {
    val isSuccess: Boolean
        get() = status == OcrStatus.SUCCESS && !text.isNullOrBlank()

    init {
        require(status != OcrStatus.SUCCESS || !text.isNullOrBlank()) {
            "Successful OCR result must include text"
        }
        require(status != OcrStatus.AMBIGUOUS || candidates.isNotEmpty()) {
            "Ambiguous OCR result must include candidates"
        }
    }
}

/** Satu elemen teks OCR beserta confidence ML Kit (0..1). */
data class OcrElementConfidence(val text: String, val confidence: Float)

const val MIN_OCR_ELEMENT_CONFIDENCE = 0.55f

/**
 * Susun hasil OCR dari teks penuh + confidence per elemen.
 * Satu elemen confidence rendah TIDAK membatalkan seluruh teks: teks tetap
 * dikembalikan dengan status AMBIGUOUS (pemanggil yang butuh kepastian
 * tetap bisa menolak lewat status), kandidat = elemen yang ragu.
 */
fun ocrResultFromElements(
    fullText: String?,
    elements: List<OcrElementConfidence>,
    lines: List<OcrTextLine> = emptyList(),
): OcrResult {
    val textValue = fullText?.trim().orEmpty()
    if (textValue.isEmpty()) return OcrResult(OcrStatus.EMPTY, null, lines = lines)
    val lowConfidence = elements.filter { it.confidence < MIN_OCR_ELEMENT_CONFIDENCE }
    if (lowConfidence.isEmpty()) {
        return OcrResult(OcrStatus.SUCCESS, textValue, lines = lines)
    }
    return OcrResult(
        status = OcrStatus.AMBIGUOUS,
        text = textValue,
        candidates = lowConfidence.map { it.text.trim() }.filter { it.isNotEmpty() }
            .distinct().ifEmpty { listOf(textValue) },
        lines = lines,
    )
}
