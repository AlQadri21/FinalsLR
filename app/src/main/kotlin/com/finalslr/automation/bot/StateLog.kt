package com.finals.lr.automation.bot

/**
 * Format log state terstruktur satu baris, konsisten NEW/REROLL, mudah
 * dibaca manusia dan di-grep (key=value). BotLog menambahkan timestamp+tag.
 *
 * Contoh:
 * evt=decision mode=NEW goal=login screen=LOGIN_GUEST pending=[login,popup]
 *   action=tekan-guest-login evidence=login_guest:0.91 transition=TITLE->LOGIN_GUEST
 *
 * Aturan: catat perubahan state, keputusan, heartbeat idle, dan ringkasan
 * akhir — bukan tiap frame. Jangan pernah memasukkan isi profil/kredensial.
 */
object StateLog {
    fun format(
        event: String,
        mode: String,
        goal: String?,
        screen: String,
        pending: List<String>,
        action: String,
        result: String? = null,
        evidence: String? = null,
        transition: String? = null,
    ): String = buildString {
        append("evt=").append(clean(event))
        append(" mode=").append(clean(mode))
        append(" goal=").append(clean(goal ?: "selesai"))
        append(" screen=").append(clean(screen))
        append(" pending=[").append(pending.joinToString(",") { clean(it) }).append(']')
        append(" action=").append(clean(action))
        result?.let { append(" result=").append(clean(it)) }
        evidence?.let { append(" evidence=").append(clean(it)) }
        transition?.let { append(" transition=").append(clean(it)) }
    }

    fun summary(mode: String, done: List<String>, failed: String?, reason: String?): String =
        buildString {
            append("evt=summary mode=").append(clean(mode))
            append(" done=[").append(done.joinToString(",") { clean(it) }).append(']')
            append(" failed=").append(clean(failed ?: "-"))
            reason?.let { append(" reason=").append(clean(it)) }
        }

    /**
     * Versi mudah dibaca dari [format] (v0.7.19): `Login | Tekan Guest Login
     * | OK | login_guest 0.82 [evt=decision mode=NEW goal=login
     * screen=LOGIN_GUEST action=tekan-guest-login]`. Bracket di belakang
     * menjaga baris tetap bisa di-grep/di-parse; [format] lama tidak berubah.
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
    ): String = ReadableLog.formatReadable(
        event = event,
        mode = mode,
        goal = goal,
        screen = screen,
        pending = pending,
        action = action,
        result = result,
        evidence = evidence,
        transition = transition,
    ) + " [evt=${clean(event)} mode=${clean(mode)} goal=${clean(goal ?: "selesai")} " +
        "screen=${clean(screen)} action=${clean(action)}]"

    /** Versi mudah dibaca dari [summary], dengan bracket evt=summary. */
    fun summaryReadable(mode: String, done: List<String>, failed: String?, reason: String?): String =
        ReadableLog.formatSummaryReadable(mode, done, failed, reason) +
            " [evt=summary mode=${clean(mode)}]"

    private fun clean(value: String): String =
        value.trim().replace(Regex("\\s+"), "_").ifEmpty { "-" }
}
