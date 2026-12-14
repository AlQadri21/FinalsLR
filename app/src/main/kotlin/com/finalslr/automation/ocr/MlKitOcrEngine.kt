package com.finals.lr.automation.ocr

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

class MlKitOcrEngine(
    private val processTimeoutMs: Long = DEFAULT_PROCESS_TIMEOUT_MS,
) : OcrEngine, AutoCloseable {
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

        // Bitmap crop hanya boleh di-recycle sesudah task ML Kit benar-benar
        // selesai. Timeout/pembatalan coroutine tidak menghentikan task,
        // jadi recycle digantungkan ke complete-listener, bukan finally.
        val recycled = AtomicBoolean(false)
        fun recycleOwnedOnce() {
            if (ownsBitmap && recycled.compareAndSet(false, true) && !inputBitmap.isRecycled) {
                inputBitmap.recycle()
            }
        }

        val recognized: Text? = try {
            withTimeoutOrNull(processTimeoutMs.coerceAtLeast(1L)) {
                suspendCancellableCoroutine<Text?> { continuation ->
                    val task = recognizer.process(InputImage.fromBitmap(inputBitmap, 0))
                    task.addOnSuccessListener { if (continuation.isActive) continuation.resume(it) }
                    task.addOnFailureListener { if (continuation.isActive) continuation.resume(null) }
                    task.addOnCompleteListener { recycleOwnedOnce() }
                }
            }
        } catch (cancelled: CancellationException) {
            // Task ML Kit mungkin masih memakai bitmap; complete-listener
            // yang akan me-recycle. Jangan recycle di sini.
            throw cancelled
        } catch (_: Exception) {
            recycleOwnedOnce()
            return OcrResult(OcrStatus.FAILED, null)
        }
        // Timeout (recognized == null dari withTimeoutOrNull) juga tidak
        // me-recycle di sini; complete-listener tetap terpasang.
        return recognized?.toOcrResult(region?.left ?: 0, region?.top ?: 0)
            ?: OcrResult(OcrStatus.FAILED, null)
    }

    override fun close() {
        recognizer.close()
    }

    private fun Text.toOcrResult(offsetX: Int, offsetY: Int): OcrResult {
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
            .map { OcrElementConfidence(it.text, it.confidence) }
        return ocrResultFromElements(text, elements, ocrLines)
    }

    private companion object {
        const val DEFAULT_PROCESS_TIMEOUT_MS = 5_000L
    }
}
