package com.finals.lr.platform.game

import com.finals.lr.domain.model.ActiveDisplayMapping
import com.finals.lr.domain.model.ScreenPoint
import com.finals.lr.platform.root.ForceStop
import com.finals.lr.platform.root.InputSwipe
import com.finals.lr.platform.root.InputTap
import com.finals.lr.platform.root.IsPackageRunning
import com.finals.lr.platform.root.LaunchPackage
import com.finals.lr.platform.root.RootCommand
import com.finals.lr.platform.root.RootResult
import com.finals.lr.platform.root.RootShell
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameAdapterTest {
    @Test
    fun restartStopsAndConfirmsStoppedBeforeLaunching() = runBlocking {
        val shell = FakeRootShell(
            isPackageRunning = listOf(
                RootResult(exitCode = 1, output = ""),
            ),
        )
        val controller = RootGameProcessController(shell)

        controller.restart()

        assertEquals(
            listOf(
                ForceStop("com.linecorp.LGRGS"),
                IsPackageRunning,
                LaunchPackage("com.linecorp.LGRGS"),
            ),
            shell.commands,
        )
    }

    @Test
    fun stopWaitsPostStopSettleDelayBeforeReturning() = runBlocking {
        val shell = FakeRootShell(
            isPackageRunning = listOf(RootResult(exitCode = 1, output = "")),
        )
        val controller = RootGameProcessController(
            rootShell = shell,
            postStopSettleMs = 40L,
        )

        val startedNs = System.nanoTime()
        controller.stop()
        val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L

        assertTrue("Expected >= 30ms settle wait, got ${elapsedMs}ms", elapsedMs >= 30L)
    }

    @Test
    fun inputAdapterUsesTypedTapAndSwipeCommands() = runBlocking {
        val shell = FakeRootShell()
        val input = RootInputController(shell)

        input.tap(ScreenPoint(100, 200))
        input.swipe(ScreenPoint(100, 200), ScreenPoint(300, 500), durationMs = 400)

        assertEquals(
            listOf(
                InputTap(ScreenPoint(100, 200)),
                InputSwipe(ScreenPoint(100, 200), ScreenPoint(300, 500), 400),
            ),
            shell.commands,
        )
    }

    @Test
    fun emulatorTapIsMappedBackTo720pAndHpTapUnchanged() = runBlocking {
        try {
            val shell = FakeRootShell()
            val input = RootInputController(shell)
            // HP (default): tap kanonik diteruskan persis, regresi v0.7.21.
            input.tap(ScreenPoint(1964, 76), 2340, 1080)
            assertEquals(
                InputTap(ScreenPoint(1964, 76), 2340, 1080),
                shell.commands.last(),
            )
            // Emulator terdeteksi dari frame 1280x720: tap kanonik tengah
            // layar dipetakan ke tengah emulator.
            ActiveDisplayMapping.observeFrame(1280, 720)
            input.tap(ScreenPoint(1170, 540), 2340, 1080)
            assertEquals(
                InputTap(ScreenPoint(640, 360), 1280, 720),
                shell.commands.last(),
            )
            input.swipe(ScreenPoint(0, 0), ScreenPoint(2339, 1079), 300, 2340, 1080)
            assertEquals(
                InputSwipe(ScreenPoint(0, 0), ScreenPoint(1279, 719), 300, 1280, 720),
                shell.commands.last(),
            )
            // Terms portrait emulator 720x1280.
            input.tap(ScreenPoint(540, 1170), 1080, 2340)
            assertEquals(
                InputTap(ScreenPoint(360, 640), 720, 1280),
                shell.commands.last(),
            )
        } finally {
            ActiveDisplayMapping.reset()
        }
    }

    @Test
    fun unsupportedDisplayProfileFailsClosed() {
        assertTrue(DeviceDisplayProfile(1080, 2340, 440).isSupported)
        assertTrue(DeviceDisplayProfile(720, 1280, 240).isSupported)
        assertThrows<UnsupportedDisplayProfileException> {
            DeviceDisplayProfile(1200, 2000, 300).requireSupported()
        }
    }

    private class FakeRootShell(
        private val isPackageRunning: List<RootResult> = emptyList(),
    ) : RootShell {
        val commands = mutableListOf<RootCommand>()
        private var processCheckIndex = 0

        override suspend fun execute(command: RootCommand): RootResult {
            commands += command
            return when (command) {
                IsPackageRunning -> isPackageRunning.getOrElse(processCheckIndex++) {
                    RootResult(exitCode = 1, output = "")
                }
                else -> RootResult(exitCode = 0, output = "")
            }
        }
    }

    private inline fun <reified T : Throwable> assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            if (error is T) return
            throw AssertionError("Expected ${T::class.java.simpleName}, got ${error::class.java.simpleName}", error)
        }
        throw AssertionError("Expected ${T::class.java.simpleName}")
    }
}
