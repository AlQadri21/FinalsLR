package com.finals.lr.domain

import com.finals.lr.domain.model.ActiveDisplayMapping
import com.finals.lr.domain.model.DisplayProfiles
import com.finals.lr.domain.model.ScreenPoint
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayMappingTest {
    @After
    fun resetActive() {
        ActiveDisplayMapping.reset()
    }

    @Test
    fun hpProfileIsIdentityRegression() {
        // Profil HP James tidak boleh berubah sama sekali oleh dukungan
        // emulator: frame, tap, dan koordinat persis v0.7.21.
        val landscape = DisplayProfiles.mappingForDeviceFrame(2340, 1080)!!
        assertTrue(landscape.isIdentity)
        assertFalse(landscape.isEmulator)
        assertEquals(ScreenPoint(1964, 76), landscape.canonicalToDevice(ScreenPoint(1964, 76)))
        assertEquals(ScreenPoint(499, 994), landscape.deviceToCanonical(ScreenPoint(499, 994)))

        val portrait = DisplayProfiles.mappingForDeviceFrame(1080, 2340)!!
        assertTrue(portrait.isIdentity)
        assertEquals(ScreenPoint(1002, 414), portrait.canonicalToDevice(ScreenPoint(1002, 414)))
        assertEquals(2340 to 1080, DisplayProfiles.targetSize(2340, 1080))
        assertEquals(1080 to 2340, DisplayProfiles.targetSize(1080, 2340))
    }

    @Test
    fun emulator720pMapsToCanonicalCanvasAndBack() {
        val landscape = DisplayProfiles.mappingForDeviceFrame(1280, 720)!!
        assertTrue(landscape.isEmulator)
        assertFalse(landscape.isIdentity)
        assertEquals(2340, landscape.canonicalWidth)
        assertEquals(1080, landscape.canonicalHeight)
        assertEquals(1280 to 720, landscape.deviceWidth to landscape.deviceHeight)
        // Sudut dan tengah harus bolak-balik dengan benar.
        assertEquals(ScreenPoint(0, 0), landscape.canonicalToDevice(ScreenPoint(0, 0)))
        assertEquals(ScreenPoint(1279, 719), landscape.canonicalToDevice(ScreenPoint(2339, 1079)))
        assertEquals(ScreenPoint(640, 360), landscape.canonicalToDevice(ScreenPoint(1170, 540)))
        assertEquals(ScreenPoint(1170, 540), landscape.deviceToCanonical(ScreenPoint(640, 360)))
        // Titik tetap pack (Gift Box 1778,922 kanonik) jatuh di emulator.
        val gift = landscape.canonicalToDevice(ScreenPoint(1778, 922))
        assertTrue(gift.x in 0 until 1280 && gift.y in 0 until 720)

        val portrait = DisplayProfiles.mappingForDeviceFrame(720, 1280)!!
        assertTrue(portrait.isEmulator)
        assertEquals(1080 to 2340, portrait.canonicalWidth to portrait.canonicalHeight)
        assertEquals(ScreenPoint(360, 640), portrait.canonicalToDevice(ScreenPoint(540, 1170)))
        assertEquals(2340 to 1080, DisplayProfiles.targetSize(1280, 720))
        assertEquals(1080 to 2340, DisplayProfiles.targetSize(720, 1280))
    }

    @Test
    fun unsupportedSizesStayRejected() {
        // 16:9 lain bukan profil emulator James; jangan diskalakan diam-diam.
        assertNull(DisplayProfiles.mappingForDeviceFrame(1920, 1080))
        assertNull(DisplayProfiles.mappingForDeviceFrame(1080, 1920))
        assertNull(DisplayProfiles.targetSize(1920, 1080))
        assertNull(DisplayProfiles.mappingForDeviceFrame(0, 720))
    }

    @Test
    fun activeMappingDetectsEmulatorAndDefaultsToHp() {
        // Default sebelum frame apa pun: HP identity.
        assertTrue(ActiveDisplayMapping.mappingForCanonical(2340, 1080).isIdentity)
        assertFalse(ActiveDisplayMapping.isEmulatorActive())

        val first = ActiveDisplayMapping.observeFrame(1280, 720)
        assertTrue(first!!.isEmulator)
        assertTrue(ActiveDisplayMapping.isEmulatorActive())
        // Orientasi portrait diturunkan dari profil yang sama (Terms).
        val portrait = ActiveDisplayMapping.mappingForCanonical(1080, 2340)
        assertEquals(720 to 1280, portrait.deviceWidth to portrait.deviceHeight)

        // Frame HP sesudahnya mengembalikan profil HP.
        ActiveDisplayMapping.observeFrame(2340, 1080)
        assertFalse(ActiveDisplayMapping.isEmulatorActive())
        assertTrue(ActiveDisplayMapping.mappingForCanonical(2340, 1080).isIdentity)
    }
}
