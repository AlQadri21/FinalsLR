package com.finals.lr.platform.root

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileSwapRootCommandTest {
    @Test
    fun backupAndStageCommandsUseValidatedPrivatePathsOnly() {
        val backup = BackupActiveProfile(
            "/data/user/0/com.finals.lr/files/profile-backups/backup-001.xml",
        )
        val stage = StageProfileFile(
            "/data/user/0/com.finals.lr/files/profile-staging/dummy-001.tmp",
        )

        assertTrue(RootCommandEncoder.encode(backup).contains("shared_prefs/_LINE_COCOS_PREF_KEY.xml"))
        assertTrue(RootCommandEncoder.encode(backup).contains("backup-001.xml"))
        assertTrue(RootCommandEncoder.encode(stage).contains("dummy-001.tmp"))
        assertFalse(RootCommandEncoder.encode(stage).contains("DUMMY_PROFILE_CONTENT"))
    }

    @Test
    fun rejectsEscapingPathsAndArbitraryFiles() {
        assertThrows<IllegalArgumentException> {
            BackupActiveProfile(
                "/data/user/0/com.finals.lr/files/profile-backups/../../shared_prefs/secret.xml",
            )
        }
        assertThrows<IllegalArgumentException> {
            StageProfileFile("/data/user/0/com.finals.lr/files/profile-staging/x.tmp;id")
        }
        assertThrows<IllegalArgumentException> {
            HashProfileFile("/etc/passwd")
        }
        assertThrows<IllegalArgumentException> {
            RestoreProfileBackup("/sdcard/Download/profile.xml")
        }
    }

    @Test
    fun captureAllowsOnlyAndroidAppSpecificExternalFilesDirectory() {
        CaptureScreen(
            "/storage/emulated/0/Android/data/com.finals.lr/files/captures/screen-001.png",
        )
        assertThrows<IllegalArgumentException> {
            CaptureScreen("/storage/emulated/0/Download/screen.png")
        }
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
