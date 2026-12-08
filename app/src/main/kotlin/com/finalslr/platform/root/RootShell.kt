package com.finals.lr.platform.root

interface RootShell {
    suspend fun execute(command: RootCommand): RootResult
}

internal interface RootProcessRunner {
    suspend fun run(shellCommand: String, timeoutMs: Long): RootResult
    fun close() {}
}
