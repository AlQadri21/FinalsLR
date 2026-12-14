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
    private val processRunner: RootProcessRunner = PersistentRootProcessRunner(
        attempts = PersistentRootProcessRunner.defaultAttempts(),
    ),
) : RootShell, AutoCloseable {

    constructor(
        onEvent: (String) -> Unit,
        fallbackAllowed: () -> Boolean = { false },
    ) : this(
        PersistentRootProcessRunner(
            attempts = PersistentRootProcessRunner.defaultAttempts(),
            onEvent = onEvent,
            fallbackAllowed = fallbackAllowed,
        ),
    )

    override val activeRootPathLabel: String?
        get() = (processRunner as? PersistentRootProcessRunner)?.activeRootPathLabel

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

/**
 * Jalur membuka sesi root, dicoba berurutan.
 *
 * [MAGISK_GLOBAL] selalu pertama dan persis seperti perilaku HP selama
 * ini: `su -t 0` (global mount namespace Magisk, supaya
 * `/data/user/0/<package-lain>` terlihat). Su bawaan emulator
 * (MuMu/LDPlayer) tidak mengenal flag `-t`, prosesnya langsung mati
 * sebelum shell root terbuka dan tidak pernah ada popup persetujuan —
 * di situlah [PLAIN_SU] lalu [SU_ZERO] menjadi fallback. Penolakan
 * izin yang eksplisit tidak pernah di-fallback: jalur lain tidak boleh
 * dipakai untuk melewati keputusan pengguna.
 */
internal enum class RootSessionKind(
    val label: String,
    val command: List<String>,
) {
    MAGISK_GLOBAL("magisk-global", listOf("su", "-t", "0")),
    PLAIN_SU("su-polos", listOf("su")),
    SU_ZERO("su-0", listOf("su", "0")),
}

internal class RootSessionAttempt(
    val kind: RootSessionKind,
    val factory: () -> ShellSession,
)

internal class PersistentRootProcessRunner(
    private val attempts: List<RootSessionAttempt>,
    private val onEvent: (String) -> Unit = {},
    /** Fokus HP: fallback su/su 0 hanya bila emulator terdeteksi. Default test lama: boleh. */
    private val fallbackAllowed: () -> Boolean = { true },
) : RootProcessRunner {

    /** Konstruktor lama untuk test: satu jalur saja, tanpa fallback. */
    internal constructor(
        sessionFactory: () -> ShellSession,
    ) : this(
        attempts = listOf(RootSessionAttempt(RootSessionKind.MAGISK_GLOBAL, sessionFactory)),
    )

    private val mutex = Mutex()
    private val sessionLock = Any()
    private var activeSession: ShellSession? = null

    @Volatile
    private var activeKind: RootSessionKind? = null

    val activeRootPathLabel: String?
        get() = activeKind?.label

    @Volatile
    private var lastEvent: String? = null

    override suspend fun run(shellCommand: String, timeoutMs: Long): RootResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            executeLocked(shellCommand, timeoutMs)
        }
    }

    override fun close() {
        // Lewat mutex yang sama dengan run(): tidak menutup sesi di
        // tengah perintah. Bila mutex sedang dipakai, tunggu sebentar
        // lewat tryLock berulang terbatas, lalu tetap tutup (stop darurat).
        var locked = false
        repeat(50) {
            if (mutex.tryLock()) { locked = true; return@repeat }
            Thread.sleep(20L)
        }
        try {
            val current = synchronized(sessionLock) {
                activeSession.also { activeSession = null }
            }
            activeKind = null
            current?.let { runCatching { it.destroy() } }
        } finally {
            if (locked) mutex.unlock()
        }
    }

    private fun executeLocked(shellCommand: String, timeoutMs: Long): RootResult {
        val existing = synchronized(sessionLock) { activeSession }
        val session = if (existing != null && existing.isAlive()) {
            existing
        } else {
            existing?.let { runCatching { it.destroy() } }
            synchronized(sessionLock) { activeSession = null }
            activeKind = null
            when (val established = establishSession(timeoutMs)) {
                is EstablishOutcome.Ready -> established.session
                is EstablishOutcome.Failed -> return established.result
            }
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
            // Pipa sesi lama putus: buka sesi baru (urutan jalur yang sama,
            // Magisk dulu) dan kirim ulang perintah yang belum terkirim.
            discardSession(session)
            val fresh = when (val established = establishSession(timeoutMs)) {
                is EstablishOutcome.Ready -> established.session
                is EstablishOutcome.Failed -> return established.result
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

    /**
     * Membuka sesi root baru dan membuktikan `uid=0` lewat probe `id`
     * sebelum perintah asli dikirim. Fallback ke jalur berikutnya hanya
     * bila sesi terbukti tidak bekerja (gagal start, EOF sebelum
     * sentinel, atau shell bukan root) — bukan bila izin ditolak
     * eksplisit dan bukan bila probe timeout (popup persetujuan bisa
     * saja sedang menunggu keputusan pengguna).
     */
    private fun establishSession(timeoutMs: Long): EstablishOutcome {
        val probeTimeoutMs = minOf(timeoutMs, PROBE_TIMEOUT_MS).coerceAtLeast(1L)
        var fallbackFrom: RootSessionKind? = null
        var fallbackReason: String? = null

        for ((attemptIndex, attempt) in attempts.withIndex()) {
            if (attemptIndex > 0 && !fallbackAllowed()) {
                logEvent("root-jalur fallback-dimatiikan=hp alasan=bukan-emulator")
                return EstablishOutcome.Failed(unavailableResult())
            }
            val session = try {
                attempt.factory()
            } catch (_: Exception) {
                logEvent(
                    "root-jalur gagal-start=${attempt.kind.label} alasan=proses-tidak-bisa-dimulai",
                )
                fallbackFrom = attempt.kind
                fallbackReason = "gagal-start"
                continue
            }

            val token = UUID.randomUUID().toString().replace("-", "")
            val probeScript = buildSentinelScript("id", token)
            try {
                session.writeCommand(probeScript)
            } catch (_: IOException) {
                discardUnregistered(session)
                logEvent("root-jalur gagal-tulis=${attempt.kind.label} alasan=pipa-putus")
                fallbackFrom = attempt.kind
                fallbackReason = "pipa-putus"
                continue
            }

            when (val probe = awaitProbe(session, token, probeTimeoutMs)) {
                is ProbeOutcome.Root -> {
                    synchronized(sessionLock) { activeSession = session }
                    activeKind = attempt.kind
                    if (fallbackFrom != null) {
                        logEvent(
                            "root-jalur aktif=${attempt.kind.label} " +
                                "fallback-dari=${fallbackFrom.label} alasan=$fallbackReason",
                        )
                    } else {
                        logEvent("root-jalur aktif=${attempt.kind.label}")
                    }
                    return EstablishOutcome.Ready(session)
                }
                is ProbeOutcome.Denied -> {
                    discardUnregistered(session)
                    logEvent(
                        "root-jalur ditolak=${attempt.kind.label} alasan=izin-ditolak " +
                            "tanpa-fallback",
                    )
                    return EstablishOutcome.Failed(unavailableResult())
                }
                is ProbeOutcome.Terminal -> {
                    discardUnregistered(session)
                    return EstablishOutcome.Failed(probe.result)
                }
                is ProbeOutcome.Unusable -> {
                    discardUnregistered(session)
                    logEvent(
                        "root-jalur tidak-bisa-dipakai=${attempt.kind.label} " +
                            "alasan=${probe.reason}",
                    )
                    fallbackFrom = attempt.kind
                    fallbackReason = probe.reason
                    continue
                }
            }
        }
        return EstablishOutcome.Failed(unavailableResult())
    }

    private fun awaitProbe(session: ShellSession, token: String, timeoutMs: Long): ProbeOutcome {
        val sentinelRegex = Regex("^__FINALSLR_DONE_${Regex.escape(token)}:(\\d+)__$")
        val readFuture = CompletableFuture.supplyAsync {
            readUntilSentinel(session, sentinelRegex)
        }
        val outcome = try {
            readFuture.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return ProbeOutcome.Terminal(
                RootResult(null, "", errorCode = "ROOT_PROCESS_INTERRUPTED"),
            )
        } catch (_: TimeoutException) {
            // Bisa jadi popup Magisk/Superuser sedang menunggu pengguna:
            // jangan fallback, jangan buka sesi kedua.
            return ProbeOutcome.Terminal(
                RootResult(
                    exitCode = null,
                    output = "",
                    timedOut = true,
                    errorCode = "ROOT_COMMAND_TIMEOUT",
                ),
            )
        } catch (_: Exception) {
            return ProbeOutcome.Unusable("sesi-eof")
        }

        if (outcome.eofBeforeSentinel) {
            return when {
                DENIAL_PATTERN.containsMatchIn(outcome.output) -> ProbeOutcome.Denied
                UNKNOWN_FLAG_PATTERN.containsMatchIn(outcome.output) ->
                    ProbeOutcome.Unusable("flag-tidak-dikenal")
                else -> ProbeOutcome.Unusable("sesi-eof")
            }
        }
        if (outcome.exitCode == 0 && ROOT_UID_PATTERN.containsMatchIn(outcome.output)) {
            return ProbeOutcome.Root
        }
        return when {
            DENIAL_PATTERN.containsMatchIn(outcome.output) -> ProbeOutcome.Denied
            else -> ProbeOutcome.Unusable("bukan-root")
        }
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
                return ReadOutcome(
                    eofBeforeSentinel = true,
                    exitCode = null,
                    output = lines.joinToString("\n"),
                )
            } ?: return ReadOutcome(
                eofBeforeSentinel = true,
                exitCode = null,
                output = lines.joinToString("\n"),
            )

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
                activeKind = null
            }
        }
    }

    private fun discardUnregistered(session: ShellSession) {
        runCatching { session.destroy() }
    }

    private fun logEvent(line: String) {
        // Status Pengaturan dicek berulang; baris identik berurutan tidak
        // perlu membanjiri log.
        if (line == lastEvent) return
        lastEvent = line
        runCatching { onEvent(line) }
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

    private sealed interface EstablishOutcome {
        data class Ready(val session: ShellSession) : EstablishOutcome
        data class Failed(val result: RootResult) : EstablishOutcome
    }

    private sealed interface ProbeOutcome {
        data object Root : ProbeOutcome
        data object Denied : ProbeOutcome
        data class Unusable(val reason: String) : ProbeOutcome
        data class Terminal(val result: RootResult) : ProbeOutcome
    }

    private data class ReadOutcome(
        val eofBeforeSentinel: Boolean,
        val exitCode: Int?,
        val output: String,
    )

    companion object {
        private const val MAX_OUTPUT_BYTES = 16 * 1024
        private const val PROBE_TIMEOUT_MS = 15_000L
        private val ROOT_UID_PATTERN = Regex("""(?:^|\s)uid=0\(root\)(?:\s|$)""")
        private val DENIAL_PATTERN = Regex(
            """permission denied|access denied|not allowed|request denied|izin ditolak""",
            RegexOption.IGNORE_CASE,
        )
        private val UNKNOWN_FLAG_PATTERN = Regex(
            """unknown option|invalid option|unrecognized|illegal option|bad option|usage:""",
            RegexOption.IGNORE_CASE,
        )

        internal fun defaultAttempts(): List<RootSessionAttempt> =
            RootSessionKind.entries.map { kind ->
                RootSessionAttempt(kind) { startSession(kind) }
            }
    }
}

private fun startSession(kind: RootSessionKind): ShellSession {
    // "-t 0" = Magisk global mount namespace. Without it, Android 11+ app-data
    // isolation hides /data/user/0/<other-package> from the app's root shell.
    // Jalur itu selalu dicoba pertama; su polos/`su 0` hanya fallback
    // emulator yang su bawaannya tidak mengenal flag Magisk.
    val process = ProcessBuilder(kind.command)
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
