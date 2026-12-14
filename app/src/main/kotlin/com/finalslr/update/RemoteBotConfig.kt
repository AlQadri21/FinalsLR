package com.finals.lr.update

import com.finals.lr.automation.bot.AutoBotConfig
import com.finals.lr.domain.model.BotMode
import com.finals.lr.domain.runner.BotPacingConfig
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.UUID

data class RemoteBotConfig(
    val autoBot: AutoBotConfig = AutoBotConfig(),
    val pacing: BotPacingConfig = BotPacingConfig.DEFAULT,
    val extraNetworkErrorKeywords: List<String> = emptyList(),
)

class RemoteBotConfigStore(
    private val configFile: File,
) {
    fun load(): RemoteBotConfig? {
        if (!configFile.isFile || configFile.length() !in 2L..MAX_CONFIG_BYTES.toLong()) {
            return null
        }
        return runCatching {
            parseJson(configFile.readText(StandardCharsets.UTF_8))
        }.getOrNull()
    }

    fun saveValidated(rawJsonBytes: ByteArray): RemoteBotConfig {
        require(rawJsonBytes.size in 2..MAX_CONFIG_BYTES) {
            "Ukuran berkas konfigurasi bot tidak valid"
        }
        val text = String(rawJsonBytes, StandardCharsets.UTF_8)
        val parsed = parseJson(text)

        val parent = requireNotNull(configFile.parentFile) { "Direktori konfigurasi tidak valid" }
        require(parent.isDirectory || parent.mkdirs()) {
            "Gagal membuat direktori konfigurasi bot"
        }
        val temporary = File(parent, ".${configFile.name}-${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temporary).use { stream ->
                stream.write(rawJsonBytes)
                stream.fd.sync()
            }
            check(temporary.renameTo(configFile)) {
                "Gagal menyimpan konfigurasi bot secara atomik"
            }
        } finally {
            temporary.delete()
        }
        return parsed
    }

    fun parseJson(rawJson: String): RemoteBotConfig {
        val obj = MinimalJson.asObject(MinimalJson.parse(rawJson))
            ?: throw IllegalArgumentException("Konfigurasi bot harus berupa objek JSON")

        val defaultsBot = AutoBotConfig()
        val defaultsPacing = BotPacingConfig.DEFAULT

        val bootTimeoutMs = obj.longOrNull("bootTimeoutMs") ?: defaultsBot.bootTimeoutMs
        val popupTimeoutMs = obj.longOrNull("popupTimeoutMs") ?: defaultsBot.popupTimeoutMs
        val loadingTimeoutMs = obj.longOrNull("loadingTimeoutMs") ?: defaultsBot.loadingTimeoutMs
        val giftBoxTimeoutMs = obj.longOrNull("giftBoxTimeoutMs") ?: defaultsBot.giftBoxTimeoutMs
        val pollIntervalMs = obj.longOrNull("pollIntervalMs") ?: defaultsBot.pollIntervalMs
        val postTapDelayMs = obj.longOrNull("postTapDelayMs") ?: defaultsBot.postTapDelayMs
        val networkRetryDelayMs = obj.longOrNull("networkRetryDelayMs") ?: defaultsBot.networkRetryDelayMs
        val maxPopupTaps = obj.intOrNull("maxPopupTaps") ?: defaultsBot.maxPopupTaps
        val maxConsecutiveIdlePolls = obj.intOrNull("maxConsecutiveIdlePolls")
            ?: defaultsBot.maxConsecutiveIdlePolls
        val tapToStartConfidence = obj.floatOrNull("tapToStartConfidence") ?: defaultsBot.tapToStartConfidence
        val popupCloseConfidence = obj.floatOrNull("popupCloseConfidence") ?: defaultsBot.popupCloseConfidence
        val okButtonConfidence = obj.floatOrNull("okButtonConfidence") ?: defaultsBot.okButtonConfidence
        val giftBoxConfidence = obj.floatOrNull("giftBoxConfidence") ?: defaultsBot.giftBoxConfidence
        val acceptAllConfidence = obj.floatOrNull("acceptAllConfidence") ?: defaultsBot.acceptAllConfidence
        val mode = obj["mode"]?.let { raw ->
            val value = raw as? String
                ?: throw IllegalArgumentException("mode harus berupa string")
            BotMode.fromConfigValue(value)
                ?: throw IllegalArgumentException("mode tidak dikenal: $value")
        } ?: defaultsBot.mode
        val autoAcceptTerms = obj["autoAcceptTerms"]?.let { raw ->
            raw as? Boolean ?: throw IllegalArgumentException("autoAcceptTerms harus berupa boolean")
        } ?: defaultsBot.autoAcceptTerms
        val termsCheckboxDelayMs = obj.longOrNull("termsCheckboxDelayMs")
            ?: defaultsBot.termsCheckboxDelayMs
        val postSwapLaunchDelayMs = obj.longOrNull("postSwapLaunchDelayMs")
            ?: defaultsBot.postSwapLaunchDelayMs
        val dontShowTodayEnabled = obj["dontShowTodayEnabled"]?.let { raw ->
            raw as? Boolean ?: throw IllegalArgumentException("dontShowTodayEnabled harus berupa boolean")
        } ?: defaultsBot.dontShowTodayEnabled
        val dontShowTodayCheckboxOffsetX = obj.intOrNull("dontShowTodayCheckboxOffsetX")
            ?: defaultsBot.dontShowTodayCheckboxOffsetX

        require(bootTimeoutMs in 5_000L..180_000L) { "bootTimeoutMs di luar batas aman" }
        require(popupTimeoutMs in 5_000L..300_000L) { "popupTimeoutMs di luar batas aman" }
        require(loadingTimeoutMs in 10_000L..300_000L) { "loadingTimeoutMs di luar batas aman" }
        require(giftBoxTimeoutMs in 5_000L..180_000L) { "giftBoxTimeoutMs di luar batas aman" }
        require(pollIntervalMs in 50L..10_000L) { "pollIntervalMs di luar batas aman" }
        require(postTapDelayMs in 100L..10_000L) { "postTapDelayMs di luar batas aman" }
        require(networkRetryDelayMs in 100L..30_000L) { "networkRetryDelayMs di luar batas aman" }
        require(termsCheckboxDelayMs in 100L..5_000L) { "termsCheckboxDelayMs di luar batas aman" }
        require(postSwapLaunchDelayMs in 0L..15_000L) { "postSwapLaunchDelayMs di luar batas aman" }
        require(maxPopupTaps in 1..100) { "maxPopupTaps di luar batas aman" }
        require(dontShowTodayCheckboxOffsetX in 16..160) {
            "dontShowTodayCheckboxOffsetX di luar batas aman"
        }
        require(maxConsecutiveIdlePolls in 3..200) { "maxConsecutiveIdlePolls di luar batas aman" }
        requireConfidence(tapToStartConfidence, "tapToStartConfidence")
        requireConfidence(popupCloseConfidence, "popupCloseConfidence")
        requireConfidence(okButtonConfidence, "okButtonConfidence")
        requireConfidence(giftBoxConfidence, "giftBoxConfidence")
        requireConfidence(acceptAllConfidence, "acceptAllConfidence")

        val interProfileDelayMs = obj.longOrNull("interProfileDelayMs") ?: defaultsPacing.interProfileDelayMs
        val batchCooldownEvery = obj.intOrNull("batchCooldownEvery") ?: defaultsPacing.batchCooldownEvery
        val batchCooldownMs = obj.longOrNull("batchCooldownMs") ?: defaultsPacing.batchCooldownMs
        val networkErrorCooldownMs = obj.longOrNull("networkErrorCooldownMs")
            ?: defaultsPacing.networkErrorCooldownMs
        val maxConsecutiveNetworkErrors = obj.intOrNull("maxConsecutiveNetworkErrors")
            ?: defaultsPacing.maxConsecutiveNetworkErrors

        require(interProfileDelayMs in 0L..300_000L) { "interProfileDelayMs di luar batas aman" }
        require(batchCooldownEvery in 0..500) { "batchCooldownEvery di luar batas aman" }
        require(batchCooldownMs in 0L..600_000L) { "batchCooldownMs di luar batas aman" }
        require(networkErrorCooldownMs in 0L..300_000L) { "networkErrorCooldownMs di luar batas aman" }
        require(maxConsecutiveNetworkErrors in 0..20) { "maxConsecutiveNetworkErrors di luar batas aman" }

        val rawKeywords = MinimalJson.asArray(obj["extraNetworkErrorKeywords"]).orEmpty()
        require(rawKeywords.size <= MAX_EXTRA_KEYWORDS) { "Jumlah extraNetworkErrorKeywords melebihi batas" }
        val keywords = rawKeywords.mapNotNull { item ->
            val value = (item as? String)?.trim()?.lowercase().orEmpty()
            if (value.isEmpty()) {
                null
            } else {
                require(value.length <= MAX_KEYWORD_LENGTH) { "Keyword error terlalu panjang" }
                value
            }
        }

        return RemoteBotConfig(
            autoBot = AutoBotConfig(
                mode = mode,
                bootTimeoutMs = bootTimeoutMs,
                popupTimeoutMs = popupTimeoutMs,
                loadingTimeoutMs = loadingTimeoutMs,
                giftBoxTimeoutMs = giftBoxTimeoutMs,
                pollIntervalMs = pollIntervalMs,
                postTapDelayMs = postTapDelayMs,
                networkRetryDelayMs = networkRetryDelayMs,
                maxPopupTaps = maxPopupTaps,
                maxConsecutiveIdlePolls = maxConsecutiveIdlePolls,
                tapToStartConfidence = tapToStartConfidence,
                popupCloseConfidence = popupCloseConfidence,
                okButtonConfidence = okButtonConfidence,
                giftBoxConfidence = giftBoxConfidence,
                acceptAllConfidence = acceptAllConfidence,
                autoAcceptTerms = autoAcceptTerms,
                termsCheckboxDelayMs = termsCheckboxDelayMs,
                postSwapLaunchDelayMs = postSwapLaunchDelayMs,
                dontShowTodayEnabled = dontShowTodayEnabled,
                dontShowTodayCheckboxOffsetX = dontShowTodayCheckboxOffsetX,
            ),
            pacing = BotPacingConfig(
                interProfileDelayMs = interProfileDelayMs,
                batchCooldownEvery = batchCooldownEvery,
                batchCooldownMs = batchCooldownMs,
                networkErrorCooldownMs = networkErrorCooldownMs,
                maxConsecutiveNetworkErrors = maxConsecutiveNetworkErrors,
            ),
            extraNetworkErrorKeywords = keywords,
        )
    }

    private fun requireConfidence(value: Float, name: String) {
        require(value.isFinite() && value in 0.50f..0.99f) {
            "$name harus antara 0.50 dan 0.99"
        }
    }

    private companion object {
        const val MAX_CONFIG_BYTES = 256 * 1024
        const val MAX_EXTRA_KEYWORDS = 40
        const val MAX_KEYWORD_LENGTH = 64
    }
}
