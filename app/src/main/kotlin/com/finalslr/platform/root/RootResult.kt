package com.finals.lr.platform.root

data class RootResult(
    val exitCode: Int?,
    val output: String,
    val timedOut: Boolean = false,
    val errorCode: String? = null,
) {
    val succeeded: Boolean
        get() = exitCode == 0 && !timedOut && errorCode == null
}

sealed interface RootAccessResult {
    data object Granted : RootAccessResult
    data class Denied(val reason: RootDenialReason) : RootAccessResult
}

enum class RootDenialReason {
    NOT_ROOT,
    COMMAND_FAILED,
    TIMEOUT,
}
