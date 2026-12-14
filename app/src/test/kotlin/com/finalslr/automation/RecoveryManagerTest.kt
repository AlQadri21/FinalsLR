package com.finals.lr.automation

import android.graphics.Bitmap
import com.finals.lr.automation.recovery.SafeRecoveryManager
import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.runner.ProfileRollback
import com.finals.lr.domain.runner.RunnerRecoveryContext
import com.finals.lr.platform.game.GameProcessController
import com.finals.lr.platform.game.ScreenCapture
import com.finals.lr.platform.game.SwapResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RecoveryManagerTest {
    @Test
    fun failureBeforeProfileSwapCapturesScreenshotButDoesNotStopOrRollback() = runBlocking {
        val operations = mutableListOf<String>()
        val manager = SafeRecoveryManager(
            gameController = fakeGameController(operations),
            frameSource = fakeFrameSource(operations),
            rollback = ProfileRollback {
                operations += "rollback"
                true
            },
        )

        val result = manager.recover(context(swapResult = null))

        assertEquals(listOf("capture"), operations)
        assertFalse(result.rollbackAttempted)
        assertTrue(result.rollbackSucceeded)
    }

    @Test
    fun failureAfterSwapCapturesStopsThenAttemptsRollback() = runBlocking {
        val operations = mutableListOf<String>()
        val manager = SafeRecoveryManager(
            gameController = fakeGameController(operations),
            frameSource = fakeFrameSource(operations),
            rollback = ProfileRollback {
                operations += "rollback"
                true
            },
        )

        val result = manager.recover(
            context(
                swapResult = SwapResult(
                    ProfileId("dummy-001"),
                    "a".repeat(64),
                    "/backup/dummy.xml",
                ),
            ),
        )

        assertEquals(listOf("capture", "stop", "rollback"), operations)
        assertTrue(result.rollbackAttempted)
        assertTrue(result.rollbackSucceeded)
    }

    @Test
    fun failureAfterSwapPersistsDiagnosticScreenshotWhenCaptureSucceeds() = runBlocking {
        val operations = mutableListOf<String>()
        val directory = Files.createTempDirectory("finalslr-failure-shots").toFile()
        try {
            val manager = SafeRecoveryManager(
                gameController = fakeGameController(operations),
                frameSource = object : ScreenCapture {
                    override suspend fun capture(): Bitmap {
                        operations += "capture"
                        return allocateStubBitmap()
                    }
                },
                rollback = ProfileRollback {
                    operations += "rollback"
                    true
                },
                failureCaptureDirectory = directory,
                bitmapWriter = { _, target ->
                    target.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47))
                },
            )

            val result = manager.recover(
                context(
                    swapResult = SwapResult(
                        ProfileId("dummy-001"),
                        "a".repeat(64),
                        "/backup/dummy.xml",
                    ),
                ),
            )

            assertNotNull(result.screenshotPath)
            val savedFile = File(result.screenshotPath!!)
            assertTrue(savedFile.isFile)
            assertEquals(directory.canonicalFile, savedFile.parentFile?.canonicalFile)
            assertTrue(result.rollbackAttempted)
            assertTrue(result.rollbackSucceeded)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun failureScreenshotUsesRawDeviceFrameNotNormalized() = runBlocking {
        // Di emulator 720p screenshot error harus resolusi emulator apa
        // adanya untuk kalibrasi, bukan hasil upscale ke 2340x1080.
        val operations = mutableListOf<String>()
        val directory = Files.createTempDirectory("finalslr-failure-raw").toFile()
        try {
            val manager = SafeRecoveryManager(
                gameController = fakeGameController(operations),
                frameSource = object : ScreenCapture {
                    override suspend fun capture(): Bitmap {
                        operations += "capture-normalized"
                        return allocateStubBitmap()
                    }
                    override suspend fun captureRawDeviceFrame(): Bitmap {
                        operations += "capture-raw"
                        return allocateStubBitmap()
                    }
                },
                rollback = ProfileRollback { true },
                failureCaptureDirectory = directory,
                bitmapWriter = { _, target -> target.writeBytes(byteArrayOf(1)) },
            )
            val result = manager.recover(
                context(
                    swapResult = SwapResult(
                        ProfileId("dummy-001"),
                        "a".repeat(64),
                        "/backup/dummy.xml",
                    ),
                ),
            )
            assertEquals(listOf("capture-raw", "stop"), operations)
            assertNotNull(result.screenshotPath)
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun allocateStubBitmap(): Bitmap {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val field = unsafeClass.getDeclaredField("theUnsafe")
        field.isAccessible = true
        val unsafe = field.get(null)
        return unsafeClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, Bitmap::class.java) as Bitmap
    }

    private fun context(swapResult: SwapResult?) = RunnerRecoveryContext(
        profileId = ProfileId("dummy-001"),
        state = AutomationState.CLAIM_TASKS,
        errorCode = "TEST_FAILURE",
        swapResult = swapResult,
    )

    private fun fakeGameController(operations: MutableList<String>) = object : GameProcessController {
        override suspend fun stop() {
            operations += "stop"
        }
        override suspend fun launch() = Unit
        override suspend fun restart() = Unit
    }

    private fun fakeFrameSource(operations: MutableList<String>) = object : ScreenCapture {
        override suspend fun capture(): Bitmap {
            operations += "capture"
            throw IllegalStateException("Synthetic capture failure")
        }
    }
}
