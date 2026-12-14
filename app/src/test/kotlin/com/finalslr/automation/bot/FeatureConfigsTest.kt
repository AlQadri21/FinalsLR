package com.finals.lr.automation.bot

import com.finals.lr.domain.model.BotMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Test-first v0.7.18: config NEW dan REROLL terpisah, tersimpan lokal,
 * migrasi dari nilai lama tanpa reset diam-diam, tidak saling membaca.
 */
class FeatureConfigsTest {

    @Test
    fun newConfigDefaultsMatchApprovedDesign() {
        val cfg = NewConfig()
        assertTrue(cfg.checkedAccountIds.isEmpty())
        assertTrue(cfg.claim7d)
        assertTrue(cfg.claimGiftBox)
        assertTrue(cfg.closePopupOneByOne)
        assertTrue(cfg.verifyPopupClosed)
        assertEquals(3, cfg.maxPopupCloseAttempts)
        assertTrue(cfg.skipDoneToday)
        assertEquals(7, cfg.scheduleHour)
        assertEquals(0, cfg.scheduleMinute)
        assertTrue(cfg.scheduleEnabled)
    }

    @Test
    fun rerollFeatureConfigDefaultsMatchApprovedDesign() {
        val cfg = RerollFeatureConfig(targets = listOf("izuku", "katsuki", "shoto"))
        assertEquals(20, cfg.maxAttempts)
        assertEquals(PullMode.MULTI, cfg.pullMode)
        assertEquals("/sdcard/BackupLR", cfg.backupFolder)
        assertTrue(cfg.backupNonTarget)
        assertTrue(cfg.requireVpn)
        assertTrue(cfg.resetSession)
    }

    @Test
    fun newConfigRoundTripsThroughStore() {
        val backing = mutableMapOf<String, String?>()
        val store = NewConfigStore(
            read = { backing[NewConfigStore.KEY] },
            write = { backing[NewConfigStore.KEY] = it },
        )
        val saved = NewConfig(
            checkedAccountIds = listOf("akun-b", "akun-a"),
            claim7d = false,
            claimGiftBox = true,
            scheduleHour = 6,
            scheduleMinute = 30,
        )
        store.save(saved)
        val loaded = store.load()
        assertEquals(listOf("akun-b", "akun-a"), loaded.checkedAccountIds)
        assertFalse(loaded.claim7d)
        assertTrue(loaded.claimGiftBox)
        assertEquals(6, loaded.scheduleHour)
        assertEquals(30, loaded.scheduleMinute)
        assertTrue(store.isCustomized())
    }

    @Test
    fun rerollFeatureConfigRoundTripsThroughStore() {
        val backing = mutableMapOf<String, String?>()
        val store = RerollFeatureConfigStore(
            read = { backing[RerollFeatureConfigStore.KEY] },
            write = { backing[RerollFeatureConfigStore.KEY] = it },
        )
        val saved = RerollFeatureConfig(
            targets = listOf("Izuku Midoriya", "shoto"),
            maxAttempts = 5,
            pullMode = PullMode.SATUAN,
            backupFolder = "/sdcard/BackupLR-test",
        )
        store.save(saved)
        val loaded = store.load(listOf("izuku"))
        assertEquals(listOf("Izuku Midoriya", "shoto"), loaded.targets)
        assertEquals(5, loaded.maxAttempts)
        assertEquals(PullMode.SATUAN, loaded.pullMode)
        assertEquals("/sdcard/BackupLR-test", loaded.backupFolder)
    }

    @Test
    fun storesFallBackToDefaultsWhenNeverSaved() {
        val empty = NewConfigStore(read = { null }, write = {})
        assertEquals(NewConfig(), empty.load())
        assertFalse(empty.isCustomized())
        val rerollEmpty = RerollFeatureConfigStore(read = { null }, write = {})
        assertEquals(listOf("izuku", "katsuki", "shoto"), rerollEmpty.load().targets)
    }

    @Test
    fun corruptStoredConfigFallsBackToDefaultsInsteadOfCrashing() {
        val store = NewConfigStore(read = { "claim7d=maybe\nscheduleHour=abc\nmaxPopupCloseAttempts=-9" }, write = {})
        val loaded = store.load()
        assertTrue(loaded.claim7d)
        assertEquals(7, loaded.scheduleHour)
        assertEquals(3, loaded.maxPopupCloseAttempts)
    }

    @Test
    fun newConfigMigratesFromLegacyAutoBotConfig() {
        val legacy = AutoBotConfig(
            mode = BotMode.NEW,
            dontShowTodayEnabled = false,
            claimSevenDay = false,
            claimGiftBox = true,
        )
        val migrated = NewConfig.migrateFrom(legacy, checkedAccountIds = listOf("akun-1"))
        assertEquals(listOf("akun-1"), migrated.checkedAccountIds)
        assertFalse(migrated.claim7d)
        assertTrue(migrated.claimGiftBox)
        assertFalse(migrated.closePopupOneByOne)
    }

    @Test
    fun rerollFeatureConfigMigratesFromHardcodedEngineConfigAndOldTargets() {
        val legacyEngine = RerollConfig(
            maxAttempts = 20,
            requireVpn = true,
            continueAfterTargetFound = true,
            backupNonTargetAccounts = false,
        )
        val migrated = RerollFeatureConfig.migrateFrom(legacyEngine, targets = listOf("shoto"))
        assertEquals(listOf("shoto"), migrated.targets)
        assertEquals(20, migrated.maxAttempts)
        assertTrue(migrated.requireVpn)
        assertFalse(migrated.backupNonTarget)
        assertTrue(migrated.resetSession)
    }

    @Test
    fun maxAttemptsIsClampedToSaneRange() {
        assertEquals(1, RerollFeatureConfig(targets = listOf("izuku"), maxAttempts = 0).maxAttemptsClamped)
        assertEquals(100, RerollFeatureConfig(targets = listOf("izuku"), maxAttempts = 999).maxAttemptsClamped)
        assertEquals(1, RerollFeatureConfig(targets = listOf("izuku"), maxAttempts = 0).let {
            RerollFeatureConfigStore.decode(RerollFeatureConfigStore.encode(it)).maxAttemptsClamped
        })
    }

    @Test
    fun emptyStateHelpersNameTheMissingThing() {
        assertTrue(NewConfig().emptyStateMessage().contains("Belum ada akun yang dicentang"))
        assertTrue(RerollFeatureConfig(targets = emptyList()).emptyStateMessage().contains("Target reroll masih kosong"))
        assertFalse(RerollFeatureConfig(targets = listOf("izuku")).emptyStateMessage().contains("kosong"))
    }

    @Test
    fun configsDoNotShareStorageKeys() {
        assertFalse(NewConfigStore.KEY == RerollFeatureConfigStore.KEY)
    }
}
