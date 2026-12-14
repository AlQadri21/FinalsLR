package com.finals.lr.ui

import com.finals.lr.ui.overlay.OverlayVisibilityGate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayVisibilityGateTest {
    @After
    fun tearDown() {
        OverlayVisibilityGate.unregister()
    }

    @Test
    fun doesNotToggleVisibilityWhenOverlayIsInSafeNonObstructingZone() = runBlocking {
        val visibilityEvents = mutableListOf<Boolean>()
        OverlayVisibilityGate.register(isObstructing = { false }) { visible ->
            visibilityEvents += visible
        }

        val value = OverlayVisibilityGate.withOverlayHidden { 42 }

        assertEquals(42, value)
        assertTrue(visibilityEvents.isEmpty())
    }

    @Test
    fun hidesAndRestoresVisibilityWhenOverlayObstructsScreenEvenOnFailure() = runBlocking {
        val visibilityEvents = mutableListOf<Boolean>()
        OverlayVisibilityGate.register(isObstructing = { true }) { visible ->
            visibilityEvents += visible
        }

        var failed = false
        try {
            OverlayVisibilityGate.withOverlayHidden<Unit> {
                throw IllegalStateException("capture error")
            }
        } catch (_: IllegalStateException) {
            failed = true
        }

        assertTrue(failed)
        assertEquals(listOf(false, true), visibilityEvents)
    }

    @Test
    fun sessionHoldKeepsOverlayHiddenAcrossNestedHidesUntilReleasedOnce() = runBlocking {
        // Sesi Terms: overlay harus hilang sepanjang sesi, bukan
        // hilang-muncul tiap tap (menghalangi + kedip). Hold sesi
        // menahan hide; hide bersarang di dalamnya tidak memunculkan
        // lagi, dan release ganda tidak memancarkan restore kedua.
        val visibilityEvents = mutableListOf<Boolean>()
        OverlayVisibilityGate.register(isObstructing = { false }) { visible ->
            visibilityEvents += visible
        }

        assertTrue(OverlayVisibilityGate.acquireHidden())
        assertTrue(OverlayVisibilityGate.isHidden())
        OverlayVisibilityGate.withOverlayHidden(forceHide = true) { }
        assertEquals(listOf(false), visibilityEvents)

        OverlayVisibilityGate.releaseHidden()
        assertFalse(OverlayVisibilityGate.isHidden())
        OverlayVisibilityGate.releaseHidden()
        assertEquals(listOf(false, true), visibilityEvents)
    }

    @Test
    fun nestedForceHideAndCaptureEmitsHideAndRestoreOnceEvenOutsideSafeZoneObsruction() = runBlocking {
        val visibilityEvents = mutableListOf<Boolean>()
        OverlayVisibilityGate.register(isObstructing = { false }) { visible ->
            visibilityEvents += visible
        }

        val result = OverlayVisibilityGate.withOverlayHidden(forceHide = true) {
            val inner1 = OverlayVisibilityGate.withOverlayHidden { 10 }
            val inner2 = OverlayVisibilityGate.withOverlayHidden(forceHide = true) { 32 }
            inner1 + inner2
        }

        assertEquals(42, result)
        assertEquals(listOf(false, true), visibilityEvents)
    }
}
