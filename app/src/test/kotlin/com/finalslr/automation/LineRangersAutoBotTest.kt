package com.finals.lr.automation

import android.graphics.Bitmap
import android.graphics.Rect
import com.finals.lr.automation.bot.AutoBotConfig
import com.finals.lr.automation.bot.LineRangersAutoBot
import com.finals.lr.automation.bot.PixelBox
import com.finals.lr.automation.bot.TermsCheckbox
import com.finals.lr.automation.bot.TermsOfUseLayout
import com.finals.lr.automation.bot.isNetworkErrorText
import com.finals.lr.automation.bot.isVividButtonPixel
import com.finals.lr.automation.ocr.OcrEngine
import com.finals.lr.automation.ocr.OcrResult
import com.finals.lr.automation.ocr.OcrStatus
import com.finals.lr.automation.recovery.RecoveryManager
import com.finals.lr.automation.recovery.RecoveryResult
import com.finals.lr.automation.template.MatchResult
import com.finals.lr.automation.template.Template
import com.finals.lr.automation.template.TemplateMatcher
import com.finals.lr.data.db.RunLedger
import com.finals.lr.data.vault.Sha256Hasher
import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.BotMode
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.model.RunResult
import com.finals.lr.domain.model.ScreenPoint
import com.finals.lr.domain.model.TaskType
import com.finals.lr.domain.runner.RunEvent
import com.finals.lr.domain.runner.RunnerPreflight
import com.finals.lr.domain.runner.RunnerRecoveryContext
import com.finals.lr.domain.runner.TemplateResolver
import com.finals.lr.platform.game.GameProcessController
import com.finals.lr.platform.game.InputController
import com.finals.lr.platform.game.ProfileSwitcher
import com.finals.lr.platform.game.ScreenCapture
import com.finals.lr.platform.game.SwapResult
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LineRangersAutoBotTest {
    @Test
    fun completesTitlePopupsDailyRewardAndGiftBoxClaimFlow() = runBlocking {
        // Sequence of visible template IDs per captured frame:
        // 1: tap-to-start -> tapped
        // 2: yellow-close-x (Attendance Event) -> tapped
        // 3: green-ok-btn (Received rewards OK) -> tapped
        // 4: yellow-close-x (Notice banner) -> tapped
        // 5: giftbox-btn (Clean Lobby!) -> tapped to open Gift Box
        // 6: accept-all-btn (Gift Box open!) -> tapped
        // 7: green-ok-btn (Accept all gifts? OK) -> tapped
        // 8: yellow-close-x (Close Gift Box) -> tapped & done
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
            ),
        )
        val harness = BotHarness(frames)

        val events = harness.bot.run(ProfileId("Brown-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()

        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Brown-1")) })
        assertTrue(TaskType.DAILY_LOGIN in harness.ledger.completed)
        assertTrue(TaskType.EVENTS in harness.ledger.completed)
        assertEquals(8, harness.input.taps.size)
        assertFalse(harness.recovery.called)
    }

    @Test
    fun handlesEmptyGiftBoxCleanlyViaOcr() = runBlocking {
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
            ),
        )
        val harness = BotHarness(
            frames = frames,
            ocrText = "GIFT BOX 0/200",
        )

        val events = harness.bot.run(ProfileId("Cony-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()

        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Cony-1")) })
        assertTrue(TaskType.DAILY_LOGIN in harness.ledger.completed)
        assertTrue(TaskType.EVENTS in harness.ledger.completed)
    }

    @Test
    fun rootDeniedStopsBeforeTouchingGameOrProfiles() = runBlocking {
        val harness = BotHarness(ArrayDeque(), rootReady = false)

        val events = harness.bot.run(ProfileId("Sally-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()

        assertTrue(events.any { (it as? RunEvent.Failed)?.errorCode == "ROOT_DENIED" })
        assertTrue(harness.input.taps.isEmpty())
    }

    @Test
    fun unreadyModeFailsClosedBeforeTouchingGameOrProfiles() = runBlocking {
        val harness = BotHarness(ArrayDeque(), mode = BotMode.MID)

        val events = harness.bot.run(ProfileId("Mid-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()

        assertTrue(events.any { (it as? RunEvent.Failed)?.errorCode == "MID_TASK_LIST_NOT_CONFIGURED" })
        assertEquals(0, harness.stopCalls)
        assertEquals(0, harness.swapCalls)
        assertEquals(0, harness.launchCalls)
        assertTrue(harness.input.taps.isEmpty())
    }

    @Test
    fun alreadyCompletedProfileEmitsAlreadyCompleteWithoutLaunchingGame() = runBlocking {
        val harness = BotHarness(ArrayDeque()).apply {
            ledger.completed += TaskType.DAILY_LOGIN
            ledger.completed += TaskType.EVENTS
        }

        val events = harness.bot.run(ProfileId("Moon-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()

        assertTrue(events.any { it == RunEvent.AlreadyComplete(ProfileId("Moon-1")) })
        assertTrue(harness.input.taps.isEmpty())
    }

    @Test
    fun skipsRestartAndSwapWhenProfileIsAlreadyRunning() = runBlocking {
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
            ),
        )
        val harness = BotHarness(frames = frames, alreadyRunning = true)

        val events = harness.bot.run(ProfileId("James-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()

        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("James-1")) })
        assertEquals(0, harness.stopCalls)
        assertEquals(0, harness.swapCalls)
        assertEquals(0, harness.launchCalls)
    }

    @Test
    fun vividButtonPixelAcceptsActiveYellowAndGreenAndRejectsGreyAndDimmed() {
        assertTrue(isVividButtonPixel(0xFFFFDC28.toInt()))
        assertTrue(isVividButtonPixel(0xFF00C83C.toInt()))
        assertFalse(isVividButtonPixel(0xFF8A8A8A.toInt()))
        assertFalse(isVividButtonPixel(0xFF55490D.toInt()))
    }

    @Test
    fun networkErrorDialogRetriesOnceThenFailsFastWithNetworkError() = runBlocking {
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
            ),
        )
        val harness = BotHarness(
            frames = frames,
            ocrText = "Network error. Please try again later.",
        )

        val events = harness.bot.run(ProfileId("Edward-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()

        assertTrue(isNetworkErrorText("Network error. Please try again later."))
        assertTrue("events=$events", events.any { (it as? RunEvent.Failed)?.errorCode == "NETWORK_ERROR" })
        // 1 tap for Tap to Start + 1 retry OK tap before 2nd Network error fails fast.
        assertEquals(2, harness.input.taps.size)
        assertTrue(harness.recovery.called)
    }

    @Test
    fun extraNetworkErrorKeywordsTriggerFastNetworkErrorFailure() = runBlocking {
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
            ),
        )
        val harness = BotHarness(
            frames = frames,
            ocrText = "Server sedang sibuk kode 503.",
            extraKeywords = listOf("kode 503"),
        )

        val events = harness.bot.run(ProfileId("Edward-2"), LineRangersAutoBot.defaultTaskDefinitions()).toList()

        assertTrue(isNetworkErrorText("Server sedang sibuk kode 503.", listOf("kode 503")))
        assertTrue("events=$events", events.any { (it as? RunEvent.Failed)?.errorCode == "NETWORK_ERROR" })
        assertEquals(2, harness.input.taps.size)
    }

    @Test
    fun authenticationFailedPhrasesMatchNetworkErrorAndRetryThenFailCleanly() = runBlocking {
        assertTrue(isNetworkErrorText("Authentication failed. Please try again."))
        assertTrue(isNetworkErrorText("Auth failed."))
        assertTrue(isNetworkErrorText("Failed to authenticate account."))
        assertTrue(isNetworkErrorText("Authorization failed. Please log in again."))
        assertTrue(isNetworkErrorText("Login failed. Please try again."))
        assertTrue(isNetworkErrorText("Verification failed."))
        assertFalse(isNetworkErrorText("Gift Box 0/200"))

        val bootAuthFrames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
            ),
        )
        val bootHarness = BotHarness(
            frames = bootAuthFrames,
            ocrText = "Authentication failed. Please try again.",
            networkRetryDelayMs = 25L,
        )
        val startedAt = System.nanoTime()
        val bootEvents = bootHarness.bot.run(ProfileId("Auth-Boot-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L

        assertTrue("events=$bootEvents", bootEvents.any { (it as? RunEvent.Failed)?.errorCode == "NETWORK_ERROR" })
        assertEquals(2, bootHarness.input.taps.size)
        assertTrue("Expected retry backoff >= 15ms, got ${elapsedMs}ms", elapsedMs >= 15L)

        val giftBoxAuthFrames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
            ),
        )
        val giftBoxHarness = BotHarness(
            frames = giftBoxAuthFrames,
            ocrText = "Authentication failed. Please try again.",
        )
        val giftBoxEvents = giftBoxHarness.bot.run(ProfileId("Auth-Gift-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()

        assertTrue("events=$giftBoxEvents", giftBoxEvents.any { (it as? RunEvent.Failed)?.errorCode == "NETWORK_ERROR" })
        assertFalse(TaskType.EVENTS in giftBoxHarness.ledger.completed)
        // Taps: giftbox -> accept-all -> first auth-failed OK retry (2nd hit fails before tapping OK).
        assertEquals(3, giftBoxHarness.input.taps.size)
    }

    @Test
    fun autoChecksAndAcceptsTermsOfUseInPhaseOneBeforeEnteringGame() = runBlocking {
        val termsFrames = ArrayDeque<TermsOfUseLayout?>(
            listOf(
                sampleTermsLayout(checked = listOf(false, false, false)),
                sampleTermsLayout(checked = listOf(true, false, false)),
                sampleTermsLayout(checked = listOf(true, true, false)),
                sampleTermsLayout(checked = listOf(true, true, true)),
            ),
        )
        val frames = ArrayDeque(
            listOf(
                emptySet(),
                emptySet(),
                emptySet(),
                emptySet(),
                setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
            ),
        )
        val harness = BotHarness(
            frames = frames,
            ocrText = "Terms of Use",
            termsFrames = termsFrames,
        )

        val events = harness.bot.run(ProfileId("Brown-Terms-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()

        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Brown-Terms-1")) })
        assertEquals(
            listOf(
                ScreenPoint(980, 350),
                ScreenPoint(980, 750),
                ScreenPoint(980, 930),
                ScreenPoint(380, 1090),
            ),
            harness.input.taps.take(4),
        )
        assertEquals(10, harness.input.taps.size)
    }

    @Test
    fun autoChecksRemainingBoxesAndAcceptsTermsInPhaseTwoPopupLoop() = runBlocking {
        val termsFrames = ArrayDeque<TermsOfUseLayout?>(
            listOf(
                null,
                sampleTermsLayout(checked = listOf(true, false, false)),
                sampleTermsLayout(checked = listOf(true, true, false)),
                sampleTermsLayout(checked = listOf(true, true, true)),
            ),
        )
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
                emptySet(),
                emptySet(),
                emptySet(),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
            ),
        )
        val harness = BotHarness(
            frames = frames,
            ocrText = "Terms of Use",
            termsFrames = termsFrames,
        )

        val events = harness.bot.run(ProfileId("Cony-Terms-2"), LineRangersAutoBot.defaultTaskDefinitions()).toList()

        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Cony-Terms-2")) })
        assertFalse(ScreenPoint(980, 350) in harness.input.taps)
        assertEquals(
            listOf(
                ScreenPoint(980, 750),
                ScreenPoint(980, 930),
                ScreenPoint(380, 1090),
            ),
            harness.input.taps.subList(1, 4),
        )
    }

    @Test
    fun scrollsWhenAgreeButtonIsBelowFoldAndThenAcceptsTerms() = runBlocking {
        val termsFrames = ArrayDeque<TermsOfUseLayout?>(
            listOf(
                sampleTermsLayout(checked = listOf(true, true, true), includeAgree = false),
                sampleTermsLayout(checked = listOf(true, true, true), includeAgree = true),
            ),
        )
        val frames = ArrayDeque(
            listOf(
                emptySet(),
                emptySet(),
                setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
            ),
        )
        val harness = BotHarness(
            frames = frames,
            ocrText = "Terms of Use",
            termsFrames = termsFrames,
        )

        val events = harness.bot.run(ProfileId("Sally-Terms-3"), LineRangersAutoBot.defaultTaskDefinitions()).toList()

        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Sally-Terms-3")) })
        assertEquals(1, harness.input.swipes)
        assertEquals(ScreenPoint(380, 1090), harness.input.taps.first())
    }

    @Test
    fun ignoresVisualTermsCandidateWhenOcrTextDoesNotMatchOrFeatureDisabled() = runBlocking {
        val mismatchedOcrHarness = BotHarness(
            frames = ArrayDeque(
                listOf(
                    setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
                    setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                    setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
                    setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                    setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
                ),
            ),
            ocrText = "Event Shop Bonus",
            termsFrames = ArrayDeque(listOf(sampleTermsLayout(checked = listOf(false, false, false)))),
        )

        val mismatchedEvents = mismatchedOcrHarness.bot
            .run(ProfileId("Moon-Terms-4"), LineRangersAutoBot.defaultTaskDefinitions())
            .toList()
        assertTrue(mismatchedEvents.any { it == RunEvent.Completed(ProfileId("Moon-Terms-4")) })
        assertFalse(ScreenPoint(980, 350) in mismatchedOcrHarness.input.taps)
        assertFalse(ScreenPoint(380, 1090) in mismatchedOcrHarness.input.taps)

        val disabledHarness = BotHarness(
            frames = ArrayDeque(
                listOf(
                    setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
                    setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                    setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
                    setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                    setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
                ),
            ),
            ocrText = "Terms of Use",
            termsFrames = ArrayDeque(listOf(sampleTermsLayout(checked = listOf(false, false, false)))),
            autoAcceptTerms = false,
        )

        val disabledEvents = disabledHarness.bot
            .run(ProfileId("Moon-Terms-5"), LineRangersAutoBot.defaultTaskDefinitions())
            .toList()
        assertTrue(disabledEvents.any { it == RunEvent.Completed(ProfileId("Moon-Terms-5")) })
        assertFalse(ScreenPoint(980, 350) in disabledHarness.input.taps)
    }

    @Test
    fun stuckTermsScreenFailsWithTermsAcceptTimeout() = runBlocking {
        val stuckTerms = ArrayDeque<TermsOfUseLayout?>(
            List(20) { sampleTermsLayout(checked = listOf(true, true, true), includeAgree = true) },
        )
        val frames = ArrayDeque(List(20) { emptySet<String>() })
        val harness = BotHarness(
            frames = frames,
            ocrText = "Terms of Use",
            termsFrames = stuckTerms,
            bootTimeoutMs = 10_000L,
        )

        val events = harness.bot.run(ProfileId("Edward-Terms-6"), LineRangersAutoBot.defaultTaskDefinitions()).toList()

        assertTrue(
            "events=$events",
            events.any { (it as? RunEvent.Failed)?.errorCode == "TERMS_ACCEPT_TIMEOUT" },
        )
        assertEquals(16, harness.input.taps.size)
        assertTrue(harness.recovery.called)
    }

    @Test
    fun waitsPostSwapLaunchDelayBetweenProfileSwapAndGameLaunch() = runBlocking {
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
            ),
        )
        val harness = BotHarness(
            frames = frames,
            postSwapLaunchDelayMs = 50L,
        )

        val events = harness.bot.run(ProfileId("Brown-Settle-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()

        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Brown-Settle-1")) })
        val gapMs = (harness.launchTimestampNs - harness.swapTimestampNs) / 1_000_000L
        assertTrue("Expected >= 35ms settle gap between switchTo and launch, got ${gapMs}ms", gapMs >= 35L)
    }

    private fun sampleTermsLayout(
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

    private class BotHarness(
        private val frames: ArrayDeque<Set<String>>,
        private val rootReady: Boolean = true,
        private val ocrText: String = "OK",
        private val alreadyRunning: Boolean = false,
        private val extraKeywords: List<String> = emptyList(),
        private val termsFrames: ArrayDeque<TermsOfUseLayout?> = ArrayDeque(),
        private val autoAcceptTerms: Boolean = true,
        private val mode: BotMode = BotMode.NEW,
        bootTimeoutMs: Long = 2_000L,
        postSwapLaunchDelayMs: Long = 0L,
        networkRetryDelayMs: Long = 1L,
    ) {
        val input = RecordingInput()
        val ledger = MemoryLedger()
        val recovery = RecordingRecovery()
        var stopCalls = 0
        var swapCalls = 0
        var launchCalls = 0
        var swapTimestampNs = 0L
        var launchTimestampNs = 0L
        private var currentVisible: Set<String> = emptySet()

        val bot = LineRangersAutoBot(
            preflight = object : RunnerPreflight {
                override suspend fun checkRoot() = rootReady
                override suspend fun checkPermissions() = true
            },
            profileSwitcher = object : ProfileSwitcher {
                override suspend fun switchTo(profileId: ProfileId): SwapResult {
                    swapCalls++
                    swapTimestampNs = System.nanoTime()
                    return SwapResult(
                        profileId = profileId,
                        activeHash = Sha256Hasher.hash(profileId.value.toByteArray()),
                        backupPath = "/backup/dummy.xml",
                    )
                }
            },
            gameController = object : GameProcessController {
                override suspend fun stop() {
                    stopCalls++
                }
                override suspend fun launch() {
                    launchCalls++
                    launchTimestampNs = System.nanoTime()
                }
                override suspend fun restart() = Unit
            },
            frameSource = object : ScreenCapture {
                override suspend fun capture(): Bitmap {
                    currentVisible = if (frames.isEmpty()) emptySet() else frames.removeFirst()
                    return allocateStub(Bitmap::class.java) as Bitmap
                }
            },
            inputController = input,
            matcher = object : TemplateMatcher {
                override fun find(frame: Bitmap, template: Template, minConfidence: Float): MatchResult {
                    return if (template.id in currentVisible) {
                        MatchResult(true, 0.96f, allocateStub(Rect::class.java) as Rect)
                    } else {
                        MatchResult(false, 0.10f, null)
                    }
                }
            },
            ocr = object : OcrEngine {
                override suspend fun read(frame: Bitmap, region: Rect?) =
                    OcrResult(OcrStatus.SUCCESS, ocrText)
            },
            templateResolver = TemplateResolver { id -> Template(id, "2340x1080", "/dummy/$id.png") },
            ledger = ledger,
            recovery = recovery,
            config = AutoBotConfig(
                mode = mode,
                bootTimeoutMs = bootTimeoutMs,
                popupTimeoutMs = 2_000L,
                giftBoxTimeoutMs = 2_000L,
                pollIntervalMs = 1L,
                postTapDelayMs = 1L,
                networkRetryDelayMs = networkRetryDelayMs,
                autoAcceptTerms = autoAcceptTerms,
                termsCheckboxDelayMs = 1L,
                postSwapLaunchDelayMs = postSwapLaunchDelayMs,
            ),
            localDate = { LocalDate.of(2026, 12, 7) },
            isProfileAlreadyRunning = { alreadyRunning },
            extraNetworkErrorKeywordsProvider = { extraKeywords },
            termsDetector = {
                if (termsFrames.isEmpty()) null else termsFrames.removeFirst()
            },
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

    private class MemoryLedger : RunLedger {
        val completed = mutableSetOf<TaskType>()
        override suspend fun isComplete(profileId: ProfileId, localDate: LocalDate, taskType: TaskType) =
            taskType in completed
        override suspend fun markComplete(profileId: ProfileId, localDate: LocalDate, taskType: TaskType, result: RunResult) {
            completed += taskType
        }
        override suspend fun recordFailure(
            profileId: ProfileId,
            localDate: LocalDate,
            taskType: TaskType,
            state: AutomationState,
            errorCode: String,
        ) = Unit
    }

    private class RecordingRecovery : RecoveryManager {
        var called = false
        override suspend fun recover(context: RunnerRecoveryContext): RecoveryResult {
            called = true
            return RecoveryResult(false, true)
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
