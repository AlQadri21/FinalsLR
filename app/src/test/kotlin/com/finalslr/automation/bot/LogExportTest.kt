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
            setOf(
                "applog.txt", "script-log.txt", "settings.txt", "summary.txt", "errors.txt",
                "new-log.txt", "reroll-log.txt", "log-rapi.txt",
            ),
            entries.keys,
        )
        assertTrue(entries.getValue("applog.txt").contains("Overlay ON"))
        assertTrue(entries.getValue("script-log.txt").contains("evt=decision"))
        assertTrue(entries.getValue("settings.txt").contains("botMode=NEW"))
        assertTrue(entries.getValue("errors.txt").contains("Error tak terduga"))
    }

    @Test
    fun readableTextHeaderDanBarisRapi() {
        val log = """
            2026-12-12 06:15:00.000 I/BOT: Start mode=NEW profil=Contoh-1
            2026-12-12 06:15:05.799 I/NEW: evt=decision mode=NEW goal=login screen=LOGIN_GUEST pending=[login,popup] action=tekan-guest-login evidence=login_guest:0.91
            2026-12-12 06:15:20.000 I/NEW: evt=decision mode=NEW goal=7d screen=EVENT_7D pending=[7d] action=buka-7d result=terverifikasi evidence=home_7d:0.968
            2026-12-12 06:15:40.000 I/NEW: evt=decision mode=NEW goal=gift-box screen=HOME_LOBBY pending=[gift-box] action=buka-gift-box result=GIFTBOX_OPEN_TIMEOUT evidence=home_giftbox:0.0_home_7d:0.0
            2026-12-12 06:16:09.000 I/NEW: evt=summary mode=NEW done=[login,popup] failed=gift-box reason=GIFTBOX_OPEN_TIMEOUT
        """.trimIndent()
        val readable = LogExport.readableText(log)
        // Header ringkasan.
        assertTrue(readable.contains("# Log Rapi FinalsLR"))
        assertTrue(readable.contains("Run: 2026-12-12 06:15:00 s.d. 2026-12-12 06:16:09"))
        assertTrue(readable.contains("Akun: Contoh-1"))
        assertTrue(
            readable.contains(
                "NEW: Ringkasan NEW | Selesai: login, popup | Gagal: gift-box (GIFTBOX_OPEN_TIMEOUT)",
            ),
        )
        assertTrue(readable.contains("Durasi: 1m 9d"))
        assertTrue(readable.contains("Popup ditutup: 0 | Klaim terverifikasi: 0"))
        // Isi: sebelum vs sesudah.
        assertTrue(readable.contains("Login | Tekan Guest Login | OK | login_guest 0.91"))
        assertTrue(readable.contains("7D | Buka 7D | OK | home_7d 0.97"))
        assertTrue(
            readable.contains(
                "Gift Box | Buka Gift Box | Gagal: GIFTBOX_OPEN_TIMEOUT | tidak ada bukti lobby",
            ),
        )
        assertFalse(readable.contains("pending=["))
        assertFalse(readable.contains("_LINE_COCOS_PREF_KEY"))
    }

    @Test
    fun readableTextCollapseHeartbeatDanSensorRahasia() {
        val log = """
            2026-12-12 06:15:28.000 I/NEW: evt=heartbeat mode=NEW goal=popup screen=POPUP pending=[popup] action=idle-popup result=idlePolls=10 evidence=home_giftbox:0.0_home_7d:0.0
            2026-12-12 06:15:38.000 I/NEW: evt=heartbeat mode=NEW goal=popup screen=POPUP pending=[popup] action=idle-popup result=idlePolls=10 evidence=home_giftbox:0.0_home_7d:0.0
            2026-12-12 06:15:48.000 I/NEW: evt=heartbeat mode=NEW goal=popup screen=POPUP pending=[popup] action=idle-popup result=idlePolls=10 evidence=home_giftbox:0.0_home_7d:0.0
            2026-12-12 06:15:50.000 I/BOT: Salin _LINE_COCOS_PREF_KEY.xml selesai
        """.trimIndent()
        val readable = LogExport.readableText(log)
        assertTrue(
            readable.contains("06:15:28–06:15:48 NEW | Popup | Menunggu | idle 30x | tidak ada bukti lobby"),
        )
        assertFalse(readable.contains("_LINE_COCOS_PREF_KEY"))
        assertTrue(readable.contains("<rahasia>"))
    }

    @Test
    fun zipBerisiLogRapiDanFileLamaTetap() {
        val bytes = LogExport.zipBytes(sampleLog, listOf("botMode" to "NEW"))
        val entries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entries[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                entry = zip.nextEntry
            }
        }
        val readable = entries.getValue("log-rapi.txt")
        assertTrue(readable.contains("# Log Rapi FinalsLR"))
        // Baris lama tetap dipertahankan di log-rapi (bukan dihapus).
        assertTrue(readable.contains("Start mode=NEW profil=Contoh-1"))
        // File lama tidak berubah isinya.
        assertTrue(entries.getValue("script-log.txt").contains("evt=decision"))
        assertTrue(entries.getValue("applog.txt").contains("Overlay ON"))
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
