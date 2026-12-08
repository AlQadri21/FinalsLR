package com.finals.lr.scheduler

import android.content.Context

interface ScheduleStore {
    fun save(config: ScheduleConfig)
    fun load(): ScheduleConfig?
}

class SharedPreferencesScheduleStore(
    context: Context,
) : ScheduleStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun save(config: ScheduleConfig) {
        prefs.edit()
            .putInt(KEY_HOUR, config.hour)
            .putInt(KEY_MINUTE, config.minute)
            .putString(KEY_TIMEZONE, config.timezone)
            .putBoolean(KEY_ENABLED, config.enabled)
            .apply()
    }

    override fun load(): ScheduleConfig? {
        if (!prefs.contains(KEY_HOUR) || !prefs.contains(KEY_MINUTE)) return null
        val hour = prefs.getInt(KEY_HOUR, -1)
        val minute = prefs.getInt(KEY_MINUTE, -1)
        val timezone = prefs.getString(KEY_TIMEZONE, null) ?: return null
        val enabled = prefs.getBoolean(KEY_ENABLED, false)
        return runCatching { ScheduleConfig(hour, minute, timezone, enabled) }.getOrNull()
    }

    private companion object {
        const val PREFS_NAME = "finalslr_schedule"
        const val KEY_HOUR = "hour"
        const val KEY_MINUTE = "minute"
        const val KEY_TIMEZONE = "timezone"
        const val KEY_ENABLED = "enabled"
    }
}
