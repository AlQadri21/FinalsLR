package com.finals.lr.platform.root

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.BlockingQueue
import java.util.concurrent.LinkedBlockingQueue

class PersistentRootShellTest {
    @Test
    fun reusesSingleSessionAcrossSequentialCommands() = runBlocking {
        var sessionsCreated = 0
        val session = ScriptedShellSession { script ->
            val token = extractToken(script)
            if (script.startsWith("id\n")) {
                listOf("uid=0(root)", "", "__FINALSLR_DONE_${token}:0__")
            } else {
                listOf("1234", "", "__FINALSLR_DONE_${token}:0__")
            }
        }
        val runner = PersistentRootProcessRunner {
            sessionsCreated++
            session
        }

        val first = runner.run("id", timeoutMs = 2_000L)
        val second = runner.run("pidof com.linecorp.LGRGS", timeoutMs = 2_000L)

        assertEquals(1, sessionsCreated)
        assertEquals(0, first.exitCode)
        assertEquals("uid=0(root)", first.output)
        assertEquals(0, second.exitCode)
        assertEquals("1234", second.output)
    }

    @Test
    fun returnsEmptyOutputCleanlyWhenPidofFindsNoProcess() = runBlocking {
        val session = ScriptedShellSession { script ->
            val token = extractToken(script)
            if (script.startsWith("id\n")) {
                listOf("uid=0(root)", "", "__FINALSLR_DONE_${token}:0__")
            } else {
                listOf("", "__FINALSLR_DONE_${token}:1__")
            }
        }
        val runner = PersistentRootProcessRunner { session }

        val result = runner.run("pidof com.linecorp.LGRGS", timeoutMs = 2_000L)

        assertEquals(1, result.exitCode)
        assertEquals("", result.output)
        assertTrue(result.output.isBlank())
    }

    @Test
    fun wrapsMultilineSetEuScriptInSubshellSoSessionSurvives() = runBlocking {
        val capturedScripts = mutableListOf<String>()
        val session = ScriptedShellSession { script ->
            capturedScripts += script
            val token = extractToken(script)
            if (script.startsWith("id\n")) {
                listOf("uid=0(root)", "", "__FINALSLR_DONE_${token}:0__")
            } else {
                listOf("abc123", "", "__FINALSLR_DONE_${token}:0__")
            }
        }
        val runner = PersistentRootProcessRunner { session }

        val result = runner.run("set -eu\nsha256sum /data/user/0/x", timeoutMs = 2_000L)

        assertEquals(0, result.exitCode)
        assertEquals("abc123", result.output)
        // Script pertama adalah probe `id` pembuka sesi; perintah aslinya terakhir.
        assertTrue(capturedScripts.last().startsWith("(\nset -eu\n"))
    }

    @Test
    fun reconnectsOnceWhenReusedSessionPipeBreaks() = runBlocking {
        var sessionsCreated = 0
        var writes = 0
        val session1 = ScriptedShellSession { script ->
            writes++
            // Probe + perintah run pertama lolos; tulis run kedua putus.
            if (writes > 2) throw IOException("Broken pipe")
            val token = extractToken(script)
            listOf("uid=0(root)", "", "__FINALSLR_DONE_${token}:0__")
        }
        var session2Writes = 0
        val session2 = ScriptedShellSession { script ->
            session2Writes++
            val token = extractToken(script)
            // Tulis pertama = probe `id` pembuka sesi (harus uid=0),
            // tulis berikutnya = perintah asli.
            if (session2Writes == 1) {
                listOf("uid=0(root)", "", "__FINALSLR_DONE_${token}:0__")
            } else {
                listOf("ok", "", "__FINALSLR_DONE_${token}:0__")
            }
        }
        val runner = PersistentRootProcessRunner {
            sessionsCreated++
            if (sessionsCreated == 1) session1 else session2
        }

        val first = runner.run("id", timeoutMs = 2_000L)
        val second = runner.run("id", timeoutMs = 2_000L)

        assertEquals(2, sessionsCreated)
        assertTrue(session1.destroyed)
        assertEquals(0, first.exitCode)
        assertEquals(0, second.exitCode)
        assertEquals("ok", second.output)
    }

    @Test
    fun timeoutDestroysSessionAndReturnsCommandTimeout() = runBlocking {
        val hangingSession = HangingShellSession()
        val runner = PersistentRootProcessRunner { hangingSession }

        val result = runner.run("screencap /sdcard/x.raw", timeoutMs = 50L)

        assertTrue(result.timedOut)
        assertFalse(result.succeeded)
        assertEquals("ROOT_COMMAND_TIMEOUT", result.errorCode)
        assertTrue(hangingSession.destroyed)
    }

    @Test
    fun closeDestroysActiveSessionAndNextRunStartsFreshSession() = runBlocking {
        var sessionsCreated = 0
        val createdSessions = mutableListOf<ScriptedShellSession>()
        val runner = PersistentRootProcessRunner {
            sessionsCreated++
            ScriptedShellSession { script ->
                val token = extractToken(script)
                listOf("uid=0(root)", "", "__FINALSLR_DONE_${token}:0__")
            }.also { createdSessions += it }
        }
        val shell = MagiskRootShell(runner)

        shell.execute(CheckEffectiveUid)
        shell.close()

        assertEquals(1, sessionsCreated)
        assertTrue(createdSessions[0].destroyed)

        shell.execute(CheckEffectiveUid)
        assertEquals(2, sessionsCreated)
        shell.close()
        assertTrue(createdSessions[1].destroyed)
    }

    @Test
    fun fallsBackToPlainSuWhenMagiskFlagSessionEof() = runBlocking {
        val attempted = mutableListOf<RootSessionKind>()
        val events = mutableListOf<String>()
        val runner = PersistentRootProcessRunner(
            attempts = listOf(
                RootSessionAttempt(RootSessionKind.MAGISK_GLOBAL) {
                    attempted += RootSessionKind.MAGISK_GLOBAL
                    // Su bawaan MuMu tidak mengenal "-t 0": proses mati
                    // (EOF) sebelum sentinel, tanpa shell root.
                    EofShellSession(listOf("su: unknown option -- t", "usage: su [USER]"))
                },
                RootSessionAttempt(RootSessionKind.PLAIN_SU) {
                    attempted += RootSessionKind.PLAIN_SU
                    ScriptedShellSession { script ->
                        val token = extractToken(script)
                        listOf("uid=0(root) gid=0(root)", "", "__FINALSLR_DONE_${token}:0__")
                    }
                },
                RootSessionAttempt(RootSessionKind.SU_ZERO) {
                    attempted += RootSessionKind.SU_ZERO
                    error("su 0 tidak boleh dicoba bila su polos berhasil")
                },
            ),
            onEvent = { events += it },
        )

        val result = runner.run("id", timeoutMs = 2_000L)

        assertEquals(0, result.exitCode)
        assertEquals("uid=0(root) gid=0(root)", result.output)
        assertEquals(
            listOf(RootSessionKind.MAGISK_GLOBAL, RootSessionKind.PLAIN_SU),
            attempted,
        )
        assertEquals("su-polos", runner.activeRootPathLabel)
        assertTrue(events.any { it.contains("root-jalur") && it.contains("su-polos") })
        assertTrue(events.any { it.contains("flag-tidak-dikenal") })
    }

    @Test
    fun fallsBackWhenMagiskSessionEofSilently() = runBlocking {
        var plainTried = false
        val runner = PersistentRootProcessRunner(
            attempts = listOf(
                RootSessionAttempt(RootSessionKind.MAGISK_GLOBAL) { EofShellSession(emptyList()) },
                RootSessionAttempt(RootSessionKind.PLAIN_SU) {
                    plainTried = true
                    ScriptedShellSession { script ->
                        val token = extractToken(script)
                        listOf("uid=0(root)", "", "__FINALSLR_DONE_${token}:0__")
                    }
                },
            ),
        )

        val result = runner.run("id", timeoutMs = 2_000L)

        assertEquals(0, result.exitCode)
        assertTrue(plainTried)
        assertEquals("su-polos", runner.activeRootPathLabel)
    }

    @Test
    fun doesNotFallbackWhenMagiskDeniesPermission() = runBlocking {
        var plainTried = false
        val events = mutableListOf<String>()
        val runner = PersistentRootProcessRunner(
            attempts = listOf(
                RootSessionAttempt(RootSessionKind.MAGISK_GLOBAL) {
                    EofShellSession(listOf("Permission denied"))
                },
                RootSessionAttempt(RootSessionKind.PLAIN_SU) {
                    plainTried = true
                    error("penolakan Magisk tidak boleh di-bypass lewat su polos")
                },
            ),
            onEvent = { events += it },
        )

        val result = runner.run("id", timeoutMs = 2_000L)

        assertFalse(result.succeeded)
        assertEquals("ROOT_PROCESS_UNAVAILABLE", result.errorCode)
        assertFalse(plainTried)
        assertEquals(null, runner.activeRootPathLabel)
        assertTrue(events.any { it.contains("izin-ditolak") })
    }

    @Test
    fun magiskGlobalStaysFirstAndUnchangedWhenItWorks() = runBlocking {
        val attempted = mutableListOf<RootSessionKind>()
        val events = mutableListOf<String>()
        val runner = PersistentRootProcessRunner(
            attempts = listOf(
                RootSessionAttempt(RootSessionKind.MAGISK_GLOBAL) {
                    attempted += RootSessionKind.MAGISK_GLOBAL
                    ScriptedShellSession { script ->
                        val token = extractToken(script)
                        listOf("uid=0(root)", "", "__FINALSLR_DONE_${token}:0__")
                    }
                },
                RootSessionAttempt(RootSessionKind.PLAIN_SU) {
                    attempted += RootSessionKind.PLAIN_SU
                    error("jalur HP yang berhasil tidak boleh menyentuh fallback")
                },
            ),
            onEvent = { events += it },
        )

        val first = runner.run("id", timeoutMs = 2_000L)
        val second = runner.run("id", timeoutMs = 2_000L)

        assertEquals(0, first.exitCode)
        assertEquals(0, second.exitCode)
        assertEquals(listOf(RootSessionKind.MAGISK_GLOBAL), attempted)
        assertEquals("magisk-global", runner.activeRootPathLabel)
        assertTrue(events.any { it.contains("root-jalur aktif=magisk-global") })
        assertFalse(events.any { it.contains("fallback") })
    }

    @Test
    fun fallsBackWhenFirstSessionIsNotRoot() = runBlocking {
        val runner = PersistentRootProcessRunner(
            attempts = listOf(
                RootSessionAttempt(RootSessionKind.MAGISK_GLOBAL) {
                    ScriptedShellSession { script ->
                        val token = extractToken(script)
                        listOf("uid=10123(u0_a123)", "", "__FINALSLR_DONE_${token}:0__")
                    }
                },
                RootSessionAttempt(RootSessionKind.PLAIN_SU) {
                    ScriptedShellSession { script ->
                        val token = extractToken(script)
                        listOf("uid=0(root)", "", "__FINALSLR_DONE_${token}:0__")
                    }
                },
            ),
        )

        val result = runner.run("id", timeoutMs = 2_000L)

        assertEquals(0, result.exitCode)
        assertEquals("uid=0(root)", result.output)
        assertEquals("su-polos", runner.activeRootPathLabel)
    }

    @Test
    fun defaultAttemptsOrderIsMagiskThenPlainThenSuZero() {
        assertEquals(
            listOf(
                RootSessionKind.MAGISK_GLOBAL,
                RootSessionKind.PLAIN_SU,
                RootSessionKind.SU_ZERO,
            ),
            RootSessionKind.entries.toList(),
        )
        assertEquals(listOf("su", "-t", "0"), RootSessionKind.MAGISK_GLOBAL.command)
        assertEquals(listOf("su"), RootSessionKind.PLAIN_SU.command)
        assertEquals(listOf("su", "0"), RootSessionKind.SU_ZERO.command)
    }

    private fun extractToken(script: String): String {
        val match = Regex("__FINALSLR_DONE_([a-f0-9]+):").find(script)
            ?: error("Missing sentinel in script: $script")
        return match.groupValues[1]
    }

    private class ScriptedShellSession(
        private val responder: (String) -> List<String>,
    ) : ShellSession {
        private val lines: BlockingQueue<String> = LinkedBlockingQueue()
        @Volatile
        var alive = true
        @Volatile
        var destroyed = false

        override fun writeCommand(script: String) {
            responder(script).forEach { lines.put(it) }
        }

        override fun readLine(): String? = if (!alive) null else lines.take()

        override fun isAlive(): Boolean = alive

        override fun destroy() {
            destroyed = true
            alive = false
        }
    }

    /** Sesi yang langsung EOF sesudah baris diagnostik (su menolak flag/izin). */
    private class EofShellSession(
        private val diagnosticLines: List<String>,
    ) : ShellSession {
        private val lines: BlockingQueue<String> = LinkedBlockingQueue(diagnosticLines)
        @Volatile
        var destroyed = false

        override fun writeCommand(script: String) = Unit

        override fun readLine(): String? = lines.poll()

        override fun isAlive(): Boolean = false

        override fun destroy() {
            destroyed = true
        }
    }

    private class HangingShellSession : ShellSession {
        @Volatile
        var alive = true
        @Volatile
        var destroyed = false
        private val lock = Object()

        override fun writeCommand(script: String) = Unit

        override fun readLine(): String? {
            synchronized(lock) {
                while (!destroyed) {
                    lock.wait(200L)
                }
            }
            return null
        }

        override fun isAlive(): Boolean = alive

        override fun destroy() {
            destroyed = true
            alive = false
            synchronized(lock) {
                lock.notifyAll()
            }
        }
    }
}
