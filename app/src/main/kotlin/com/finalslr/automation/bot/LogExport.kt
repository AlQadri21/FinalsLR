package com.finals.lr.automation.bot

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Ekspor log keseluruhan sebagai satu zip:
 * - `applog.txt`: log aplikasi (start/stop aplikasi, overlay, mode, update, log)
 * - `script-log.txt`: log bot/script (state layar, keputusan, rule, popup, claim)
 * - `settings.txt`: pengaturan aktif untuk diagnosis, tanpa rahasia
 *
 * Pemisahan dilakukan saat ekspor berdasarkan tag yang sudah ada di bot.log,
 * jadi format penulisan log lama tidak berubah.
 */
object LogExport {
    const val APPLOG_ENTRY = "applog.txt"
    const val SCRIPT_LOG_ENTRY = "script-log.txt"
    const val SETTINGS_ENTRY = "settings.txt"
    const val NEW_LOG_ENTRY = "new-log.txt"
    const val REROLL_LOG_ENTRY = "reroll-log.txt"
    const val DEVICE_ENTRY = "device.txt"
    const val TEMPLATES_ENTRY = "templates.txt"
    const val SUMMARY_ENTRY = "summary.txt"
    const val ERRORS_ENTRY = "errors.txt"
    const val READABLE_ENTRY = "log-rapi.txt"

    private val APP_TAGS = setOf("APP", "MODE", "OVERLAY", "LOG", "UPDATE")
    private val SCRIPT_TAGS = setOf("BOT", "NEW", "REROLL")
    private val LINE_TAG = Regex("""^[0-9:.\- ]+[A-Z]/([A-Z]+):.*$""")
    private val SECRET_KEY = Regex(
        "(?i)token|password|passwd|secret|credential|pref_key|api[_-]?key|authorization",
    )

    data class Split(val applog: String, val scriptLog: String)

    fun split(logText: String): Split {
        val applog = StringBuilder()
        val script = StringBuilder()
        var current: StringBuilder = applog
        for (line in logText.lineSequence()) {
            val tag = LINE_TAG.matchEntire(line)?.groupValues?.get(1)
            current = when (tag) {
                in APP_TAGS -> applog
                in SCRIPT_TAGS -> script
                // Baris lanjutan (stacktrace) mengikuti kategori sebelumnya;
                // tag tak dikenal masuk applog agar tidak hilang.
                null -> current
                else -> applog
            }
            current.append(line).append('\n')
        }
        return Split(applog.toString(), script.toString())
    }

    /** Log per fitur (v0.7.18): baris tag NEW (+JADWAL, karena jadwal NEW-only) vs tag REROLL. */
    fun filterByFeature(logText: String, feature: com.finals.lr.domain.model.BotMode): String {
        val wanted = when (feature) {
            com.finals.lr.domain.model.BotMode.NEW -> setOf("NEW", "JADWAL")
            com.finals.lr.domain.model.BotMode.REROLL -> setOf("REROLL")
            else -> emptySet()
        }
        val out = StringBuilder()
        var currentTag: String? = null
        for (line in logText.lineSequence()) {
            val tag = LINE_TAG.matchEntire(line)?.groupValues?.get(1)
            if (tag != null) currentTag = tag
            if (currentTag in wanted) out.append(line).append('\n')
        }
        return redactSecrets(out.toString())
    }

    fun splitByFeature(logText: String): Pair<String, String> =
        filterByFeature(logText, com.finals.lr.domain.model.BotMode.NEW) to
            filterByFeature(logText, com.finals.lr.domain.model.BotMode.REROLL)

    /** Sensor nilai rahasia di teks bebas (token/password/Bearer/pref). */
    fun redactSecrets(text: String): String = text
        .replace(Regex("""(?i)(authorization\s*:\s*bearer\s+)\S+"""), "$1<rahasia>")
        .replace(Regex("""(?i)\b(token|password|passwd|secret|credential|api[_-]?key|bearer)\s*[=:]\s*\S+"""), "$1=<rahasia>")
        .replace(Regex("""(?i)_LINE_COCOS_PREF_KEY[^\s]*"""), "<rahasia>")

    /** settings.txt dari pasangan kunci=nilai; kunci rahasia dibuang, duplikat: nilai terakhir menang. */
    fun settingsText(entries: List<Pair<String, String>>): String = buildString {
        appendLine("# FinalsLR settings (tanpa token/kredensial/isi profil)")
        val deduped = linkedMapOf<String, String>()
        for ((key, value) in entries) {
            if (SECRET_KEY.containsMatchIn(key)) continue
            deduped[key] = redactSecrets(value.replace('\n', ' '))
        }
        for ((key, value) in deduped) append(key).append('=').appendLine(value)
    }


    /** Ringkasan run dari log: summary/start/stop/gagal + hitungan kunci. */
    fun summaryText(logText: String): String {
        val lines = logText.lineSequence().toList()
        fun count(needle: String) = lines.count { it.contains(needle) }
        return buildString {
            appendLine("# Ringkasan run FinalsLR (dari bot.log)")
            appendLine("popupDiverifikasiHilang=${count("popup-terverifikasi-hilang")}")
            appendLine("popupDitutup=${count("tutup-popup")}")
            appendLine("claimTerverifikasi=${count("claim-terverifikasi")}")
            appendLine("tanpaTiket=${count("tanpa_tiket")}")
            appendLine("popupTimeout=${count("POPUP_DISMISS_TIMEOUT") + count("POPUP_CLOSE_FAILED")}")
            appendLine()
            appendLine("## Run terakhir (start/stop/summary/gagal)")
            lines.filter {
                it.contains("evt=summary") || it.contains("Start mode=") ||
                    it.contains("Stop mode=") || it.contains("Gagal profil=") ||
                    it.contains("Putaran diakhiri") || it.contains("Dibatalkan mode=")
            }.takeLast(60).forEach { appendLine(it) }
        }
    }

    /** Error terakhir + stacktrace ringkas, disanitasi dari token panjang. */
    fun errorsText(logText: String): String {
        val out = mutableListOf<String>()
        var inError = false
        for (line in logText.lineSequence()) {
            when {
                line.contains(" E/") -> { inError = true; out += sanitize(line) }
                inError && line.startsWith("    at ") -> out += sanitize(line)
                else -> inError = false
            }
        }
        return buildString {
            appendLine("# Error terakhir FinalsLR (disanitasi)")
            if (out.isEmpty()) appendLine("(tidak ada error tercatat)")
            out.takeLast(200).forEach { appendLine(it) }
        }
    }

    private fun sanitize(line: String): String =
        line.replace(Regex("[A-Za-z0-9_\\-]{40,}"), "<dipotong>")

    /**
     * `log-rapi.txt` (v0.7.19): header ringkasan di atas, lalu semua baris
     * kronologis dalam format mudah dibaca manusia. Urutan asli log tidak
     * di-sort ulang; tiap baris lewat [ReadableLog.readableLine], lalu
     * heartbeat berurutan digabung [ReadableLog.collapseHeartbeats].
     * Entri lama (applog/script-log/new-log/reroll-log/settings/summary/
     * errors) tidak berubah isinya.
     */
    fun readableText(logText: String): String {
        val lines = logText.lineSequence().filter { it.isNotBlank() }.toList()
        val stamp = Regex("""^(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2})""")
        val stampOf: (String) -> String? = { stamp.find(it)?.groupValues?.get(1) }
        val starts = lines.filter { it.contains("Start mode=") }
        val accounts = starts.mapNotNull {
            Regex("profil=([^\\s]+)").find(it)?.groupValues?.get(1)
        }.distinct()
        // Ringkasan terakhir per fitur dari evt=summary.
        val lastSummary = linkedMapOf<String, String>()
        for (line in lines) {
            if (!line.contains("evt=summary")) continue
            val mode = Regex("mode=([^\\s]+)").find(line)?.groupValues?.get(1) ?: continue
            val done = Regex("done=\\[([^\\]]*)\\]").find(line)?.groupValues?.get(1)
                ?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() && it != "-" }
                ?: emptyList()
            val failed = Regex("failed=([^\\s]+)").find(line)?.groupValues?.get(1)
                ?.takeIf { it != "-" }
            val reason = Regex("reason=([^\\s]+)").find(line)?.groupValues?.get(1)
            lastSummary[mode] = ReadableLog.formatSummaryReadable(mode, done, failed, reason)
        }
        val startTs = starts.firstOrNull()?.let(stampOf)
        val endTs = lines.mapNotNull(stampOf).lastOrNull()
        val duration = durationText(startTs, endTs)
        return buildString {
            appendLine("# Log Rapi FinalsLR")
            if (startTs != null && endTs != null) {
                appendLine("Run: $startTs s.d. $endTs")
            } else {
                appendLine("Run: (tidak ada Start tercatat)")
            }
            appendLine("Akun: ${if (accounts.isEmpty()) "-" else accounts.joinToString(", ")}")
            for (mode in listOf("NEW", "REROLL")) {
                appendLine("$mode: ${lastSummary[mode] ?: "(belum ada ringkasan)"}")
            }
            appendLine("Durasi: ${duration ?: "tidak diketahui"}")
            appendLine(
                "Popup ditutup: ${lines.count { it.contains("tutup-popup") }} | " +
                    "Klaim terverifikasi: ${lines.count { it.contains("claim-terverifikasi") }}",
            )
            appendLine()
            val readable = ReadableLog.collapseHeartbeats(lines.map { ReadableLog.readableLine(it) })
            readable.forEach { appendLine(it) }
        }
    }

    private fun durationText(startTs: String?, endTs: String?): String? {
        if (startTs == null || endTs == null) return null
        return runCatching {
            val format = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
            val start = format.parse(startTs)?.time ?: return null
            val end = format.parse(endTs)?.time ?: return null
            val seconds = ((end - start) / 1000).coerceAtLeast(0)
            when {
                seconds >= 3600 -> "${seconds / 3600}j ${(seconds % 3600) / 60}m"
                seconds >= 60 -> "${seconds / 60}m ${seconds % 60}d"
                else -> "${seconds}d"
            }
        }.getOrNull()
    }

    /** Skor match terbaik terakhir per template dari evidence/rule di log. */
    fun bestScores(logText: String): Map<String, Float> {
        val best = linkedMapOf<String, Float>()
        val patterns = listOf(
            Regex("""evidence=([a-z0-9_]+):([0-9.]+)"""),
            Regex("""Rule ([a-z0-9_]+) .*skor=([0-9.]+)"""),
        )
        for (line in logText.lineSequence()) {
            for (pattern in patterns) {
                val match = pattern.find(line) ?: continue
                val score = match.groupValues[2].toFloatOrNull() ?: continue
                val id = match.groupValues[1]
                if (score > (best[id] ?: 0f)) best[id] = score
            }
        }
        return best
    }

    fun zipBytes(
        logText: String,
        settings: List<Pair<String, String>>,
        extraTextEntries: Map<String, String> = emptyMap(),
        binaryEntries: Map<String, ByteArray> = emptyMap(),
    ): ByteArray {
        val split = split(logText)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun entry(name: String, text: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(redactSecrets(text).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            entry(APPLOG_ENTRY, split.applog)
            entry(SCRIPT_LOG_ENTRY, split.scriptLog)
            entry(NEW_LOG_ENTRY, filterByFeature(logText, com.finals.lr.domain.model.BotMode.NEW))
            entry(REROLL_LOG_ENTRY, filterByFeature(logText, com.finals.lr.domain.model.BotMode.REROLL))
            entry(SETTINGS_ENTRY, settingsText(settings))
            entry(SUMMARY_ENTRY, summaryText(logText))
            entry(ERRORS_ENTRY, errorsText(logText))
            entry(READABLE_ENTRY, readableText(logText))
            for ((name, text) in extraTextEntries) entry(name, text)
            for ((name, bytes) in binaryEntries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
