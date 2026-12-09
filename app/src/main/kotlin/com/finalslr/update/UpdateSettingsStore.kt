package com.finals.lr.update

import android.content.Context
import android.util.Base64
import com.finals.lr.data.vault.KeyStoreCipher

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

/**
 * Token bearer OTA disimpan terenkripsi Android Keystore (AES-GCM),
 * bukan plaintext. Nilai plaintext lama dimigrasi saat pertama dibaca.
 */
class SharedPreferencesUpdateSettingsStore(context: Context) : UpdateSettingsStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val cipher = KeyStoreCipher(TOKEN_KEY_ALIAS)

    override fun load(): UpdateSettings {
        val encrypted = prefs.getString(KEY_BEARER_TOKEN_ENC, null)
        val token = when {
            !encrypted.isNullOrEmpty() -> runCatching {
                String(cipher.decrypt(Base64.decode(encrypted, Base64.NO_WRAP)), Charsets.UTF_8)
            }.getOrDefault("")
            else -> {
                val legacy = prefs.getString(KEY_BEARER_TOKEN, "").orEmpty()
                if (legacy.isNotEmpty()) saveToken(legacy)
                legacy
            }
        }
        return UpdateSettings(
            serverUrl = prefs.getString(KEY_SERVER_URL, "").orEmpty(),
            bearerToken = token,
            installedPackVersion = prefs.getInt(KEY_PACK_VERSION, 0),
            lastSyncedAtEpochMillis = prefs.getLong(KEY_LAST_SYNCED, 0L),
        )
    }

    override fun save(settings: UpdateSettings) {
        prefs.edit()
            .putString(KEY_SERVER_URL, settings.serverUrl.trim())
            .putInt(KEY_PACK_VERSION, settings.installedPackVersion.coerceAtLeast(0))
            .putLong(KEY_LAST_SYNCED, settings.lastSyncedAtEpochMillis.coerceAtLeast(0L))
            .apply()
        saveToken(settings.bearerToken.trim())
    }

    private fun saveToken(token: String) {
        val editor = prefs.edit().remove(KEY_BEARER_TOKEN)
        if (token.isEmpty()) {
            editor.remove(KEY_BEARER_TOKEN_ENC)
        } else {
            val encoded = runCatching {
                Base64.encodeToString(cipher.encrypt(token.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
            }.getOrNull()
            if (encoded != null) editor.putString(KEY_BEARER_TOKEN_ENC, encoded)
        }
        editor.apply()
    }

    private companion object {
        const val PREFS_NAME = "finalslr_ota_settings"
        const val KEY_SERVER_URL = "server_url"
        const val KEY_BEARER_TOKEN = "bearer_token"
        const val KEY_BEARER_TOKEN_ENC = "bearer_token_enc"
        const val TOKEN_KEY_ALIAS = "finalslr_ota_token"
        const val KEY_PACK_VERSION = "installed_pack_version"
        const val KEY_LAST_SYNCED = "last_synced_at"
    }
}
