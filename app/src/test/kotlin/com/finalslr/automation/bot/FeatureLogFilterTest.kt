package com.finals.lr.automation.bot

import com.finals.lr.domain.model.BotMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * Test-first v0.7.18: log terpisah per fitur (tag NEW/REROLL), filter di
 * layar Log, dan Download Log Keseluruhan tetap berisi keduanya sebagai
 * file terpisah tanpa merusak entri lama.
 */
class FeatureLogFilterTest {
    private val sampleLog = """
        2026-12-11 01:00:00.000 I/OVERLAY: Overlay ON
        2026-12-11 01:00:01.000 I/BOT: Start mode=NEW profil=akun-1
        2026-12-11 01:00:02.000 I/NEW: evt=decision goal=popup screen=POPUP action=tutup-popup-x
        2026-12-11 01:00:03.000 I/REROLL: Percobaan 3/20 kartu=Shoto Todoroki
        2026-12-11 01:00:04.000 I/JADWAL: Batch jadwal ditolak: mode=REROLL bukan NEW
        2026-12-11 01:00:05.000 E/REROLL: Error tak terduga
            at com.example.Foo.bar(Foo.kt:1)
        2026-12-11 01:00:06.000 I/NEW: claim-terverifikasi giftbox=CLAIMED_VERIFIED
    """.trimIndent()

    @Test
    fun filterNewKeepsOnlyNewLines() {
        val text = LogExport.filterByFeature(sampleLog, BotMode.NEW)
        assertTrue(text.contains("evt=decision"))
        assertTrue(text.contains("claim-terverifikasi"))
        assertTrue(text.contains("Batch jadwal ditolak"))
        assertFalse(text.contains("Percobaan 3/20"))
        assertFalse(text.contains("Error tak terduga"))
        assertFalse(text.contains("Overlay ON"))
    }

    @Test
    fun filterRerollKeepsOnlyRerollLinesPlusContinuation() {
        val text = LogExport.filterByFeature(sampleLog, BotMode.REROLL)
        assertTrue(text.contains("Percobaan 3/20"))
        assertTrue(text.contains("Error tak terduga"))
        assertTrue(text.contains("at com.example.Foo.bar"))
        assertFalse(text.contains("evt=decision"))
        assertFalse(text.contains("claim-terverifikasi"))
        assertFalse(text.contains("Batch jadwal"))
    }

    @Test
    fun splitByFeatureCoversBothWithoutOverlap() {
        val (newLog, rerollLog) = LogExport.splitByFeature(sampleLog)
        assertTrue(newLog.contains("evt=decision"))
        assertTrue(rerollLog.contains("Percobaan 3/20"))
        assertFalse(newLog.contains("Percobaan 3/20"))
        assertFalse(rerollLog.contains("evt=decision"))
    }

    @Test
    fun zipStillContainsLegacyEntriesAndAddsPerFeatureLogs() {
        val bytes = LogExport.zipBytes(sampleLog, listOf("appVersionName" to "0.7.18"))
        val entries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entries[entry.name] = zip.readAllBytes().toString(Charsets.UTF_8)
                entry = zip.nextEntry
            }
        }
        assertTrue(entries.containsKey(LogExport.APPLOG_ENTRY))
        assertTrue(entries.containsKey(LogExport.SCRIPT_LOG_ENTRY))
        assertTrue(entries.containsKey(LogExport.SETTINGS_ENTRY))
        assertTrue(entries.containsKey(LogExport.NEW_LOG_ENTRY))
        assertTrue(entries.containsKey(LogExport.REROLL_LOG_ENTRY))
        assertTrue(entries.getValue(LogExport.NEW_LOG_ENTRY).contains("evt=decision"))
        assertFalse(entries.getValue(LogExport.NEW_LOG_ENTRY).contains("Percobaan 3/20"))
        assertTrue(entries.getValue(LogExport.REROLL_LOG_ENTRY).contains("Percobaan 3/20"))
        assertFalse(entries.getValue(LogExport.REROLL_LOG_ENTRY).contains("evt=decision"))
    }
}
