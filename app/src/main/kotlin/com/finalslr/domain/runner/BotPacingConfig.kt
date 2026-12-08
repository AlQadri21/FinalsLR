package com.finals.lr.domain.runner

data class BotPacingConfig(
    val interProfileDelayMs: Long = 0L,
    val batchCooldownEvery: Int = 0,
    val batchCooldownMs: Long = 0L,
    val networkErrorCooldownMs: Long = 0L,
    val maxConsecutiveNetworkErrors: Int = 0,
) {
    init {
        require(interProfileDelayMs >= 0L) { "Inter-profile delay must be non-negative" }
        require(batchCooldownEvery >= 0) { "Batch cooldown interval must be non-negative" }
        require(batchCooldownMs >= 0L) { "Batch cooldown duration must be non-negative" }
        require(networkErrorCooldownMs >= 0L) { "Network error cooldown must be non-negative" }
        require(maxConsecutiveNetworkErrors >= 0) { "Max consecutive network errors must be non-negative" }
    }

    fun delayBeforeNextProfile(
        processedLoginCount: Int,
        lastErrorCode: String?,
        skippedAsAlreadyComplete: Boolean,
    ): Long {
        if (skippedAsAlreadyComplete) return 0L
        var waitMs = interProfileDelayMs
        if (batchCooldownEvery > 0 && processedLoginCount > 0 && processedLoginCount % batchCooldownEvery == 0) {
            waitMs = maxOf(waitMs, batchCooldownMs)
        }
        if (lastErrorCode == NETWORK_ERROR_CODE) {
            waitMs += networkErrorCooldownMs
        }
        return waitMs
    }

    fun shouldHaltForNetworkErrors(consecutiveNetworkErrors: Int): Boolean =
        maxConsecutiveNetworkErrors > 0 && consecutiveNetworkErrors >= maxConsecutiveNetworkErrors

    companion object {
        const val NETWORK_ERROR_CODE = "NETWORK_ERROR"
        const val NETWORK_RATE_LIMITED_CODE = "NETWORK_RATE_LIMITED"
        val NONE = BotPacingConfig()
        val DEFAULT = BotPacingConfig(
            interProfileDelayMs = 4_000L,
            batchCooldownEvery = 10,
            batchCooldownMs = 20_000L,
            networkErrorCooldownMs = 12_000L,
            maxConsecutiveNetworkErrors = 3,
        )
    }
}
