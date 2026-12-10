package com.finals.lr.automation.bot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

class LogExportTest {
    private val sampleLog = """
        2026-12-11 01:00:00.000 I/OVERLAY: Overlay ON
        2026-12-11 01:00:01.000 I/BOT: Start mode=NEW profil=Contoh-1
        2026-12-11 01:00:02.000 I/NEW: evt=decision goal=popup screen=POPUP action=tutup-popup-x
        2026-12-11 01:00:03.000 E/REROLL: Error tak terduga
            at com.example.Foo.bar(Foo.kt:1)
        2026-12-11 01:00:04.000 I/MODE: Mode bot dipilih lokal: NEW
        2026-12-11 01:00:05.000 I/LOG: Ekspor log keseluruhan (zip) dari menu Kontrol
    """.trimIndent()

    @Test
    fun splitSeparatesApplogAndScriptLog() {
        val split = LogExport.split(sampleLog)
        assertTrue(split.applog.contains("I/OVERLAY: Overlay ON"))
        assertTrue(split.applog.contains("I/MODE:"))
        assertTrue(split.applog.contains("I/LOG: Ekspor"))
        assertFalse(split.applog.contains("evt=decision"))
        assertTrue(split.scriptLog.contains("I/BOT: Start"))
        assertTrue(split.scriptLog.contains("evt=decision"))
        // Stacktrace mengikuti kategori baris sebelumnya (script).
        assertTrue(split.scriptLog.contains("at com.example.Foo.bar"))
        assertFalse(split.scriptLog.contains("Overlay ON"))
    }

    @Test
    fun settingsDropsSecretKeys() {
        val text = LogExport.settingsText(
            listOf(
                "appVersionName" to "0.7.9",
                "botMode" to "NEW",
                "updateToken" to "rahasia",
                "password" to "rahasia",
                "_LINE_COCOS_PREF_KEY.xml" to "rahasia",
            ),
        )
        assertTrue(text.contains("appVersionName=0.7.9"))
        assertTrue(text.contains("botMode=NEW"))
        assertFalse(text.contains("rahasia"))
    }

    @Test
    fun zipContainsApplogScriptLogAndSettings() {
        val bytes = LogExport.zipBytes(
            sampleLog,
            listOf("appVersionName" to "0.7.9", "botMode" to "NEW"),
        )
        val entries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entries[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                entry = zip.nextEntry
            }
        }
        assertEquals(
            setOf("applog.txt", "script-log.txt", "settings.txt", "summary.txt", "errors.txt"),
            entries.keys,
        )
        assertTrue(entries.getValue("applog.txt").contains("Overlay ON"))
        assertTrue(entries.getValue("script-log.txt").contains("evt=decision"))
        assertTrue(entries.getValue("settings.txt").contains("botMode=NEW"))
        assertTrue(entries.getValue("errors.txt").contains("Error tak terduga"))
    }

    @Test
    fun summaryAndBestScoresFromLog() {
        val log = sampleLog + "\n" +
            "2026-12-11 01:01:00.000 I/NEW: evt=decision action=popup-terverifikasi-hilang evidence=tutup_popup:0.968\n" +
            "2026-12-11 01:01:01.000 I/REROLL: Rule home_giftbox aksi=_open_giftbox match=true skor=0.969336\n" +
            "2026-12-11 01:01:02.000 I/NEW: evt=summary mode=NEW done=[login] failed=popup reason=POPUP_DISMISS_TIMEOUT"
        val summary = LogExport.summaryText(log)
        assertTrue(summary.contains("popupDiverifikasiHilang=1"))
        assertTrue(summary.contains("evt=summary"))
        val best = LogExport.bestScores(log)
        assertEquals(0.968f, best.getValue("tutup_popup"), 0.0001f)
        assertEquals(0.969336f, best.getValue("home_giftbox"), 0.0001f)
    }
}
