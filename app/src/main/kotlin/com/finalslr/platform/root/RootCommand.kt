package com.finals.lr.platform.root

import com.finals.lr.domain.model.DisplayProfiles

import com.finals.lr.domain.model.ScreenPoint

sealed interface RootCommand

data object CheckEffectiveUid : RootCommand

data object IsPackageRunning : RootCommand

data object QueryFocusedWindow : RootCommand

data object CheckVpnTunnel : RootCommand

data object PressBackKey : RootCommand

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

data class CaptureScreenRaw(val outputPath: String) : RootCommand {
    init {
        require(RAW_CAPTURE_PATH_PATTERN.matches(outputPath)) {
            "Raw capture path must be a .raw file inside the app capture directory"
        }
    }
}

data class InstallApkUpdate(val apkPath: String) : RootCommand {
    init {
        require(OTA_APK_PATH_PATTERN.matches(apkPath)) {
            "OTA APK path must be inside the app-specific ota-updates directory"
        }
    }
}

data class InputTap(
    val point: ScreenPoint,
    val displayWidth: Int = DISPLAY_WIDTH,
    val displayHeight: Int = DISPLAY_HEIGHT,
) : RootCommand {
    init {
        require(isSupportedDisplay(displayWidth, displayHeight)) {
            "Unsupported display dimensions"
        }
        require(point.isOnScreen(displayWidth, displayHeight)) {
            "Tap point is outside the configured display"
        }
    }
}

data class InputSwipe(
    val from: ScreenPoint,
    val to: ScreenPoint,
    val durationMs: Long,
    val displayWidth: Int = DISPLAY_WIDTH,
    val displayHeight: Int = DISPLAY_HEIGHT,
) : RootCommand {
    init {
        require(isSupportedDisplay(displayWidth, displayHeight)) {
            "Unsupported display dimensions"
        }
        require(
            from.isOnScreen(displayWidth, displayHeight) &&
                to.isOnScreen(displayWidth, displayHeight),
        ) { "Swipe points are outside the configured display" }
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

/**
 * Reset sesi untuk reroll memakai external_swap: pindahkan aset game ke folder
 * sementara (.rerollbak), jalankan `pm clear`, kembalikan aset, dan samakan
 * UID pemilik bila game sempat diperbarui — tanpa mengunduh ulang ~1,6 GB aset.
 */
data object ResetRerollSession : RootCommand

/** Baca hanya nilai USER_GAME_ID (untuk nama folder backup), bukan isi pref lain. */
data object ReadRerollUserGameId : RootCommand

/**
 * Backup pref akun hasil reroll ke `/sdcard/BackupLR/<folderName>/` (target)
 * atau `/sdcard/BackupLRS/<folderName>/` (non-target / zonk).
 * Nama folder divalidasi ketat: `<USER_GAME_ID>-<ranger>-<DD-MM>`.
 */
data class BackupRerollAccount(
    val folderName: String,
    val isTarget: Boolean = true,
    val baseDir: String = "/sdcard/BackupLR",
) : RootCommand {
    init {
        require(baseDir.matches(Regex("^/sdcard/[A-Za-z0-9][A-Za-z0-9._/-]*$")) && !baseDir.contains("..")) {
            "Backup folder must be under /sdcard"
        }
    }
    init {
        val pattern = if (isTarget) {
            REROLL_BACKUP_FOLDER_PATTERN
        } else {
            REROLL_DISCARD_BACKUP_FOLDER_PATTERN
        }
        require(!folderName.contains("..") && pattern.matches(folderName)) {
            "Reroll backup folder must be <USER_GAME_ID>-<ranger>-<DD-MM>"
        }
    }
}

internal object RootCommandEncoder {
    fun encode(command: RootCommand): String = when (command) {
        CheckEffectiveUid -> "id"
        IsPackageRunning -> "pidof $GAME_PACKAGE"
        QueryFocusedWindow -> "dumpsys window displays | grep -E 'mCurrentFocus|mFocusedApp' || true"
        CheckVpnTunnel -> "ip -o link show 2>/dev/null || true"
        PressBackKey -> "input keyevent 4"
        is ForceStop -> "am force-stop ${command.packageName}"
        is LaunchPackage -> "am start -n ${command.packageName}/.LineRangersAdr"
        is CaptureScreen -> "screencap -p ${quoteValidatedPath(command.outputPath)}"
        is CaptureScreenRaw -> "screencap ${quoteValidatedPath(command.outputPath)}"
        is InstallApkUpdate -> installApkCommand(command.apkPath)
        is InputTap -> "input tap ${command.point.x} ${command.point.y}"
        is InputSwipe -> "input swipe ${command.from.x} ${command.from.y} " +
            "${command.to.x} ${command.to.y} ${command.durationMs}"
        is BackupActiveProfile -> backupCommand(command.backupPath)
        is StageProfileFile -> stageCommand(command.sourcePath)
        CommitStagedProfile -> commitCommand()
        is RestoreProfileBackup -> restoreCommand(command.backupPath)
        is HashProfileFile -> "sha256sum ${quoteValidatedPath(command.path)}"
        ResetRerollSession -> resetRerollSessionCommand()
        ReadRerollUserGameId -> readRerollUserGameIdCommand()
        is BackupRerollAccount -> backupRerollAccountCommand(command.folderName, command.isTarget, command.baseDir)
    }

    private fun resetRerollSessionCommand(): String = """
        set -eu
        ext='$GAME_EXT_ASSETS_DIR'
        bak='$GAME_EXT_ASSETS_BAK_DIR'
        stash='$GAME_EXT_ASSETS_STASH_DIR'
        media='$GAME_MEDIA_ASSETS_DIR'
        if [ -e "${'$'}bak" ]; then
            ext_has_files="${'$'}(find "${'$'}ext" -type f 2>/dev/null | head -n 1 || true)"
            if [ ! -e "${'$'}ext" ] || [ -z "${'$'}ext_has_files" ]; then
                rm -rf "${'$'}ext"
                mv "${'$'}bak" "${'$'}ext"
            else
                exit 11
            fi
        fi
        if [ ! -d "${'$'}ext" ]; then
            exit 12
        fi
        mv "${'$'}ext" "${'$'}bak"
        test -d "${'$'}bak"
        test ! -e "${'$'}ext"
        clear_out="${'$'}(pm clear '$GAME_PACKAGE' 2>&1 || true)"
        case "${'$'}clear_out" in
            *Success*) ;;
            *)
                mv "${'$'}bak" "${'$'}ext" || true
                sync
                exit 13
                ;;
        esac
        if [ -e "${'$'}ext" ]; then
            recreated_files="${'$'}(find "${'$'}ext" -type f 2>/dev/null | head -n 1 || true)"
            if [ -n "${'$'}recreated_files" ]; then
                rm -rf "${'$'}stash"
                mv "${'$'}ext" "${'$'}stash"
            else
                rm -rf "${'$'}ext"
            fi
        fi
        mv "${'$'}bak" "${'$'}ext"
        test -d "${'$'}ext"
        test ! -e "${'$'}bak"
        uid="${'$'}(dumpsys package '$GAME_PACKAGE' 2>/dev/null | grep -m1 'userId=' | sed 's/.*userId=//; s/[^0-9].*//' || true)"
        case "${'$'}uid" in ''|*[!0-9]*) uid="" ;; esac
        if [ -n "${'$'}uid" ] && [ -d "${'$'}media" ]; then
            probe="${'$'}media/files/.res"
            if [ ! -e "${'$'}probe" ]; then
                probe="${'$'}media"
            fi
            owner="${'$'}(stat -c '%u' "${'$'}probe" 2>/dev/null || true)"
            case "${'$'}owner" in ''|*[!0-9]*) owner="" ;; esac
            if [ -n "${'$'}owner" ] && [ "${'$'}owner" != "${'$'}uid" ]; then
                chown -R "${'$'}uid" "${'$'}media"
                restorecon -R "${'$'}media" 2>/dev/null || true
            fi
        fi
        sync
    """.trimIndent()

    private fun readRerollUserGameIdCommand(): String =
        "grep 'name=\"USER_GAME_ID\"' '$GAME_COCOS_PREFS_PATH' 2>/dev/null " +
            "| head -n 1 " +
            "| sed -n 's|.*name=\"USER_GAME_ID\"[^>]*>\\([^<]*\\)</string>.*|\\1|p; " +
            "s|.*name=\"USER_GAME_ID\"[^>]*value=\"\\([^\"]*\\)\".*|\\1|p' " +
            "| head -n 1"

    private fun backupRerollAccountCommand(folderName: String, isTarget: Boolean, customBase: String): String {
        val baseDir = if (isTarget) customBase else if (customBase.endsWith("BackupLR")) customBase + "S" else customBase + "-zonk"
        val initialDir = "$baseDir/$folderName"
        return """
            set -eu
            source='$GAME_PROFILE_PATH'
            test -f "${'$'}source"
            destination_dir='$initialDir'
            n=2
            while [ -e "${'$'}destination_dir" ]; do
                destination_dir='$initialDir'-"${'$'}n"
                n=${'$'}((n + 1))
            done
            mkdir -p "${'$'}destination_dir"
            cp -p "${'$'}source" "${'$'}destination_dir/_LINE_COCOS_PREF_KEY.xml" 2>/dev/null || cp "${'$'}source" "${'$'}destination_dir/_LINE_COCOS_PREF_KEY.xml"
            test -s "${'$'}destination_dir/_LINE_COCOS_PREF_KEY.xml"
            src_hash="${'$'}(sha256sum "${'$'}source" | cut -d ' ' -f 1)"
            dst_hash="${'$'}(sha256sum "${'$'}destination_dir/_LINE_COCOS_PREF_KEY.xml" | cut -d ' ' -f 1)"
            test "${'$'}src_hash" = "${'$'}dst_hash"
            sync
            printf '%s\n' "${'$'}(basename "${'$'}destination_dir")"
        """.trimIndent()
    }

    private fun quoteValidatedPath(path: String): String = "'$path'"

    private fun installApkCommand(apkPath: String): String = """
        set -eu
        apk='$apkPath'
        test -f "${'$'}apk"
        size="${'$'}(stat -c '%s' "${'$'}apk")"
        pm install -r -S "${'$'}size" < "${'$'}apk"
    """.trimIndent()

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
        trident='$GAME_TRIDENT_PREFS_PATH'
        trident_backup="${'$'}{destination}.trident.bak"
        rm -f "${'$'}trident_backup" "${'$'}{trident_backup}.tmp"
        if [ -f "${'$'}trident" ]; then
            cp -p "${'$'}trident" "${'$'}{trident_backup}.tmp"
            mv "${'$'}{trident_backup}.tmp" "${'$'}trident_backup"
        fi
        cocos='$GAME_COCOS_PREFS_PATH'
        cocos_backup="${'$'}{destination}.cocos.bak"
        rm -f "${'$'}cocos_backup" "${'$'}{cocos_backup}.tmp"
        if [ -f "${'$'}cocos" ]; then
            cp -p "${'$'}cocos" "${'$'}{cocos_backup}.tmp"
            mv "${'$'}{cocos_backup}.tmp" "${'$'}cocos_backup"
        fi
        sync
    """.trimIndent()

    private fun stageCommand(sourcePath: String): String = """
        set -eu
        source='$sourcePath'
        target='$GAME_PROFILE_PATH'
        temporary='$GAME_STAGED_PATH'
        test -f "${'$'}source"
        test -f "${'$'}target"
        owner="${'$'}(stat -c '%u:%g' "${'$'}target")"
        mode="${'$'}(stat -c '%a' "${'$'}target")"
        context="${'$'}(stat -c '%C' "${'$'}target" 2>/dev/null || true)"
        rm -f "${'$'}temporary"
        cp "${'$'}source" "${'$'}temporary"
        chown "${'$'}owner" "${'$'}temporary"
        chmod "${'$'}mode" "${'$'}temporary"
        if [ -n "${'$'}context" ] && [ "${'$'}context" != "?" ]; then
            chcon "${'$'}context" "${'$'}temporary" 2>/dev/null || restorecon -D "${'$'}temporary" 2>/dev/null || true
        else
            restorecon -D "${'$'}temporary" 2>/dev/null || true
        fi
        sha256sum "${'$'}temporary"
    """.trimIndent()

    private fun commitCommand(): String = """
        set -eu
        test -f '$GAME_STAGED_PATH'
        test -f '$GAME_PROFILE_PATH'
        context="${'$'}(stat -c '%C' '$GAME_PROFILE_PATH' 2>/dev/null || true)"
        mv '$GAME_STAGED_PATH' '$GAME_PROFILE_PATH'
        if [ -n "${'$'}context" ] && [ "${'$'}context" != "?" ]; then
            chcon "${'$'}context" '$GAME_PROFILE_PATH' 2>/dev/null || restorecon -D '$GAME_PROFILE_PATH' 2>/dev/null || true
        else
            restorecon -D '$GAME_PROFILE_PATH' 2>/dev/null || true
        fi
        trident='$GAME_TRIDENT_PREFS_PATH'
        rm -f "${'$'}trident" "${'$'}{trident}.bak" '${GAME_PROFILE_PATH}.bak'
        cocos='$GAME_COCOS_PREFS_PATH'
        cocos_tmp='$GAME_COCOS_TMP_PATH'
        rm -f "${'$'}cocos_tmp" "${'$'}{cocos}.bak"
        if [ -f "${'$'}cocos" ]; then
            cocos_owner="${'$'}(stat -c '%u:%g' "${'$'}cocos")"
            cocos_mode="${'$'}(stat -c '%a' "${'$'}cocos")"
            cocos_ctx="${'$'}(stat -c '%C' "${'$'}cocos" 2>/dev/null || true)"
            grep -vE '$COCOS_SESSION_KEY_REGEX' "${'$'}cocos" > "${'$'}cocos_tmp" || true
            if [ -s "${'$'}cocos_tmp" ] && grep -q '</map>' "${'$'}cocos_tmp"; then
                chown "${'$'}cocos_owner" "${'$'}cocos_tmp"
                chmod "${'$'}cocos_mode" "${'$'}cocos_tmp"
                if [ -n "${'$'}cocos_ctx" ] && [ "${'$'}cocos_ctx" != "?" ]; then
                    chcon "${'$'}cocos_ctx" "${'$'}cocos_tmp" 2>/dev/null || restorecon -D "${'$'}cocos_tmp" 2>/dev/null || true
                else
                    restorecon -D "${'$'}cocos_tmp" 2>/dev/null || true
                fi
                mv "${'$'}cocos_tmp" "${'$'}cocos"
            else
                rm -f "${'$'}cocos_tmp"
            fi
        fi
        sync
    """.trimIndent()

    private fun restoreCommand(backupPath: String): String = """
        set -eu
        backup='$backupPath'
        target='$GAME_PROFILE_PATH'
        temporary="${'$'}{target}.finalslr-restore.tmp"
        test -f "${'$'}backup"
        expected="${'$'}(sha256sum "${'$'}backup" | cut -d ' ' -f 1)"
        ref="${'$'}backup"
        if [ -f "${'$'}target" ]; then
            ref="${'$'}target"
        fi
        owner="${'$'}(stat -c '%u:%g' "${'$'}ref")"
        mode="${'$'}(stat -c '%a' "${'$'}ref")"
        context="${'$'}(stat -c '%C' "${'$'}ref" 2>/dev/null || true)"
        cp "${'$'}backup" "${'$'}temporary"
        chown "${'$'}owner" "${'$'}temporary"
        chmod "${'$'}mode" "${'$'}temporary"
        if [ -n "${'$'}context" ] && [ "${'$'}context" != "?" ]; then
            chcon "${'$'}context" "${'$'}temporary" 2>/dev/null || restorecon -D "${'$'}temporary" 2>/dev/null || true
        else
            restorecon -D "${'$'}temporary" 2>/dev/null || true
        fi
        actual="${'$'}(sha256sum "${'$'}temporary" | cut -d ' ' -f 1)"
        test "${'$'}actual" = "${'$'}expected"
        mv "${'$'}temporary" "${'$'}target"
        if [ -n "${'$'}context" ] && [ "${'$'}context" != "?" ]; then
            chcon "${'$'}context" "${'$'}target" 2>/dev/null || restorecon -D "${'$'}target" 2>/dev/null || true
        else
            restorecon -D "${'$'}target" 2>/dev/null || true
        fi
        trident='$GAME_TRIDENT_PREFS_PATH'
        trident_backup="${'$'}{backup}.trident.bak"
        if [ -f "${'$'}trident_backup" ]; then
            trident_tmp="${'$'}{trident}.finalslr-restore.tmp"
            cp "${'$'}trident_backup" "${'$'}trident_tmp"
            chown "${'$'}owner" "${'$'}trident_tmp"
            chmod "${'$'}mode" "${'$'}trident_tmp"
            if [ -n "${'$'}context" ] && [ "${'$'}context" != "?" ]; then
                chcon "${'$'}context" "${'$'}trident_tmp" 2>/dev/null || restorecon -D "${'$'}trident_tmp" 2>/dev/null || true
            else
                restorecon -D "${'$'}trident_tmp" 2>/dev/null || true
            fi
            mv "${'$'}trident_tmp" "${'$'}trident"
        else
            rm -f "${'$'}trident" "${'$'}{trident}.bak"
        fi
        cocos='$GAME_COCOS_PREFS_PATH'
        cocos_backup="${'$'}{backup}.cocos.bak"
        rm -f '$GAME_COCOS_TMP_PATH' "${'$'}{cocos}.bak" '${GAME_PROFILE_PATH}.bak'
        if [ -f "${'$'}cocos_backup" ]; then
            cocos_ref="${'$'}cocos_backup"
            if [ -f "${'$'}cocos" ]; then
                cocos_ref="${'$'}cocos"
            fi
            cocos_owner="${'$'}(stat -c '%u:%g' "${'$'}cocos_ref")"
            cocos_mode="${'$'}(stat -c '%a' "${'$'}cocos_ref")"
            cocos_ctx="${'$'}(stat -c '%C' "${'$'}cocos_ref" 2>/dev/null || true)"
            cocos_tmp="${'$'}{cocos}.finalslr-restore.tmp"
            cp "${'$'}cocos_backup" "${'$'}cocos_tmp"
            chown "${'$'}cocos_owner" "${'$'}cocos_tmp"
            chmod "${'$'}cocos_mode" "${'$'}cocos_tmp"
            if [ -n "${'$'}cocos_ctx" ] && [ "${'$'}cocos_ctx" != "?" ]; then
                chcon "${'$'}cocos_ctx" "${'$'}cocos_tmp" 2>/dev/null || restorecon -D "${'$'}cocos_tmp" 2>/dev/null || true
            else
                restorecon -D "${'$'}cocos_tmp" 2>/dev/null || true
            fi
            mv "${'$'}cocos_tmp" "${'$'}cocos"
        fi
        rm -f '$GAME_STAGED_PATH'
        sync
    """.trimIndent()
}

private fun isSupportedDisplay(width: Int, height: Int): Boolean =
    // Kanvas kanonik HP, profil emulator James 720x1280/1280x720, atau
    // frame aspek 13:6 ukuran lain yang dinormalisasi capture.
    DisplayProfiles.mappingForDeviceFrame(width, height) != null

private fun ScreenPoint.isOnScreen(width: Int = DISPLAY_WIDTH, height: Int = DISPLAY_HEIGHT): Boolean =
    x in 0 until width && y in 0 until height

internal fun isTermsOfUseWindowFocused(focusedOutput: String): Boolean =
    focusedOutput.contains(GAME_PACKAGE) &&
        focusedOutput.contains("LineGamePrivacyPolicyTermsActivity")

internal fun isVpnTunnelUp(ipLinkOutput: String): Boolean =
    ipLinkOutput.lineSequence().any { line ->
        VPN_TUNNEL_REGEX.containsMatchIn(line) &&
            (line.contains(",UP") || line.contains("<UP") || line.contains("state UP"))
    }

private const val GAME_PACKAGE = "com.linecorp.LGRGS"
private const val DISPLAY_WIDTH = DisplayProfiles.PORTRAIT_WIDTH
private const val DISPLAY_HEIGHT = DisplayProfiles.PORTRAIT_HEIGHT
private const val GAME_EXT_ASSETS_DIR =
    "/storage/emulated/0/Android/data/com.linecorp.LGRGS"
private const val GAME_EXT_ASSETS_BAK_DIR =
    "/storage/emulated/0/Android/data/com.linecorp.LGRGS.rerollbak"
private const val GAME_EXT_ASSETS_STASH_DIR =
    "/storage/emulated/0/Android/data/com.linecorp.LGRGS.pmclear_leftover"
private const val GAME_MEDIA_ASSETS_DIR =
    "/data/media/0/Android/data/com.linecorp.LGRGS"
private const val GAME_PROFILE_PATH =
    "/data/user/0/com.linecorp.LGRGS/shared_prefs/_LINE_COCOS_PREF_KEY.xml"
private const val GAME_STAGED_PATH =
    "/data/user/0/com.linecorp.LGRGS/shared_prefs/.finalslr-profile.tmp"
private const val GAME_TRIDENT_PREFS_PATH =
    "/data/user/0/com.linecorp.LGRGS/shared_prefs/trident.preferences.xml"
private const val GAME_COCOS_PREFS_PATH =
    "/data/user/0/com.linecorp.LGRGS/shared_prefs/Cocos2dxPrefsFile.xml"
private const val GAME_COCOS_TMP_PATH =
    "/data/user/0/com.linecorp.LGRGS/shared_prefs/.finalslr-cocos.tmp"
private const val COCOS_SESSION_KEY_REGEX =
    "name=\"(LRTKEY|USER_GAME_ID|thirdPartyToken|thirdPartyRefreshToken|userType|PROFILE_CACHE_RESET_INTERVAL_KEY)\""
private val VPN_TUNNEL_REGEX = Regex("""\b(tun|wg)\d*\b""")
private val REROLL_BACKUP_FOLDER_PATTERN =
    Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}-(izuku|katsuki|shoto)(-(izuku|katsuki|shoto))*-[0-9]{2}-[0-9]{2}$")
private val REROLL_DISCARD_BACKUP_FOLDER_PATTERN =
    Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}-[A-Za-z0-9][A-Za-z0-9_-]{0,47}-[0-9]{2}-[0-9]{2}$")
private val CAPTURE_PATH_PATTERN = Regex(
    "^(/sdcard|/storage/emulated/0)/Android/data/com\\.finals\\.lr/files/captures/[A-Za-z0-9][A-Za-z0-9._-]{0,99}\\.png$",
)
private val RAW_CAPTURE_PATH_PATTERN = Regex(
    "^(/sdcard|/storage/emulated/0)/Android/data/com\\.finals\\.lr/files/captures/[A-Za-z0-9][A-Za-z0-9._-]{0,99}\\.raw$",
)
private val OTA_APK_PATH_PATTERN = Regex(
    "^(/sdcard|/storage/emulated/0)/Android/data/com\\.finals\\.lr/files/ota-updates/[A-Za-z0-9][A-Za-z0-9._-]{0,99}\\.apk$",
)
private val BACKUP_PATH_PATTERN = Regex(
    "^(/data/user/0|/data/data)/com\\.finals\\.lr/files/profile-backups/[A-Za-z0-9][A-Za-z0-9._-]{0,99}\\.xml$",
)
private val STAGING_PATH_PATTERN = Regex(
    "^(/data/user/0|/data/data)/com\\.finals\\.lr/files/profile-staging/[A-Za-z0-9][A-Za-z0-9._-]{0,99}\\.tmp$",
)
