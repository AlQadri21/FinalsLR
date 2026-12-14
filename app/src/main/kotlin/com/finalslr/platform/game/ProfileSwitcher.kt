package com.finals.lr.platform.game

import com.finals.lr.data.vault.ProfileManifest
import com.finals.lr.data.vault.ProfileVault
import com.finals.lr.data.vault.Sha256Hasher
import com.finals.lr.domain.model.ProfileId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface ProfileSwitcher {
    suspend fun switchTo(profileId: ProfileId): SwapResult
}

data class SwapResult(
    val profileId: ProfileId,
    val activeHash: String,
    val backupPath: String,
)

data class PreparedProfile(
    val id: ProfileId,
    val bytes: ByteArray,
    val sha256: String,
)

fun interface PreparedProfileSource {
    suspend fun load(profileId: ProfileId): PreparedProfile
}

class VaultPreparedProfileSource(
    private val vault: ProfileVault,
    private val manifests: suspend (ProfileId) -> ProfileManifest?,
) : PreparedProfileSource {
    override suspend fun load(profileId: ProfileId): PreparedProfile {
        val manifest = manifests(profileId) ?: throw IllegalArgumentException("Profile is not imported")
        require(manifest.profileId == profileId) { "Profile manifest identity mismatch" }
        val bytes = vault.readDecrypted(manifest)
        val hash = Sha256Hasher.hash(bytes)
        require(hash == manifest.fileHash) { "Vault profile hash mismatch" }
        return PreparedProfile(profileId, bytes, hash)
    }
}

fun interface GameStoppedState {
    suspend fun isStopped(): Boolean
}

data class StagedProfile(
    val path: String,
    val sha256: String,
)

interface ProfileSwapStore {
    suspend fun backupActive(location: GameDataLocation): String
    suspend fun stage(bytes: ByteArray, location: GameDataLocation): StagedProfile
    suspend fun replaceAtomically(stagedProfile: StagedProfile, location: GameDataLocation)
    suspend fun sha256(path: String): String
    suspend fun restoreBackup(location: GameDataLocation, backupPath: String)
}

class SafeProfileSwitcher(
    private val source: PreparedProfileSource,
    private val locator: GameDataLocator,
    private val gameState: GameStoppedState,
    private val store: ProfileSwapStore,
    private val journal: SwapJournal,
) : ProfileSwitcher {
    private val mutex = Mutex()
    override suspend fun switchTo(profileId: ProfileId): SwapResult = mutex.withLock {
        switchLocked(profileId)
    }

    private suspend fun switchLocked(profileId: ProfileId): SwapResult {
        check(gameState.isStopped()) { throw GameRunningException() }
        val location = locator.locate()
        recoverUnfinishedSwap(location)
        val backupPath = store.backupActive(location)
        check(backupPath.startsWith("${location.backupDirectory}/")) {
            "Backup path escaped the protected backup directory"
        }
        journal.begin(profileId, location.targetFilePath, backupPath)

        var profileBytes: ByteArray? = null
        try {
            val profile = source.load(profileId)
            profileBytes = profile.bytes
            require(profile.id == profileId) { "Prepared profile identity mismatch" }
            require(Sha256Hasher.hash(profile.bytes) == profile.sha256) {
                "Prepared profile hash does not match its bytes"
            }
            val staged = store.stage(profile.bytes, location)
            require(staged.sha256 == profile.sha256) { "Staged profile hash mismatch" }
            check(gameState.isStopped()) { throw GameRunningException() }
            store.replaceAtomically(staged, location)
            val activeHash = store.sha256(location.targetFilePath)
            require(activeHash == profile.sha256) { "Active profile hash verification failed" }
            journal.commit()
            return SwapResult(profileId, activeHash, backupPath)
        } catch (failure: Throwable) {
            val rollbackFailure = withContext(NonCancellable) {
                try {
                    store.restoreBackup(location, backupPath)
                    journal.rollback()
                    null
                } catch (error: Throwable) {
                    error
                }
            }
            if (rollbackFailure != null) {
                if (failure is CancellationException) {
                    failure.addSuppressed(rollbackFailure)
                    throw failure
                }
                throw ProfileSwapException(
                    "Profile swap failed and rollback requires recovery",
                    rollbackRequired = true,
                    cause = rollbackFailure,
                )
            }
            if (failure is CancellationException) throw failure
            throw ProfileSwapException(
                "Profile swap failed and the previous profile was restored",
                rollbackRequired = false,
                cause = failure,
            )
        } finally {
            profileBytes?.fill(0)
        }
    }

    private suspend fun recoverUnfinishedSwap(location: GameDataLocation) {
        val pending = journal.pending() ?: return
        check(pending.activePath == location.targetFilePath) {
            "Pending swap targets an unexpected active profile path"
        }
        check(pending.backupPath.startsWith("${location.backupDirectory}/")) {
            "Pending swap backup escaped the protected backup directory"
        }
        store.restoreBackup(location, pending.backupPath)
        journal.rollback()
    }
}

class GameRunningException : IllegalStateException("Stop the game before switching profiles")

class ProfileSwapException(
    message: String,
    val rollbackRequired: Boolean,
    cause: Throwable,
) : IllegalStateException(message, cause)
