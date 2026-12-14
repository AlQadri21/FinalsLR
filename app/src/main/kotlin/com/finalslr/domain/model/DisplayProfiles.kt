package com.finals.lr.domain.model

import kotlin.math.roundToInt

/**
 * Profil layar FinalsLR.
 *
 * Profil utama (default, HP James): 2340x1080 landscape / 1080x2340
 * portrait (aspek 13:6). Semua template, ROI, geometri, dan titik tap
 * dikalibrasi di koordinat kanonik ini dan TIDAK berubah oleh dukungan
 * emulator.
 *
 * Profil tambahan emulator laptop James (v0.7.22): 1280x720 landscape /
 * 720x1280 portrait, 240 dpi (aspek 16:9). Pendekatan yang dipilih:
 * frame emulator di-stretch anisotropik ke kanvas kanonik HP sebelum
 * diproses, sehingga seluruh logika/template/ROI lama jalan apa
 * adanya; tap/swipe dipetakan balik ke koordinat emulator di
 * RootInputController. Alternatif profil kedua dengan template
 * turunan ditolak: menggandakan 52 template + rules/geometri dan
 * membuka peluang regresi di jalur HP, padahal skor template hasil
 * roundtrip 2340->1280x720->2340 terukur nyaris sama
 * (tools/measure_emulator_720p.py).
 *
 * Risiko yang tetap ada dan belum terkalibrasi: layout asli game di
 * aspek 16:9 bisa berbeda dari stretch 13:6 (UI menempel tepi), jadi
 * profil emulator ditandai belum terkalibrasi sampai ada screenshot
 * emulator asli dari James. Frame ukuran lain tetap tidak diskalakan
 * agar tidak ada tap yang meleset diam-diam.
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

    /** Emulator laptop James: 720x1280 portrait, 240 dpi. */
    const val EMULATOR_PORTRAIT_WIDTH = 720
    const val EMULATOR_PORTRAIT_HEIGHT = 1280
    const val EMULATOR_LANDSCAPE_WIDTH = 1280
    const val EMULATOR_LANDSCAPE_HEIGHT = 720
    const val EMULATOR_DENSITY_DPI = 240
    const val EMULATOR_PORTRAIT_PROFILE = "720x1280"
    const val EMULATOR_LANDSCAPE_PROFILE = "1280x720"
    const val EMULATOR_LABEL = "1280×720 emulator 240dpi (belum terkalibrasi)"

    /**
     * Ukuran kanvas kanonik untuk frame [width]x[height], atau null
     * bila ukurannya bukan profil yang dikenal sehingga tidak aman
     * diskalakan.
     */
    fun targetSize(width: Int, height: Int): Pair<Int, Int>? =
        mappingForDeviceFrame(width, height)?.let {
            it.canonicalWidth to it.canonicalHeight
        }

    fun isTargetSize(width: Int, height: Int): Boolean =
        (width == PORTRAIT_WIDTH && height == PORTRAIT_HEIGHT) ||
            (width == LANDSCAPE_WIDTH && height == LANDSCAPE_HEIGHT)

    fun isEmulatorSize(width: Int, height: Int): Boolean =
        (width == EMULATOR_PORTRAIT_WIDTH && height == EMULATOR_PORTRAIT_HEIGHT) ||
            (width == EMULATOR_LANDSCAPE_WIDTH && height == EMULATOR_LANDSCAPE_HEIGHT)

    /**
     * Pemetaan frame perangkat [width]x[height] ke kanvas kanonik, atau
     * null bila ukuran tidak dikenal. HP persis = identity. Emulator
     * persis 1280x720/720x1280 = stretch ke kanvas HP. Frame aspek
     * 13:6 ukuran lain tetap dinormalisasi seperti sebelumnya, kini
     * dengan pemetaan tap balik yang benar.
     */
    fun mappingForDeviceFrame(width: Int, height: Int): DisplayMapping? {
        if (width <= 0 || height <= 0) return null
        return when {
            width == LANDSCAPE_WIDTH && height == LANDSCAPE_HEIGHT ->
                DisplayMapping(width, height, LANDSCAPE_WIDTH, LANDSCAPE_HEIGHT, LANDSCAPE_PROFILE, false)
            width == PORTRAIT_WIDTH && height == PORTRAIT_HEIGHT ->
                DisplayMapping(width, height, PORTRAIT_WIDTH, PORTRAIT_HEIGHT, PORTRAIT_PROFILE, false)
            width == EMULATOR_LANDSCAPE_WIDTH && height == EMULATOR_LANDSCAPE_HEIGHT ->
                DisplayMapping(width, height, LANDSCAPE_WIDTH, LANDSCAPE_HEIGHT, EMULATOR_LANDSCAPE_PROFILE, true)
            width == EMULATOR_PORTRAIT_WIDTH && height == EMULATOR_PORTRAIT_HEIGHT ->
                DisplayMapping(width, height, PORTRAIT_WIDTH, PORTRAIT_HEIGHT, EMULATOR_PORTRAIT_PROFILE, true)
            width * 6 == height * 13 ->
                DisplayMapping(width, height, LANDSCAPE_WIDTH, LANDSCAPE_HEIGHT, "${width}x$height", false)
            width * 13 == height * 6 ->
                DisplayMapping(width, height, PORTRAIT_WIDTH, PORTRAIT_HEIGHT, "${width}x$height", false)
            else -> null
        }
    }

    /** Pemetaan identity kanonik untuk orientasi [canonicalWidth]x[canonicalHeight]. */
    fun identityMapping(canonicalWidth: Int, canonicalHeight: Int): DisplayMapping =
        DisplayMapping(
            deviceWidth = canonicalWidth,
            deviceHeight = canonicalHeight,
            canonicalWidth = canonicalWidth,
            canonicalHeight = canonicalHeight,
            profileName = "${canonicalWidth}x$canonicalHeight",
            isEmulator = false,
        )
}

/**
 * Satu pemetaan perangkat <-> kanvas kanonik. Semua logika bot bekerja
 * di koordinat kanonik; hanya capture (masuk) dan input (keluar) yang
 * melewati pemetaan ini.
 */
data class DisplayMapping(
    val deviceWidth: Int,
    val deviceHeight: Int,
    val canonicalWidth: Int,
    val canonicalHeight: Int,
    val profileName: String,
    val isEmulator: Boolean,
) {
    val isIdentity: Boolean
        get() = deviceWidth == canonicalWidth && deviceHeight == canonicalHeight

    val isLandscape: Boolean get() = canonicalWidth > canonicalHeight

    fun canonicalToDevice(point: ScreenPoint): ScreenPoint {
        if (isIdentity) return point
        return ScreenPoint(
            x = (point.x.toDouble() * deviceWidth / canonicalWidth)
                .roundToInt().coerceIn(0, deviceWidth - 1),
            y = (point.y.toDouble() * deviceHeight / canonicalHeight)
                .roundToInt().coerceIn(0, deviceHeight - 1),
        )
    }

    fun deviceToCanonical(point: ScreenPoint): ScreenPoint {
        if (isIdentity) return point
        return ScreenPoint(
            x = (point.x.toDouble() * canonicalWidth / deviceWidth)
                .roundToInt().coerceIn(0, canonicalWidth - 1),
            y = (point.y.toDouble() * canonicalHeight / deviceHeight)
                .roundToInt().coerceIn(0, canonicalHeight - 1),
        )
    }
}

/**
 * Profil layar aktif yang terdeteksi dari frame capture terakhir.
 * Default HP identity; berubah hanya bila frame emulator (atau frame
 * 13:6 ukuran lain) benar-benar terlihat, dan kembali ke HP bila
 * frame HP terlihat lagi. Dipakai input controller untuk memetakan
 * tap balik dan overlay occlusion untuk memetakan region perangkat ke
 * koordinat kanonik.
 */
object ActiveDisplayMapping {
    @Volatile
    private var landscape: DisplayMapping =
        DisplayProfiles.identityMapping(
            DisplayProfiles.LANDSCAPE_WIDTH,
            DisplayProfiles.LANDSCAPE_HEIGHT,
        )

    @Volatile
    private var portrait: DisplayMapping =
        DisplayProfiles.identityMapping(
            DisplayProfiles.PORTRAIT_WIDTH,
            DisplayProfiles.PORTRAIT_HEIGHT,
        )

    @Volatile
    private var lastObserved: DisplayMapping = landscape

    /**
     * Catat frame perangkat yang baru ditangkap. Mengembalikan
     * pemetaannya, atau null bila ukuran tidak dikenal (profil aktif
     * tidak diubah).
     */
    fun observeFrame(width: Int, height: Int): DisplayMapping? {
        val mapping = DisplayProfiles.mappingForDeviceFrame(width, height)
            ?: return null
        if (mapping.isLandscape) {
            landscape = mapping
            // Orientasi seberang mengikuti profil yang sama supaya tap
            // Terms portrait benar sebelum frame portrait pertama.
            portrait = counterpartOf(mapping)
        } else {
            portrait = mapping
            landscape = counterpartOf(mapping)
        }
        lastObserved = mapping
        return mapping
    }

    /** Pemetaan untuk tap dalam koordinat kanonik [canonicalWidth]x[canonicalHeight]. */
    fun mappingForCanonical(canonicalWidth: Int, canonicalHeight: Int): DisplayMapping =
        if (canonicalWidth > canonicalHeight) landscape else portrait

    /** Pemetaan frame terakhir yang terlihat (untuk region overlay). */
    fun current(): DisplayMapping = lastObserved

    fun isEmulatorActive(): Boolean = lastObserved.isEmulator

    /** Nama profil aktif untuk log, mis. "2340x1080" atau "1280x720". */
    fun activeProfileName(): String = lastObserved.profileName

    fun reset() {
        landscape = DisplayProfiles.identityMapping(
            DisplayProfiles.LANDSCAPE_WIDTH,
            DisplayProfiles.LANDSCAPE_HEIGHT,
        )
        portrait = DisplayProfiles.identityMapping(
            DisplayProfiles.PORTRAIT_WIDTH,
            DisplayProfiles.PORTRAIT_HEIGHT,
        )
        lastObserved = landscape
    }

    private fun counterpartOf(mapping: DisplayMapping): DisplayMapping =
        if (mapping.isEmulator) {
            if (mapping.isLandscape) {
                DisplayProfiles.mappingForDeviceFrame(
                    DisplayProfiles.EMULATOR_PORTRAIT_WIDTH,
                    DisplayProfiles.EMULATOR_PORTRAIT_HEIGHT,
                )!!
            } else {
                DisplayProfiles.mappingForDeviceFrame(
                    DisplayProfiles.EMULATOR_LANDSCAPE_WIDTH,
                    DisplayProfiles.EMULATOR_LANDSCAPE_HEIGHT,
                )!!
            }
        } else if (mapping.isLandscape) {
            DisplayProfiles.identityMapping(
                DisplayProfiles.PORTRAIT_WIDTH,
                DisplayProfiles.PORTRAIT_HEIGHT,
            )
        } else {
            DisplayProfiles.identityMapping(
                DisplayProfiles.LANDSCAPE_WIDTH,
                DisplayProfiles.LANDSCAPE_HEIGHT,
            )
        }
}
