package com.finals.lr.automation.recovery

import com.finals.lr.domain.runner.RunnerRecoveryContext
import com.finals.lr.domain.runner.ProfileRollback
import com.finals.lr.platform.game.GameProcessController
import com.finals.lr.platform.game.ScreenCapture

interface RecoveryManager {
    suspend fun recover(context: RunnerRecoveryContext): RecoveryResult
}

data class RecoveryResult(
    val rollbackAttempted: Boolean,
    val rollbackSucceeded: Boolean,
)

class SafeRecoveryManager(
    private val gameController: GameProcessController,
    private val frameSource: ScreenCapture,
    private val rollback: ProfileRollback,
) : RecoveryManager {
    override suspend fun recover(context: RunnerRecoveryContext): RecoveryResult {
        val swap = context.swapResult ?: return RecoveryResult(false, true)
        runCatching { frameSource.capture() }.getOrNull()?.let { frame ->
            runCatching { frame.recycle() }
        }
        val stopped = runCatching {
            gameController.stop()
            true
        }.getOrDefault(false)
        if (!stopped) return RecoveryResult(true, false)
        val restored = runCatching { rollback.restore(swap) }.getOrDefault(false)
        return RecoveryResult(rollbackAttempted = true, rollbackSucceeded = restored)
    }
}
