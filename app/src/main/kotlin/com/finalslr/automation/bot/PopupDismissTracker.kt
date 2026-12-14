package com.finals.lr.automation.bot

import android.graphics.Bitmap

/**
 * Kesadaran popup NEW: popup yang sama tidak boleh di-loop.
 *
 * Identitas popup = template penutup/OK + posisi kasar + sidik isi banner
 * (hash kasar area tengah frame). Banner event berikutnya yang memakai tombol
 * tutup dan checkbox yang sama persis tetap terbedakan dari isi bannernya,
 * sedangkan popup yang sama yang belum tertutup dikenali sebagai popup sama:
 * checkbox don't-show tidak ditekan lagi (tekan kedua = toggle lepas) dan
 * percobaan tutup dibatasi, lalu gagal dengan alasan jelas.
 */
class PopupDismissTracker(
    private val maxCloseAttemptsPerPopup: Int = MAX_CLOSE_ATTEMPTS,
) {
    enum class Observation { NO_POPUP, NEW_POPUP, SAME_POPUP, POPUP_CLEARED }

    var currentSignature: String? = null
        private set
    var clearedCount: Int = 0
        private set
    var closeAttemptsForCurrent: Int = 0
        private set

    private var checkboxCheckedForCurrent = false
    private var closeAttemptedForCurrent = false

    fun observe(signature: String?): Observation {
        if (signature == null) {
            val hadPopup = currentSignature != null
            if (hadPopup && closeAttemptedForCurrent) clearedCount++
            currentSignature = null
            checkboxCheckedForCurrent = false
            closeAttemptedForCurrent = false
            closeAttemptsForCurrent = 0
            return if (hadPopup) Observation.POPUP_CLEARED else Observation.NO_POPUP
        }
        if (signature == currentSignature) return Observation.SAME_POPUP
        val hadPopup = currentSignature != null
        if (hadPopup && closeAttemptedForCurrent) clearedCount++
        currentSignature = signature
        checkboxCheckedForCurrent = false
        closeAttemptedForCurrent = false
        closeAttemptsForCurrent = 0
        return Observation.NEW_POPUP
    }

    /** Checkbox hanya dicek/ditekan sekali untuk popup yang sama. */
    fun shouldCheckCheckbox(signature: String): Boolean =
        signature == currentSignature && !checkboxCheckedForCurrent

    fun markCheckboxChecked(signature: String) {
        if (signature == currentSignature) checkboxCheckedForCurrent = true
    }

    /** True bila popup sama sudah ditutup berkali-kali tapi tidak hilang. */
    fun closeStuck(signature: String): Boolean =
        signature == currentSignature && closeAttemptsForCurrent >= maxCloseAttemptsPerPopup

    fun markCloseAttempt(signature: String): Int {
        if (signature == currentSignature) {
            closeAttemptedForCurrent = true
            closeAttemptsForCurrent++
        }
        return closeAttemptsForCurrent
    }

    companion object {
        const val MAX_CLOSE_ATTEMPTS = 3

        fun signature(templateId: String, centerX: Int, centerY: Int, frame: Bitmap): String =
            "$templateId@${centerX / 64},${centerY / 64}#${bannerHash(frame).toString(16)}"

        /**
         * Hash kasar isi banner: sampel grid area tengah frame, warna
         * dikuantisasi 2 bit/kanal. Area checkbox bawah dan tombol tutup
         * pojok kanan-atas sengaja di luar sampel agar centang/tutup tidak
         * mengubah identitas popup.
         */
        fun bannerHash(frame: Bitmap): Int {
            val width = runCatching { frame.width }.getOrDefault(0)
            val height = runCatching { frame.height }.getOrDefault(0)
            if (width <= 0 || height <= 0) return 0
            var hash = -375076303 // FNV-1a offset basis (signed)
            val cols = 12
            val rows = 8
            for (row in 0 until rows) {
                val y = (height * (0.15f + 0.55f * row / (rows - 1))).toInt()
                    .coerceIn(0, height - 1)
                for (col in 0 until cols) {
                    val x = (width * (0.25f + 0.50f * col / (cols - 1))).toInt()
                        .coerceIn(0, width - 1)
                    val pixel = runCatching { frame.getPixel(x, y) }.getOrDefault(0)
                    val quantized = ((pixel shr 22) and 0x3) or
                        ((pixel shr 12) and 0xC) or
                        ((pixel shr 2) and 0x30)
                    hash = (hash xor quantized) * 16777619
                }
            }
            return hash
        }
    }
}
