package com.finals.lr.automation.bot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupDismissTrackerTest {
    @Test
    fun samePopupCheckboxCheckedOnceAndCloseAttemptsBounded() {
        val tracker = PopupDismissTracker()
        val sig = "tutup_popup@30,1#abc"
        assertEquals(
            PopupDismissTracker.Observation.NEW_POPUP,
            tracker.observe(sig),
        )
        assertTrue(tracker.shouldCheckCheckbox(sig))
        tracker.markCheckboxChecked(sig)
        assertFalse(tracker.shouldCheckCheckbox(sig))

        repeat(3) { attempt ->
            assertEquals(attempt + 1, tracker.markCloseAttempt(sig))
            assertEquals(
                PopupDismissTracker.Observation.SAME_POPUP,
                tracker.observe(sig),
            )
            // Popup sama: checkbox tidak boleh ditekan lagi (toggle lepas).
            assertFalse(tracker.shouldCheckCheckbox(sig))
        }
        assertTrue(tracker.closeStuck(sig))
    }

    @Test
    fun clearedPopupThenIdenticalPopupIsNewAgain() {
        val tracker = PopupDismissTracker()
        val sig = "tutup_popup@30,1#abc"
        tracker.observe(sig)
        tracker.markCheckboxChecked(sig)
        tracker.markCloseAttempt(sig)
        assertEquals(
            PopupDismissTracker.Observation.POPUP_CLEARED,
            tracker.observe(null),
        )
        assertEquals(1, tracker.clearedCount)
        assertEquals(
            PopupDismissTracker.Observation.NEW_POPUP,
            tracker.observe(sig),
        )
        assertTrue(tracker.shouldCheckCheckbox(sig))
        assertEquals(0, tracker.closeAttemptsForCurrent)
    }

    @Test
    fun differentBannerWithSameCloseButtonIsNewPopup() {
        val tracker = PopupDismissTracker()
        val first = "tutup_popup@30,1#aaa"
        val second = "tutup_popup@30,1#bbb"
        tracker.observe(first)
        tracker.markCheckboxChecked(first)
        tracker.markCloseAttempt(first)
        assertEquals(
            PopupDismissTracker.Observation.NEW_POPUP,
            tracker.observe(second),
        )
        assertEquals(1, tracker.clearedCount)
        assertTrue(tracker.shouldCheckCheckbox(second))
    }
}
