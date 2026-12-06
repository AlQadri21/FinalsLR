package com.finals.lr.platform.root

class RootStatusChecker(
    private val shell: RootShell,
) {
    suspend fun check(): RootAccessResult {
        val result = shell.execute(CheckEffectiveUid)
        if (result.timedOut) return RootAccessResult.Denied(RootDenialReason.TIMEOUT)
        if (!result.succeeded) return RootAccessResult.Denied(RootDenialReason.COMMAND_FAILED)
        return if (ROOT_UID_PATTERN.containsMatchIn(result.output)) {
            RootAccessResult.Granted
        } else {
            RootAccessResult.Denied(RootDenialReason.NOT_ROOT)
        }
    }

    private companion object {
        val ROOT_UID_PATTERN = Regex("""(?:^|\s)uid=0\(root\)(?:\s|$)""")
    }
}
