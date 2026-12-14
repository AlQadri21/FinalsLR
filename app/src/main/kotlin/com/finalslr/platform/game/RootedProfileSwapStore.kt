package com.finals.lr.platform.game

import com.finals.lr.data.vault.Sha256Hasher
import com.finals.lr.platform.root.BackupActiveProfile
import com.finals.lr.platform.root.CommitStagedProfile
import com.finals.lr.platform.root.HashProfileFile
import com.finals.lr.platform.root.RestoreProfileBackup
import com.finals.lr.platform.root.RootCommand
import com.finals.lr.platform.root.RootResult
import com.finals.lr.platform.root.RootShell
import com.finals.lr.platform.root.StageProfileFile
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class RootedProfileSwapStore(
    private val rootShell: RootShell,
    private val appFilesDirectory: File,
) : ProfileSwapStore {
    override suspend fun backupActive(location: GameDataLocation): String {
        require(GameDataLocation.isAllowedAppFilesDirectory(appFilesDirectory.canonicalPath)) {
            "Backup must be stored in the app-private files directory"
        }
        val backupDirectory = File(location.backupDirectory)
        require(backupDirectory.isDirectory || backupDirectory.mkdirs()) {
            "Could not create protected profile backup directory"
        }
        val backupPath = "${location.backupDirectory}/backup-${UUID.randomUUID()}.xml"
        val originalHash = sha256(location.targetFilePath)
        executeChecked(BackupActiveProfile(backupPath))
        val backupHash = sha256(backupPath)
        check(originalHash == backupHash) { "Backup hash verification failed" }
        // Prune backup swap lama: simpan 10 terbaru (+sidecar-nya).
        runCatching {
            val backups = backupDirectory.listFiles()
                ?.filter { it.isFile && it.name.startsWith("backup-") && it.name.endsWith(".xml") }
                ?.sortedByDescending { it.lastModified() }.orEmpty()
            backups.drop(10).forEach { old ->
                old.delete()
                File(backupDirectory, old.name + ".trident.bak").delete()
                File(backupDirectory, old.name + ".cocos.bak").delete()
            }
        }
        return backupPath
    }

    override suspend fun stage(bytes: ByteArray, location: GameDataLocation): StagedProfile {
        require(bytes.isNotEmpty() && bytes.size <= MAX_PROFILE_BYTES) { "Profile file size is invalid" }
        require(GameDataLocation.isAllowedAppFilesDirectory(appFilesDirectory.canonicalPath)) {
            "Profile staging must stay in app-private storage"
        }
        val expectedHash = Sha256Hasher.hash(bytes)
        val stagingDirectory = File(appFilesDirectory, "profile-staging")
        require(stagingDirectory.isDirectory || stagingDirectory.mkdirs()) {
            "Could not create private profile staging directory"
        }
        val source = File(stagingDirectory, "profile-${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(source).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            source.setReadable(false, false)
            source.setWritable(false, false)
            check(source.setReadable(true, true) && source.setWritable(true, true)) {
                "Could not protect staged profile file"
            }
            val stagedPath = source.canonicalPath
            executeChecked(StageProfileFile(stagedPath))
            val actualHash = sha256(GameDataLocation.STAGED_PROFILE_PATH)
            check(actualHash == expectedHash) { "Staged profile hash verification failed" }
            return StagedProfile(GameDataLocation.STAGED_PROFILE_PATH, actualHash)
        } finally {
            source.delete()
        }
    }

    override suspend fun replaceAtomically(stagedProfile: StagedProfile, location: GameDataLocation) {
        require(stagedProfile.path == GameDataLocation.STAGED_PROFILE_PATH) {
            "Unexpected staged profile path"
        }
        executeChecked(CommitStagedProfile)
    }

    override suspend fun sha256(path: String): String {
        val result = executeChecked(HashProfileFile(path))
        val hash = result.output.trim().substringBefore(' ')
        require(SHA256_PATTERN.matches(hash)) { "Root hash command returned an invalid result" }
        return hash.lowercase()
    }

    override suspend fun restoreBackup(location: GameDataLocation, backupPath: String) {
        executeChecked(RestoreProfileBackup(backupPath))
        check(sha256(location.targetFilePath) == sha256(backupPath)) {
            "Restored profile hash does not match its backup"
        }
    }

    private suspend fun executeChecked(command: RootCommand): RootResult {
        val result = rootShell.execute(command)
        if (!result.succeeded) {
            throw ProfileFileOperationException(
                when {
                    result.timedOut -> "ROOT_FILE_OPERATION_TIMEOUT"
                    result.errorCode != null -> result.errorCode
                    else -> "ROOT_FILE_OPERATION_FAILED"
                },
            )
        }
        return result
    }

    private companion object {
        const val MAX_PROFILE_BYTES = 2 * 1024 * 1024
        val SHA256_PATTERN = Regex("[a-fA-F0-9]{64}")
    }
}

class ProfileFileOperationException(
    val errorCode: String,
) : IllegalStateException(errorCode)
