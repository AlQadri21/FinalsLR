package com.finals.lr.ui

import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.BotMode
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.ui.overlay.FeatureOverlayState
import com.finals.lr.ui.overlay.OverlayState
import com.finals.lr.ui.overlay.featurePanelLines
import com.finals.lr.ui.overlay.featurePillText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Test-first v0.7.18: OverlayState membawa mode + field per fitur; pill dan
 * panel hanya menampilkan fitur aktif; fitur lain hanya pesan terkunci.
 */
class FeatureOverlayStateTest {

    private fun newState() = OverlayState(
        profileId = ProfileId("akun-1"),
        state = AutomationState.LOGIN_DAILY,
        queuePosition = 1,
        lastError = null,
        isRunning = true,
        isBotActive = true,
        featureMode = BotMode.NEW,
        newStage = "Lobby",
        activeAccount = "akun-1",
        doneToday = 3,
        totalToday = 12,
        claim7d = true,
        claimGiftBox = false,
    )

    private fun rerollState() = OverlayState(
        profileId = ProfileId("reroll"),
        state = AutomationState.CHECK_ROOT,
        queuePosition = 0,
        lastError = null,
        isRunning = true,
        isBotActive = true,
        featureMode = BotMode.REROLL,
        rerollStage = "Gacha",
        rerollAttempt = 3,
        rerollMaxAttempts = 20,
        rerollTargets = listOf("izuku", "katsuki", "shoto"),
        lastCard = "Shoto Todoroki",
        pullMode = "multi",
        backupFolder = "/sdcard/BackupLR",
    )

    @Test
    fun newPillShowsOnlyNewFields() {
        val pill = newState().featurePillText()
        assertTrue(pill.contains("NEW"))
        assertTrue(pill.contains("Lobby"))
        assertTrue(pill.contains("akun-1"))
        assertTrue(pill.contains("3/12"))
        assertFalse(pill.contains("REROLL"))
        assertFalse(pill.contains("Percobaan"))
        assertFalse(pill.contains("Gacha"))
    }

    @Test
    fun rerollPillShowsOnlyRerollFields() {
        val pill = rerollState().featurePillText()
        assertTrue(pill.contains("REROLL"))
        assertTrue(pill.contains("Gacha"))
        assertTrue(pill.contains("3/20"))
        assertTrue(pill.contains("Shoto Todoroki"))
        assertFalse(pill.contains("NEW"))
        assertFalse(pill.contains("Gift"))
        assertFalse(pill.contains("7D:"))
    }

    @Test
    fun newPanelLinesNeverContainRerollFields() {
        val lines = newState().featurePanelLines()
        assertTrue(lines.any { it.contains("7D") && it.contains("Aktif") })
        assertTrue(lines.any { it.contains("Gift Box") && it.contains("Mati") })
        assertTrue(lines.none { it.contains("Percobaan") || it.contains("Target") || it.contains("Pull") })
    }

    @Test
    fun rerollPanelLinesNeverContainNewFields() {
        val lines = rerollState().featurePanelLines()
        assertTrue(lines.any { it.contains("Target") && it.contains("izuku") })
        assertTrue(lines.any { it.contains("Pull") && it.contains("multi") })
        assertTrue(lines.any { it.contains("Backup") && it.contains("/sdcard/BackupLR") })
        assertTrue(lines.none { it.contains("7D") || it.contains("Gift Box") || it.contains("selesai hari ini") })
    }

    @Test
    fun idleStateHasNoFeatureLines() {
        val idle = OverlayState(
            profileId = null,
            state = AutomationState.CHECK_ROOT,
            queuePosition = 0,
            lastError = null,
        )
        assertTrue(idle.featurePanelLines().isEmpty())
        assertTrue(idle.featurePillText().contains("Siap"))
    }

    @Test
    fun lockedTextNamesRunningFeatureAndStage() {
        val text = FeatureOverlayState.lockedText(running = BotMode.NEW, runningStage = "Gift", requested = BotMode.REROLL)
        assertEquals("Terkunci — REROLL tidak bisa jalan karena NEW sedang berjalan (tahap Gift)", text)
    }

    @Test
    fun stageListsMatchApprovedDesign() {
        assertEquals(listOf("Login", "Popup", "Lobby", "7D", "Gift", "Klaim"), FeatureOverlayState.NEW_STAGES)
        assertEquals(
            listOf("Reset", "Login", "Stage", "7D", "Gacha", "Kartu", "Backup"),
            FeatureOverlayState.REROLL_STAGES,
        )
    }

    @Test
    fun newStageMappingFromAutomationState() {
        assertEquals("Login", FeatureOverlayState.newStageFor(AutomationState.WAIT_FOR_HOME))
        assertEquals("Popup", FeatureOverlayState.newStageFor(AutomationState.LOGIN_DAILY))
        assertEquals("Gift", FeatureOverlayState.newStageFor(AutomationState.OPEN_EVENT))
        assertEquals("Klaim", FeatureOverlayState.newStageFor(AutomationState.CLAIM_TASKS))
    }
}
