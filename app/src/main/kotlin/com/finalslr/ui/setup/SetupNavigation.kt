package com.finals.lr.ui.setup

enum class MainTab {
    PROFIL,
    KONTROL,
    LAINNYA,
}

enum class FeatureTab(val label: String) {
    OVERLAY("Overlay"),
    AUTO_BOT("Auto Bot"),
    JADWAL("Jadwal"),
    KALIBRASI("Kalibrasi"),
}

data class SetupNavState(
    val mainTab: MainTab = MainTab.KONTROL,
    val featureTab: FeatureTab = FeatureTab.OVERLAY,
)

object SetupNavigation {
    fun centerActionShowsStart(mainTab: MainTab): Boolean = mainTab == MainTab.KONTROL
}
