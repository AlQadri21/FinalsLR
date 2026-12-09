package com.finals.lr.domain

import com.finals.lr.domain.model.AccountLevelMark
import com.finals.lr.domain.model.BotMode
import com.finals.lr.domain.model.BotModePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BotModePolicyTest {
    @Test
    fun newAndRerollAreRunnableMidAndProgresFailClosed() {
        assertTrue(BotMode.NEW.runnable)
        assertFalse(BotMode.MID.runnable)
        assertFalse(BotMode.PROGRES.runnable)
        assertTrue(BotMode.REROLL.runnable)
        assertEquals(
            "MID_TASK_LIST_NOT_CONFIGURED",
            BotModePolicy.evaluate(BotMode.MID, AccountLevelMark.NOT_YELLOW).errorCode,
        )
        assertEquals(
            "PROGRES_FLOW_NOT_CALIBRATED",
            BotModePolicy.evaluate(BotMode.PROGRES, AccountLevelMark.NOT_YELLOW).errorCode,
        )
        assertTrue(BotModePolicy.evaluate(BotMode.REROLL, AccountLevelMark.NOT_YELLOW).allowed)
        assertEquals(
            "YELLOW_ACCOUNT_RESTRICTED",
            BotModePolicy.evaluate(BotMode.REROLL, AccountLevelMark.YELLOW).errorCode,
        )
    }

    @Test
    fun yellowAccountOnlyAllowedOnNewAndUnknownIsNeverGuessed() {
        assertTrue(BotModePolicy.evaluate(BotMode.NEW, AccountLevelMark.YELLOW).allowed)
        assertTrue(BotModePolicy.evaluate(BotMode.NEW, AccountLevelMark.NOT_YELLOW).allowed)
        val unknown = BotModePolicy.evaluate(BotMode.NEW, AccountLevelMark.UNKNOWN)
        assertFalse(unknown.allowed)
        assertEquals("ACCOUNT_LEVEL_UNKNOWN", unknown.errorCode)
    }

    @Test
    fun modeRulesKeepMidNonBattleAndWithoutLevelUp() {
        assertFalse(BotMode.MID.allowsBattle)
        assertFalse(BotMode.MID.allowsLevelUp)
        assertTrue(BotMode.MID.requiresServerDaySchedule)
        assertTrue(BotMode.PROGRES.allowsBattle)
        assertTrue(BotMode.PROGRES.allowsLevelUp)
    }

    @Test
    fun configValueParsingDefaultsToNewAndRejectsUnknown() {
        assertEquals(BotMode.NEW, BotMode.fromConfigValue(null))
        assertEquals(BotMode.NEW, BotMode.fromConfigValue("  "))
        assertEquals(BotMode.MID, BotMode.fromConfigValue(" mid "))
        assertNull(BotMode.fromConfigValue("daily"))
    }
}
