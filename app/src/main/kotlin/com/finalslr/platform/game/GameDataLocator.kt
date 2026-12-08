package com.finals.lr.platform.game

import com.finals.lr.platform.root.HashProfileFile
import com.finals.lr.platform.root.RootShell

fun interface GameDataLocator {
    suspend fun locate(): GameDataLocation
}

data class GameDataLocation(
    val packageName: String,
    val targetFilePath: String,
    val backupDirectory: String,
) {
    init {
        require(packageName == GAME_PACKAGE) { "Unexpected game package" }
        require(targetFilePath == PROFILE_FILE_PATH) { "Unexpected game profile path" }
        require(backupDirectory == APP_BACKUP_DIRECTORY) { "Unexpected backup directory" }
    }

    companion object {
        const val GAME_PACKAGE = "com.linecorp.LGRGS"
        const val PROFILE_FILE_PATH =
            "/data/user/0/com.linecorp.LGRGS/shared_prefs/_LINE_COCOS_PREF_KEY.xml"
        const val APP_BACKUP_DIRECTORY =
            "/data/user/0/com.finals.lr/files/profile-backups"
        const val APP_FILES_DIRECTORY = "/data/user/0/com.finals.lr/files"
        const val ALT_APP_FILES_DIRECTORY = "/data/data/com.finals.lr/files"
        const val STAGED_PROFILE_PATH =
            "/data/user/0/com.linecorp.LGRGS/shared_prefs/.finalslr-profile.tmp"

        fun isAllowedAppFilesDirectory(canonicalPath: String): Boolean =
            canonicalPath == APP_FILES_DIRECTORY || canonicalPath == ALT_APP_FILES_DIRECTORY
    }
}

class VerifiedGameDataLocator(
    private val locationVerifier: GameDataLocationVerifier,
) : GameDataLocator {
    override suspend fun locate(): GameDataLocation {
        val location = GameDataLocation(
            packageName = GameDataLocation.GAME_PACKAGE,
            targetFilePath = GameDataLocation.PROFILE_FILE_PATH,
            backupDirectory = GameDataLocation.APP_BACKUP_DIRECTORY,
        )
        check(locationVerifier.isCurrent(location)) {
            "Verified game profile path is unavailable or has changed"
        }
        return location
    }
}

class RootGameDataLocationVerifier(
    private val rootShell: RootShell,
) : GameDataLocationVerifier {
    override suspend fun isCurrent(location: GameDataLocation): Boolean {
        val result = rootShell.execute(HashProfileFile(location.targetFilePath))
        return result.succeeded && SHA256_OUTPUT_PATTERN.containsMatchIn(result.output)
    }

    private companion object {
        val SHA256_OUTPUT_PATTERN = Regex("^[a-fA-F0-9]{64}\\s")
    }
}

fun interface GameDataLocationVerifier {
    suspend fun isCurrent(location: GameDataLocation): Boolean
}
