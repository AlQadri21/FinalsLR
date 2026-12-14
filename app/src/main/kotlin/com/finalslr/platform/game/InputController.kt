package com.finals.lr.platform.game

import com.finals.lr.domain.model.ActiveDisplayMapping
import com.finals.lr.domain.model.DisplayProfiles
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

/**
 * Input root dalam koordinat kanonik HP. Di profil HP tap diteruskan
 * persis seperti sebelumnya (identity). Bila frame emulator
 * 1280x720/720x1280 terdeteksi, titik kanonik dipetakan balik ke
 * koordinat emulator dan dicatat lewat [onEmulatorTap] supaya log
 * menunjukkan titik emulator yang sebenarnya ditekan.
 */
class RootInputController(
    private val rootShell: RootShell,
    private val onEmulatorTap: (String) -> Unit = {},
) : InputController {
    override suspend fun tap(point: ScreenPoint) {
        tap(point, DisplayProfiles.PORTRAIT_WIDTH, DisplayProfiles.PORTRAIT_HEIGHT)
    }

    override suspend fun tap(point: ScreenPoint, displayWidth: Int, displayHeight: Int) {
        val mapping = ActiveDisplayMapping.mappingForCanonical(displayWidth, displayHeight)
        val devicePoint = mapping.canonicalToDevice(point)
        if (!mapping.isIdentity) {
            onEmulatorTap(
                "tap-emulator titik=(${devicePoint.x},${devicePoint.y}) " +
                    "kanonik=(${point.x},${point.y}) profil=${mapping.profileName}",
            )
        }
        requireSuccess(
            rootShell.execute(
                InputTap(devicePoint, mapping.deviceWidth, mapping.deviceHeight),
            ),
        )
    }

    override suspend fun swipe(from: ScreenPoint, to: ScreenPoint, durationMs: Long) {
        swipe(
            from,
            to,
            durationMs,
            DisplayProfiles.PORTRAIT_WIDTH,
            DisplayProfiles.PORTRAIT_HEIGHT,
        )
    }

    override suspend fun swipe(
        from: ScreenPoint,
        to: ScreenPoint,
        durationMs: Long,
        displayWidth: Int,
        displayHeight: Int,
    ) {
        val mapping = ActiveDisplayMapping.mappingForCanonical(displayWidth, displayHeight)
        val deviceFrom = mapping.canonicalToDevice(from)
        val deviceTo = mapping.canonicalToDevice(to)
        if (!mapping.isIdentity) {
            onEmulatorTap(
                "swipe-emulator dari=(${deviceFrom.x},${deviceFrom.y}) " +
                    "ke=(${deviceTo.x},${deviceTo.y}) profil=${mapping.profileName}",
            )
        }
        requireSuccess(
            rootShell.execute(
                InputSwipe(
                    deviceFrom,
                    deviceTo,
                    durationMs,
                    mapping.deviceWidth,
                    mapping.deviceHeight,
                ),
            ),
        )
    }

    private fun requireSuccess(result: com.finals.lr.platform.root.RootResult) {
        if (!result.succeeded) {
            throw GameProcessException(
                if (result.timedOut) "GAME_INPUT_TIMEOUT" else "GAME_INPUT_FAILED",
            )
        }
    }
}
