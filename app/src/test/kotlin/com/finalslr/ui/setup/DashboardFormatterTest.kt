package com.finals.lr.ui.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardFormatterTest {
    @Test
    fun readinessBadgeReflectsAllReadyVsMissingPermissions() {
        assertEquals("4/4 SIAP", DashboardFormatter.readinessBadge(4, 4))
        assertEquals("3/4 PERLU IZIN", DashboardFormatter.readinessBadge(3, 4))
        assertEquals("0/4 PERLU IZIN", DashboardFormatter.readinessBadge(0, 4))
    }

    @Test
    fun readinessAutoExpandsWhenMissingAndRespectsManualToggleWhenReady() {
        assertTrue(DashboardFormatter.shouldAutoExpandReadiness(allReady = false, userExpanded = false))
        assertTrue(DashboardFormatter.shouldAutoExpandReadiness(allReady = false, userExpanded = true))
        assertFalse(DashboardFormatter.shouldAutoExpandReadiness(allReady = true, userExpanded = false))
        assertTrue(DashboardFormatter.shouldAutoExpandReadiness(allReady = true, userExpanded = true))
    }

    @Test
    fun formatProfileFractionAndMetricsClampSafely() {
        val metrics = DashboardMetrics(
            activeProfiles = 12,
            totalProfiles = 16,
            templateCount = 5,
            taskCount = 2,
            errorShotCount = 0,
        )
        assertEquals("12/16", DashboardFormatter.formatProfileFraction(metrics.activeProfiles, metrics.totalProfiles))
        assertEquals("0/0", DashboardFormatter.formatProfileFraction(3, 0))
    }

    @Test
    fun formatVersionFooterIncludesApkAndPackVersions() {
        assertEquals(
            "FinalsLR v0.4.0 (#7) · Pack v3",
            DashboardFormatter.formatVersionFooter("0.4.0", 7, 3),
        )
        assertEquals(
            "FinalsLR v0.4.0 (#7) · Pack v3",
            DashboardFormatter.formatVersionFooter("0.4.0", 7L, 3),
        )
    }
}
