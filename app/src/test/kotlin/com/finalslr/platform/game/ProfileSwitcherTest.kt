package com.finals.lr.platform.game

import com.finals.lr.domain.model.ProfileId
import com.finals.lr.data.vault.Sha256Hasher
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileSwitcherTest {
    @Test
    fun successfulSwitchRequiresStoppedGameAndVerifiesInstalledHash() = runBlocking {
        val harness = SwitchHarness()

        val result = harness.switcher.switchTo(harness.profile.id)

        assertTrue(harness.store.gameWasCheckedStopped)
        assertEquals(harness.profile.sha256, result.activeHash)
        assertEquals(harness.profile.id, result.profileId)
        assertTrue(harness.journal.committed)
        assertFalse(harness.journal.rolledBack)
    }

    @Test
    fun refusesToSwapWhileGameIsRunning() = runBlocking {
        val harness = SwitchHarness(gameStopped = false)

        assertThrows<GameRunningException> {
            runBlocking { harness.switcher.switchTo(harness.profile.id) }
        }
        assertFalse(harness.store.backupCreated)
    }

    @Test
    fun hashMismatchRollsBackAndNeverReturnsSuccess() = runBlocking {
        val harness = SwitchHarness(installedHashOverride = "0".repeat(64))

        assertThrows<ProfileSwapException> {
            runBlocking { harness.switcher.switchTo(harness.profile.id) }
        }
        assertTrue(harness.store.backupCreated)
        assertTrue(harness.store.restored)
        assertTrue(harness.journal.rolledBack)
        assertFalse(harness.journal.committed)
    }

    @Test
    fun failureImmediatelyAfterBackupLeavesOldProfileUntouchedAndBackupRecoverable() = runBlocking {
        val harness = SwitchHarness(failureAt = FailurePoint.AFTER_BACKUP)

        assertThrows<IllegalStateException> {
            runBlocking { harness.switcher.switchTo(harness.profile.id) }
        }
        assertTrue(harness.store.backupCreated)
        assertFalse(harness.store.replaced)
        assertFalse(harness.journal.committed)
    }

    @Test
    fun failuresAfterStagingReplacementOrVerificationRestoreBackup() = runBlocking {
        listOf(FailurePoint.AFTER_STAGE, FailurePoint.AFTER_REPLACE, FailurePoint.VERIFICATION)
            .forEach { failurePoint ->
                val harness = SwitchHarness(failureAt = failurePoint)

                assertThrows<ProfileSwapException> {
                    runBlocking { harness.switcher.switchTo(harness.profile.id) }
                }
                assertTrue("backup at $failurePoint", harness.store.backupCreated)
                assertTrue("restore at $failurePoint", harness.store.restored)
                assertTrue("journal rollback at $failurePoint", harness.journal.rolledBack)
                assertFalse("no success at $failurePoint", harness.journal.committed)
            }
    }

    @Test
    fun cancellationDuringReplaceRollsBackBeforeCancellationPropagates() = runBlocking {
        val harness = SwitchHarness(failureAt = FailurePoint.CANCEL_AFTER_REPLACE)

        assertThrows<CancellationException> {
            runBlocking { harness.switcher.switchTo(harness.profile.id) }
        }
        assertTrue(harness.store.restored)
        assertTrue(harness.journal.rolledBack)
    }

    @Test
    fun unfinishedSwapIsRecoveredBeforeStartingAnotherSwitch() = runBlocking {
        val harness = SwitchHarness()
        harness.journal.pendingSwap = PendingSwap(
            profileId = ProfileId("dummy-002"),
            activePath = GameDataLocation.PROFILE_FILE_PATH,
            backupPath = "${GameDataLocation.APP_BACKUP_DIRECTORY}/backup-recovery.xml",
        )

        harness.switcher.switchTo(harness.profile.id)

        assertTrue(harness.store.restored)
        assertTrue(harness.journal.rolledBack)
        assertTrue(harness.journal.committed)
    }

    private class SwitchHarness(
        gameStopped: Boolean = true,
        private val installedHashOverride: String? = null,
        failureAt: FailurePoint? = null,
    ) {
        val profile = PreparedProfile(
            id = ProfileId("dummy-001"),
            bytes = "dummy profile bytes".toByteArray(),
            sha256 = Sha256Hasher.hash("dummy profile bytes".toByteArray()),
        )
        val store = FakeProfileSwapStore(gameStopped, profile.sha256, installedHashOverride, failureAt)
        val journal = FakeSwapJournal()
        val switcher = SafeProfileSwitcher(
            source = PreparedProfileSource { requestedId ->
                check(requestedId == profile.id)
                profile
            },
            locator = GameDataLocator {
                GameDataLocation(
                    packageName = "com.linecorp.LGRGS",
                    targetFilePath = "/data/user/0/com.linecorp.LGRGS/shared_prefs/_LINE_COCOS_PREF_KEY.xml",
                    backupDirectory = GameDataLocation.APP_BACKUP_DIRECTORY,
                )
            },
            gameState = GameStoppedState { store.markCheckedStopped(); store.gameStopped },
            store = store,
            journal = journal,
        )
    }

    private class FakeProfileSwapStore(
        val gameStopped: Boolean,
        private val expectedHash: String,
        private val installedHashOverride: String?,
        private val failureAt: FailurePoint?,
    ) : ProfileSwapStore {
        var gameWasCheckedStopped = false
        var backupCreated = false
        var staged = false
        var replaced = false
        var restored = false

        override suspend fun backupActive(location: GameDataLocation): String {
            backupCreated = true
            if (failureAt == FailurePoint.AFTER_BACKUP) throw IllegalStateException("Injected after backup")
            return "${location.backupDirectory}/backup.xml"
        }

        override suspend fun stage(bytes: ByteArray, location: GameDataLocation): StagedProfile {
            staged = true
            if (failureAt == FailurePoint.AFTER_STAGE) throw IllegalStateException("Injected after stage")
            return StagedProfile("/app-private/stage/profile.tmp", expectedHash)
        }

        override suspend fun replaceAtomically(stagedProfile: StagedProfile, location: GameDataLocation) {
            replaced = true
            if (failureAt == FailurePoint.AFTER_REPLACE) throw IllegalStateException("Injected after replace")
            if (failureAt == FailurePoint.CANCEL_AFTER_REPLACE) {
                throw CancellationException("Injected cancellation")
            }
        }

        override suspend fun sha256(path: String): String {
            if (failureAt == FailurePoint.VERIFICATION && path.endsWith("_LINE_COCOS_PREF_KEY.xml")) {
                throw IllegalStateException("Injected verification failure")
            }
            return if (path.endsWith("_LINE_COCOS_PREF_KEY.xml")) {
                installedHashOverride ?: expectedHash
            } else {
                expectedHash
            }
        }

        override suspend fun restoreBackup(location: GameDataLocation, backupPath: String) {
            restored = true
            replaced = false
        }

        fun markCheckedStopped() {
            gameWasCheckedStopped = true
        }
    }

    private enum class FailurePoint {
        AFTER_BACKUP,
        AFTER_STAGE,
        AFTER_REPLACE,
        VERIFICATION,
        CANCEL_AFTER_REPLACE,
    }

    private class FakeSwapJournal : SwapJournal {
        var committed = false
        var rolledBack = false
        var pendingSwap: PendingSwap? = null

        override suspend fun begin(profileId: ProfileId, activePath: String, backupPath: String) = Unit
        override suspend fun commit() {
            committed = true
        }

        override suspend fun rollback() {
            rolledBack = true
            pendingSwap = null
        }

        override suspend fun pending(): PendingSwap? = pendingSwap
    }

    private inline fun <reified T : Throwable> assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            if (error is T) return
            throw AssertionError("Expected ${T::class.java.simpleName}, got ${error::class.java.simpleName}", error)
        }
        throw AssertionError("Expected ${T::class.java.simpleName}")
    }
}
