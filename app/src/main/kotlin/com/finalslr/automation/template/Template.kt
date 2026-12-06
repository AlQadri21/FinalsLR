package com.finals.lr.automation.template

import java.io.File

data class Template(
    val id: String,
    val displayProfile: String,
    val imagePath: String,
) {
    init {
        require(ID_PATTERN.matches(id)) { "Invalid template id" }
        require(DISPLAY_PROFILE_PATTERN.matches(displayProfile)) { "Invalid display profile" }
        require(imagePath.isNotBlank()) { "Template image path must not be blank" }
    }

    val imageFile: File
        get() = File(imagePath)

    private companion object {
        val ID_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")
        val DISPLAY_PROFILE_PATTERN = Regex("[0-9]{2,5}x[0-9]{2,5}")
    }
}

data class MatchResult(
    val found: Boolean,
    val confidence: Float,
    val bounds: android.graphics.Rect?,
) {
    init {
        require(confidence.isFinite() && confidence in 0f..1f) {
            "Match confidence must be between 0 and 1"
        }
        require(!found || bounds != null) { "A found match must include bounds" }
    }
}

const val DEFAULT_MATCH_CONFIDENCE = 0.90f
