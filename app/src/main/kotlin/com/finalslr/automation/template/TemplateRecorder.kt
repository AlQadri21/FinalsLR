package com.finals.lr.automation.template

import com.finals.lr.domain.model.DisplayProfiles

import android.graphics.Bitmap
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import java.util.UUID

interface TemplateRecorder {
    suspend fun record(state: String, frame: Bitmap, region: Rect): Template
}

class PrivateTemplateRecorder(
    private val repository: TemplateRepository,
    private val displayProfile: String = DisplayProfiles.PORTRAIT_PROFILE,
) : TemplateRecorder {
    override suspend fun record(state: String, frame: Bitmap, region: Rect): Template {
        require(state.isNotBlank()) { "Template state must not be blank" }
        require(!frame.isRecycled) { "Cannot record from a recycled screenshot" }
        require(!region.isEmpty && region.left >= 0 && region.top >= 0 &&
            region.right <= frame.width && region.bottom <= frame.height
        ) { "Template region is outside the screenshot" }

        val crop = Bitmap.createBitmap(
            frame,
            region.left,
            region.top,
            region.width(),
            region.height(),
        )
        val bytes = ByteArrayOutputStream().use { output ->
            check(crop.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                "Could not encode template crop"
            }
            output.toByteArray()
        }
        return try {
            repository.store(
                id = "${state.toSafeId()}-${UUID.randomUUID()}",
                displayProfile = displayProfile,
                imageBytes = bytes,
            )
        } finally {
            crop.recycle()
            bytes.fill(0)
        }
    }

    private fun String.toSafeId(): String =
        lowercase().replace(Regex("[^a-z0-9._-]+"), "-")
            .trim('-', '.', '_')
            .take(40)
            .ifBlank { "state" }
}
