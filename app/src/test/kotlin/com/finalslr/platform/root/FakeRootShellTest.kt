package com.finals.lr.platform.root

import com.finals.lr.domain.model.ScreenPoint
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeRootShellTest {
    @Test
    fun acceptsMagiskResultOnlyWhenEffectiveUidIsRoot() = runBlocking {
        val checker = RootStatusChecker(
            FakeRootShell(RootResult(exitCode = 0, output = "uid=0(root) gid=0(root)")),
        )

        assertEquals(RootAccessResult.Granted, checker.check())
    }

    @Test
    fun rejectsNormalShellUidForPrivilegedOperations() = runBlocking {
        val checker = RootStatusChecker(
            FakeRootShell(RootResult(exitCode = 0, output = "uid=2000(shell) gid=2000(shell)")),
        )

        assertEquals(RootAccessResult.Denied(RootDenialReason.NOT_ROOT), checker.check())
    }

    @Test
    fun rejectsFailedOrTimedOutRootCheck() = runBlocking {
        val failed = RootStatusChecker(FakeRootShell(RootResult(exitCode = 1, output = "")))
        val timedOut = RootStatusChecker(
            FakeRootShell(RootResult(exitCode = null, output = "", timedOut = true)),
        )

        assertEquals(RootAccessResult.Denied(RootDenialReason.COMMAND_FAILED), failed.check())
        assertEquals(RootAccessResult.Denied(RootDenialReason.TIMEOUT), timedOut.check())
    }

    @Test
    fun encoderUsesFixedAllowlistedCommandsAndValidatedArguments() {
        assertEquals("id", RootCommandEncoder.encode(CheckEffectiveUid))
        assertEquals(
            "am force-stop com.linecorp.LGRGS",
            RootCommandEncoder.encode(ForceStop("com.linecorp.LGRGS")),
        )
        assertEquals(
            "input tap 100 200",
            RootCommandEncoder.encode(InputTap(ScreenPoint(100, 200))),
        )
        assertEquals(
            "screencap '/sdcard/Android/data/com.finals.lr/files/captures/frame.raw'",
            RootCommandEncoder.encode(
                CaptureScreenRaw("/sdcard/Android/data/com.finals.lr/files/captures/frame.raw"),
            ),
        )
        val encodedInstall = RootCommandEncoder.encode(
            InstallApkUpdate("/storage/emulated/0/Android/data/com.finals.lr/files/ota-updates/finalslr-v2.apk"),
        )
        assertTrue("encodedInstall=$encodedInstall", encodedInstall.contains("pm install -r -S"))
        assertTrue("encodedInstall=$encodedInstall", encodedInstall.contains("stat -c '%s'"))
        assertTrue(
            "encodedInstall=$encodedInstall",
            encodedInstall.contains("'/storage/emulated/0/Android/data/com.finals.lr/files/ota-updates/finalslr-v2.apk'"),
        )
        assertEquals(
            "dumpsys window displays | grep -E 'mCurrentFocus|mFocusedApp' || true",
            RootCommandEncoder.encode(QueryFocusedWindow),
        )
        assertTrue(
            isTermsOfUseWindowFocused(
                "  mCurrentFocus=Window{123 u0 com.linecorp.LGRGS/com.linecorp.trident.android.LineGamePrivacyPolicyTermsActivity}",
            ),
        )
        assertTrue(
            !isTermsOfUseWindowFocused(
                "  mCurrentFocus=Window{123 u0 com.linecorp.LGRGS/com.linecorp.LGRGS.LineRangersAdr}",
            ),
        )
        assertTrue(
            !isTermsOfUseWindowFocused(
                "  mCurrentFocus=Window{123 u0 com.other.app/com.linecorp.trident.android.LineGamePrivacyPolicyTermsActivity}",
            ),
        )
    }

    @Test
    fun rejectsPackageAndCapturePathCommandInjection() {
        assertThrows<IllegalArgumentException> {
            ForceStop("com.linecorp.LGRGS; rm -rf /")
        }
        assertThrows<IllegalArgumentException> {
            CaptureScreen("/sdcard/Android/data/com.finals.lr/files/captures/../../secrets.png")
        }
        assertThrows<IllegalArgumentException> {
            CaptureScreen("/sdcard/Android/data/com.finals.lr/files/captures/x.png;id")
        }
        assertThrows<IllegalArgumentException> {
            CaptureScreenRaw("/sdcard/Android/data/com.finals.lr/files/captures/../../secrets.raw")
        }
        assertThrows<IllegalArgumentException> {
            CaptureScreenRaw("/sdcard/Android/data/com.finals.lr/files/captures/x.raw;id")
        }
        assertThrows<IllegalArgumentException> {
            CaptureScreenRaw("/sdcard/Android/data/com.finals.lr/files/captures/x.png")
        }
        assertThrows<IllegalArgumentException> {
            InstallApkUpdate("/sdcard/Android/data/com.finals.lr/files/ota-updates/../../evil.apk")
        }
        assertThrows<IllegalArgumentException> {
            InstallApkUpdate("/sdcard/Android/data/com.finals.lr/files/ota-updates/app.apk;id")
        }
        assertThrows<IllegalArgumentException> {
            InstallApkUpdate("/sdcard/Android/data/com.finals.lr/files/ota-updates/app.png")
        }
    }

    @Test
    fun rejectsTapOutsideConfiguredDisplay() {
        assertThrows<IllegalArgumentException> {
            InputTap(ScreenPoint(1080, 200))
        }
        assertThrows<IllegalArgumentException> {
            InputTap(ScreenPoint(10, 1920))
        }
    }

    private class FakeRootShell(
        private val result: RootResult,
    ) : RootShell {
        override suspend fun execute(command: RootCommand): RootResult = result
    }

    private inline fun <reified T : Throwable> assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            assertTrue("Expected ${T::class.java.simpleName}, got ${error::class.java.simpleName}", error is T)
            return
        }
        throw AssertionError("Expected ${T::class.java.simpleName}")
    }
}
