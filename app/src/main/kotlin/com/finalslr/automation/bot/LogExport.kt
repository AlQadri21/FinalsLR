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
    const val DEVICE_ENTRY = "device.txt"
    const val TEMPLATES_ENTRY = "templates.txt"
    const val SUMMARY_ENTRY = "summary.txt"
    const val ERRORS_ENTRY = "errors.txt"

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

    /** settings.txt dari pasangan kunci=nilai; kunci berbau rahasia dibuang. */
    fun settingsText(entries: List<Pair<String, String>>): String = buildString {
        appendLine("# FinalsLR settings (tanpa token/kredensial/isi profil)")
        for ((key, value) in entries) {
            if (SECRET_KEY.containsMatchIn(key)) continue
            append(key).append('=').appendLine(value.replace('\n', ' '))
        }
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
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            entry(APPLOG_ENTRY, split.applog)
            entry(SCRIPT_LOG_ENTRY, split.scriptLog)
            entry(SETTINGS_ENTRY, settingsText(settings))
            entry(SUMMARY_ENTRY, summaryText(logText))
            entry(ERRORS_ENTRY, errorsText(logText))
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
