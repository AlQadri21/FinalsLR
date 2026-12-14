package com.finals.lr.domain

import com.finals.lr.domain.model.DisplayProfiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayProfilesTest {
    @Test
    fun targetIsJamesDevice2340x1080InBothOrientations() {
        assertEquals(1080 to 2340, DisplayProfiles.targetSize(1080, 2340))
        assertEquals(2340 to 1080, DisplayProfiles.targetSize(2340, 1080))
        assertTrue(DisplayProfiles.isTargetSize(1080, 2340))
        assertTrue(DisplayProfiles.isTargetSize(2340, 1080))
        assertEquals("1080x2340", DisplayProfiles.PORTRAIT_PROFILE)
        assertEquals("2340x1080", DisplayProfiles.LANDSCAPE_PROFILE)
    }

    @Test
    fun sameAspect13x6FramesNormalizeToDeviceSize() {
        assertEquals(1080 to 2340, DisplayProfiles.targetSize(540, 1170))
        assertEquals(2340 to 1080, DisplayProfiles.targetSize(1170, 540))
        assertEquals(2340 to 1080, DisplayProfiles.targetSize(1560, 720))
    }

    @Test
    fun otherAspectFramesAreNotScaled() {
        // Profil lama 16:9 tidak lagi dinormalisasi.
        assertNull(DisplayProfiles.targetSize(1080, 1920))
        assertNull(DisplayProfiles.targetSize(1920, 1080))
        // 720x1280 kini profil emulator James (v0.7.22), dinormalisasi
        // ke kanvas kanonik; 16:9 lain tetap ditolak.
        assertEquals(1080 to 2340, DisplayProfiles.targetSize(720, 1280))
        assertEquals(2340 to 1080, DisplayProfiles.targetSize(1280, 720))
        assertFalse(DisplayProfiles.isTargetSize(1920, 1080))
        assertNull(DisplayProfiles.targetSize(0, 2340))
        assertNull(DisplayProfiles.targetSize(2340, 0))
    }
}
