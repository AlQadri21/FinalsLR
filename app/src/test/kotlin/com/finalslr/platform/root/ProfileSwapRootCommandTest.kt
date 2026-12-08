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
        assertFalse(RootCommandEncoder.encode(stage).contains("--reference"))
        assertTrue(RootCommandEncoder.encode(stage).contains("stat -c '%u:%g'"))
        val restore = RestoreProfileBackup("/data/data/com.finals.lr/files/profile-backups/backup-001.xml")
        assertFalse(RootCommandEncoder.encode(restore).contains("--reference"))
        assertTrue(RootCommandEncoder.encode(restore).contains("restorecon -D"))
    }

    @Test
    fun backupCommitAndRestoreHandleTridentAndCocosSessionCacheWithoutTouchingResources() {
        val backupScript = RootCommandEncoder.encode(
            BackupActiveProfile("/data/user/0/com.finals.lr/files/profile-backups/backup-001.xml"),
        )
        val commitScript = RootCommandEncoder.encode(CommitStagedProfile)
        val restoreScript = RootCommandEncoder.encode(
            RestoreProfileBackup("/data/user/0/com.finals.lr/files/profile-backups/backup-001.xml"),
        )

        assertTrue(backupScript.contains("trident.preferences.xml"))
        assertTrue(backupScript.contains(".trident.bak"))
        assertTrue(backupScript.contains("Cocos2dxPrefsFile.xml"))
        assertTrue(backupScript.contains(".cocos.bak"))

        assertTrue(commitScript.contains("trident.preferences.xml"))
        assertTrue(commitScript.contains("Cocos2dxPrefsFile.xml"))
        assertTrue(commitScript.contains("grep -vE"))
        assertTrue(commitScript.contains("LRTKEY"))
        assertTrue(commitScript.contains("USER_GAME_ID"))
        assertTrue(commitScript.contains("thirdPartyToken"))
        assertTrue(commitScript.contains("thirdPartyRefreshToken"))
        assertTrue(commitScript.contains("userType"))
        assertTrue(commitScript.contains("PROFILE_CACHE_RESET_INTERVAL_KEY"))
        assertTrue(commitScript.contains("grep -q '</map>'"))
        assertTrue(commitScript.contains("_LINE_COCOS_PREF_KEY.xml.bak"))
        assertFalse(commitScript.contains("rm -f \"\$cocos\""))
        assertFalse(commitScript.contains("/files/.res"))

        assertTrue(restoreScript.contains(".trident.bak"))
        assertTrue(restoreScript.contains("trident.preferences.xml"))
        assertTrue(restoreScript.contains(".cocos.bak"))
        assertTrue(restoreScript.contains("Cocos2dxPrefsFile.xml"))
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
