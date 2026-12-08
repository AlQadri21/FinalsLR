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
            listOf("", "__FINALSLR_DONE_${token}:1__")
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
            listOf("abc123", "", "__FINALSLR_DONE_${token}:0__")
        }
        val runner = PersistentRootProcessRunner { session }

        val result = runner.run("set -eu\nsha256sum /data/user/0/x", timeoutMs = 2_000L)

        assertEquals(0, result.exitCode)
        assertEquals("abc123", result.output)
        assertTrue(capturedScripts.single().startsWith("(\nset -eu\n"))
    }

    @Test
    fun reconnectsOnceWhenReusedSessionPipeBreaks() = runBlocking {
        var sessionsCreated = 0
        var failNextWrite = false
        val session1 = ScriptedShellSession { script ->
            if (failNextWrite) throw IOException("Broken pipe")
            failNextWrite = true
            val token = extractToken(script)
            listOf("uid=0(root)", "", "__FINALSLR_DONE_${token}:0__")
        }
        val session2 = ScriptedShellSession { script ->
            val token = extractToken(script)
            listOf("ok", "", "__FINALSLR_DONE_${token}:0__")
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
