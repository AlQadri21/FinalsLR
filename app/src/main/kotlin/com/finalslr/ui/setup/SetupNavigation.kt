package com.finals.lr.ui.setup

enum class MainTab {
    PROFIL,
    KONTROL,
    LAINNYA,
}

/**
 * Navigasi setup. Tab Kontrol adalah SATU halaman scroll (pola PGTools:
 * satu panel kontrol berisi Mode > Task > Pengaturan), bukan tab fitur
 * terpisah Overlay/Auto Bot/Jadwal/Kalibrasi.
 */
data class SetupNavState(
    val mainTab: MainTab = MainTab.KONTROL,
)

object SetupNavigation {
    fun centerActionShowsStart(mainTab: MainTab): Boolean = mainTab == MainTab.KONTROL
}
