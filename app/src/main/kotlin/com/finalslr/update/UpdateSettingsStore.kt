package com.finals.lr.update

import android.content.Context

data class UpdateSettings(
    val serverUrl: String = "",
    val bearerToken: String = "",
    val installedPackVersion: Int = 0,
    val lastSyncedAtEpochMillis: Long = 0L,
)

interface UpdateSettingsStore {
    fun load(): UpdateSettings
    fun save(settings: UpdateSettings)
}

class SharedPreferencesUpdateSettingsStore(context: Context) : UpdateSettingsStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): UpdateSettings = UpdateSettings(
        serverUrl = prefs.getString(KEY_SERVER_URL, "").orEmpty(),
        bearerToken = prefs.getString(KEY_BEARER_TOKEN, "").orEmpty(),
        installedPackVersion = prefs.getInt(KEY_PACK_VERSION, 0),
        lastSyncedAtEpochMillis = prefs.getLong(KEY_LAST_SYNCED, 0L),
    )

    override fun save(settings: UpdateSettings) {
        prefs.edit()
            .putString(KEY_SERVER_URL, settings.serverUrl.trim())
            .putString(KEY_BEARER_TOKEN, settings.bearerToken.trim())
            .putInt(KEY_PACK_VERSION, settings.installedPackVersion.coerceAtLeast(0))
            .putLong(KEY_LAST_SYNCED, settings.lastSyncedAtEpochMillis.coerceAtLeast(0L))
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "finalslr_ota_settings"
        const val KEY_SERVER_URL = "server_url"
        const val KEY_BEARER_TOKEN = "bearer_token"
        const val KEY_PACK_VERSION = "installed_pack_version"
        const val KEY_LAST_SYNCED = "last_synced_at"
    }
}
