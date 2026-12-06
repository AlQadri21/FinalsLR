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
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryManagerTest {
    @Test
    fun failureBeforeProfileSwapDoesNotStopOrCaptureTheUserGame() = runBlocking {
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

        assertEquals(emptyList<String>(), operations)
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
