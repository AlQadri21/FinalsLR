package com.finals.lr.platform.root

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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

    @Test
    fun checkVpnTunnelAndPressBackKeyAreAllowlisted() {
        val vpnCmd = RootCommandEncoder.encode(CheckVpnTunnel)
        assertTrue(vpnCmd.contains("ip -o link show"))
        assertTrue(isVpnTunnelUp("1: lo: <LOOPBACK,UP> mtu 65536\n19: tun0: <POINTOPOINT,UP>"))
        assertTrue(isVpnTunnelUp("20: wg0: <POINTOPOINT,NOARP,UP>"))
        assertFalse(isVpnTunnelUp("1: lo: <LOOPBACK,UP>\n15: wlan0: <BROADCAST,UP>"))
        assertFalse(isVpnTunnelUp("16: tunl0@NONE: <NOARP>"))

        assertEquals("input keyevent 4", RootCommandEncoder.encode(PressBackKey))
    }

    @Test
    fun rerollResetUsesExternalSwapAndFixOwnerWithoutReference() {
        val reset = RootCommandEncoder.encode(ResetRerollSession)
        assertTrue(reset.contains("/storage/emulated/0/Android/data/com.linecorp.LGRGS"))
        assertTrue(reset.contains(".rerollbak"))
        assertTrue(reset.contains("pm clear 'com.linecorp.LGRGS'"))
        assertTrue(reset.contains("Success"))
        assertTrue(reset.contains("/data/media/0/Android/data/com.linecorp.LGRGS"))
        assertTrue(reset.contains("dumpsys package 'com.linecorp.LGRGS'"))
        assertTrue(reset.contains("stat -c '%u'"))
        assertTrue(reset.contains("chown -R"))
        assertTrue(reset.contains("restorecon -R"))
        assertFalse(reset.contains("--reference"))
        // Verify restore happens before pm clear failure exit
        assertTrue(reset.contains("mv \"\$bak\" \"\$ext\""))
    }

    @Test
    fun rerollReadIdSupportsAndroidStringElementAndBackupsTargetOrDiscard() {
        val readId = RootCommandEncoder.encode(ReadRerollUserGameId)
        assertTrue(readId.contains("Cocos2dxPrefsFile.xml"))
        assertTrue(readId.contains("USER_GAME_ID"))
        assertTrue(readId.contains("</string>"))
        assertFalse(readId.contains("thirdPartyToken"))

        val targetBackup = RootCommandEncoder.encode(BackupRerollAccount("10f58b07-izuku-10-12", isTarget = true))
        assertTrue(targetBackup.contains("/sdcard/BackupLR/10f58b07-izuku-10-12"))
        assertTrue(targetBackup.contains("test -s"))

        val multiTargetBackup = RootCommandEncoder.encode(BackupRerollAccount("10f58b07-izuku-shoto-10-12", isTarget = true))
        assertTrue(multiTargetBackup.contains("/sdcard/BackupLR/10f58b07-izuku-shoto-10-12"))

        val discardBackup = RootCommandEncoder.encode(BackupRerollAccount("10f58b07-cony-10-12", isTarget = false))
        assertTrue(discardBackup.contains("/sdcard/BackupLRS/10f58b07-cony-10-12"))
        assertTrue(discardBackup.contains("test -s"))

        assertThrows<IllegalArgumentException> {
            BackupRerollAccount("../izuku-10-12", isTarget = true)
        }
        assertThrows<IllegalArgumentException> {
            BackupRerollAccount("10f58b07-cony-10-12", isTarget = true)
        }
        assertThrows<IllegalArgumentException> {
            BackupRerollAccount("10..f58-cony-10-12", isTarget = false)
        }
    }

    @Test
    fun magiskRootShellUsesExtendedTimeoutForRerollReset() = runBlocking {
        val recordedTimeouts = mutableListOf<Long>()
        val runner = object : RootProcessRunner {
            override suspend fun run(shellCommand: String, timeoutMs: Long): RootResult {
                recordedTimeouts += timeoutMs
                return RootResult(exitCode = 0, output = "", timedOut = false)
            }
        }
        val shell = MagiskRootShell(runner)
        shell.execute(CheckVpnTunnel)
        shell.execute(ResetRerollSession)
        shell.execute(InstallApkUpdate("/sdcard/Android/data/com.finals.lr/files/ota-updates/update.apk"))

        assertEquals(listOf(8_000L, 180_000L, 60_000L), recordedTimeouts)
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
