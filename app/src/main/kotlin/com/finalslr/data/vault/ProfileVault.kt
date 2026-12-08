package com.finals.lr.data.vault

import com.finals.lr.domain.model.ProfileId
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class ProfileVault(
    private val vaultDirectory: File,
    private val cipher: ProfileCipher,
) {
    fun importProfile(
        profileId: ProfileId,
        displayName: String,
        sourceFile: File,
    ): ProfileManifest {
        require(sourceFile.isFile) { "Profile source must be a regular file" }
        require(sourceFile.length() in 1L..MAX_PROFILE_BYTES.toLong()) { "Profile file size is invalid" }
        return sourceFile.inputStream().use { input ->
            importProfile(profileId, displayName, sourceFile.name, input)
        }
    }

    fun importProfile(
        profileId: ProfileId,
        displayName: String,
        sourceFileName: String,
        source: InputStream,
    ): ProfileManifest {
        require(sourceFileName == PROFILE_FILE_NAME) { "Unexpected profile filename" }
        require(displayName.isNotBlank()) { "Profile display name must not be blank" }

        val plaintext = readBounded(source)
        try {
            require(plaintext.isNotEmpty()) { "Profile file must not be empty" }
            val fileHash = Sha256Hasher.hash(plaintext)
            val encrypted = cipher.encrypt(plaintext)
            try {
                require(encrypted.isNotEmpty()) { "Profile encryption returned empty data" }
                if (!vaultDirectory.exists()) {
                    require(vaultDirectory.mkdirs()) { "Could not create private profile vault" }
                }
                require(vaultDirectory.isDirectory) { "Profile vault path is not a directory" }

                val storageFileName = "${profileId.value}.vault"
                val destination = File(vaultDirectory, storageFileName)
                val temporary = File(vaultDirectory, ".$storageFileName.tmp")
                try {
                    temporary.writeBytes(encrypted)
                    moveAtomically(temporary, destination)
                } finally {
                    if (temporary.exists()) temporary.delete()
                }
                return ProfileManifest(
                    profileId = profileId,
                    displayName = displayName.trim(),
                    sourceFileName = sourceFileName,
                    fileHash = fileHash,
                    storageFileName = storageFileName,
                    importedAtEpochMillis = System.currentTimeMillis(),
                )
            } finally {
                encrypted.fill(0)
            }
        } finally {
            plaintext.fill(0)
        }
    }

    fun readDecrypted(manifest: ProfileManifest): ByteArray {
        require(manifest.storageFileName == "${manifest.profileId.value}.vault") {
            "Profile storage reference is invalid"
        }
        val stored = storedFile(manifest)
        require(stored.isFile) { "Profile is missing from the vault" }
        return cipher.decrypt(stored.readBytes())
    }

    fun storedFile(manifest: ProfileManifest): File {
        require(manifest.storageFileName == "${manifest.profileId.value}.vault") {
            "Profile storage reference is invalid"
        }
        return File(vaultDirectory, manifest.storageFileName)
    }

    fun deleteProfile(profileId: ProfileId): Boolean {
        val target = File(vaultDirectory, "${profileId.value}.vault")
        return !target.exists() || target.delete()
    }

    private fun moveAtomically(source: File, destination: File) {
        try {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun readBounded(source: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (total <= MAX_PROFILE_BYTES) {
            val requested = minOf(buffer.size, MAX_PROFILE_BYTES + 1 - total)
            val count = source.read(buffer, 0, requested)
            if (count < 0) break
            if (count == 0) {
                val nextByte = source.read()
                if (nextByte < 0) break
                output.write(nextByte)
                total++
                continue
            }
            output.write(buffer, 0, count)
            total += count
        }
        require(total <= MAX_PROFILE_BYTES) { "Profile file is too large" }
        return output.toByteArray()
    }

    private companion object {
        const val PROFILE_FILE_NAME = "_LINE_COCOS_PREF_KEY.xml"
        const val MAX_PROFILE_BYTES = 2 * 1024 * 1024
    }
}
