package com.finals.lr.platform.root

import com.finals.lr.domain.model.ScreenPoint

sealed interface RootCommand

data object CheckEffectiveUid : RootCommand

data object IsPackageRunning : RootCommand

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

data class BackupActiveProfile(val backupPath: String) : RootCommand {
    init {
        require(BACKUP_PATH_PATTERN.matches(backupPath)) {
            "Backup path must stay inside the app-private profile backup directory"
        }
    }
}

data class StageProfileFile(val sourcePath: String) : RootCommand {
    init {
        require(STAGING_PATH_PATTERN.matches(sourcePath)) {
            "Staged source must stay inside app-private profile staging"
        }
    }
}

data object CommitStagedProfile : RootCommand

data class RestoreProfileBackup(val backupPath: String) : RootCommand {
    init {
        require(BACKUP_PATH_PATTERN.matches(backupPath)) {
            "Backup path must stay inside the app-private profile backup directory"
        }
    }
}

data class HashProfileFile(val path: String) : RootCommand {
    init {
        require(
            path == GAME_PROFILE_PATH ||
                path == GAME_STAGED_PATH ||
                BACKUP_PATH_PATTERN.matches(path),
        ) { "Hash path is not an allowlisted profile file" }
    }
}

internal object RootCommandEncoder {
    fun encode(command: RootCommand): String = when (command) {
        CheckEffectiveUid -> "id"
        IsPackageRunning -> "pidof $GAME_PACKAGE"
        is ForceStop -> "am force-stop ${command.packageName}"
        is LaunchPackage -> "am start -n ${command.packageName}/.LineRangersAdr"
        is CaptureScreen -> "screencap -p ${quoteValidatedPath(command.outputPath)}"
        is InputTap -> "input tap ${command.point.x} ${command.point.y}"
        is InputSwipe -> "input swipe ${command.from.x} ${command.from.y} " +
            "${command.to.x} ${command.to.y} ${command.durationMs}"
        is BackupActiveProfile -> backupCommand(command.backupPath)
        is StageProfileFile -> stageCommand(command.sourcePath)
        CommitStagedProfile -> commitCommand()
        is RestoreProfileBackup -> restoreCommand(command.backupPath)
        is HashProfileFile -> "sha256sum ${quoteValidatedPath(command.path)}"
    }

    private fun quoteValidatedPath(path: String): String = "'$path'"

    private fun backupCommand(backupPath: String): String = """
        set -eu
        source='$GAME_PROFILE_PATH'
        destination='$backupPath'
        temporary="${'$'}{destination}.tmp"
        test -f "${'$'}source"
        test ! -e "${'$'}destination"
        rm -f "${'$'}temporary"
        cp -p "${'$'}source" "${'$'}temporary"
        mv "${'$'}temporary" "${'$'}destination"
        sync
    """.trimIndent()

    private fun stageCommand(sourcePath: String): String = """
        set -eu
        source='$sourcePath'
        target='$GAME_PROFILE_PATH'
        temporary='$GAME_STAGED_PATH'
        test -f "${'$'}source"
        test -f "${'$'}target"
        rm -f "${'$'}temporary"
        cp "${'$'}source" "${'$'}temporary"
        chown --reference="${'$'}target" "${'$'}temporary"
        chmod --reference="${'$'}target" "${'$'}temporary"
        restorecon "${'$'}temporary"
        sha256sum "${'$'}temporary"
    """.trimIndent()

    private fun commitCommand(): String = """
        set -eu
        test -f '$GAME_STAGED_PATH'
        test -f '$GAME_PROFILE_PATH'
        mv '$GAME_STAGED_PATH' '$GAME_PROFILE_PATH'
        restorecon '$GAME_PROFILE_PATH'
        sync
    """.trimIndent()

    private fun restoreCommand(backupPath: String): String = """
        set -eu
        backup='$backupPath'
        target='$GAME_PROFILE_PATH'
        temporary="${'$'}{target}.finalslr-restore.tmp"
        test -f "${'$'}backup"
        expected="${'$'}(sha256sum "${'$'}backup" | cut -d ' ' -f 1)"
        cp "${'$'}backup" "${'$'}temporary"
        chown --reference="${'$'}backup" "${'$'}temporary"
        chmod --reference="${'$'}backup" "${'$'}temporary"
        restorecon "${'$'}temporary"
        actual="${'$'}(sha256sum "${'$'}temporary" | cut -d ' ' -f 1)"
        test "${'$'}actual" = "${'$'}expected"
        mv "${'$'}temporary" "${'$'}target"
        restorecon "${'$'}target"
        rm -f '$GAME_STAGED_PATH'
        sync
    """.trimIndent()
}

private fun ScreenPoint.isOnScreen(): Boolean =
    x in 0 until DISPLAY_WIDTH && y in 0 until DISPLAY_HEIGHT

private const val GAME_PACKAGE = "com.linecorp.LGRGS"
private const val DISPLAY_WIDTH = 1080
private const val DISPLAY_HEIGHT = 1920
private const val GAME_PROFILE_PATH =
    "/data/user/0/com.linecorp.LGRGS/shared_prefs/_LINE_COCOS_PREF_KEY.xml"
private const val GAME_STAGED_PATH =
    "/data/user/0/com.linecorp.LGRGS/shared_prefs/.finalslr-profile.tmp"
private val CAPTURE_PATH_PATTERN = Regex(
    "^(/sdcard|/storage/emulated/0)/Android/data/com\\.finals\\.lr/files/captures/[A-Za-z0-9][A-Za-z0-9._-]{0,99}\\.png$",
)
private val BACKUP_PATH_PATTERN = Regex(
    "^/data/user/0/com\\.finals\\.lr/files/profile-backups/[A-Za-z0-9][A-Za-z0-9._-]{0,99}\\.xml$",
)
private val STAGING_PATH_PATTERN = Regex(
    "^/data/user/0/com\\.finals\\.lr/files/profile-staging/[A-Za-z0-9][A-Za-z0-9._-]{0,99}\\.tmp$",
)
