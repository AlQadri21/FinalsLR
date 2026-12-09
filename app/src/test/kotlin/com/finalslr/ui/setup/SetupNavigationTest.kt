package com.finals.lr.ui.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupNavigationTest {
    @Test
    fun defaultStateOpensKontrolAndOverlayTab() {
        val state = SetupNavState()
        assertEquals(MainTab.KONTROL, state.mainTab)
        assertEquals(FeatureTab.OVERLAY, state.featureTab)
    }

    @Test
    fun centerActionShowsStartOnlyWhenOnKontrolTab() {
        assertTrue(SetupNavigation.centerActionShowsStart(MainTab.KONTROL))
        assertFalse(SetupNavigation.centerActionShowsStart(MainTab.PROFIL))
        assertFalse(SetupNavigation.centerActionShowsStart(MainTab.LAINNYA))
    }

    @Test
    fun exposesFourDistinctFeatureTabsWithExpectedLabels() {
        assertEquals(
            listOf("Overlay", "Auto Bot", "Jadwal", "Kalibrasi"),
            FeatureTab.entries.map { it.label },
        )
    }
}
