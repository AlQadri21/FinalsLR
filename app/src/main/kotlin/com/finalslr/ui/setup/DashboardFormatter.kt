package com.finals.lr.ui.setup

/** Snapshot of key dashboard counts shown on [SetupActivity]. */
data class DashboardMetrics(
    val activeProfiles: Int,
    val totalProfiles: Int,
    val templateCount: Int,
    val taskCount: Int,
    val errorShotCount: Int,
)

/** Pure formatting and visibility helpers for the Setup dashboard UI. */
object DashboardFormatter {
    fun readinessBadge(readyCount: Int, totalCount: Int): String {
        val safeTotal = totalCount.coerceAtLeast(1)
        val safeReady = readyCount.coerceIn(0, safeTotal)
        return if (safeReady == safeTotal) {
            "$safeReady/$safeTotal SIAP"
        } else {
            "$safeReady/$safeTotal PERLU IZIN"
        }
    }

    fun shouldAutoExpandReadiness(allReady: Boolean, userExpanded: Boolean): Boolean =
        !allReady || userExpanded

    fun formatProfileFraction(active: Int, total: Int): String {
        val safeTotal = total.coerceAtLeast(0)
        val safeActive = active.coerceIn(0, safeTotal)
        return "$safeActive/$safeTotal"
    }

    fun formatVersionFooter(apkVersionName: String, apkVersionCode: Number, packVersion: Int): String =
        "FinalsLR v$apkVersionName (#$apkVersionCode) · Pack v$packVersion"
}
