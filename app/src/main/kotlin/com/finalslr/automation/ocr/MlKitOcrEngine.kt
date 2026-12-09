package com.finals.lr.automation.ocr

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class MlKitOcrEngine : OcrEngine, AutoCloseable {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    override suspend fun read(frame: Bitmap, region: Rect?): OcrResult {
        if (frame.isRecycled) return OcrResult(OcrStatus.FAILED, null)
        val inputBitmap: Bitmap
        val ownsBitmap: Boolean
        if (region == null) {
            inputBitmap = frame
            ownsBitmap = false
        } else {
            if (region.isEmpty || region.left < 0 || region.top < 0 ||
                region.right > frame.width || region.bottom > frame.height
            ) {
                return OcrResult(OcrStatus.FAILED, null)
            }
            inputBitmap = Bitmap.createBitmap(frame, region.left, region.top, region.width(), region.height())
            ownsBitmap = true
        }

        return try {
            val recognized = suspendCancellableCoroutine<Text?> { continuation ->
                recognizer.process(InputImage.fromBitmap(inputBitmap, 0))
                    .addOnSuccessListener { if (continuation.isActive) continuation.resume(it) }
                    .addOnFailureListener { if (continuation.isActive) continuation.resume(null) }
            }
            recognized?.toOcrResult(region?.left ?: 0, region?.top ?: 0) ?: OcrResult(OcrStatus.FAILED, null)
        } finally {
            if (ownsBitmap) inputBitmap.recycle()
        }
    }

    override fun close() {
        recognizer.close()
    }

    private fun Text.toOcrResult(offsetX: Int, offsetY: Int): OcrResult {
        val textValue = text.trim()
        if (textValue.isEmpty()) return OcrResult(OcrStatus.EMPTY, null)
        val ocrLines = textBlocks.flatMap { block -> block.lines }.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            OcrTextLine(
                text = line.text,
                left = box.left + offsetX,
                top = box.top + offsetY,
                right = box.right + offsetX,
                bottom = box.bottom + offsetY,
            )
        }
        val elements = textBlocks.flatMap { block -> block.lines.flatMap { it.elements } }
        val lowConfidence = elements.filter { it.confidence < MIN_ELEMENT_CONFIDENCE }
        return if (lowConfidence.isNotEmpty()) {
            OcrResult(
                status = OcrStatus.AMBIGUOUS,
                text = null,
                candidates = lowConfidence.map { it.text }.filter { it.isNotBlank() }.distinct()
                    .ifEmpty { listOf(textValue) },
                lines = ocrLines,
            )
        } else {
            OcrResult(OcrStatus.SUCCESS, textValue, lines = ocrLines)
        }
    }

    private companion object {
        const val MIN_ELEMENT_CONFIDENCE = 0.55f
    }
}
