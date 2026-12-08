package com.finals.lr.platform.game

import com.finals.lr.domain.model.ScreenPoint
import com.finals.lr.platform.root.InputSwipe
import com.finals.lr.platform.root.InputTap
import com.finals.lr.platform.root.RootShell

interface InputController {
    suspend fun tap(point: ScreenPoint)
    suspend fun tap(point: ScreenPoint, displayWidth: Int, displayHeight: Int) {
        tap(point)
    }
    suspend fun swipe(from: ScreenPoint, to: ScreenPoint, durationMs: Long)
    suspend fun swipe(
        from: ScreenPoint,
        to: ScreenPoint,
        durationMs: Long,
        displayWidth: Int,
        displayHeight: Int,
    ) {
        swipe(from, to, durationMs)
    }
}

class RootInputController(
    private val rootShell: RootShell,
) : InputController {
    override suspend fun tap(point: ScreenPoint) {
        requireSuccess(rootShell.execute(InputTap(point)))
    }

    override suspend fun tap(point: ScreenPoint, displayWidth: Int, displayHeight: Int) {
        requireSuccess(rootShell.execute(InputTap(point, displayWidth, displayHeight)))
    }

    override suspend fun swipe(from: ScreenPoint, to: ScreenPoint, durationMs: Long) {
        requireSuccess(rootShell.execute(InputSwipe(from, to, durationMs)))
    }

    override suspend fun swipe(
        from: ScreenPoint,
        to: ScreenPoint,
        durationMs: Long,
        displayWidth: Int,
        displayHeight: Int,
    ) {
        requireSuccess(rootShell.execute(InputSwipe(from, to, durationMs, displayWidth, displayHeight)))
    }

    private fun requireSuccess(result: com.finals.lr.platform.root.RootResult) {
        if (!result.succeeded) {
            throw GameProcessException(
                if (result.timedOut) "GAME_INPUT_TIMEOUT" else "GAME_INPUT_FAILED",
            )
        }
    }
}
