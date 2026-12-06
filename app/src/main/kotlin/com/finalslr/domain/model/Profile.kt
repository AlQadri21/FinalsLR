package com.finals.lr.domain.model

data class Profile(
    val id: ProfileId,
    val displayName: String,
    val fileHash: String,
    val enabled: Boolean,
) {
    init {
        require(displayName.isNotBlank()) { "Profile display name must not be blank" }
        require(SHA256_PATTERN.matches(fileHash)) { "Profile file hash must be a SHA-256 hex digest" }
    }

    companion object {
        private val SHA256_PATTERN = Regex("[A-Fa-f0-9]{64}")
    }
}
