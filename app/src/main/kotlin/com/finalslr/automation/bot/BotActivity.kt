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

    fun setRunning(source: String, running: Boolean) {
        synchronized(lock) {
            if (running) runningSources += source else runningSources -= source
            mutableIsRunning.value = runningSources.isNotEmpty()
        }
    }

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
            StateLog.format(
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
        }
    }
}
