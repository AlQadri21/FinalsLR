package com.finals.lr.automation.bot

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Satu sumber kebenaran state bot berjalan, lintas jalur start:
 * overlay (NEW/REROLL), bot background, dan jadwal harian.
 * Tombol Start/Stop halaman Kontrol dan aksi Stop notifikasi membaca
 * state ini, bukan menebak dari UI masing-masing.
 *
 * Stop di sini menghentikan aktivitas bot saja. Overlay ON/OFF dan
 * keluar aplikasi tetap keputusan terpisah.
 */
object BotActivity {
    private val lock = Any()
    private val runningSources = mutableSetOf<String>()
    private val stopHandlers = mutableMapOf<String, () -> Unit>()

    private val mutableIsRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = mutableIsRunning.asStateFlow()

    /** Status aktif nyata untuk hub/overlay (bukan angka statis). */
    data class LiveStatus(
        val feature: com.finals.lr.domain.model.BotMode? = null,
        val stage: String? = null,
        val account: String? = null,
        val attempt: Int = 0,
        val maxAttempts: Int = 0,
        val doneToday: Int = 0,
        val totalToday: Int = 0,
        val lastCard: String? = null,
    )
    private val mutableLive = MutableStateFlow(LiveStatus())
    val live: StateFlow<LiveStatus> = mutableLive.asStateFlow()
    fun updateLive(transform: (LiveStatus) -> LiveStatus) { mutableLive.value = transform(mutableLive.value) }
    fun clearLive() { mutableLive.value = LiveStatus() }

    fun setRunning(source: String, running: Boolean) {
        synchronized(lock) {
            if (running) runningSources += source else runningSources -= source
            mutableIsRunning.value = runningSources.isNotEmpty()
        }
    }

    /**
     * Ambil gerbang jalan tunggal secara atomik (CAS di bawah lock yang sama).
     * Hanya satu sumber (overlay/jadwal) yang boleh memegang gerbang; sumber
     * yang sama pun tidak bisa mengambil dua kali. Pemanggil wajib
     * [release] di finally. Tidak ada penantian, jadi tidak ada deadlock.
     */
    fun tryAcquire(source: String): Boolean = synchronized(lock) {
        if (runningSources.isNotEmpty()) {
            false
        } else {
            runningSources += source
            mutableIsRunning.value = true
            true
        }
    }

    /** Lepas gerbang milik [source]; sumber lain tidak ikut terhapus. */
    fun release(source: String) {
        synchronized(lock) {
            runningSources -= source
            mutableIsRunning.value = runningSources.isNotEmpty()
        }
    }

    fun isRunningBy(source: String): Boolean = synchronized(lock) { source in runningSources }

    /** Fitur yang sedang memegang gerbang, bila sumbernya fitur (v0.7.18). */
    fun runningFeature(): com.finals.lr.domain.model.BotMode? = synchronized(lock) {
        runningSources.firstNotNullOfOrNull { FeatureRunGate.featureOf(it) }
    }

    /**
     * Alasan tertulis bila [feature] diminta sementara fitur lain jalan;
     * null bila fitur itu sendiri yang jalan atau tidak ada yang jalan.
     */
    fun lockedReasonFor(feature: com.finals.lr.domain.model.BotMode): String? {
        val running = runningFeature() ?: return null
        return if (running == feature) null else FeatureRunGate.lockedMessage(running, feature)
    }

    fun isRunningByOther(source: String): Boolean =
        synchronized(lock) { runningSources.any { it != source } }

    fun registerStopHandler(source: String, handler: () -> Unit) {
        synchronized(lock) { stopHandlers[source] = handler }
    }

    fun unregisterStopHandler(source: String) {
        synchronized(lock) {
            stopHandlers.remove(source)
            runningSources.remove(source)
            mutableIsRunning.value = runningSources.isNotEmpty()
        }
    }

    /** Minta semua jalur bot yang terdaftar berhenti. */
    fun requestStop(reason: String) {
        val handlers: List<Pair<String, () -> Unit>>
        val wasRunning: Boolean
        synchronized(lock) {
            handlers = stopHandlers.toList()
            wasRunning = runningSources.isNotEmpty()
        }
        BotLog.log(
            "BOT",
            StateLog.formatReadable(
                event = "stop",
                mode = "ALL",
                goal = "berhenti",
                screen = "-",
                pending = emptyList(),
                action = "stop-keseluruhan",
                result = if (wasRunning) "diminta" else "tidak-ada-bot-jalan",
                evidence = "sumber=$reason",
            ),
        )
        handlers.forEach { (_, handler) -> runCatching { handler() } }
    }

    internal fun clearForTest() {
        synchronized(lock) {
            runningSources.clear()
            stopHandlers.clear()
            mutableIsRunning.value = false
            mutableLive.value = LiveStatus()
        }
    }
}
