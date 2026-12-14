package com.finals.lr.automation.bot

import java.util.Locale

/**
 * Format log yang mudah dibaca manusia (v0.7.19).
 *
 * Pure Kotlin, tanpa Android: mengubah satu baris `StateLog` yang padat
 * (`evt=decision mode=NEW goal=login ... pending=[...] action=...`) menjadi
 * bentuk ringkas `Tahap | Aksi | Hasil | bukti`.
 *
 * Aturan:
 * - Tahap dari goal, label Indonesia (Login, Popup, Lobby, 7D, ...).
 * - Aksi slug diubah jadi kata manusia (`tekan-guest-login` ->
 *   `Tekan Guest Login`).
 * - Hasil: OK / Gagal: KODE / info. Tidak ada `pending=[...]` di output.
 * - Evidence `template:0.968` -> `template 0.97` (2 desimal); semua skor
 *   0.0 -> `tidak ada bukti lobby`.
 * - Heartbeat (`idle-*`) -> `Tahap | Menunggu | idle Nx | bukti ...`;
 *   penggabungan heartbeat berurutan ada di [collapseHeartbeats].
 * - Tidak pernah memasukkan isi profil/kredensial: baris yang mengandung
 *   kata kunci rahasia disensor sebelum diproses.
 */
object ReadableLog {

    private val STAGE_LABELS = mapOf(
        "login" to "Login",
        "popup" to "Popup",
        "lobby" to "Lobby",
        "7d" to "7D",
        "tiket" to "Tiket",
        "gift-box" to "Gift Box",
        "giftbox" to "Gift Box",
        "claim" to "Klaim",
        "ganti-akun" to "Ganti Akun",
        "reset" to "Reset",
        "tutorial" to "Tutorial",
        "stage" to "Stage",
        "gacha" to "Gacha",
        "cek-team" to "Cek Team",
        "backup" to "Backup",
        "selesai" to "Selesai",
        "berhenti" to "Berhenti",
    )

    private val ACTION_LABELS = mapOf(
        "tekan-guest-login" to "Tekan Guest Login",
        "buka-7d" to "Buka 7D",
        "tutup-popup-x" to "Tutup Popup",
        "tutup-popup" to "Tutup Popup",
        "popup-terverifikasi-hilang" to "Popup Terverifikasi Hilang",
        "centang-dont-show" to "Centang Don't Show",
        "centang-dont-show-today" to "Centang Don't Show Today",
        "buka-gift-box" to "Buka Gift Box",
        "buka-giftbox" to "Buka Gift Box",
        "claim-terverifikasi" to "Klaim Terverifikasi",
        "lobby-terverifikasi" to "Lobby Terverifikasi",
        "tiket-7d-terverifikasi" to "Tiket 7D Terverifikasi",
        "giftbox-accept-all" to "Terima Semua Gift Box",
        "ganti-akun" to "Ganti Akun",
        "stop-keseluruhan" to "Stop Keseluruhan",
        "fail-closed" to "Fail Closed",
        "lobby-tidak-terdeteksi" to "Lobby Tidak Terdeteksi",
        "terms-overlay-sembunyi" to "Terms Overlay Sembunyi",
        "terms-overlay-muncul" to "Terms Overlay Muncul",
        "giftbox-kosong-sudah-claim" to "Gift Box Kosong Sudah Claim",
        "giftbox-sisa-claim-manual" to "Gift Box Sisa Claim Manual",
        "giftbox-selesai" to "Gift Box Selesai",
    )

    private val SCREEN_LABELS = mapOf(
        "LOGIN_GUEST" to "Login",
        "TITLE" to "Judul",
        "TITLE_LOADING" to "Judul",
        "POPUP" to "Popup",
        "HOME_LOBBY" to "Lobby",
        "EVENT_7D" to "7D",
        "GIFT_BOX" to "Gift Box",
        "GACHA" to "Gacha",
        "BATTLE_STAGE" to "Stage",
        "TEAM" to "Team",
        "SHOP" to "Toko",
        "TERMS" to "Terms",
        "UNKNOWN" to "Tidak Dikenal",
        "-" to "-",
    )

    private val TAP_PREFIXES = listOf(
        "tekan", "tutup", "buka", "centang", "klaim", "tap",
        "ambil", "pilih", "setuju", "terima", "giftbox",
    )
    private val ERROR_CODE = Regex("[A-Z][A-Z0-9]*(_[A-Z0-9]+)+")
    private val ERROR_HINTS = listOf(
        "TIMEOUT", "FAILED", "FAIL", "ERROR", "UNVERIFIED", "NOT_FOUND",
        "REJECTED", "ABORT", "EXPIRED", "MISSING", "EMPTY", "DENIED",
        "BLOCKED", "NOT_DETECTED", "CLOSE_FAILED",
    )
    private val SCORE = Regex("([A-Za-z0-9_]+):([0-9]*\\.?[0-9]+)")
    private val KV = Regex("([A-Za-z]+)=([^\\s]+)")
    private val LINE_PREFIX =
        Regex("^(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3} [A-Z]/[A-Z]+: )(.*)$")
    private val SECRET_TOKEN = Regex(
        "(?i)[\\w./-]*(_LINE_COCOS_PREF_KEY\\.xml|password|passwd|secret|credential|pref_key|api[_-]?key|authorization|token)[\\w./=-]*",
    )
    private val HEARTBEAT_LINE = Regex(
        "^(\\d{4}-\\d{2}-\\d{2} )?(\\d{2}:\\d{2}:\\d{2})(?:\\.\\d{3})? [A-Z]/([A-Z]+): (.+?) \\| Menunggu \\| idle (\\d+)x(?: \\| (.*))?$",
    )

    fun stageLabel(goal: String?): String {
        if (goal.isNullOrBlank()) return "Selesai"
        return STAGE_LABELS[goal.trim().lowercase()] ?: humanizeSlug(goal)
    }

    fun humanizeAction(action: String): String {
        val key = action.trim().lowercase()
        ACTION_LABELS[key]?.let { return it }
        return humanizeSlug(action)
    }

    /** `tekan-guest-login` -> `Tekan Guest Login`; `7d` tetap `7D`. */
    fun humanizeSlug(slug: String): String =
        slug.trim().split('-', '_').filter { it.isNotEmpty() }.joinToString(" ") { word ->
            when (word.lowercase()) {
                "7d" -> "7D"
                "dont" -> "Don't"
                "giftbox" -> "Gift Box"
                else -> word.lowercase().replaceFirstChar { it.uppercaseChar() }
            }
        }.ifEmpty { "-" }

    fun humanizeScreen(screen: String): String {
        val key = screen.trim().uppercase()
        SCREEN_LABELS[key]?.let { return it }
        return screen.trim().split('_', '-').filter { it.isNotEmpty() }.joinToString(" ") { word ->
            when (word.lowercase()) {
                "7d" -> "7D"
                "giftbox" -> "Gift Box"
                else -> word.lowercase().replaceFirstChar { it.uppercaseChar() }
            }
        }.ifEmpty { "-" }
    }

    /** `TITLE->LOGIN_GUEST` -> `Judul -> Login`. */
    fun humanizeTransition(transition: String): String =
        transition.split("->").joinToString(" -> ") { humanizeScreen(it) }

    private fun isTapAction(action: String): Boolean {
        val lower = action.lowercase()
        if (lower.contains("terverifikasi")) return true
        if (lower == "ganti-akun") return true
        return TAP_PREFIXES.any { lower == it || lower.startsWith("$it-") || lower.startsWith("${it}_") }
    }

    private fun isHeartbeat(event: String, action: String): Boolean =
        event == "heartbeat" || action == "idle" ||
            action.startsWith("idle-") || action.startsWith("idle_")

    /** Hasil -> `OK`, `Gagal: KODE`, atau info kata manusia. */
    fun classifyResult(result: String?, action: String): String {
        if (result.isNullOrBlank()) return if (isTapAction(action)) "OK" else "-"
        val lower = result.lowercase()
        val isOk = lower.contains("terverifikasi") ||
            lower.contains("sudah-di-claim") || lower.contains("sudah_di_claim") ||
            lower.contains("berhasil") || lower.contains("selesai") ||
            lower == "ok" || lower.startsWith("ok ") || lower.contains("=ok") ||
            (lower.contains("verified") && !lower.contains("unverified")) ||
            (lower.contains("claimed") && !lower.contains("unclaimed"))
        if (isOk) return "OK"
        val code = ERROR_CODE.find(result)?.value
        if (code != null && (ERROR_HINTS.any { code.contains(it) } ||
                lower.contains("failed") || lower.contains("gagal") ||
                lower.contains("timeout"))
        ) {
            return "Gagal: $code"
        }
        if (lower.contains("failed") || lower.contains("gagal") || lower.contains("timeout")) {
            return if (code != null) "Gagal: $code" else "Gagal"
        }
        return humanizeInfo(result)
    }

    private fun humanizeInfo(result: String): String {
        // Nilai key=value / kode huruf besar dipertahankan apa adanya.
        if (result.contains('=') || result.matches(Regex("[A-Z0-9_]+"))) return result
        return result.replace('-', ' ').replace('_', ' ')
            .replaceFirstChar { it.uppercaseChar() }
    }

    /** `login_guest:0.968` -> `login_guest 0.97`; semua 0.0 -> `tidak ada bukti lobby`. */
    fun formatEvidence(evidence: String?): String? {
        if (evidence.isNullOrBlank()) return null
        val scores = SCORE.findAll(evidence).toList()
        if (scores.isEmpty()) return evidence.replace('_', ' ')
        if (scores.all { it.groupValues[2].toFloatOrNull() == 0f }) {
            val names = scores.map { it.groupValues[1] }
            return if (names.any { it.contains("home") || it.contains("giftbox") || it.contains("gacha") }) {
                "tidak ada bukti lobby"
            } else {
                "tidak ada bukti"
            }
        }
        return scores.joinToString(", ") { match ->
            val score = match.groupValues[2].toFloatOrNull() ?: 0f
            "${match.groupValues[1].trimStart('_')} ${"%.2f".format(Locale.US, score)}"
        }
    }

    private fun heartbeatCount(result: String?): Int {
        if (result.isNullOrBlank()) return 1
        Regex("idlePolls=(\\d+)").find(result)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        Regex("polls=(\\d+)").find(result)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        return 1
    }

    /**
     * Contoh: `Login | Tekan Guest Login | OK | login_guest 0.82`.
     * [pending] diterima demi kompatibilitas pemanggil, tapi sengaja tidak
     * ditampilkan — tahap saat ini sudah diwakili [goal].
     */
    fun formatReadable(
        event: String,
        mode: String,
        goal: String?,
        screen: String,
        pending: List<String>,
        action: String,
        result: String? = null,
        evidence: String? = null,
        transition: String? = null,
    ): String {
        val stage = stageLabel(goal)
        val readableAction = humanizeAction(action)
        val readableEvidence = formatEvidence(evidence)
        val transitionPart = transition
            ?.takeIf { it.isNotBlank() && event != "transition" }
            ?.let { humanizeTransition(it) + " | " }
            ?: ""
        if (isHeartbeat(event, action)) {
            val count = heartbeatCount(result)
            val evidencePart = readableEvidence?.let { " | $it" } ?: ""
            return "$transitionPart$stage | Menunggu | idle ${count}x$evidencePart"
        }
        val resultPart = classifyResult(result, action)
        val evidencePart = readableEvidence?.let { " | $it" } ?: ""
        return "$transitionPart$stage | $readableAction | $resultPart$evidencePart"
    }

    /**
     * Contoh gagal: `Ringkasan NEW | Selesai: login, popup | Gagal: gift-box
     * (GIFTBOX_OPEN_TIMEOUT)`; sukses: `Ringkasan NEW | Selesai: semua tahap`.
     */
    fun formatSummaryReadable(
        mode: String,
        done: List<String>,
        failed: String?,
        reason: String?,
    ): String {
        val failedClean = failed?.trim().orEmpty()
        val reasonClean = reason?.trim().orEmpty()
        val isSuccess = (failedClean.isEmpty() || failedClean == "-") &&
            (reasonClean.isEmpty() || reasonClean == "-" || reasonClean == "selesai")
        if (isSuccess) return "Ringkasan $mode | Selesai: semua tahap"
        val donePart = if (done.isEmpty()) "-" else done.joinToString(", ")
        val failedPart = failedClean.ifEmpty { "-" }
        val reasonPart =
            if (reasonClean.isNotEmpty() && reasonClean != "-" &&
                reasonClean != failedClean && reasonClean != "selesai"
            ) {
                " ($reasonClean)"
            } else {
                ""
            }
        return "Ringkasan $mode | Selesai: $donePart | Gagal: $failedPart$reasonPart"
    }

    /** Sensor token/kredensial/nama file profil dari satu baris log. */
    fun redactSecrets(line: String): String {
        if (!SECRET_TOKEN.containsMatchIn(line)) return line
        return SECRET_TOKEN.replace(line, "<rahasia>")
    }

    /**
     * Konversi satu baris bot.log lama ke baris rapi. Timestamp + level/tag
     * dipertahankan di depan. Baris non-evt (Start mode=, State=, Tap (...),
     * Template match=) dipertahankan apa adanya — kecuali disensor bila
     * mengandung rahasia. Baris lanjutan (stacktrace) juga dipertahankan.
     */
    fun readableLine(line: String): String {
        val redacted = redactSecrets(line)
        val prefixMatch = LINE_PREFIX.matchEntire(redacted) ?: return redacted
        val prefix = prefixMatch.groupValues[1]
        val body = prefixMatch.groupValues[2]
        if (!body.contains("evt=")) return redacted
        val fields = KV.findAll(body).associate { it.groupValues[1] to it.groupValues[2] }
        val event = fields["evt"] ?: return redacted
        val mode = fields["mode"] ?: ""
        return when (event) {
            "summary" -> {
                val done = fields["done"]
                    ?.removeSurrounding("[", "]")
                    ?.split(",")
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() && it != "-" }
                    ?: emptyList()
                val failed = fields["failed"]?.takeIf { it != "-" }
                val reason = fields["reason"]
                prefix + formatSummaryReadable(mode, done, failed, reason)
            }
            "transition" -> {
                val action = fields["action"] ?: return redacted
                val transition = fields["transition"]
                val readable = formatReadable(
                    event = event,
                    mode = mode,
                    goal = fields["goal"],
                    screen = fields["screen"] ?: "-",
                    pending = emptyList(),
                    action = action,
                    result = fields["result"],
                    evidence = fields["evidence"],
                    transition = null,
                )
                val transitionPart = transition?.let { humanizeTransition(it) + " | " } ?: ""
                prefix + transitionPart + readable
            }
            else -> {
                val action = fields["action"] ?: return redacted
                val leading = body.substringBefore("evt=").trim()
                val readable = formatReadable(
                    event = event,
                    mode = mode,
                    goal = fields["goal"],
                    screen = fields["screen"] ?: "-",
                    pending = emptyList(),
                    action = action,
                    result = fields["result"],
                    evidence = fields["evidence"],
                    transition = fields["transition"],
                )
                // Heartbeat REROLL membawa konteks di depan evt= ("Idle 12s
                // tanpa rule cocok ...") — pertahankan sebagai ekor info.
                val extra = if (event == "heartbeat" && leading.isNotEmpty()) " | $leading" else ""
                prefix + readable + extra
            }
        }
    }

    /**
     * Gabungkan heartbeat berurutan yang sama (mode + tahap sama) menjadi
     * satu baris: `06:15:28–06:16:09 NEW | Popup | Menunggu | idle 30x | ...`.
     * Jumlah poll dijumlahkan (dari `idle Nx` tiap baris); bukti diambil
     * dari baris terakhir. Heartbeat tunggal dibiarkan apa adanya.
     */
    fun collapseHeartbeats(lines: List<String>): List<String> {
        val out = mutableListOf<String>()
        var run = mutableListOf<Heartbeat>()
        fun flush() {
            if (run.isEmpty()) return
            if (run.size == 1) {
                out += run.single().raw
            } else {
                val first = run.first()
                val last = run.last()
                val total = run.sumOf { it.count }
                val evidence = last.evidence?.takeIf { it.isNotBlank() }
                    ?.let { " | $it" } ?: ""
                out += "${first.time}–${last.time} ${first.mode} | ${first.stage} | " +
                    "Menunggu | idle ${total}x$evidence"
            }
            run = mutableListOf()
        }
        for (line in lines) {
            val match = HEARTBEAT_LINE.matchEntire(line)
            if (match == null) {
                flush()
                out += line
                continue
            }
            val heartbeat = Heartbeat(
                time = match.groupValues[2],
                mode = match.groupValues[3],
                stage = match.groupValues[4].trim(),
                count = match.groupValues[5].toIntOrNull() ?: 1,
                evidence = match.groupValues.getOrNull(6),
                raw = line,
            )
            val current = run.lastOrNull()
            if (current != null && (current.mode != heartbeat.mode || current.stage != heartbeat.stage)) {
                flush()
            }
            run += heartbeat
        }
        flush()
        return out
    }

    private data class Heartbeat(
        val time: String,
        val mode: String,
        val stage: String,
        val count: Int,
        val evidence: String?,
        val raw: String,
    )
}
