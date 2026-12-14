package com.finals.lr.automation.bot

/**
 * Config terpisah per fitur (v0.7.18, design split NEW/REROLL).
 *
 * `new_config` hanya dibaca/ditulis fitur NEW, `reroll_config` hanya oleh
 * REROLL. Keduanya tersimpan lokal di HP dan tidak ditimpa update APK
 * maupun sinkron Bot Pack. Penyimpanan lewat pasangan baca/tulis sederhana
 * agar mudah diuji tanpa Android; di aplikasi pasangan itu adalah
 * SharedPreferences lokal `finalslr_local` (lihat AppContainer).
 *
 * Format simpan: satu baris `kunci=nilai` per field. Nilai yang rusak
 * atau di luar batas jatuh ke default, tidak pernah crash dan tidak
 * pernah menghapus pilihan pengguna diam-diam.
 */
enum class PullMode(val label: String) {
    MULTI("multi"),
    SATUAN("satuan"),
    ;

    companion object {
        fun fromRaw(raw: String?): PullMode =
            entries.firstOrNull { it.label.equals(raw?.trim(), ignoreCase = true) } ?: MULTI
    }
}

data class NewConfig(
    /** Akun NEW yang dicentang, sesuai urutan yang dipilih pengguna. */
    val checkedAccountIds: List<String> = emptyList(),
    val claim7d: Boolean = true,
    val claimGiftBox: Boolean = true,
    /** Popup ditutup satu per satu, bukan sekaligus. */
    val closePopupOneByOne: Boolean = true,
    /** Tiap popup ditutup diverifikasi hilang sebelum lanjut. */
    val verifyPopupClosed: Boolean = true,
    val maxPopupCloseAttempts: Int = 3,
    /** Akun yang sudah selesai hari ini tidak diulang. */
    val skipDoneToday: Boolean = true,
    /** Jadwal NEW sendiri (NEW saja, tidak pernah memicu REROLL). */
    val scheduleHour: Int = 7,
    val scheduleMinute: Int = 0,
    val scheduleEnabled: Boolean = true,
) {
    /** Pesan state kosong untuk Setting NEW: sebut yang kurang dan aksinya. */
    fun emptyStateMessage(): String =
        if (checkedAccountIds.isEmpty()) {
            "Belum ada akun yang dicentang untuk NEW. Centang minimal satu akun di bawah supaya NEW bisa jalan."
        } else {
            ""
        }

    companion object {
        /** Migrasi dari config lama bersama: klaim dan popup diambil apa adanya. */
        fun migrateFrom(legacy: AutoBotConfig, checkedAccountIds: List<String>): NewConfig =
            NewConfig(
                checkedAccountIds = checkedAccountIds.filter { it.isNotBlank() },
                claim7d = legacy.claimSevenDay,
                claimGiftBox = legacy.claimGiftBox,
                closePopupOneByOne = legacy.dontShowTodayEnabled,
                verifyPopupClosed = true,
                maxPopupCloseAttempts = 3,
                skipDoneToday = true,
            )
    }
}

data class RerollFeatureConfig(
    /** Target reroll catatan pengguna (reuse daftar RerollTargetStore). */
    val targets: List<String> = RerollTargetNames.DEFAULT,
    val maxAttempts: Int = 20,
    val pullMode: PullMode = PullMode.MULTI,
    val backupFolder: String = "/sdcard/BackupLR",
    val backupNonTarget: Boolean = true,
    val requireVpn: Boolean = true,
    /** Reset sesi sebelum tiap percobaan baru. */
    val resetSession: Boolean = true,
) {
    /** Batas aman: percobaan 1..100, di luar itu dikembalikan ke batas. */
    val maxAttemptsClamped: Int = maxAttempts.coerceIn(1, 100)

    fun emptyStateMessage(): String =
        if (targets.isEmpty()) {
            "Target reroll masih kosong. Tambah minimal satu nama target supaya REROLL tahu kartu apa yang dicari."
        } else {
            ""
        }

    companion object {
        /** Migrasi dari RerollConfig yang dulu di-hardcode di AppContainer. */
        fun migrateFrom(legacyEngine: RerollConfig, targets: List<String>): RerollFeatureConfig =
            RerollFeatureConfig(
                targets = RerollTargetNames.normalize(targets),
                maxAttempts = legacyEngine.maxAttempts,
                pullMode = PullMode.MULTI,
                backupFolder = "/sdcard/BackupLR",
                backupNonTarget = legacyEngine.backupNonTargetAccounts,
                requireVpn = legacyEngine.requireVpn,
                resetSession = true,
            )
    }
}

class NewConfigStore(
    private val read: () -> String?,
    private val write: (String?) -> Unit,
) {
    fun load(): NewConfig {
        val stored = read() ?: return NewConfig()
        return decode(stored)
    }

    fun save(config: NewConfig) {
        write(encode(config))
    }

    fun clear() = write(null)

    fun isCustomized(): Boolean = read() != null

    companion object {
        const val KEY = "new_config"

        fun encode(config: NewConfig): String = buildString {
            appendLine("checked=${config.checkedAccountIds.joinToString(";")}")
            appendLine("claim7d=${config.claim7d}")
            appendLine("claimGiftBox=${config.claimGiftBox}")
            appendLine("closePopupOneByOne=${config.closePopupOneByOne}")
            appendLine("verifyPopupClosed=${config.verifyPopupClosed}")
            appendLine("maxPopupCloseAttempts=${config.maxPopupCloseAttempts}")
            appendLine("skipDoneToday=${config.skipDoneToday}")
            appendLine("scheduleHour=${config.scheduleHour}")
            appendLine("scheduleMinute=${config.scheduleMinute}")
            appendLine("scheduleEnabled=${config.scheduleEnabled}")
        }

        fun decode(stored: String): NewConfig {
            val map = stored.lineSequence()
                .mapNotNull { line ->
                    val idx = line.indexOf('=')
                    if (idx <= 0) null else line.substring(0, idx) to line.substring(idx + 1)
                }.toMap()
            fun bool(key: String, default: Boolean): Boolean =
                map[key]?.toBooleanStrictOrNull() ?: default
            fun int(key: String, default: Int): Int =
                map[key]?.toIntOrNull() ?: default
            return NewConfig(
                checkedAccountIds = map["checked"].orEmpty()
                    .split(";").map { it.trim() }.filter { it.isNotEmpty() },
                claim7d = bool("claim7d", true),
                claimGiftBox = bool("claimGiftBox", true),
                closePopupOneByOne = bool("closePopupOneByOne", true),
                verifyPopupClosed = bool("verifyPopupClosed", true),
                maxPopupCloseAttempts = int("maxPopupCloseAttempts", 3).let { if (it in 1..10) it else 3 },
                skipDoneToday = bool("skipDoneToday", true),
                scheduleHour = int("scheduleHour", 7).coerceIn(0, 23),
                scheduleMinute = int("scheduleMinute", 0).coerceIn(0, 59),
                scheduleEnabled = bool("scheduleEnabled", true),
            )
        }
    }
}

class RerollFeatureConfigStore(
    private val read: () -> String?,
    private val write: (String?) -> Unit,
) {
    fun load(defaultTargets: List<String> = RerollTargetNames.DEFAULT): RerollFeatureConfig {
        val stored = read() ?: return RerollFeatureConfig(targets = RerollTargetNames.normalize(defaultTargets))
        return decode(stored)
    }

    fun save(config: RerollFeatureConfig) {
        write(encode(config))
    }

    fun clear() = write(null)

    fun isCustomized(): Boolean = read() != null

    companion object {
        const val KEY = "reroll_config"

        fun encode(config: RerollFeatureConfig): String = buildString {
            appendLine("targets=${config.targets.joinToString(";")}")
            appendLine("maxAttempts=${config.maxAttemptsClamped}")
            appendLine("pullMode=${config.pullMode.label}")
            appendLine("backupFolder=${config.backupFolder}")
            appendLine("backupNonTarget=${config.backupNonTarget}")
            appendLine("requireVpn=${config.requireVpn}")
            appendLine("resetSession=${config.resetSession}")
        }

        fun decode(stored: String): RerollFeatureConfig {
            val map = stored.lineSequence()
                .mapNotNull { line ->
                    val idx = line.indexOf('=')
                    if (idx <= 0) null else line.substring(0, idx) to line.substring(idx + 1)
                }.toMap()
            fun bool(key: String, default: Boolean): Boolean =
                map[key]?.toBooleanStrictOrNull() ?: default
            return RerollFeatureConfig(
                targets = RerollTargetNames.normalize(
                    map["targets"].orEmpty().split(";").map { it.trim() },
                ),
                maxAttempts = map["maxAttempts"]?.toIntOrNull() ?: 20,
                pullMode = PullMode.fromRaw(map["pullMode"]),
                backupFolder = map["backupFolder"]?.takeIf { it.isNotBlank() } ?: "/sdcard/BackupLR",
                backupNonTarget = bool("backupNonTarget", true),
                requireVpn = bool("requireVpn", true),
                resetSession = bool("resetSession", true),
            )
        }
    }
}
