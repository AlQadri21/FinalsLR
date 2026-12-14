package com.finals.lr.automation

import android.graphics.Bitmap
import android.graphics.Rect
import com.finals.lr.automation.bot.AutoBotConfig
import com.finals.lr.automation.bot.PassiveTermsWatcher
import com.finals.lr.automation.bot.PixelBox
import com.finals.lr.automation.bot.TermsCheckbox
import com.finals.lr.automation.bot.TermsOfUseLayout
import com.finals.lr.automation.ocr.OcrEngine
import com.finals.lr.automation.ocr.OcrResult
import com.finals.lr.automation.ocr.OcrStatus
import com.finals.lr.domain.model.ScreenPoint
import com.finals.lr.platform.game.InputController
import com.finals.lr.platform.game.ScreenCapture
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PassiveTermsWatcherTest {
    @Test
    fun autoTicksUncheckedBoxesAndTapsAgreeWhileBotOffAndHidesOverlayOnce() = runBlocking {
        val termsFrames = ArrayDeque<TermsOfUseLayout?>(
            listOf(
                sampleLayout(checked = listOf(false, false, false)),
                sampleLayout(checked = listOf(true, false, false)),
                sampleLayout(checked = listOf(true, true, false)),
                sampleLayout(checked = listOf(true, true, true)),
            ),
        )
        var focusedCalls = 0
        val input = RecordingInput()
        val overlayEvents = mutableListOf<String>()
        var captures = 0

        val watcher = PassiveTermsWatcher(
            isTermsWindowFocused = {
                focusedCalls++
                // True for initial check + 4 action loops; becomes false after Agree is tapped
                focusedCalls <= 5
            },
            frameSource = object : ScreenCapture {
                override suspend fun capture(): Bitmap {
                    captures++
                    return allocateStub(Bitmap::class.java) as Bitmap
                }
            },
            inputController = input,
            ocr = staticOcr("Terms of Use"),
            isBotOrTaskBusy = { false },
            configProvider = { fastConfig() },
            termsDetector = { termsFrames.removeFirstOrNull() },
            withOverlayHidden = { block ->
                overlayEvents += "hide"
                try {
                    block()
                } finally {
                    overlayEvents += "restore"
                }
            },
            initialRenderDelayMs = 0L,
            retryWaitMs = 1L,
        )

        val accepted = watcher.acceptCurrentTermsSession()

        assertTrue(accepted)
        assertEquals(listOf("hide", "restore"), overlayEvents)
        assertEquals(4, captures)
        assertEquals(
            listOf(
                ScreenPoint(980, 350),
                ScreenPoint(980, 750),
                ScreenPoint(980, 930),
                ScreenPoint(380, 1090),
            ),
            input.taps,
        )
    }

    @Test
    fun retriesWhileWebViewIsLoadingAndAcceptsOnceRendered() = runBlocking {
        val termsFrames = ArrayDeque<TermsOfUseLayout?>(
            listOf(
                null,
                null,
                sampleLayout(checked = listOf(false, true, true)),
                sampleLayout(checked = listOf(true, true, true)),
            ),
        )
        var focusedChecks = 0
        val input = RecordingInput()

        val watcher = PassiveTermsWatcher(
            isTermsWindowFocused = {
                focusedChecks++
                focusedChecks <= 5
            },
            frameSource = stubCapture(),
            inputController = input,
            ocr = staticOcr("Terms of Use"),
            isBotOrTaskBusy = { false },
            configProvider = { fastConfig() },
            termsDetector = { termsFrames.removeFirstOrNull() },
            withOverlayHidden = { block -> block() },
            initialRenderDelayMs = 0L,
            retryWaitMs = 1L,
        )

        val accepted = watcher.acceptCurrentTermsSession()

        assertTrue(accepted)
        assertEquals(listOf(ScreenPoint(980, 350), ScreenPoint(380, 1090)), input.taps)
    }

    @Test
    fun skipsAllCapturesAndTapsWhenBusyDisabledOrUnfocused() = runBlocking {
        var captures = 0
        val input = RecordingInput()
        var busy = true
        var autoAcceptEnabled = true
        var focused = true

        val captureCounter = object : ScreenCapture {
            override suspend fun capture(): Bitmap {
                captures++
                return allocateStub(Bitmap::class.java) as Bitmap
            }
        }

        val busyWatcher = PassiveTermsWatcher(
            isTermsWindowFocused = { focused },
            frameSource = captureCounter,
            inputController = input,
            ocr = staticOcr("Terms of Use"),
            isBotOrTaskBusy = { busy },
            configProvider = { fastConfig(autoAccept = autoAcceptEnabled) },
            termsDetector = { sampleLayout(checked = listOf(false, false, false)) },
            withOverlayHidden = { block -> block() },
            initialRenderDelayMs = 0L,
            retryWaitMs = 1L,
        )
        assertFalse(busyWatcher.acceptCurrentTermsSession())
        assertEquals(0, captures)

        busy = false
        autoAcceptEnabled = false
        assertFalse(busyWatcher.acceptCurrentTermsSession())
        assertEquals(0, captures)

        // When Terms window is not focused during runLoop, zero captures must occur.
        autoAcceptEnabled = true
        focused = false
        val idleWatcher = PassiveTermsWatcher(
            isTermsWindowFocused = { false },
            frameSource = captureCounter,
            inputController = input,
            ocr = staticOcr("Terms of Use"),
            isBotOrTaskBusy = { false },
            configProvider = { fastConfig(autoAccept = true) },
            termsDetector = { sampleLayout(checked = listOf(false, false, false)) },
            withOverlayHidden = { block -> block() },
            pollIntervalMs = 5L,
            initialRenderDelayMs = 0L,
        )
        val job = launch { idleWatcher.runLoop() }
        delay(25L)
        job.cancelAndJoin()

        assertEquals(0, captures)
        assertTrue(input.taps.isEmpty())
    }

    @Test
    fun doesNotToggleCheckboxOffWhenFreshDetectionStillShowsUnchecked() = runBlocking {
        // Jalur pasif punya cacat yang sama dengan bot utama: satu bacaan
        // "belum tercentang" sesudah tap langsung dibalas tap ulang, dan
        // checkbox adalah toggle sehingga centang justru lepas. Perilaku
        // baru: tunggu verifikasi, ulangi maks sekali sesudah dua pengamatan
        // segar berturut-turut, lalu berhenti tanpa mengetuk Agree.
        val termsFrames = ArrayDeque<TermsOfUseLayout?>(
            List(8) { sampleLayout(checked = listOf(false, false, false)) },
        )
        val input = RecordingInput()
        val watcher = PassiveTermsWatcher(
            isTermsWindowFocused = { true },
            frameSource = stubCapture(),
            inputController = input,
            ocr = staticOcr("Terms of Use"),
            isBotOrTaskBusy = { false },
            configProvider = { fastConfig() },
            termsDetector = { termsFrames.removeFirstOrNull() },
            withOverlayHidden = { block -> block() },
            initialRenderDelayMs = 0L,
            retryWaitMs = 1L,
        )

        val accepted = watcher.acceptCurrentTermsSession()

        assertFalse(accepted)
        assertEquals(2, input.taps.count { it == ScreenPoint(980, 350) })
        assertEquals(2, input.taps.size)
        assertFalse(ScreenPoint(380, 1090) in input.taps)
    }

    @Test
    fun failsClosedWithZeroTapsWhenOcrDoesNotMatchTerms() = runBlocking {
        val input = RecordingInput()
        val watcher = PassiveTermsWatcher(
            isTermsWindowFocused = { true },
            frameSource = stubCapture(),
            inputController = input,
            ocr = staticOcr("Special Shop Offer"),
            isBotOrTaskBusy = { false },
            configProvider = { fastConfig() },
            termsDetector = { sampleLayout(checked = listOf(false, false, false)) },
            withOverlayHidden = { block -> block() },
            initialRenderDelayMs = 0L,
            retryWaitMs = 1L,
            maxSessionWaitPolls = 3,
        )

        val accepted = watcher.acceptCurrentTermsSession()

        assertFalse(accepted)
        assertTrue(input.taps.isEmpty())
        assertEquals(0, input.swipes)
    }

    private fun fastConfig(autoAccept: Boolean = true) = AutoBotConfig(
        pollIntervalMs = 1L,
        postTapDelayMs = 1L,
        autoAcceptTerms = autoAccept,
        termsCheckboxDelayMs = 1L,
    )

    private fun stubCapture(): ScreenCapture = object : ScreenCapture {
        override suspend fun capture(): Bitmap = allocateStub(Bitmap::class.java) as Bitmap
    }

    private fun staticOcr(text: String): OcrEngine = object : OcrEngine {
        override suspend fun read(frame: Bitmap, region: Rect?): OcrResult =
            OcrResult(OcrStatus.SUCCESS, text)
    }

    private fun sampleLayout(
        checked: List<Boolean>,
        includeAgree: Boolean = true,
    ): TermsOfUseLayout {
        val ys = listOf(350, 750, 930)
        val boxes = checked.mapIndexed { idx, isChecked ->
            val cy = ys[idx]
            val box = PixelBox(955, cy - 25, 1005, cy + 25)
            TermsCheckbox(bounds = box, center = ScreenPoint(980, cy), isChecked = isChecked)
        }
        val agreeBox = if (includeAgree) PixelBox(310, 1060, 450, 1120) else null
        return TermsOfUseLayout(
            headerBounds = PixelBox(0, 64, 1079, 176),
            checkboxes = boxes,
            agreeBounds = agreeBox,
            agreeCenter = agreeBox?.centerPoint(),
        )
    }

    private class RecordingInput : InputController {
        val taps = mutableListOf<ScreenPoint>()
        var swipes = 0
        override suspend fun tap(point: ScreenPoint) {
            taps += point
        }
        override suspend fun tap(point: ScreenPoint, displayWidth: Int, displayHeight: Int) {
            taps += point
        }
        override suspend fun swipe(from: ScreenPoint, to: ScreenPoint, durationMs: Long) {
            swipes++
        }
        override suspend fun swipe(
            from: ScreenPoint,
            to: ScreenPoint,
            durationMs: Long,
            displayWidth: Int,
            displayHeight: Int,
        ) {
            swipes++
        }
    }

    private companion object {
        fun allocateStub(type: Class<*>): Any {
            val unsafeClass = Class.forName("sun.misc.Unsafe")
            val field = unsafeClass.getDeclaredField("theUnsafe")
            field.isAccessible = true
            val unsafe = field.get(null)
            return unsafeClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, type)
        }
    }
}
