package com.finals.lr.platform.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class MagiskRootShell internal constructor(
    private val processRunner: RootProcessRunner = PersistentRootProcessRunner(),
) : RootShell, AutoCloseable {
    override suspend fun execute(command: RootCommand): RootResult {
        val encoded = RootCommandEncoder.encode(command)
        val timeout = when (command) {
            is InstallApkUpdate -> INSTALL_TIMEOUT_MS
            ResetRerollSession -> RESET_TIMEOUT_MS
            else -> COMMAND_TIMEOUT_MS
        }
        return processRunner.run(encoded, timeout)
    }

    override fun close() {
        processRunner.close()
    }

    private companion object {
        const val COMMAND_TIMEOUT_MS = 8_000L
        const val INSTALL_TIMEOUT_MS = 60_000L
        const val RESET_TIMEOUT_MS = 180_000L
    }
}

internal interface ShellSession {
    fun writeCommand(script: String)
    fun readLine(): String?
    fun isAlive(): Boolean
    fun destroy()
}

internal class PersistentRootProcessRunner(
    private val sessionFactory: () -> ShellSession = ::startMagiskSession,
) : RootProcessRunner {
    private val mutex = Mutex()
    private val sessionLock = Any()
    private var activeSession: ShellSession? = null

    override suspend fun run(shellCommand: String, timeoutMs: Long): RootResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            executeLocked(shellCommand, timeoutMs)
        }
    }

    override fun close() {
        val current = synchronized(sessionLock) {
            activeSession.also { activeSession = null }
        }
        current?.let { runCatching { it.destroy() } }
    }

    private fun executeLocked(shellCommand: String, timeoutMs: Long): RootResult {
        val existing = synchronized(sessionLock) { activeSession }
        val session: ShellSession
        val reused: Boolean
        if (existing != null && existing.isAlive()) {
            session = existing
            reused = true
        } else {
            existing?.let { runCatching { it.destroy() } }
            synchronized(sessionLock) { activeSession = null }
            session = try {
                sessionFactory().also { created -> synchronized(sessionLock) { activeSession = created } }
            } catch (_: Exception) {
                return unavailableResult()
            }
            reused = false
        }

        val token = UUID.randomUUID().toString().replace("-", "")
        val script = buildSentinelScript(shellCommand, token)
        val writeSucceeded = try {
            session.writeCommand(script)
            true
        } catch (_: IOException) {
            false
        }

        val active = if (writeSucceeded) {
            session
        } else {
            discardSession(session)
            if (!reused) return unavailableResult()
            val fresh = try {
                sessionFactory().also { created -> synchronized(sessionLock) { activeSession = created } }
            } catch (_: Exception) {
                return unavailableResult()
            }
            try {
                fresh.writeCommand(script)
            } catch (_: IOException) {
                discardSession(fresh)
                return unavailableResult()
            }
            fresh
        }

        return awaitSentinelOutput(active, token, timeoutMs)
    }

    private fun awaitSentinelOutput(
        session: ShellSession,
        token: String,
        timeoutMs: Long,
    ): RootResult {
        val sentinelRegex = Regex("^__FINALSLR_DONE_${Regex.escape(token)}:(\\d+)__$")
        val readFuture = CompletableFuture.supplyAsync {
            readUntilSentinel(session, sentinelRegex)
        }
        val outcome = try {
            readFuture.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            discardSession(session)
            return RootResult(null, "", errorCode = "ROOT_PROCESS_INTERRUPTED")
        } catch (_: TimeoutException) {
            discardSession(session)
            return RootResult(
                exitCode = null,
                output = "",
                timedOut = true,
                errorCode = "ROOT_COMMAND_TIMEOUT",
            )
        } catch (_: Exception) {
            discardSession(session)
            return unavailableResult()
        }

        if (outcome.eofBeforeSentinel) {
            discardSession(session)
            return unavailableResult()
        }
        return RootResult(
            exitCode = outcome.exitCode,
            output = outcome.output,
        )
    }

    private fun readUntilSentinel(session: ShellSession, sentinelRegex: Regex): ReadOutcome {
        val lines = mutableListOf<String>()
        var accumulatedBytes = 0
        while (true) {
            val line = try {
                session.readLine()
            } catch (_: IOException) {
                return ReadOutcome(eofBeforeSentinel = true, exitCode = null, output = "")
            } ?: return ReadOutcome(eofBeforeSentinel = true, exitCode = null, output = "")

            val match = sentinelRegex.matchEntire(line)
            if (match != null) {
                val exitCode = match.groupValues[1].toIntOrNull()
                if (lines.isNotEmpty() && lines.last().isEmpty()) {
                    lines.removeAt(lines.lastIndex)
                }
                val output = lines.joinToString("\n")
                return ReadOutcome(eofBeforeSentinel = false, exitCode = exitCode, output = output)
            }

            if (accumulatedBytes < MAX_OUTPUT_BYTES) {
                val separator = if (lines.isEmpty()) 0 else 1
                val lineBytes = line.toByteArray(StandardCharsets.UTF_8)
                val remaining = MAX_OUTPUT_BYTES - accumulatedBytes - separator
                if (remaining > 0) {
                    if (lineBytes.size <= remaining) {
                        lines += line
                        accumulatedBytes += separator + lineBytes.size
                    } else {
                        lines += String(lineBytes, 0, remaining, StandardCharsets.UTF_8)
                        accumulatedBytes = MAX_OUTPUT_BYTES
                    }
                } else {
                    accumulatedBytes = MAX_OUTPUT_BYTES
                }
            }
        }
    }

    private fun discardSession(session: ShellSession) {
        runCatching { session.destroy() }
        synchronized(sessionLock) {
            if (activeSession === session) {
                activeSession = null
            }
        }
    }

    private fun buildSentinelScript(shellCommand: String, token: String): String {
        val body = if (shellCommand.contains('\n') || shellCommand.contains("set -e")) {
            // Subshell isolates "set -eu" exits so multi-line swap scripts never terminate the persistent su session.
            "(\n$shellCommand\n)"
        } else {
            shellCommand
        }
        return "$body\n__finalslr_ec=${'$'}?\nprintf '\\n__FINALSLR_DONE_${token}:%d__\\n' \"${'$'}__finalslr_ec\""
    }

    private fun unavailableResult() = RootResult(
        exitCode = null,
        output = "",
        errorCode = "ROOT_PROCESS_UNAVAILABLE",
    )

    private data class ReadOutcome(
        val eofBeforeSentinel: Boolean,
        val exitCode: Int?,
        val output: String,
    )

    private companion object {
        const val MAX_OUTPUT_BYTES = 16 * 1024
    }
}

private fun startMagiskSession(): ShellSession {
    // "-t 0" = Magisk global mount namespace. Without it, Android 11+ app-data
    // isolation hides /data/user/0/<other-package> from the app's root shell.
    val process = ProcessBuilder("su", "-t", "0")
        .redirectErrorStream(true)
        .start()
    return ProcessShellSession(process)
}

private class ProcessShellSession(
    private val process: Process,
) : ShellSession {
    private val writer: BufferedWriter = process.outputStream.bufferedWriter(StandardCharsets.UTF_8)
    private val reader: BufferedReader = process.inputStream.bufferedReader(StandardCharsets.UTF_8)

    override fun writeCommand(script: String) {
        writer.write(script)
        writer.newLine()
        writer.flush()
    }

    override fun readLine(): String? = reader.readLine()

    override fun isAlive(): Boolean = process.isAlive

    override fun destroy() {
        runCatching { writer.close() }
        runCatching { reader.close() }
        process.destroyForcibly()
    }
}
