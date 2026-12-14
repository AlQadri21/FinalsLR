package com.finals.lr.ui.overlay

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicInteger

/**
 * Gerbang visibilitas overlay tunggal.
 *
 * Dua pola pakai, satu mekanisme (depth counter yang sama):
 * - [withOverlayHidden]: sembunyi sesaat untuk satu aksi (tap/capture
 *   yang menyentuh area overlay).
 * - [acquireHidden]/[releaseHidden]: tahan sembunyi sepanjang satu
 *   sesi layar, mis. Terms of Use — pola yang sudah dipakai
 *   PassiveTermsWatcher untuk seluruh sesi Terms-nya. Bot utama NEW
 *   dulu hanya menyembunyikan sesaat saat tap Terms lalu overlay
 *   muncul lagi selama settle/capture, sehingga menghalangi
 *   checkbox/Agree dan kedip tiap tap (laporan James 2026-12-13).
 *
 * Hide bersarang di dalam hold sesi tidak memunculkan overlay lagi;
 * overlay baru muncul saat depth kembali ke nol, jadi tidak flicker.
 */
object OverlayVisibilityGate {
    @Volatile
    private var setVisibleCallback: ((Boolean) -> Unit)? = null

    @Volatile
    private var obstructingCheck: () -> Boolean = { true }

    private val hideDepth = AtomicInteger(0)

    fun register(
        isObstructing: () -> Boolean = { true },
        callback: (Boolean) -> Unit,
    ) {
        // Register ulang tidak boleh membatalkan hold Terms yang aktif.
        obstructingCheck = isObstructing
        setVisibleCallback = callback
        if (hideDepth.get() > 0) callback(false)
    }

    fun unregister() {
        hideDepth.set(0)
        setVisibleCallback = null
        obstructingCheck = { true }
    }

    fun isHidden(): Boolean = setVisibleCallback != null && hideDepth.get() > 0

    /**
     * Tahan overlay sembunyi sampai [releaseHidden] dipanggil.
     * Mengembalikan false bila tidak ada overlay terdaftar (tidak ada
     * yang perlu disembunyikan); pemanggil wajib release hanya bila
     * hasilnya true.
     */
    suspend fun acquireHidden(): Boolean {
        val callback = setVisibleCallback ?: return false
        val depth = hideDepth.incrementAndGet()
        if (depth == 1) {
            callback(false)
            try {
                // Beri waktu window benar-benar hilang sebelum capture/tap.
                delay(45L)
            } catch (cancelled: CancellationException) {
                releaseHidden()
                throw cancelled
            }
        }
        return true
    }

    /** Lepas satu hold; overlay muncul lagi hanya saat depth nol. */
    fun releaseHidden() {
        val callback = setVisibleCallback ?: run {
            hideDepth.set(0)
            return
        }
        if (hideDepth.get() <= 0) return
        if (hideDepth.decrementAndGet() <= 0) {
            hideDepth.set(0)
            callback(true)
        }
    }

    suspend fun <T> withOverlayHidden(
        forceHide: Boolean = false,
        block: suspend () -> T,
    ): T {
        if (setVisibleCallback == null) return block()
        if (!forceHide && !obstructingCheck()) return block()
        if (!acquireHidden()) return block()
        return try {
            block()
        } finally {
            releaseHidden()
        }
    }
}
