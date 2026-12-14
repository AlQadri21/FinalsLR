package com.finals.lr.automation.bot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadableLogTest {

    @Test
    fun decisionLoginReadable() {
        val out = ReadableLog.formatReadable(
            event = "decision",
            mode = "NEW",
            goal = "login",
            screen = "LOGIN_GUEST",
            pending = listOf("login", "popup"),
            action = "tekan-guest-login",
            result = null,
            evidence = "login_guest:0.82",
        )
        assertEquals("Login | Tekan Guest Login | OK | login_guest 0.82", out)
        assertFalse(out.contains("pending=["))
    }

    @Test
    fun decision7dReadable() {
        val out = ReadableLog.formatReadable(
            event = "decision",
            mode = "NEW",
            goal = "7d",
            screen = "EVENT_7D",
            pending = listOf("7d", "tiket"),
            action = "buka-7d",
            result = "terverifikasi",
            evidence = "home_7d:0.968",
        )
        assertEquals("7D | Buka 7D | OK | home_7d 0.97", out)
    }

    @Test
    fun decisionGiftBoxGagal() {
        val out = ReadableLog.formatReadable(
            event = "decision",
            mode = "NEW",
            goal = "gift-box",
            screen = "HOME_LOBBY",
            pending = listOf("gift-box", "claim"),
            action = "buka-gift-box",
            result = "GIFTBOX_OPEN_TIMEOUT",
            evidence = "home_giftbox:0.0_home_7d:0.0",
        )
        assertEquals(
            "Gift Box | Buka Gift Box | Gagal: GIFTBOX_OPEN_TIMEOUT | tidak ada bukti lobby",
            out,
        )
    }

    @Test
    fun actionLabelsManusiawi() {
        assertEquals(
            "Tutup Popup",
            ReadableLog.humanizeAction("tutup-popup-x"),
        )
        assertEquals(
            "Popup Terverifikasi Hilang",
            ReadableLog.humanizeAction("popup-terverifikasi-hilang"),
        )
        assertEquals(
            "Centang Don't Show",
            ReadableLog.humanizeAction("centang-dont-show"),
        )
    }

    @Test
    fun summaryGagalDanSukses() {
        assertEquals(
            "Ringkasan NEW | Selesai: login, popup | Gagal: gift-box (GIFTBOX_OPEN_TIMEOUT)",
            ReadableLog.formatSummaryReadable(
                mode = "NEW",
                done = listOf("login", "popup"),
                failed = "gift-box",
                reason = "GIFTBOX_OPEN_TIMEOUT",
            ),
        )
        assertEquals(
            "Ringkasan NEW | Selesai: semua tahap",
            ReadableLog.formatSummaryReadable(
                mode = "NEW",
                done = listOf("login", "popup", "lobby", "7d", "tiket", "gift-box", "claim", "ganti-akun"),
                failed = null,
                reason = "selesai",
            ),
        )
    }

    @Test
    fun readableLineDecisionDanSummary() {
        val decision = ReadableLog.readableLine(
            "2026-12-12 06:15:05.799 I/NEW: evt=decision mode=NEW goal=login " +
                "screen=LOGIN_GUEST pending=[login,popup] action=tekan-guest-login " +
                "evidence=login_guest:0.91",
        )
        assertEquals(
            "2026-12-12 06:15:05.799 I/NEW: Login | Tekan Guest Login | OK | login_guest 0.91",
            decision,
        )
        val summary = ReadableLog.readableLine(
            "2026-12-12 06:16:09.000 I/NEW: evt=summary mode=NEW done=[login,popup] " +
                "failed=gift-box reason=GIFTBOX_OPEN_TIMEOUT",
        )
        assertEquals(
            "2026-12-12 06:16:09.000 I/NEW: Ringkasan NEW | Selesai: login, popup | " +
                "Gagal: gift-box (GIFTBOX_OPEN_TIMEOUT)",
            summary,
        )
        assertFalse(decision.contains("pending=["))
        assertFalse(summary.contains("pending=["))
    }

    @Test
    fun readableLineTransition() {
        val out = ReadableLog.readableLine(
            "2026-12-12 06:15:10.000 I/NEW: evt=transition mode=NEW goal=lobby " +
                "screen=HOME_LOBBY pending=[lobby] action=lobby-terverifikasi " +
                "result=terverifikasi transition=HOME_LOBBY->GIFT_BOX evidence=home_giftbox:0.91",
        )
        assertEquals(
            "2026-12-12 06:15:10.000 I/NEW: Lobby -> Gift Box | Lobby | " +
                "Lobby Terverifikasi | OK | home_giftbox 0.91",
            out,
        )
    }

    @Test
    fun readableLinePertahankanBarisNonEvt() {
        val start = "2026-12-12 06:15:00.000 I/BOT: Start mode=NEW profil=Contoh-1"
        assertEquals(start, ReadableLog.readableLine(start))
        val tap = "2026-12-12 06:15:06.000 I/NEW: Tap (1200, 540) skor=0.91"
        assertEquals(tap, ReadableLog.readableLine(tap))
        val stack = "    at com.example.Foo.bar(Foo.kt:1)"
        assertEquals(stack, ReadableLog.readableLine(stack))
    }

    @Test
    fun readableLineSensorRahasia() {
        val out = ReadableLog.readableLine(
            "2026-12-12 06:15:00.000 I/BOT: Salin _LINE_COCOS_PREF_KEY.xml selesai",
        )
        assertFalse(out.contains("_LINE_COCOS_PREF_KEY.xml"))
        assertTrue(out.contains("<rahasia>"))
        val token = ReadableLog.readableLine(
            "2026-12-12 06:15:00.000 I/APP: updateToken=abcdef123456",
        )
        assertFalse(token.contains("abcdef123456"))
    }

    @Test
    fun collapseHeartbeatsTigaJadiSatu() {
        val raw = listOf(
            "2026-12-12 06:15:28.000 I/NEW: evt=heartbeat mode=NEW goal=popup screen=POPUP " +
                "pending=[popup] action=idle-popup result=idlePolls=10 evidence=home_giftbox:0.0_home_7d:0.0",
            "2026-12-12 06:15:38.000 I/NEW: evt=heartbeat mode=NEW goal=popup screen=POPUP " +
                "pending=[popup] action=idle-popup result=idlePolls=10 evidence=home_giftbox:0.0_home_7d:0.0",
            "2026-12-12 06:16:09.000 I/NEW: evt=heartbeat mode=NEW goal=popup screen=POPUP " +
                "pending=[popup] action=idle-popup result=idlePolls=10 evidence=home_giftbox:0.0_home_7d:0.0",
        )
        val readable = raw.map { ReadableLog.readableLine(it) }
        assertEquals(
            "2026-12-12 06:15:28.000 I/NEW: Popup | Menunggu | idle 10x | tidak ada bukti lobby",
            readable[0],
        )
        val collapsed = ReadableLog.collapseHeartbeats(readable)
        assertEquals(1, collapsed.size)
        assertEquals(
            "06:15:28–06:16:09 NEW | Popup | Menunggu | idle 30x | tidak ada bukti lobby",
            collapsed[0],
        )
    }

    @Test
    fun collapseHeartbeatsTidakMenggabungTahapBeda() {
        val lines = listOf(
            "2026-12-12 06:15:28.000 I/NEW: Popup | Menunggu | idle 10x | tidak ada bukti lobby",
            "2026-12-12 06:15:38.000 I/NEW: Lobby | Menunggu | idle 10x | tidak ada bukti lobby",
        )
        assertEquals(2, ReadableLog.collapseHeartbeats(lines).size)
    }

    @Test
    fun stateLogFormatLamaTidakBerubah() {
        val old = StateLog.format(
            event = "decision",
            mode = "NEW",
            goal = "login",
            screen = "LOGIN_GUEST",
            pending = listOf("login", "popup"),
            action = "tekan-guest-login",
            evidence = "login_guest:0.91",
        )
        assertTrue(old.contains("pending=[login,popup]"))
        assertTrue(old.contains("evt=decision mode=NEW goal=login"))
    }

    @Test
    fun stateLogFormatReadableMenempelEvtRingkas() {
        val out = StateLog.formatReadable(
            event = "decision",
            mode = "NEW",
            goal = "login",
            screen = "LOGIN_GUEST",
            pending = listOf("login", "popup"),
            action = "tekan-guest-login",
            evidence = "login_guest:0.82",
        )
        assertEquals(
            "Login | Tekan Guest Login | OK | login_guest 0.82 " +
                "[evt=decision mode=NEW goal=login screen=LOGIN_GUEST action=tekan-guest-login]",
            out,
        )
        assertFalse(out.contains("pending=["))
        val summary = StateLog.summaryReadable(
            mode = "NEW",
            done = listOf("login", "popup"),
            failed = "gift-box",
            reason = "GIFTBOX_OPEN_TIMEOUT",
        )
        assertTrue(summary.startsWith("Ringkasan NEW | Selesai: login, popup | Gagal: gift-box"))
        assertTrue(summary.contains("[evt=summary mode=NEW]"))
    }

    @Test
    fun awarenessDecisionLogReadable() {
        val awareness = NewAwareness()
        val log = awareness.decisionLog("tekan-guest-login", evidence = "login_guest:0.82")
        assertTrue(log.startsWith("Login | Tekan Guest Login | OK | login_guest 0.82"))
        assertTrue(log.contains("[evt=decision mode=NEW goal=login"))
        assertFalse(log.contains("pending=["))
        val summary = awareness.summaryLog(reason = "GIFTBOX_OPEN_TIMEOUT")
        assertTrue(summary.startsWith("Ringkasan NEW |"))
        assertTrue(summary.contains("[evt=summary mode=NEW]"))
    }
}
