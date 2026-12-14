package com.finals.lr.automation

import android.graphics.Bitmap
import android.graphics.Rect
import com.finals.lr.automation.bot.AutoBotConfig
import com.finals.lr.automation.bot.LineRangersAutoBot
import com.finals.lr.automation.bot.NewAwareness
import com.finals.lr.automation.bot.NewStage
import com.finals.lr.automation.bot.PixelBox
import com.finals.lr.automation.bot.TermsCheckbox
import com.finals.lr.automation.bot.TermsOfUseLayout
import com.finals.lr.automation.bot.isNetworkErrorText
import com.finals.lr.automation.bot.isVividButtonPixel
import com.finals.lr.automation.ocr.OcrEngine
import com.finals.lr.automation.ocr.OcrResult
import com.finals.lr.automation.ocr.OcrStatus
import com.finals.lr.automation.ocr.OcrTextLine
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
import com.finals.lr.ui.overlay.OverlayVisibilityGate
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
                setOf("home_7d"),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                setOf("rewards_obtained"),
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
        assertEquals(11, harness.input.taps.size)
        assertFalse(harness.recovery.called)
    }


    @Test
    fun pressesGuestLoginAndConfirmThenPopupsLobbyGiftClaim() = runBlocking {
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_LOGIN_GUEST),
                setOf(LineRangersAutoBot.TEMPLATE_GUEST_CONFIRM),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf("home_7d"),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                setOf("rewards_obtained"),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
            ),
        )
        val harness = BotHarness(frames)
        val events = harness.bot.run(ProfileId("Guest-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Guest-1")) })
        assertEquals(10, harness.input.taps.size)
        assertTrue(TaskType.EVENTS in harness.ledger.completed)
    }

    @Test
    fun guestLoginStuckFailsInsteadOfClaimingGift() = runBlocking {
        // Layar login tidak berubah walau ditekan berulang: fail, bukan lanjut gift.
        val frames = ArrayDeque(List(20) { setOf(LineRangersAutoBot.TEMPLATE_LOGIN_GUEST) })
        val harness = BotHarness(frames)
        val events = harness.bot.run(ProfileId("Guest-2"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { (it as? RunEvent.Failed)?.errorCode == "GUEST_LOGIN_STUCK" })
        assertFalse(TaskType.EVENTS in harness.ledger.completed)
    }

    @Test
    fun giftClaimWithoutConfirmationFailsAndIsNotMarkedComplete() = runBlocking {
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf("home_7d"),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                setOf("rewards_obtained"),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
            ),
        )
        val harness = BotHarness(frames = frames, giftBoxTimeoutMs = 300L)
        val events = harness.bot.run(ProfileId("Guest-3"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { (it as? RunEvent.Failed)?.errorCode == "GIFTBOX_CLAIM_TIMEOUT" })
        assertFalse(TaskType.EVENTS in harness.ledger.completed)
    }

    @Test
    fun newAwarenessBlocksGiftAndAccountSwitchBeforeClaimVerified() {
        val awareness = NewAwareness()
        assertFalse(awareness.canEnter(NewStage.GIFT_BOX))
        assertEquals(
            listOf(NewStage.LOGIN, NewStage.POPUP, NewStage.LOBBY, NewStage.EVENT_7D, NewStage.TIKET),
            awareness.detectMissedBefore(NewStage.GIFT_BOX),
        )
        awareness.markVerified(NewStage.LOGIN)
        awareness.markVerified(NewStage.POPUP)
        awareness.markVerified(NewStage.LOBBY)
        assertFalse(awareness.canEnter(NewStage.GIFT_BOX))
        awareness.markVerified(NewStage.EVENT_7D)
        awareness.markVerified(NewStage.TIKET)
        assertTrue(awareness.canEnter(NewStage.GIFT_BOX))
        assertFalse(awareness.canEnter(NewStage.GANTI_AKUN))
        awareness.markVerified(NewStage.GIFT_BOX)
        awareness.markVerified(NewStage.CLAIM)
        assertTrue(awareness.canEnter(NewStage.GANTI_AKUN))
    }


    @Test
    fun samePopupCheckboxTappedOnceThenCloseFailureIsExplicit() = runBlocking {
        // Log HP: popup sama berputar centang don't-show + tutup sampai timeout.
        // Sekarang checkbox sekali, tutup maks 3x, lalu POPUP_CLOSE_FAILED.
        val frames = ArrayDeque(
            listOf(setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX)) +
                List(12) { setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X) },
        )
        val harness = BotHarness(
            frames = frames,
            ocrText = "Don't show today",
            ocrLines = listOf(OcrTextLine("Don't show today", 547, 970, 900, 1018)),
        )
        val events = harness.bot.run(ProfileId("Popup-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { (it as? RunEvent.Failed)?.errorCode == "POPUP_CLOSE_FAILED" })
        assertFalse(TaskType.EVENTS in harness.ledger.completed)
        // 1 checkbox + 3 tutup; checkbox tidak diulang.
        assertEquals(4, harness.input.taps.size)
    }

    @Test
    fun loadingWaitDoesNotEatPopupBudget() = runBlocking {
        // Banyak frame loading kosong sebelum popup: budget popup kecil tetap
        // cukup karena loading punya budget sendiri.
        val frames = ArrayDeque(
            listOf(setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START)) +
                List(120) { emptySet<String>() } +
                listOf(
                    setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
                    setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                    setOf("home_7d"),
                    setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                    setOf("rewards_obtained"),
                    setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                    setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
                    setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                    setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
                ),
        )
        val harness = BotHarness(
            frames = frames,
            popupTimeoutMs = 50L,
            loadingTimeoutMs = 5_000L,
        )
        val events = harness.bot.run(ProfileId("Popup-2"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Popup-2")) })
        assertTrue(TaskType.EVENTS in harness.ledger.completed)
    }

    @Test
    fun handlesEmptyGiftBoxCleanlyViaOcr() = runBlocking {
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf("home_7d"),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                setOf("rewards_obtained"),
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
                setOf("home_7d"),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                setOf("rewards_obtained"),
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
                setOf("home_7d"),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                setOf("rewards_obtained"),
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
        assertEquals(6, giftBoxHarness.input.taps.size)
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
                setOf("home_7d"),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                setOf("rewards_obtained"),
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
        assertEquals(13, harness.input.taps.size)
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
                setOf("home_7d"),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                setOf("rewards_obtained"),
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
                setOf("home_7d"),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                setOf("rewards_obtained"),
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
                    setOf("home_7d"),
                    setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                    setOf("rewards_obtained"),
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
                    setOf("home_7d"),
                    setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                    setOf("rewards_obtained"),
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

        // Agree bukan toggle, tapi mengetuknya berulang tanpa perubahan layar
        // adalah tap buta: maks 2x, lalu gagal tertutup dengan kode yang jelas.
        assertTrue(
            "events=$events",
            events.any { (it as? RunEvent.Failed)?.errorCode == "TERMS_AGREE_NOT_CONFIRMED" },
        )
        assertEquals(2, harness.input.taps.size)
        assertTrue(harness.input.taps.all { it == ScreenPoint(380, 1090) })
        assertTrue(harness.recovery.called)
    }

    @Test
    fun doesNotDoubleTapCheckboxWhenFreshDetectionStillShowsUnchecked() = runBlocking {
        // Replay log HP James 2026-12-12 06:15 (v0.7.18): checkbox Terms
        // ditekan berulang pada titik yang sama karena deteksi sesudah tap
        // masih membaca "belum tercentang" — perilaku lama mengetuk lagi
        // (toggle lepas) dan akhirnya Agree ditekan 4x tanpa hasil.
        // Perilaku baru: satu tap, tunggu verifikasi dari frame segar;
        // satu pengamatan "masih belum" belum cukup bukti untuk tap ulang;
        // sesudah 2 tap tanpa terverifikasi, gagal tertutup, bukan tap buta.
        val termsFrames = ArrayDeque<TermsOfUseLayout?>(
            List(10) { sampleTermsLayout(checked = listOf(false, false, false)) },
        )
        val frames = ArrayDeque(List(12) { emptySet<String>() })
        val harness = BotHarness(
            frames = frames,
            ocrText = "Terms of Use",
            termsFrames = termsFrames,
            bootTimeoutMs = 30_000L,
            loadingTimeoutMs = 30_000L,
        )

        val events = harness.bot.run(ProfileId("James-Terms-7"), LineRangersAutoBot.defaultTaskDefinitions()).toList()

        assertTrue(
            "events=$events",
            events.any { (it as? RunEvent.Failed)?.errorCode == "TERMS_CHECKBOX_NOT_VERIFIED" },
        )
        assertEquals(2, harness.input.taps.count { it == ScreenPoint(980, 350) })
        assertEquals(2, harness.input.taps.size)
        assertFalse(ScreenPoint(380, 1090) in harness.input.taps)
        assertTrue(harness.recovery.called)
    }

    @Test
    fun staleUncheckedReadingDoesNotRetapCheckboxBeforeVerification() = runBlocking {
        // Satu frame segar yang masih membaca "belum tercentang" sesudah tap
        // adalah bacaan basi, bukan bukti tap gagal: bot menunggu satu poll
        // lagi sebelum memutuskan. Checkbox pertama hanya ditekan sekali
        // walau layout poll kedua masih FFF.
        val termsFrames = ArrayDeque<TermsOfUseLayout?>(
            listOf(
                sampleTermsLayout(checked = listOf(false, false, false)),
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
                emptySet(),
                setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf("home_7d"),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                setOf("rewards_obtained"),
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
            bootTimeoutMs = 30_000L,
            loadingTimeoutMs = 30_000L,
        )

        val events = harness.bot.run(ProfileId("James-Terms-8"), LineRangersAutoBot.defaultTaskDefinitions()).toList()

        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("James-Terms-8")) })
        assertEquals(1, harness.input.taps.count { it == ScreenPoint(980, 350) })
        assertEquals(
            listOf(
                ScreenPoint(980, 350),
                ScreenPoint(980, 750),
                ScreenPoint(980, 930),
                ScreenPoint(380, 1090),
            ),
            harness.input.taps.take(4),
        )
    }

    @Test
    fun hidesOverlayForWholeTermsSessionAndRestoresItAfterwards() = runBlocking {
        // Laporan James 2026-12-13: overlay NEW menghalangi layar Terms.
        // Dulu overlay hanya disembunyikan sesaat saat tap lalu muncul
        // lagi selama settle/capture, jadi menghalangi checkbox/Agree
        // dan kedip tiap tap. Perilaku baru seperti PassiveTermsWatcher:
        // hilang sekali sepanjang sesi Terms, muncul lagi sesudah keluar.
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
                emptySet(), emptySet(), emptySet(), emptySet(),
                setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf("home_7d"),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                setOf("rewards_obtained"),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
            ),
        )
        val harness = BotHarness(frames = frames, ocrText = "Terms of Use", termsFrames = termsFrames)
        val visibilityEvents = mutableListOf<Boolean>()
        OverlayVisibilityGate.register(isObstructing = { true }) { visible ->
            visibilityEvents += visible
        }
        try {
            val events = harness.bot
                .run(ProfileId("James-Terms-Overlay-1"), LineRangersAutoBot.defaultTaskDefinitions())
                .toList()
            assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("James-Terms-Overlay-1")) })
            // Tepat satu hide + satu restore untuk 3 centang + Agree,
            // bukan hide/show per tap.
            assertEquals(listOf(false, true), visibilityEvents)
            assertEquals(
                listOf(
                    ScreenPoint(980, 350),
                    ScreenPoint(980, 750),
                    ScreenPoint(980, 930),
                    ScreenPoint(380, 1090),
                ),
                harness.input.taps.take(4),
            )
        } finally {
            OverlayVisibilityGate.unregister()
        }
    }

    @Test
    fun restoresOverlayWhenTermsSessionFailsClosed() = runBlocking {
        // Overlay tidak boleh tertinggal hilang (tombol Stop tidak
        // terjangkau) bila sesi Terms gagal tertutup.
        val termsFrames = ArrayDeque<TermsOfUseLayout?>(
            List(10) { sampleTermsLayout(checked = listOf(false, false, false)) },
        )
        val frames = ArrayDeque(List(12) { emptySet<String>() })
        val harness = BotHarness(
            frames = frames,
            ocrText = "Terms of Use",
            termsFrames = termsFrames,
            bootTimeoutMs = 30_000L,
            loadingTimeoutMs = 30_000L,
        )
        val visibilityEvents = mutableListOf<Boolean>()
        OverlayVisibilityGate.register(isObstructing = { true }) { visible ->
            visibilityEvents += visible
        }
        try {
            val events = harness.bot
                .run(ProfileId("James-Terms-Overlay-2"), LineRangersAutoBot.defaultTaskDefinitions())
                .toList()
            assertTrue(
                "events=$events",
                events.any { (it as? RunEvent.Failed)?.errorCode == "TERMS_CHECKBOX_NOT_VERIFIED" },
            )
            assertEquals(listOf(false, true), visibilityEvents)
        } finally {
            OverlayVisibilityGate.unregister()
        }
    }

    @Test
    fun emptyGiftBoxHeaderOpenAcceptAbsentIsTerminalNotReopened() = runBlocking {
        // Replay pola log HP 2026-12-12 06:17 + laporan James
        // 2026-12-13: Gift Box terbuka (header 0.976) tapi Accept All
        // tidak match (0.399, kosong/sudah di-claim) dan tombol X
        // terlihat. Perilaku lama menganggap X itu popup sesudah
        // lobby: tutup -> buka lagi Gift Box, berulang 3x, lalu
        // GIFTBOX_OPEN_TIMEOUT. Aturan James: kosong = sudah
        // di-claim = SELESAI sekali jalan, jangan keluar-masuk lagi.
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf("home_7d"),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                setOf("rewards_obtained"),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
            ) + List(6) {
                setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X)
            },
        )
        val harness = BotHarness(frames)
        val events = harness.bot
            .run(ProfileId("James-Gift-Kosong-1"), LineRangersAutoBot.defaultTaskDefinitions())
            .toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("James-Gift-Kosong-1")) })
        assertTrue(TaskType.EVENTS in harness.ledger.completed)
        // start, buka 7D, klaim tiket, rewards OK, buka Gift Box
        // SEKALI, tutup Gift Box sekali. Tidak ada buka ulang.
        assertEquals(6, harness.input.taps.size)
    }

    @Test
    fun leftoverGiftAfterAcceptOkIsManualTerminalNotReaccepted() = runBlocking {
        // Sesudah Accept All + OK terverifikasi, Accept All masih
        // aktif = masih ada sisa isi. Aturan James: sisa itu claim
        // manual oleh James, bot jangan memaksa claim berulang /
        // keluar-masuk. Catat, anggap tahap selesai, lanjut.
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf("home_7d"),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                setOf("rewards_obtained"),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
                setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_ACCEPT_ALL,
                    LineRangersAutoBot.TEMPLATE_GREEN_OK),
            ) + List(80) {
                setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_ACCEPT_ALL)
            },
        )
        val harness = BotHarness(frames)
        val events = harness.bot
            .run(ProfileId("James-Gift-Sisa-1"), LineRangersAutoBot.defaultTaskDefinitions())
            .toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("James-Gift-Sisa-1")) })
        assertTrue(TaskType.EVENTS in harness.ledger.completed)
        // start, 7D, tiket, rewards, gift, accept-all SEKALI, OK SEKALI.
        assertEquals(7, harness.input.taps.size)
    }

    @Test
    fun waitsPostSwapLaunchDelayBetweenProfileSwapAndGameLaunch() = runBlocking {
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf("home_7d"),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                setOf("rewards_obtained"),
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

    // --- Simulasi replay bot.log HP James v0.7.9 (2026-12-11 02:21) ---
    // Guest login -> popup_ok -> idle/loading -> popup_ok -> idle ->
    // banner tutup_popup beruntun -> lobby -> Gift Box -> claim -> ganti akun.
    @Test
    fun simulationReplayLogV079ReachesGiftBoxClaim() = runBlocking {
        val ok = setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK)
        val banner = setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X)
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_LOGIN_GUEST),
                setOf(LineRangersAutoBot.TEMPLATE_GUEST_CONFIRM),
                ok,
            ) + List(5) { emptySet<String>() } + listOf(ok) +
                List(5) { emptySet<String>() } +
                // 12 banner event beruntun seperti cleared=3..14 di log:
                // frame centang, frame tutup, frame bersih (terverifikasi hilang).
                List(12) { listOf(banner, banner, emptySet<String>()) }.flatten() +
                listOf(
                    setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                    setOf("home_7d"),
                    setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                    setOf("rewards_obtained"),
                    setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                    setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
                    ok,
                    banner,
                ),
        )
        val harness = BotHarness(frames, ocrText = "Don't show today",
            ocrLines = listOf(OcrTextLine("Don't show today", 547, 970, 900, 1018)))
        val events = harness.bot.run(ProfileId("Sim-Log-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Sim-Log-1")) })
        assertTrue(TaskType.EVENTS in harness.ledger.completed)
    }

    @Test
    fun simulationLobbyVisibleBehindEndlessBannersStillReachesGiftBox() = runBlocking {
        // Titik gagal log: banner terus datang (cleared 20+) walau lobby/ikon
        // Gift Box sudah terlihat; bot tidak boleh menunggu banner habis.
        val bannerLobby = setOf(
            LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X,
            LineRangersAutoBot.TEMPLATE_GIFTBOX,
        )
        val frames = ArrayDeque(
            listOf(setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START)) +
                List(3) { bannerLobby } +
                listOf(
                    setOf("home_7d"), setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                    setOf("rewards_obtained"),
                    setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                    setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
                    setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                    setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
                ),
        )
        val harness = BotHarness(frames)
        val events = harness.bot.run(ProfileId("Sim-Log-2"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Sim-Log-2")) })
        assertTrue(TaskType.EVENTS in harness.ledger.completed)
    }

    @Test
    fun simulationLateBannerAfterIdleAndPopupAfterLobbyClaim() = runBlocking {
        val ok = setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK)
        val banner = setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X)
        val frames = ArrayDeque(
            listOf(setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START)) +
                List(8) { emptySet<String>() } + // idle/loading
                listOf(banner, banner) + // banner datang terlambat (2 frame: tap + verifikasi)
                listOf(setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX)) + // lobby
                listOf(setOf("home_7d"), setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                    setOf("rewards_obtained"),
                    setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX)) +
                listOf(banner) + // popup muncul lagi sesudah tap Gift Box
                listOf(setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX)) + // tap gift lagi
                listOf(
                    setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
                    ok,
                    banner,
                ),
        )
        val harness = BotHarness(frames)
        val events = harness.bot.run(ProfileId("Sim-Log-3"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Sim-Log-3")) })
        assertTrue(TaskType.EVENTS in harness.ledger.completed)
    }

    @Test
    fun simulationSevenDayClaimableThenTicketThenGiftClaim() = runBlocking {
        val frames = ArrayDeque(listOf(
            setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
            setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX), // lobby
            setOf("home_7d"), setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"), setOf("rewards_obtained"),
            setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX), // balik lobby
            setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
            setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
            setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
        ))
        val harness = BotHarness(frames)
        val events = harness.bot.run(ProfileId("Sim-7D-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Sim-7D-1")) })
        // start, buka 7D, klaim glow, tutup rewards, gift, accept, ok, tutup
        assertEquals(8, harness.input.taps.size)
        assertTrue(TaskType.EVENTS in harness.ledger.completed)
    }

    @Test
    fun simulationSevenDayAlreadyClaimedThenGiftClaim() = runBlocking {
        val frames = ArrayDeque(listOf(
            setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
            setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
            setOf("home_7d"),
            setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X), // tutup layar 7D (OCR: claimed)
            setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
            setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
            setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
            setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
        ))
        val harness = BotHarness(frames, ocrText = "Already claimed")
        val events = harness.bot.run(ProfileId("Sim-7D-2"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Sim-7D-2")) })
        assertTrue(TaskType.EVENTS in harness.ledger.completed)
    }

    @Test
    fun simulationSevenDayLockedWithEvidenceThenGiftClaim() = runBlocking {
        val frames = ArrayDeque(listOf(
            setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
            setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
            setOf("home_7d"),
            setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
            setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
            setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
            setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
            setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
        ))
        val harness = BotHarness(frames, ocrText = "Locked, come back tomorrow")
        val events = harness.bot.run(ProfileId("Sim-7D-3"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Sim-7D-3")) })
    }

    @Test
    fun simulationSevenDayUnreadableDoesNotSilentlyContinueToGift() = runBlocking {
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
            ) + List(3) {
                listOf(setOf("home_7d"), setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X))
            }.flatten() + listOf(
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
            ),
        )
        val harness = BotHarness(frames, ocrText = "Event")
        val events = harness.bot.run(ProfileId("Sim-7D-4"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any {
            (it as? RunEvent.Failed)?.errorCode == "SEVEN_DAY_UNVERIFIED"
        })
        assertFalse(TaskType.EVENTS in harness.ledger.completed)
    }


    @Test
    fun simulationLobbyProvenBy7dAndGachaWhenGiftIconBelowThreshold() = runBlocking {
        // Laporan HP v0.7.10: popup selesai lalu diam, tidak buka 7D/Gift Box.
        // Ikon gift di bawah threshold, tapi home_7d+home_gacha membuktikan lobby.
        val frames = ArrayDeque(listOf(
            setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
            setOf("home_7d", "home_gacha"),
            setOf("home_7d", "home_gacha"),
            setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
            setOf("rewards_obtained"),
        ) + List(12) { setOf("home_gacha") } + listOf(
            setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
            setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
            setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
        ))
        val harness = BotHarness(frames, scores = mapOf(LineRangersAutoBot.TEMPLATE_GIFTBOX to 0.74177206f))
        val events = harness.bot.run(ProfileId("Sim-Idle-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Sim-Idle-1")) })
    }

    @Test
    fun simulationGiftScoreNearThresholdUsesPackPointAfter7dVerified() = runBlocking {
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
                setOf("home_7d", "home_gacha"),
                setOf("home_7d", "home_gacha"),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
                setOf("rewards_obtained"),
            ) + List(15) { setOf("home_gacha") } + listOf(
                setOf(LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
                setOf(LineRangersAutoBot.TEMPLATE_GREEN_OK),
                setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
            ),
        )
        val harness = BotHarness(frames, scores = mapOf(LineRangersAutoBot.TEMPLATE_GIFTBOX to 0.74177206f))
        val events = harness.bot.run(ProfileId("Sim-Idle-2"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Sim-Idle-2")) })
        assertTrue(TaskType.EVENTS in harness.ledger.completed)
    }

    @Test
    fun simulationIdleAfterPopupFailsClearLobbyNotDetected() = runBlocking {
        val banner = setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X)
        val frames = ArrayDeque(
            listOf(setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START), banner, banner) +
                List(200) { emptySet<String>() },
        )
        val harness = BotHarness(frames, clockStepMs = 1_000L)
        val events = harness.bot.run(ProfileId("Sim-Idle-3"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any {
            (it as? RunEvent.Failed)?.errorCode == "LOBBY_NOT_DETECTED"
        })
    }

    // --- Simulasi replay zip log HP v0.7.11 (2026-12-11 04:06) ---
    // Lobby terdeteksi, buka-7d tap, tapi home_7d tetap match berulang
    // (idle-7d polls 10..130), lalu rewards_obtained match berulang dan
    // bot gagal SEVEN_DAY_RETURN_TIMEOUT tanpa pernah ke Gift Box.
    // Screenshot gagal: Gift Box terbuka, dialog "Accept all gifts?"
    // CANCEL/OK, ACCEPT ALL di belakang.
    @Test
    fun simulationReplayV0711Home7dPersistsRewardsThenGiftAcceptDialog() = runBlocking {
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX, "home_7d"), // lobby
            ) + List(20) { setOf("home_7d") } + // tap 7D tidak membuka / ikon tetap terlihat
                List(6) { setOf("home_7d", "rewards_obtained") } +
                listOf(
                    // Gift Box terbuka + dialog Accept all gifts? (screenshot gagal)
                    setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_ACCEPT_ALL,
                        LineRangersAutoBot.TEMPLATE_GREEN_OK, LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
                    setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
                ),
        )
        val harness = BotHarness(frames, sevenDayTimeoutMs = 5_000L, clockStepMs = 100L)
        val events = harness.bot.run(ProfileId("Sim-0711-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Sim-0711-1")) })
        assertTrue(TaskType.EVENTS in harness.ledger.completed)
    }

    @Test
    fun simulationSevenDayPanelCloseVisibleAlongsideHome7d() = runBlocking {
        // Panel 7D terbuka tapi ikon home_7d lobby tetap match di sekitar
        // panel: tombol X panel tidak boleh terblokir cek home_7d.
        val frames = ArrayDeque(listOf(
            setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
            setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX, "home_7d"),
            setOf("home_7d", LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
            setOf("home_7d", LineRangersAutoBot.TEMPLATE_GIFTBOX),
            setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
            setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_ACCEPT_ALL,
                LineRangersAutoBot.TEMPLATE_GREEN_OK),
            setOf("rewards_obtained", "giftbox_header",
                LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
            setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
        ))
        val harness = BotHarness(frames, ocrText = "Already claimed", sevenDayTimeoutMs = 5_000L)
        val events = harness.bot.run(ProfileId("Sim-0711-2"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Sim-0711-2")) })
        assertTrue(TaskType.EVENTS in harness.ledger.completed)
    }

    @Test
    fun simulationGiftBoxAcceptAllDialogOkRewardsClose() = runBlocking {
        val frames = ArrayDeque(listOf(
            setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
            setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
            setOf("home_7d"), setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"), setOf("rewards_obtained"),
            setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
            setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
            // Dialog konfirmasi: ACCEPT ALL masih terlihat di belakang.
            setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_ACCEPT_ALL,
                LineRangersAutoBot.TEMPLATE_GREEN_OK),
            setOf("rewards_obtained"),
            setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
        ))
        val harness = BotHarness(frames)
        val events = harness.bot.run(ProfileId("Sim-0711-3"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Sim-0711-3")) })
        assertTrue(TaskType.EVENTS in harness.ledger.completed)
    }

    // --- Screenshot James 2026-12-11: panel NEW PLAYERS vs COMEBACK ---
    @Test
    fun simulationNewPlayersAttendanceGlowRewardsGiftAcceptAllAccepted() = runBlocking {
        val banner = setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X)
        val frames = ArrayDeque(listOf(
            setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
            setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX, "home_7d"), // lobby
            // Panel NEW PLAYERS Attendance Day 5: X + tiket glow slot 5.
            setOf("home_7d", LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow"),
            // "You got rewards. Check your Gift Box!" OK.
            setOf("rewards_obtained", LineRangersAutoBot.TEMPLATE_GREEN_OK,
                LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
            setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X), // tutup panel
            setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX), // lobby
            setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
            setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_ACCEPT_ALL,
                LineRangersAutoBot.TEMPLATE_GREEN_OK), // Accept all gifts? OK
            setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_GREEN_OK,
                LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X), // All gifts accepted. OK
            banner,
        ))
        val harness = BotHarness(frames, ocrText = "NEW PLAYERS Attendance Day 5")
        val events = harness.bot.run(ProfileId("Sim-NEW-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Sim-NEW-1")) })
        assertTrue(TaskType.EVENTS in harness.ledger.completed)
    }

    @Test
    fun simulationNewPlayersAlreadyClaimedNoGlowThenGift() = runBlocking {
        val banner = setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X)
        val frames = ArrayDeque(listOf(
            setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
            setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX, "home_7d"),
            // Attendance Day 3: slot 1-3 centang, sisanya abu, tanpa glow.
            banner, banner, banner, // 2 poll bukti + tap tutup X
            setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
            setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
            setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_ACCEPT_ALL,
                LineRangersAutoBot.TEMPLATE_GREEN_OK),
            banner,
        ))
        val harness = BotHarness(frames, ocrText = "NEW PLAYERS Attendance Day 3")
        val events = harness.bot.run(ProfileId("Sim-NEW-2"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Sim-NEW-2")) })
    }

    @Test
    fun simulationComebackPlayersGetYellowNotGlowThenGiftUnclaimedDialog() = runBlocking {
        val banner = setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X)
        val frames = ArrayDeque(listOf(
            setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
            setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX, "home_7d"),
            // Panel COMEBACK: GET kuning aktif; template glow ikut match
            // tiket streak abu (0.901 terukur) dan tidak boleh ditekan.
            setOf(LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X, "new_players_glow",
                "comeback_get_yellow"),
            setOf("rewards_obtained", LineRangersAutoBot.TEMPLATE_GREEN_OK,
                LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
            banner, banner, banner, // panel lagi: tidak ada GET -> tutup
            setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
            setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_ACCEPT_ALL),
            setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_ACCEPT_ALL,
                LineRangersAutoBot.TEMPLATE_GREEN_OK),
            // Dialog unclaimed gift OK.
            setOf("giftbox_header", LineRangersAutoBot.TEMPLATE_GREEN_OK,
                LineRangersAutoBot.TEMPLATE_YELLOW_CLOSE_X),
            banner,
        ))
        val harness = BotHarness(frames, ocrText = "COMEBACK PLAYERS Login streak 1 Days")
        val events = harness.bot.run(ProfileId("Sim-CB-1"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any { it == RunEvent.Completed(ProfileId("Sim-CB-1")) })
        assertTrue(TaskType.EVENTS in harness.ledger.completed)
    }

    @Test
    fun simulationSevenDayGlowWithoutPanelIsNeverTapped() = runBlocking {
        // Glow tanpa tombol X panel: panel tidak terbukti, attendance tidak
        // boleh ditekan dan status tidak boleh dianggap sudah di-claim.
        val frames = ArrayDeque(
            listOf(
                setOf(LineRangersAutoBot.TEMPLATE_TAP_TO_START),
                setOf(LineRangersAutoBot.TEMPLATE_GIFTBOX),
                setOf("home_7d"),
            ) + List(30) { setOf("new_players_glow") },
        )
        val harness = BotHarness(frames, sevenDayTimeoutMs = 2_000L, clockStepMs = 200L)
        val events = harness.bot.run(ProfileId("Sim-7D-NoPanel"), LineRangersAutoBot.defaultTaskDefinitions()).toList()
        assertTrue("events=$events", events.any {
            (it as? RunEvent.Failed)?.errorCode == "SEVEN_DAY_UNVERIFIED"
        })
        assertFalse(TaskType.EVENTS in harness.ledger.completed)
        // Hanya tap-to-start + buka 7D; tidak ada tap attendance/glow/gift.
        assertEquals(2, harness.input.taps.size)
    }

    @Test
    fun classifySevenDayPanelDistinguishesNewAndComeback() {
        assertEquals(
            com.finals.lr.automation.bot.SevenDayPanel.NEW_PLAYERS,
            com.finals.lr.automation.bot.classifySevenDayPanel("NEW PLAYERS Attendance Day 5"),
        )
        assertEquals(
            com.finals.lr.automation.bot.SevenDayPanel.COMEBACK_PLAYERS,
            com.finals.lr.automation.bot.classifySevenDayPanel("COMEBACK PLAYERS Login streak"),
        )
        assertEquals(
            com.finals.lr.automation.bot.SevenDayPanel.UNKNOWN,
            com.finals.lr.automation.bot.classifySevenDayPanel("Event"),
        )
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
        giftBoxTimeoutMs: Long = 2_000L,
        popupTimeoutMs: Long = 2_000L,
        loadingTimeoutMs: Long = 2_000L,
        private val ocrLines: List<OcrTextLine> = emptyList(),
        private val scores: Map<String, Float> = emptyMap(),
        private val clockStepMs: Long = 0L,
        sevenDayTimeoutMs: Long = 60_000L,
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
        private var fakeClockMs = 0L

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
                    fakeClockMs += clockStepMs
                    currentVisible = if (frames.isEmpty()) emptySet() else frames.removeFirst()
                    return allocateStub(Bitmap::class.java) as Bitmap
                }
            },
            inputController = input,
            matcher = object : TemplateMatcher {
                override fun find(frame: Bitmap, template: Template, minConfidence: Float): MatchResult {
                    val score = scores[template.id]
                        ?: if (template.id in currentVisible) 0.96f else 0.10f
                    return if (score >= minConfidence) {
                        MatchResult(true, score, allocateStub(Rect::class.java) as Rect)
                    } else {
                        MatchResult(false, score, null)
                    }
                }
            },
            ocr = object : OcrEngine {
                override suspend fun read(frame: Bitmap, region: Rect?) =
                    OcrResult(OcrStatus.SUCCESS, ocrText, lines = ocrLines)
            },
            templateResolver = TemplateResolver { id -> Template(id, "2340x1080", "/dummy/$id.png") },
            ledger = ledger,
            recovery = recovery,
            config = AutoBotConfig(
                mode = mode,
                bootTimeoutMs = bootTimeoutMs,
                popupTimeoutMs = popupTimeoutMs,
                loadingTimeoutMs = loadingTimeoutMs,
                giftBoxTimeoutMs = giftBoxTimeoutMs,
                sevenDayTimeoutMs = sevenDayTimeoutMs,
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
            clockMillis = { System.currentTimeMillis() + fakeClockMs },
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
