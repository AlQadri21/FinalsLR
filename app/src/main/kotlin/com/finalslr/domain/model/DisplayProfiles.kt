package com.finals.lr.domain.model

/**
 * Satu-satunya profil layar FinalsLR: device James, 2340x1080 landscape /
 * 1080x2340 portrait (aspek 13:6).
 *
 * Semua fitur (bot NEW, RerollEngine, template, OCR, kalibrasi, overlay, tap)
 * bekerja di koordinat ini. Frame tangkapan dengan aspek sama tetapi ukuran
 * lain dinormalisasi ke ukuran ini sebelum diproses; frame aspek lain tidak
 * diskalakan agar tidak ada tap yang meleset diam-diam.
 */
object DisplayProfiles {
    const val PORTRAIT_WIDTH = 1080
    const val PORTRAIT_HEIGHT = 2340
    const val LANDSCAPE_WIDTH = 2340
    const val LANDSCAPE_HEIGHT = 1080

    const val PORTRAIT_PROFILE = "1080x2340"
    const val LANDSCAPE_PROFILE = "2340x1080"
    const val PORTRAIT_LABEL = "1080×2340"
    const val LANDSCAPE_LABEL = "2340×1080"

    /**
     * Ukuran target untuk frame [width]x[height], atau null bila aspeknya
     * bukan 13:6 sehingga tidak aman diskalakan.
     */
    fun targetSize(width: Int, height: Int): Pair<Int, Int>? {
        if (width <= 0 || height <= 0) return null
        return when {
            width * 13 == height * 6 -> PORTRAIT_WIDTH to PORTRAIT_HEIGHT
            width * 6 == height * 13 -> LANDSCAPE_WIDTH to LANDSCAPE_HEIGHT
            else -> null
        }
    }

    fun isTargetSize(width: Int, height: Int): Boolean =
        (width == PORTRAIT_WIDTH && height == PORTRAIT_HEIGHT) ||
            (width == LANDSCAPE_WIDTH && height == LANDSCAPE_HEIGHT)
}
