package com.finals.lr.platform.game

import com.finals.lr.domain.model.ProfileId
import java.io.File
import java.io.FileOutputStream
import java.util.Properties

data class PendingSwap(
    val profileId: ProfileId,
    val activePath: String,
    val backupPath: String,
)

interface SwapJournal {
    suspend fun begin(profileId: ProfileId, activePath: String, backupPath: String)
    suspend fun commit()
    suspend fun rollback()
    suspend fun pending(): PendingSwap?
}

class FileSwapJournal(
    private val journalFile: File,
) : SwapJournal {
    override suspend fun begin(profileId: ProfileId, activePath: String, backupPath: String) {
        require(!journalFile.exists()) { "An unfinished profile swap must be recovered first" }
        write(
            PendingSwap(
                profileId = profileId,
                activePath = activePath,
                backupPath = backupPath,
            ),
        )
    }

    override suspend fun commit() {
        if (journalFile.exists()) require(journalFile.delete()) { "Could not clear committed swap journal" }
    }

    override suspend fun rollback() {
        if (journalFile.exists()) require(journalFile.delete()) { "Could not clear recovered swap journal" }
    }

    override suspend fun pending(): PendingSwap? {
        if (!journalFile.isFile) return null
        val properties = try {
            Properties().apply { journalFile.inputStream().use(::load) }
        } catch (error: Exception) {
            throw IllegalStateException(
                "Journal swap korup di ${journalFile.name}; periksa manual sebelum swap berikutnya",
                error,
            )
        }
        val profileId = properties.getProperty(PROFILE_ID)
        val activePath = properties.getProperty(ACTIVE_PATH)
        val backupPath = properties.getProperty(BACKUP_PATH)
        check(!profileId.isNullOrBlank() && !activePath.isNullOrBlank() && !backupPath.isNullOrBlank()) {
            "Journal swap korup (field kosong) di ${journalFile.name}; periksa manual sebelum swap berikutnya"
        }
        return PendingSwap(ProfileId(profileId), activePath, backupPath)
    }

    private fun write(pending: PendingSwap) {
        val parent = journalFile.parentFile
        require(parent == null || parent.isDirectory || parent.mkdirs()) { "Could not create journal directory" }
        val temporary = File(journalFile.parentFile, "${journalFile.name}.tmp")
        val properties = Properties().apply {
            setProperty(PROFILE_ID, pending.profileId.value)
            setProperty(ACTIVE_PATH, pending.activePath)
            setProperty(BACKUP_PATH, pending.backupPath)
        }
        FileOutputStream(temporary).use { output ->
            properties.store(output, null)
            output.fd.sync()
        }
        check(temporary.renameTo(journalFile)) { "Could not atomically persist swap journal" }
    }

    private companion object {
        const val PROFILE_ID = "profileId"
        const val ACTIVE_PATH = "activePath"
        const val BACKUP_PATH = "backupPath"
    }
}
