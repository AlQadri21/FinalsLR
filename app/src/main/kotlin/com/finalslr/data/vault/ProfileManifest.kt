package com.finals.lr.data.vault

import com.finals.lr.domain.model.ProfileId

data class ProfileManifest(
    val profileId: ProfileId,
    val displayName: String,
    val sourceFileName: String,
    val fileHash: String,
    val storageFileName: String,
    val importedAtEpochMillis: Long,
)

interface ProfileCipher {
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(ciphertext: ByteArray): ByteArray
}
