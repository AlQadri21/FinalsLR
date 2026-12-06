package com.finals.lr.platform.root

import com.finals.lr.domain.model.ScreenPoint

sealed interface RootCommand

data object CheckEffectiveUid : RootCommand

data class ForceStop(val packageName: String) : RootCommand {
    init {
        require(packageName == GAME_PACKAGE) { "Only the configured game package is allowed" }
    }
}

data class LaunchPackage(val packageName: String) : RootCommand {
    init {
        require(packageName == GAME_PACKAGE) { "Only the configured game package is allowed" }
    }
}

data class CaptureScreen(val outputPath: String) : RootCommand {
    init {
        require(CAPTURE_PATH_PATTERN.matches(outputPath)) {
            "Capture path must be a PNG inside the app capture directory"
        }
    }
}

data class InputTap(val point: ScreenPoint) : RootCommand {
    init {
        require(point.isOnScreen()) { "Tap point is outside the configured display" }
    }
}

data class InputSwipe(
    val from: ScreenPoint,
    val to: ScreenPoint,
    val durationMs: Long,
) : RootCommand {
    init {
        require(from.isOnScreen() && to.isOnScreen()) { "Swipe points are outside the configured display" }
        require(durationMs in 1..10_000) { "Swipe duration must be between 1 and 10000 ms" }
    }
}

internal object RootCommandEncoder {
    fun encode(command: RootCommand): String = when (command) {
        CheckEffectiveUid -> "id"
        is ForceStop -> "am force-stop ${command.packageName}"
        is LaunchPackage -> "am start -n ${command.packageName}/.LineRangersAdr"
        is CaptureScreen -> "screencap -p ${quoteValidatedPath(command.outputPath)}"
        is InputTap -> "input tap ${command.point.x} ${command.point.y}"
        is InputSwipe -> "input swipe ${command.from.x} ${command.from.y} " +
            "${command.to.x} ${command.to.y} ${command.durationMs}"
    }

    private fun quoteValidatedPath(path: String): String = "'$path'"
}

private fun ScreenPoint.isOnScreen(): Boolean =
    x in 0 until DISPLAY_WIDTH && y in 0 until DISPLAY_HEIGHT

private const val GAME_PACKAGE = "com.linecorp.LGRGS"
private const val DISPLAY_WIDTH = 1080
private const val DISPLAY_HEIGHT = 1920
private val CAPTURE_PATH_PATTERN = Regex(
    "^/sdcard/Android/data/com\\.finals\\.lr/files/captures/[A-Za-z0-9][A-Za-z0-9._-]{0,99}\\.png$",
)
