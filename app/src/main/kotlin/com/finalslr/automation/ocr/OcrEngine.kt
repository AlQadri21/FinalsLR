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

data class OcrResult(
    val status: OcrStatus,
    val text: String?,
    val candidates: List<String> = emptyList(),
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
