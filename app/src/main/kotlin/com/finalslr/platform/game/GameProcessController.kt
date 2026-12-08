package com.finals.lr.platform.game

import com.finals.lr.platform.root.ForceStop
import com.finals.lr.platform.root.IsPackageRunning
import com.finals.lr.platform.root.LaunchPackage
import com.finals.lr.platform.root.RootShell
import kotlinx.coroutines.delay

interface GameProcessController {
    suspend fun stop()
    suspend fun launch()
    suspend fun restart()
}

class RootGameProcessController(
    private val rootShell: RootShell,
    private val stopTimeoutMs: Long = 5_000,
    private val pollIntervalMs: Long = 100,
    private val postStopSettleMs: Long = 0L,
) : GameProcessController, GameStoppedState {
    init {
        require(stopTimeoutMs > 0L)
        require(pollIntervalMs > 0L)
        require(postStopSettleMs >= 0L)
    }

    override suspend fun stop() {
        requireSuccess(rootShell.execute(ForceStop(GAME_PACKAGE)))
        val deadline = System.nanoTime() + stopTimeoutMs * NANOS_PER_MILLI
        while (!isStopped()) {
            if (System.nanoTime() >= deadline) {
                throw GameProcessException("GAME_STOP_TIMEOUT")
            }
            delay(pollIntervalMs)
        }
        if (postStopSettleMs > 0L) {
            delay(postStopSettleMs)
        }
    }

    override suspend fun launch() {
        requireSuccess(rootShell.execute(LaunchPackage(GAME_PACKAGE)))
    }

    override suspend fun restart() {
        stop()
        launch()
    }

    override suspend fun isStopped(): Boolean {
        val result = rootShell.execute(IsPackageRunning)
        if (result.timedOut || result.errorCode != null) {
            throw GameProcessException(
                if (result.timedOut) "GAME_PROCESS_CHECK_TIMEOUT" else "GAME_PROCESS_CHECK_FAILED",
            )
        }
        return when (result.exitCode) {
            0 -> false
            1 -> {
                if (result.output.isNotBlank()) throw GameProcessException("GAME_PROCESS_CHECK_INVALID")
                true
            }
            else -> throw GameProcessException("GAME_PROCESS_CHECK_FAILED")
        }
    }

    private fun requireSuccess(result: com.finals.lr.platform.root.RootResult) {
        if (!result.succeeded) {
            throw GameProcessException(
                if (result.timedOut) "GAME_COMMAND_TIMEOUT" else "GAME_COMMAND_FAILED",
            )
        }
    }

    private companion object {
        const val GAME_PACKAGE = "com.linecorp.LGRGS"
        const val NANOS_PER_MILLI = 1_000_000L
    }
}

class GameProcessException(
    val errorCode: String,
) : IllegalStateException(errorCode)
