package com.finals.lr

import com.finals.lr.automation.bot.ErrorText
import com.finals.lr.automation.bot.LogExport
import com.finals.lr.automation.bot.RerollJudge
import com.finals.lr.data.db.ProfileEntity
import com.finals.lr.domain.model.BotMode
import com.finals.lr.platform.root.isVpnTunnelUp
import com.finals.lr.scheduler.ProfileQueue
import com.finals.lr.ui.overlay.FeatureOverlayState
import com.finals.lr.update.OtaRedirectPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditHpFixTest {
    private fun profile(id: String, enabled: Boolean = true) =
        ProfileEntity(id, id, "hash-$id", enabled, 0L)

    @Test fun queueFollowsCheckedOrderIncludingDisabledAndSkipFlag() {
        val profiles = listOf(profile("a"), profile("b", enabled = false), profile("c"))
        assertEquals(
            listOf("c", "b"),
            ProfileQueue.selectOrdered(profiles, listOf("c", "b", "hilang", "c"), setOf("c"), skipDoneToday = false).map { it.profileId },
        )
        assertEquals(
            listOf("b"),
            ProfileQueue.selectOrdered(profiles, listOf("c", "b"), setOf("c"), skipDoneToday = true).map { it.profileId },
        )
        // Belum pernah dicentang (migrasi): fallback profil aktif urut id.
        assertEquals(
            listOf("a", "c"),
            ProfileQueue.selectOrdered(profiles, emptyList(), emptySet(), skipDoneToday = true).map { it.profileId },
        )
    }

    @Test fun vpnRequiresUpState() {
        assertFalse(isVpnTunnelUp("5: tun0: <POINTOPOINT,MULTICAST,NOARP> mtu 1500 state DOWN"))
        assertTrue(isVpnTunnelUp("5: tun0: <POINTOPOINT,MULTICAST,NOARP,UP,LOWER_UP> mtu 1500 state UNKNOWN"))
        assertTrue(isVpnTunnelUp("7: wg0: <POINTOPOINT,NOARP,UP> mtu 1280 state UNKNOWN"))
        assertFalse(isVpnTunnelUp("2: wlan0: <BROADCAST,MULTICAST,UP,LOWER_UP> state UP"))
    }

    @Test fun teamChecksAllCandidates() {
        assertEquals("Izuku", RerollJudge.matchAnyTarget(listOf("Leonard", "Midoriya Izuku"), listOf("Izuku")))
        assertEquals(null, RerollJudge.matchAnyTarget(listOf("Leonard"), listOf("Izuku")))
    }

    @Test fun overlayStartLabelNamesMode() {
        assertEquals("Mulai REROLL", FeatureOverlayState.startLabel(BotMode.REROLL, running = false))
        assertEquals("Hentikan NEW", FeatureOverlayState.startLabel(BotMode.NEW, running = true))
    }

    @Test fun otaTokenHttpsSamePortOnlyAndRedirectBasePath() {
        assertFalse(OtaRedirectPolicy.shouldSendAuthorization("http://192.168.1.2:8080/r/manifest.json", "http://192.168.1.2:8080/r/manifest.json"))
        assertTrue(OtaRedirectPolicy.shouldSendAuthorization("https://example.com/r/manifest.json", "https://example.com/r/apk/a.apk"))
        assertFalse(OtaRedirectPolicy.shouldSendAuthorization("https://example.com/r/manifest.json", "https://example.com:8443/r/apk/a.apk"))
        assertFalse(OtaRedirectPolicy.isRedirectAllowed("https://example.com/r/manifest.json", "https://example.com/lain/x", "/r"))
        assertTrue(OtaRedirectPolicy.isRedirectAllowed("https://example.com/r/manifest.json", "https://cdn.example.com/x", "/r"))
    }

    @Test fun logRedactAndSettingsDedupe() {
        val redacted = LogExport.redactSecrets("token=abc123 Authorization: Bearer xyz password=hunter2 biasa")
        assertFalse(redacted.contains("abc123")); assertFalse(redacted.contains("xyz")); assertFalse(redacted.contains("hunter2"))
        val settings = LogExport.settingsText(listOf("mode" to "NEW", "mode" to "REROLL"))
        assertEquals(1, settings.lines().count { it.startsWith("mode=") })
        assertTrue(settings.contains("mode=REROLL"))
    }

    @Test fun errorTextHuman() {
        assertTrue(ErrorText.human("VPN_NOT_CONNECTED").contains("VPN"))
        assertTrue(ErrorText.human("TERMS_CHECKBOX_NOT_VERIFIED").contains("Terms"))
        assertTrue(ErrorText.human("REROLL_TARGET_EMPTY").contains("target", ignoreCase = true))
    }
}
