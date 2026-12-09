package com.finals.lr.ui.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupNavigationTest {
    @Test
    fun defaultStateOpensKontrol() {
        assertEquals(MainTab.KONTROL, SetupNavState().mainTab)
    }

    @Test
    fun centerActionShowsStartOnlyWhenOnKontrolTab() {
        assertTrue(SetupNavigation.centerActionShowsStart(MainTab.KONTROL))
        assertFalse(SetupNavigation.centerActionShowsStart(MainTab.PROFIL))
        assertFalse(SetupNavigation.centerActionShowsStart(MainTab.LAINNYA))
    }
}
