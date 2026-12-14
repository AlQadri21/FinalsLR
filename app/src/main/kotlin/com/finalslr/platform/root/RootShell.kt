package com.finals.lr.platform.root

interface RootShell {
    suspend fun execute(command: RootCommand): RootResult

    /** Jalur sesi root yang sedang aktif ("magisk-global"/"su-polos"/"su-0"), bila diketahui. */
    val activeRootPathLabel: String?
        get() = null
}

internal interface RootProcessRunner {
    suspend fun run(shellCommand: String, timeoutMs: Long): RootResult
    fun close() {}
}
