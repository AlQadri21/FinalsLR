package com.finals.lr.automation.bot

import com.finals.lr.domain.model.ActiveDisplayMapping
import com.finals.lr.domain.model.DisplayProfiles

import android.graphics.Bitmap
import android.graphics.Rect
import com.finals.lr.automation.ocr.OcrEngine
import com.finals.lr.automation.ocr.OcrStatus
import com.finals.lr.automation.recovery.RecoveryManager
import com.finals.lr.automation.recovery.RecoveryResult
import com.finals.lr.automation.template.MatchResult
import com.finals.lr.automation.template.Template
import com.finals.lr.automation.template.TemplateAction
import com.finals.lr.automation.template.TemplateMatcher
import com.finals.lr.data.db.RunLedger
import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.BotMode
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.model.RunResult
import com.finals.lr.domain.model.ScreenPoint
import com.finals.lr.domain.model.TaskType
import com.finals.lr.domain.runner.RunEvent
import com.finals.lr.domain.runner.RunnerPreflight
import com.finals.lr.domain.runner.RunnerRecoveryContext
import com.finals.lr.domain.runner.TaskDefinition
import com.finals.lr.domain.runner.TaskRunner
import com.finals.lr.domain.runner.TemplateResolver
import com.finals.lr.platform.game.GameProcessController
import com.finals.lr.platform.game.GameProcessException
import com.finals.lr.platform.game.InputController
import com.finals.lr.platform.game.ProfileSwapException
import com.finals.lr.platform.game.ProfileSwitcher
import com.finals.lr.platform.game.ScreenCapture
import com.finals.lr.platform.game.SwapResult
import com.finals.lr.ui.overlay.OverlayVisibilityGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import java.time.LocalDate

data class AutoBotConfig(
    val mode: BotMode = BotMode.NEW,
    val bootTimeoutMs: Long = 90_000L,
    // Budget aktif popup saja; jeda loading sesudah login tidak memakannya.
    val popupTimeoutMs: Long = 120_000L,
    val loadingTimeoutMs: Long = 180_000L,
    val giftBoxTimeoutMs: Long = 30_000L,
    val sevenDayTimeoutMs: Long = 60_000L,
    val sevenDayConfidence: Float = 0.85f,
    val pollIntervalMs: Long = 80L,
    val postTapDelayMs: Long = 200L,
    val networkRetryDelayMs: Long = 1_200L,
    val maxPopupTaps: Int = 40,
    val maxConsecutiveIdlePolls: Int = 90,
    val tapToStartConfidence: Float = 0.78f,
    val popupCloseConfidence: Float = 0.80f,
    val okButtonConfidence: Float = 0.84f,
    val giftBoxConfidence: Float = 0.80f,
    val acceptAllConfidence: Float = 0.80f,
    val autoAcceptTerms: Boolean = true,
    /**
     * Jeda settle sesudah mengetuk checkbox Terms of Use. Checkbox adalah
     * toggle: mengetuk lagi sebelum UI sempat menggambar centang akan
     * mematikan centang yang baru saja dinyalakan (log HP 2026-12-12:
     * titik yang sama ditekan berulang, Agree ditekan 4x tanpa hasil).
     * Lantai 600ms / langit 2.000ms diberlakukan di run() supaya config
     * OTA lama (150ms) tidak bisa mempercepatnya lagi.
     */
    val termsCheckboxDelayMs: Long = 900L,
    val postSwapLaunchDelayMs: Long = 600L,
    val dontShowTodayEnabled: Boolean = true,
    val dontShowTodayCheckboxOffsetX: Int = 48,
    val guestLoginConfidence: Float = 0.75f,
    val guestConfirmConfidence: Float = 0.85f,
    /** Toggle dari Setting NEW (new_config); false = tahap dilewati, bukan gagal. */
    val claimSevenDay: Boolean = true,
    val claimGiftBox: Boolean = true,
)

class LineRangersAutoBot(
    private val preflight: RunnerPreflight,
    private val profileSwitcher: ProfileSwitcher,
    private val gameController: GameProcessController,
    private val frameSource: ScreenCapture,
    private val inputController: InputController,
    private val matcher: TemplateMatcher,
    private val ocr: OcrEngine,
    private val templateResolver: TemplateResolver,
    private val ledger: RunLedger,
    private val recovery: RecoveryManager,
    private val config: AutoBotConfig = AutoBotConfig(),
    private val localDate: () -> LocalDate = { LocalDate.now() },
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val ensureTemplatesInstalled: () -> Unit = {},
    private val isProfileAlreadyRunning: suspend (ProfileId) -> Boolean = { false },
    private val configProvider: () -> AutoBotConfig = { config },
    private val extraNetworkErrorKeywordsProvider: () -> List<String> = { emptyList() },
    private val termsDetector: (Bitmap) -> TermsOfUseLayout? = ::detectTermsOfUse,
) : TaskRunner {

    override fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> = flow {
        val activeConfig = configProvider().let { cfg ->
            // bot-config OTA lama (poll 180/postTap 500) tidak boleh memperlambat NEW.
            cfg.copy(
                pollIntervalMs = minOf(cfg.pollIntervalMs, 80L),
                postTapDelayMs = minOf(cfg.postTapDelayMs, 200L),
                networkRetryDelayMs = minOf(cfg.networkRetryDelayMs, 1_200L),
                termsCheckboxDelayMs = minOf(
                    maxOf(cfg.termsCheckboxDelayMs, TERMS_MIN_SETTLE_MS),
                    TERMS_MAX_SETTLE_MS,
                ),
                postSwapLaunchDelayMs = minOf(cfg.postSwapLaunchDelayMs, 600L),
                maxConsecutiveIdlePolls = maxOf(cfg.maxConsecutiveIdlePolls, 90),
                // bot-config OTA lama (boot 45s/popup 90s/24 tap) terbukti habis
                // dimakan loading di HP; lantai ini tidak boleh diturunkan OTA.
                bootTimeoutMs = maxOf(cfg.bootTimeoutMs, 90_000L),
                popupTimeoutMs = maxOf(cfg.popupTimeoutMs, 120_000L),
                loadingTimeoutMs = maxOf(cfg.loadingTimeoutMs, 180_000L),
                maxPopupTaps = maxOf(cfg.maxPopupTaps, 40),
            )
        }
        val awareness = NewAwareness()
        val extraKeywords = extraNetworkErrorKeywordsProvider()
        var currentState = AutomationState.CHECK_ROOT
        var activeTaskType = TaskType.DAILY_LOGIN
        var swapResult: SwapResult? = null
        val networkErrorHits = IntArray(1)
        val termsProgress = TermsProgress()

        suspend fun transitionTo(next: AutomationState) {
            currentState = next
            emit(RunEvent.StateChanged(next))
        }

        try {
            if (!activeConfig.mode.runnable) {
                BotLog.log(
                    "BOT",
                    StateLog.format(
                        event = "mode-rejected",
                        mode = activeConfig.mode.name,
                        goal = null,
                        screen = "UNKNOWN",
                        pending = emptyList(),
                        action = "fail-closed",
                        result = activeConfig.mode.blockedReasonCode ?: "MODE_NOT_READY",
                    ),
                )
                fail(activeConfig.mode.blockedReasonCode ?: "MODE_NOT_READY")
            }
            if (activeConfig.mode != BotMode.NEW) {
                // REROLL dijalankan RerollEngine lewat ModeRoutingTaskRunner;
                // bot NEW tidak boleh diam-diam menggantikannya.
                fail("MODE_NOT_NEW")
            }
            ensureTemplatesInstalled()
            if (!preflight.checkRoot()) fail("ROOT_DENIED")
            transitionTo(AutomationState.CHECK_PERMISSIONS)
            if (!preflight.checkPermissions()) fail("PERMISSION_DENIED")
            transitionTo(AutomationState.SELECT_PROFILE)

            val today = localDate()
            val dailyDone = ledger.isComplete(profileId, today, TaskType.DAILY_LOGIN)
            val giftDone = ledger.isComplete(profileId, today, TaskType.EVENTS)
            if (dailyDone && giftDone) {
                emit(RunEvent.AlreadyComplete(profileId))
                return@flow
            }

            val templates = resolveRequiredTemplates()

            val alreadyRunning = runCatching { isProfileAlreadyRunning(profileId) }.getOrDefault(false)
            if (!alreadyRunning) {
                transitionTo(AutomationState.STOP_GAME)
                gameController.stop()
                transitionTo(AutomationState.BACKUP_ACTIVE_PROFILE)
                transitionTo(AutomationState.SWAP_PROFILE)
                swapResult = profileSwitcher.switchTo(profileId)
                transitionTo(AutomationState.VERIFY_PROFILE)
                if (activeConfig.postSwapLaunchDelayMs > 0L) {
                    delay(activeConfig.postSwapLaunchDelayMs)
                }
                transitionTo(AutomationState.LAUNCH_GAME)
                gameController.launch()
            }

            // Phase 1: Wait for title screen ("Tap to Start") or any popup/lobby
            transitionTo(AutomationState.WAIT_FOR_HOME)
            awareness.markInProgress(NewStage.LOGIN)
            waitForGameAndEnter(templates, activeConfig, extraKeywords, networkErrorHits, termsProgress, awareness)

            // Phase 2: Close all daily login / attendance / event / sale popups until clean Lobby
            transitionTo(AutomationState.LOGIN_DAILY)
            awareness.markInProgress(NewStage.POPUP)
            val giftBoxPoint = dismissPopupsUntilLobby(
                templates = templates,
                activeConfig = activeConfig,
                extraKeywords = extraKeywords,
                networkErrorHits = networkErrorHits,
                termsProgress = termsProgress,
                awareness = awareness,
            )
            // Lobby hanya terverifikasi bila login+popup beres dan ikon Gift Box terlihat.
            awareness.markVerified(NewStage.LOGIN)
            awareness.markVerified(NewStage.POPUP)
            awareness.markVerified(NewStage.LOBBY)
            BotLog.log("NEW", awareness.decisionLog("lobby-terverifikasi"))
            if (!dailyDone) {
                ledger.markComplete(
                    profileId = profileId,
                    localDate = today,
                    taskType = TaskType.DAILY_LOGIN,
                    result = RunResult(TaskType.DAILY_LOGIN, true, clockMillis()),
                )
                emit(RunEvent.TaskCompleted(TaskType.DAILY_LOGIN))
            } else {
                emit(RunEvent.TaskSkipped(TaskType.DAILY_LOGIN))
            }

            // Phase 2b: kalender 7D dulu, klaim tiketnya, baru Gift Box.
            // Toggle Setting NEW: bila 7D dimatikan, tahap dilewati (bukan gagal).
            val lobbyGiftPoint: com.finals.lr.domain.model.ScreenPoint
            if (!activeConfig.claimSevenDay) {
                BotLog.log("NEW", "Kalender 7D dimatikan di Setting NEW, tiket 7D dilewati")
                awareness.markVerified(NewStage.EVENT_7D)
                awareness.markVerified(NewStage.TIKET)
                lobbyGiftPoint = giftBoxPoint
            } else {
                awareness.markInProgress(NewStage.EVENT_7D)
                awareness.markInProgress(NewStage.TIKET)
                lobbyGiftPoint = claimSevenDayTicket(
                    templates, activeConfig, awareness,
                )
                awareness.markVerified(NewStage.EVENT_7D)
                awareness.markVerified(NewStage.TIKET)
                BotLog.log("NEW", awareness.decisionLog("tiket-7d-terverifikasi"))
            }

            // Phase 3: Open Gift Box & claim all rewards
            activeTaskType = TaskType.EVENTS
            transitionTo(AutomationState.OPEN_EVENT)
            transitionTo(AutomationState.CLAIM_TASKS)
            if (!giftDone && !activeConfig.claimGiftBox) {
                BotLog.log("NEW", "Gift Box dimatikan di Setting NEW, klaim Gift Box dilewati")
                awareness.markVerified(NewStage.GIFT_BOX)
                awareness.markVerified(NewStage.CLAIM)
                emit(RunEvent.TaskSkipped(TaskType.EVENTS))
            } else if (!giftDone) {
                if (!awareness.canEnter(NewStage.GIFT_BOX)) {
                    awareness.detectMissedBefore(NewStage.GIFT_BOX)
                    BotLog.log("NEW", awareness.decisionLog("tolak-gift-box", "tahap-sebelumnya-belum-beres"))
                    fail("NEW_STAGE_SKIPPED")
                }
                awareness.markInProgress(NewStage.GIFT_BOX)
                awareness.markInProgress(NewStage.CLAIM)
                val giftOutcome = claimGiftBox(lobbyGiftPoint, templates, activeConfig, extraKeywords, networkErrorHits, awareness)
                awareness.markVerified(NewStage.GIFT_BOX)
                awareness.markVerified(NewStage.CLAIM)
                BotLog.log("NEW", awareness.decisionLog(
                    if (giftOutcome == GiftBoxOutcome.LEFTOVER_MANUAL_CLAIM) {
                        "giftbox-sisa-claim-manual"
                    } else {
                        "claim-terverifikasi"
                    },
                    result = "giftbox=$giftOutcome",
                ))
                ledger.markComplete(
                    profileId = profileId,
                    localDate = today,
                    taskType = TaskType.EVENTS,
                    result = RunResult(TaskType.EVENTS, true, clockMillis()),
                )
                emit(RunEvent.TaskCompleted(TaskType.EVENTS))
            } else {
                // Ledger hari ini: gift/claim sudah terverifikasi pada run sebelumnya.
                awareness.markVerified(NewStage.GIFT_BOX)
                awareness.markVerified(NewStage.CLAIM)
                emit(RunEvent.TaskSkipped(TaskType.EVENTS))
            }
            if (!awareness.canEnter(NewStage.GANTI_AKUN)) {
                awareness.detectMissedBefore(NewStage.GANTI_AKUN)
                BotLog.log("NEW", awareness.decisionLog("tolak-ganti-akun", "claim-belum-beres"))
                fail("NEW_STAGE_SKIPPED")
            }
            awareness.markVerified(NewStage.GANTI_AKUN)
            BotLog.log("NEW", awareness.decisionLog("ganti-akun"))
            BotLog.log("NEW", awareness.summaryLog(failed = null, reason = "selesai"))

            transitionTo(AutomationState.VERIFY_RESULTS)
            transitionTo(AutomationState.SAVE_RUN)
            transitionTo(AutomationState.MARK_PROFILE_COMPLETE)
            transitionTo(AutomationState.NEXT_PROFILE)
            transitionTo(AutomationState.FINISHED)
            emit(RunEvent.Completed(profileId))
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                runCatching {
                    ledger.recordFailure(profileId, localDate(), activeTaskType, currentState, "RUN_CANCELLED")
                }
                runCatching {
                    recovery.recover(RunnerRecoveryContext(profileId, currentState, "RUN_CANCELLED", swapResult))
                }
            }
            throw cancelled
        } catch (failure: Throwable) {
            val errorCode = failure.toErrorCode()
            val sanitized = errorCode.takeIf { ERROR_CODE_PATTERN.matches(it) } ?: "AUTOMATION_FAILED"
            BotLog.log("NEW", awareness.summaryLog(reason = sanitized))
            if (ActiveDisplayMapping.isEmulatorActive()) {
                // Diagnostik emulator: cukup untuk kalibrasi ulang dari
                // zip log + screenshot error raw, tanpa penjelasan
                // manual. Skor template terbaik ada di baris evidence
                // sebelumnya dan templates.txt ekspor.
                BotLog.log(
                    "NEW",
                    "error-emulator profil=${ActiveDisplayMapping.activeProfileName()} " +
                        "state=${currentState.name.lowercase()} " +
                        "tahap=${awareness.currentGoal()?.label ?: "-"} " +
                        "layar=${awareness.screen} error=$sanitized " +
                        "screenshot-error=frame-emulator-asli",
                )
            }
            emit(RunEvent.StateChanged(AutomationState.FAILED))
            runCatching {
                ledger.recordFailure(profileId, localDate(), activeTaskType, currentState, sanitized)
            }
            val recoveryResult = runCatching {
                recovery.recover(RunnerRecoveryContext(profileId, currentState, sanitized, swapResult))
            }.getOrDefault(RecoveryResult(false, false))
            emit(
                RunEvent.Failed(
                    profileId = profileId,
                    state = currentState,
                    errorCode = sanitized,
                    rollbackRequired = sanitized == "PROFILE_ROLLBACK_REQUIRED" ||
                        (recoveryResult.rollbackAttempted && !recoveryResult.rollbackSucceeded),
                ),
            )
        } finally {
            // Apa pun hasil run (selesai/gagal/dihentikan), overlay tidak
            // boleh tertinggal hilang sesudah sesi Terms.
            restoreOverlayAfterTerms(termsProgress, awareness, "run-selesai")
        }
    }

    private suspend fun waitForGameAndEnter(
        templates: BotTemplates,
        activeConfig: AutoBotConfig,
        extraKeywords: List<String>,
        networkErrorHits: IntArray,
        termsProgress: TermsProgress,
        awareness: NewAwareness,
    ) {
        val deadline = clockMillis() + activeConfig.bootTimeoutMs
        var idlePolls = 0
        while (clockMillis() < deadline) {
            val frame = frameSource.capture()
            var actionTaken = false
            var alreadyInside = false
            var retriedNetworkError = false
            var termsAction = TermsAction.NONE
            try {
                if (activeConfig.autoAcceptTerms) {
                    termsAction = tryHandleTermsOfUse(frame, termsProgress, awareness)
                }
                if (termsAction == TermsAction.NONE) {
                    // Guest Login/Log In: dulu template ini tidak pernah dicari di NEW.
                    val guestConfirm = findGuestConfirm(frame, templates.guestConfirm, activeConfig)
                    val guestLogin = if (!guestConfirm.isUsable()) {
                        findGuestLogin(frame, templates.loginGuest, activeConfig)
                    } else {
                        null
                    }
                    val tapStart = if (!guestConfirm.isUsable() && guestLogin?.isUsable() != true) {
                        findTapToStart(frame, templates.tapToStart, activeConfig)
                    } else {
                        MatchResult(false, 0f, null)
                    }
                    if (guestConfirm.isUsable() || guestLogin?.isUsable() == true) {
                        awareness.observeScreen("LOGIN_GUEST")
                        BotLog.log(
                            "NEW",
                            awareness.decisionLog(
                                "tekan-guest-login",
                                evidence = if (guestConfirm.isUsable()) {
                                    "guest_confirm:${guestConfirm.confidence}"
                                } else {
                                    "login_guest:${guestLogin?.confidence}"
                                },
                            ),
                        )
                        tapLoginMatch(guestConfirm, guestLogin, frame)
                        actionTaken = true
                    } else if (tapStart.isUsable()) {
                        tapMatch(tapStart, frame)
                        actionTaken = true
                    } else {
                        val closeMatch = findCloseX(frame, templates.yellowCloseX, activeConfig)
                        val okMatch = if (!closeMatch.isUsable()) {
                            findGreenOk(frame, templates.greenOk, activeConfig)
                        } else {
                            null
                        }
                        val giftMatch = if (!closeMatch.isUsable() && okMatch?.isUsable() != true) {
                            findGiftBox(frame, templates.giftBox, activeConfig)
                        } else {
                            null
                        }

                        if (okMatch?.isUsable() == true) {
                            if (handleNetworkErrorModal(frame, okMatch, extraKeywords, networkErrorHits)) {
                                retriedNetworkError = true
                            } else {
                                alreadyInside = true
                            }
                        } else if (closeMatch.isUsable() || giftMatch?.isUsable() == true) {
                            alreadyInside = true
                        } else if (idlePolls > 0 && idlePolls % NETWORK_OCR_POLL_INTERVAL == 0 &&
                            hasNetworkErrorDialog(frame, extraKeywords)
                        ) {
                            networkErrorHits[0]++
                            if (networkErrorHits[0] >= 2) fail("NETWORK_ERROR")
                            retriedNetworkError = true
                        }
                    }
                }
            } finally {
                recycle(frame)
            }
            if (termsAction != TermsAction.NONE) {
                idlePolls = 0
                delay(
                    if (termsAction == TermsAction.TAPPED_CHECKBOX ||
                        termsAction == TermsAction.VERIFY_WAIT ||
                        termsAction == TermsAction.TAPPED_AGREE
                    ) {
                        activeConfig.termsCheckboxDelayMs
                    } else {
                        activeConfig.postTapDelayMs
                    },
                )
                continue
            }
            if (alreadyInside) return
            if (actionTaken) {
                delay(activeConfig.postTapDelayMs)
                return
            }
            if (retriedNetworkError) {
                idlePolls = 0
                delay(activeConfig.networkRetryDelayMs)
            } else {
                idlePolls++
                delay(activeConfig.pollIntervalMs)
            }
        }
        fail("GAME_BOOT_TIMEOUT")
    }

    private suspend fun dismissPopupsUntilLobby(
        templates: BotTemplates,
        activeConfig: AutoBotConfig,
        extraKeywords: List<String>,
        networkErrorHits: IntArray,
        termsProgress: TermsProgress,
        awareness: NewAwareness,
    ): ScreenPoint {
        // Budget loading dan budget popup dipisah: log HP 2026-12-11 menunjukkan
        // jeda loading 26-47 detik sesudah login memakan habis budget popup 90
        // detik, sehingga popup tidak pernah selesai dan Gift Box tidak tercapai.
        var loadingDeadline = clockMillis() + activeConfig.loadingTimeoutMs
        var popupDeadline: Long? = null
        var popupTaps = 0
        var consecutiveIdle = 0
        var loginTaps = 0
        val tracker = PopupDismissTracker()
        var lastPopupEvidence: String? = null
        var lastGiftScore: Float? = null
        var last7dScore: Float? = null
        var lastGachaScore: Float? = null
        var idleSinceMs: Long? = null

        while (true) {
            val now = clockMillis()
            if (popupDeadline != null && now >= popupDeadline) {
                BotLog.log(
                    "NEW",
                    awareness.decisionLog(
                        "popup-timeout",
                        result = "popupTaps=$popupTaps cleared=${tracker.clearedCount}",
                        evidence = lastPopupEvidence,
                    ),
                )
                fail("POPUP_DISMISS_TIMEOUT")
            }
            if (popupDeadline == null && now >= loadingDeadline) {
                BotLog.log(
                    "NEW",
                    awareness.decisionLog(
                        "loading-timeout",
                        result = "idlePolls=$consecutiveIdle",
                        evidence = lastPopupEvidence,
                    ),
                )
                fail("POPUP_LOADING_TIMEOUT")
            }
            if (popupTaps > activeConfig.maxPopupTaps) {
                BotLog.log(
                    "NEW",
                    awareness.decisionLog(
                        "popup-terlalu-banyak",
                        result = "popupTaps=$popupTaps cleared=${tracker.clearedCount}",
                        evidence = lastPopupEvidence,
                    ),
                )
                fail("POPUP_TOO_MANY")
            }
            val frame = frameSource.capture()
            var lobbyGiftPoint: ScreenPoint? = null
            var tappedPopup = false
            var tappedDontShow = false
            var progressed = false
            var retriedNetworkError = false
            var termsAction = TermsAction.NONE
            try {
                if (activeConfig.autoAcceptTerms) {
                    termsAction = tryHandleTermsOfUse(frame, termsProgress, awareness)
                }
                if (termsAction == TermsAction.NONE) {
                    // Urutan murah-dulu: popup/lobby dicek sebelum login/start,
                    // dan tidak ada lagi fallback full-frame per poll.
                    val okMatch = findGreenOk(frame, templates.greenOk, activeConfig)
                    val closeMatch = if (!okMatch.isUsable()) {
                        findCloseX(frame, templates.yellowCloseX, activeConfig)
                    } else {
                        null
                    }
                    val popupMatch = if (okMatch.isUsable()) okMatch else closeMatch
                    val popupTemplateId = if (okMatch.isUsable()) {
                        TEMPLATE_GREEN_OK
                    } else {
                        TEMPLATE_YELLOW_CLOSE_X
                    }
                    // Ikon Gift Box dicek tiap poll, juga saat banner masih ada:
                    // log HP cleared 20+ banner beruntun dan lobby tidak pernah
                    // dicek selama popup ada. Lobby terlihat = jangan tunggu
                    // banner habis selamanya.
                    val giftMatch = findGiftBox(frame, templates.giftBox, activeConfig)
                    lastGiftScore = giftMatch.confidence
                    val startMatch = if (popupMatch?.isUsable() != true && !giftMatch.isUsable()) {
                        findTapToStart(frame, templates.tapToStart, activeConfig)
                    } else {
                        null
                    }
                    val guestConfirm = if (
                        popupMatch?.isUsable() != true && !giftMatch.isUsable() &&
                        startMatch?.isUsable() != true
                    ) {
                        findGuestConfirm(frame, templates.guestConfirm, activeConfig)
                    } else {
                        null
                    }
                    val guestLogin = if (
                        popupMatch?.isUsable() != true && !giftMatch.isUsable() &&
                        startMatch?.isUsable() != true && guestConfirm?.isUsable() != true
                    ) {
                        findGuestLogin(frame, templates.loginGuest, activeConfig)
                    } else {
                        null
                    }
                    val loginMatch = if (guestConfirm?.isUsable() == true) guestConfirm else guestLogin

                    if (popupMatch?.isUsable() == true && !giftMatch.isUsable()) {
                        val center = popupMatch.centerPoint()!!
                        val signature = PopupDismissTracker.signature(
                            popupTemplateId, center.x, center.y, frame,
                        )
                        val evidence = "$popupTemplateId:${popupMatch.confidence}"
                        lastPopupEvidence = evidence
                        if (popupDeadline == null) {
                            popupDeadline = clockMillis() + activeConfig.popupTimeoutMs
                        }
                        awareness.observeScreen("POPUP")
                        // Popup sesudah login = login terbukti berhasil; checklist
                        // maju, goal tidak lagi login selamanya.
                        awareness.markVerified(NewStage.LOGIN)
                        awareness.markInProgress(NewStage.POPUP)
                        when (tracker.observe(signature)) {
                            PopupDismissTracker.Observation.NEW_POPUP -> {
                                progressed = true
                                BotLog.log(
                                    "NEW",
                                    awareness.decisionLog(
                                        "popup-baru",
                                        result = "cleared=${tracker.clearedCount}",
                                        evidence = evidence,
                                    ),
                                )
                            }
                            PopupDismissTracker.Observation.SAME_POPUP -> {
                                if (tracker.closeStuck(signature)) {
                                    BotLog.log(
                                        "NEW",
                                        awareness.decisionLog(
                                            "popup-tidak-tertutup",
                                            result = "closeAttempts=${tracker.closeAttemptsForCurrent}",
                                            evidence = evidence,
                                        ),
                                    )
                                    fail("POPUP_CLOSE_FAILED")
                                }
                                BotLog.log(
                                    "NEW",
                                    awareness.decisionLog(
                                        "popup-masih-ada",
                                        result = "closeAttempts=${tracker.closeAttemptsForCurrent}",
                                        evidence = evidence,
                                    ),
                                )
                            }
                            else -> Unit
                        }

                        // Checkbox don't-show: sekali per popup yang sama.
                        // Menekannya lagi pada popup yang sama = toggle lepas,
                        // penyebab popup muncul lagi di log HP.
                        if (activeConfig.dontShowTodayEnabled &&
                            tracker.shouldCheckCheckbox(signature)
                        ) {
                            val points = DontShowToday.findCheckboxPoints(
                                ocr.read(frame),
                                activeConfig.dontShowTodayCheckboxOffsetX,
                                frame.width,
                                frame.height,
                            )
                            if (points.isNotEmpty()) {
                                for (point in points) {
                                    BotLog.log(
                                        "NEW",
                                        awareness.decisionLog(
                                            "centang-dont-show",
                                            result = "titik=(${point.x},${point.y})",
                                            evidence = evidence,
                                        ),
                                    )
                                    tapPoint(point, frame)
                                    delay(activeConfig.postTapDelayMs)
                                }
                                // Ditandai hanya sesudah tap benar-benar terjadi.
                                tracker.markCheckboxChecked(signature)
                                tappedDontShow = true
                            }
                        }

                        if (!tappedDontShow) {
                            if (okMatch.isUsable() &&
                                handleNetworkErrorModal(frame, okMatch, extraKeywords, networkErrorHits)
                            ) {
                                retriedNetworkError = true
                            } else {
                                val attempt = tracker.markCloseAttempt(signature)
                                BotLog.log(
                                    "NEW",
                                    awareness.decisionLog(
                                        if (okMatch.isUsable()) "tutup-popup-ok" else "tutup-popup-x",
                                        result = "attempt=$attempt titik=(${center.x},${center.y})",
                                        evidence = evidence,
                                    ),
                                )
                                tapMatch(popupMatch, frame)
                                tappedPopup = true
                            }
                        }
                    } else {
                        // Tidak ada popup: verifikasi popup sebelumnya benar hilang.
                        if (tracker.observe(null) ==
                            PopupDismissTracker.Observation.POPUP_CLEARED
                        ) {
                            progressed = true
                            // Progres nyata memperpanjang budget popup.
                            popupDeadline = maxOf(
                                popupDeadline ?: 0L,
                                clockMillis() + POPUP_PROGRESS_EXTENSION_MS,
                            )
                            BotLog.log(
                                "NEW",
                                awareness.decisionLog(
                                    "popup-terverifikasi-hilang",
                                    result = "cleared=${tracker.clearedCount}",
                                    evidence = lastPopupEvidence,
                                ),
                            )
                        }
                        // Bukti lobby gabungan: screenshot gagal HP 2026-12-11
                        // membuktikan layar lobby dengan home_giftbox hanya
                        // 0.7417 (<0.80, badge NEW menutupi ikon), sedangkan
                        // home_7d 0.957 dan home_gacha 0.984 pada layar sama.
                        val recoveryPoll = consecutiveIdle > 0 && consecutiveIdle % 30 == 0
                        val lobby7d = if (!giftMatch.isUsable()) {
                            findHome7d(frame, templates.home7d, activeConfig, recoveryPoll)
                        } else null
                        val lobbyGacha = if (!giftMatch.isUsable() && lobby7d?.isUsable() != true) {
                            findHomeGacha(frame, templates.homeGacha, activeConfig, recoveryPoll)
                        } else null
                        last7dScore = lobby7d?.confidence ?: last7dScore
                        lastGachaScore = lobbyGacha?.confidence ?: lastGachaScore
                        val lobbyEvidence = giftMatch.isUsable() ||
                            lobby7d?.isUsable() == true || lobbyGacha?.isUsable() == true
                        when {
                            lobbyEvidence -> {
                                awareness.observeScreen("LOBBY")
                                awareness.markVerified(NewStage.LOGIN)
                                awareness.markVerified(NewStage.POPUP)
                                BotLog.log(
                                    "NEW",
                                    awareness.decisionLog(
                                        "lobby-terdeteksi",
                                        result = "cleared=${tracker.clearedCount} popupMasihAda=${popupMatch?.isUsable() == true}",
                                        evidence = "$TEMPLATE_GIFTBOX:${giftMatch.confidence}" +
                                            " $TEMPLATE_HOME_7D:${lobby7d?.confidence}" +
                                            " $TEMPLATE_HOME_GACHA:${lobbyGacha?.confidence}",
                                    ),
                                )
                                lobbyGiftPoint = giftMatch.centerPoint()
                                    ?: ScreenPoint(GIFTBOX_PACK_CENTER_X, GIFTBOX_PACK_CENTER_Y)
                            }
                            loginMatch?.isUsable() == true -> {
                                if (loginTaps >= MAX_LOGIN_TAPS) fail("GUEST_LOGIN_STUCK")
                                awareness.observeScreen("LOGIN_GUEST")
                                BotLog.log(
                                    "NEW",
                                    awareness.decisionLog(
                                        "tekan-guest-login",
                                        "percobaan=${loginTaps + 1}",
                                    ),
                                )
                                tapLoginMatch(
                                    guestConfirm ?: MatchResult(false, 0f, null),
                                    guestLogin,
                                    frame,
                                )
                                loginTaps++
                                tappedPopup = true
                                progressed = true
                            }
                            startMatch?.isUsable() == true -> {
                                tapMatch(startMatch, frame)
                                tappedPopup = true
                                progressed = true
                            }
                            consecutiveIdle > 0 &&
                                consecutiveIdle % NETWORK_OCR_POLL_INTERVAL == 0 -> {
                                if (hasNetworkErrorDialog(frame, extraKeywords)) {
                                    networkErrorHits[0]++
                                    if (networkErrorHits[0] >= 2) fail("NETWORK_ERROR")
                                    retriedNetworkError = true
                                }
                            }
                        }
                    }
                }
            } finally {
                recycle(frame)
            }

            if (termsAction != TermsAction.NONE) {
                consecutiveIdle = 0
                loadingDeadline = clockMillis() + activeConfig.loadingTimeoutMs
                delay(
                    if (termsAction == TermsAction.TAPPED_CHECKBOX ||
                        termsAction == TermsAction.VERIFY_WAIT ||
                        termsAction == TermsAction.TAPPED_AGREE
                    ) {
                        activeConfig.termsCheckboxDelayMs
                    } else {
                        activeConfig.postTapDelayMs
                    },
                )
                continue
            }

            if (lobbyGiftPoint != null) return lobbyGiftPoint

            if (progressed || tappedPopup || tappedDontShow || retriedNetworkError) {
                idleSinceMs = null
            }
            if (progressed) {
                loadingDeadline = clockMillis() + activeConfig.loadingTimeoutMs
            }
            if (tappedDontShow) {
                consecutiveIdle = 0
                delay(activeConfig.postTapDelayMs)
            } else if (retriedNetworkError) {
                consecutiveIdle = 0
                delay(activeConfig.networkRetryDelayMs)
            } else if (tappedPopup) {
                popupTaps++
                consecutiveIdle = 0
                delay(activeConfig.postTapDelayMs)
            } else {
                consecutiveIdle++
                if (idleSinceMs == null) idleSinceMs = clockMillis()
                if (clockMillis() - (idleSinceMs ?: clockMillis()) >= LOBBY_IDLE_TIMEOUT_MS) {
                    BotLog.log(
                        "NEW",
                        awareness.decisionLog(
                            "lobby-tidak-terdeteksi",
                            result = "idlePolls=$consecutiveIdle cleared=${tracker.clearedCount}",
                            evidence = "$TEMPLATE_GIFTBOX:$lastGiftScore" +
                                " $TEMPLATE_HOME_7D:$last7dScore" +
                                " $TEMPLATE_HOME_GACHA:$lastGachaScore",
                        ),
                    )
                    fail("LOBBY_NOT_DETECTED")
                }
                if (consecutiveIdle % 10 == 0) {
                    awareness.observeScreen("UNKNOWN")
                    BotLog.log(
                        "NEW",
                        awareness.decisionLog(
                            "idle-popup",
                            result = "idlePolls=$consecutiveIdle popupPhase=${popupDeadline != null}",
                            evidence = "$TEMPLATE_GIFTBOX:$lastGiftScore" +
                                " $TEMPLATE_HOME_7D:$last7dScore" +
                                " $TEMPLATE_HOME_GACHA:$lastGachaScore",
                            event = "heartbeat",
                        ),
                    )
                }
                delay(activeConfig.pollIntervalMs)
            }
        }
    }

    /**
     * Kalender 7D dulu, klaim tiketnya, baru Gift Box (arahan James).
     * Status tiket memakai SevenDayTicketChecklist yang sama dengan REROLL:
     * Gift Box hanya dibuka dari status terverifikasi (sudah di-claim, atau
     * belum bisa di-claim dengan bukti). Tidak terbaca/tidak ditemukan =
     * cek ulang terbatas lalu berhenti aman, tidak diam-diam lanjut.
     * Mengembalikan titik ikon Gift Box di lobby sesudah 7D beres.
     */
    private suspend fun claimSevenDayTicket(
        templates: BotTemplates,
        activeConfig: AutoBotConfig,
        awareness: NewAwareness,
    ): ScreenPoint {
        // Zip log HP v0.7.11: home_7d tetap match 0.955-0.980 sesudah tap
        // buka-7d (idle-7d polls 10..130), lalu rewards_obtained match
        // berulang, dan bot gagal SEVEN_DAY_RETURN_TIMEOUT. Akarnya rantai
        // prioritas lama: home_7d yang usable memblokir cek close/gift/gacha
        // selamanya, jadi panel tidak pernah ditutup dan lobby sesudah 7D
        // tidak pernah terdeteksi. Sekarang semua template dicek tiap poll
        // dan tiap tap diverifikasi transisinya.
        val deadline = clockMillis() + activeConfig.sevenDayTimeoutMs
        var status = SevenDayTicketStatus.BELUM_DICEK
        var checks = 0
        var openTaps = 0
        var pollsSinceOpenTap = Int.MAX_VALUE / 2
        var panelSeen = false
        var claimTapped = false
        var glowTaps = 0
        var rewardsTaps = 0
        var closeTaps = 0
        var lobbyIdlePolls = 0
        var lastOcrAt = 0L
        var lastEvidence: String? = null
        var totalPolls = 0
        var lastGiftScore: Float? = null
        var lastHome7dScore: Float? = null
        var lastGachaScore: Float? = null
        var panelType = SevenDayPanel.UNKNOWN
        var panelOcrAttempts = 0
        var getTaps = 0
        var noClaimPolls = 0

        while (clockMillis() < deadline) {
            val frame = frameSource.capture()
            totalPolls++
            pollsSinceOpenTap++
            var tapped = false
            var returnPoint: ScreenPoint? = null
            try {
                val rewards = findRewardsObtained(frame, templates.rewardsObtained, activeConfig)
                val glow = findClaimGlow(frame, templates.claimGlow, activeConfig)
                val home7d = findHome7d(frame, templates.home7d, activeConfig)
                val gift = findGiftBox(frame, templates.giftBox, activeConfig)
                val gacha = findHomeGacha(frame, templates.homeGacha, activeConfig)
                val close = findCloseX(frame, templates.yellowCloseX, activeConfig)
                val getYellow = findGetYellow(frame, templates.getYellow, activeConfig)
                // Tiket attendance yang bisa di-claim = biru jenuh+glow di
                // strip bawah. Template new_players_glow TIDAK membedakan:
                // terukur 0.986 di tiket glow Day5 (1510,876) tapi juga
                // 0.973 di tiket abu-abu Day7 (1827,876) screenshot James,
                // dan ROI lama x700-1200 bahkan tidak mencakup slot Day3+.
                // Scan warna slot: blue-dominance claimable +0.25, abu
                // -0.07, sudah centang -0.21 (terukur 3 screenshot panel).
                val attendancePoint = findAttendanceClaimPoint(frame)
                if (close.isUsable() && panelType == SevenDayPanel.UNKNOWN &&
                    panelOcrAttempts < MAX_PANEL_OCR_ATTEMPTS && !rewards.isUsable()
                ) {
                    panelOcrAttempts++
                    panelSeen = true
                    val ocrText = ocr.read(frame).text
                    panelType = classifySevenDayPanel(ocrText)
                    val ocrStatus = SevenDayTicketChecklist.classifyOcrText(ocrText)
                    if (ocrStatus != null && !claimTapped) status = ocrStatus
                    BotLog.log("NEW", awareness.decisionLog(
                        "panel-7d", result = "panel=$panelType status=$status",
                        evidence = "ocr:${ocrText?.take(60)}",
                    ))
                }
                lastGiftScore = gift.confidence
                lastHome7dScore = home7d.confidence
                lastGachaScore = gacha.confidence
                val lobbyEvidence = gift.isUsable() || gacha.isUsable() || home7d.isUsable()
                val giftPoint = gift.centerPoint()
                    ?: ScreenPoint(GIFTBOX_PACK_CENTER_X, GIFTBOX_PACK_CENTER_Y)

                when {
                    rewards.isUsable() -> {
                        status = SevenDayTicketStatus.SUDAH_DI_CLAIM
                        lastEvidence = "$TEMPLATE_REWARDS_OBTAINED:${rewards.confidence}"
                        awareness.observeScreen("EVENT_7D")
                        if (rewardsTaps < MAX_REWARDS_TAPS) {
                            BotLog.log("NEW", awareness.decisionLog(
                                "tiket-7d-sudah-di-claim",
                                result = "status=$status tap=${rewardsTaps + 1}",
                                evidence = lastEvidence,
                            ))
                            // Template rewards_obtained adalah teks
                            // "Rewards obtained" (1208,409); tombol OK-nya
                            // di (1210,814) terukur popup_ok 0.8907.
                            tapPoint(ScreenPoint(REWARDS_OK_X, REWARDS_OK_Y), frame)
                            rewardsTaps++
                            tapped = true
                        } else if (close.isUsable() && closeTaps < MAX_CLOSE_TAPS) {
                            BotLog.log("NEW", awareness.decisionLog(
                                "tutup-panel-7d", result = "status=$status rewardsTetapAda=true",
                                evidence = lastEvidence,
                            ))
                            tapMatch(close, frame)
                            closeTaps++
                            tapped = true
                        } else if (lobbyEvidence) {
                            // Rewards tetap match tapi lobby terbukti:
                            // jangan tunggu timeout, lanjut Gift Box.
                            BotLog.log("NEW", awareness.decisionLog(
                                "lobby-sesudah-7d", result = "status=$status rewardsTetapAda=true",
                                evidence = lastEvidence,
                            ))
                            returnPoint = giftPoint
                        }
                    }
                    // Tap attendance/glow hanya bila panel 7D terbukti
                    // terbuka (tombol X usable). Biru/glow di luar panel
                    // bukan bukti dan tidak boleh ditekan.
                    close.isUsable() &&
                        (attendancePoint != null ||
                            (frame.width != LANDSCAPE_WIDTH && glow.isUsable() &&
                                panelType != SevenDayPanel.COMEBACK_PLAYERS)) &&
                        glowTaps < MAX_GLOW_TAPS -> {
                        status = SevenDayTicketStatus.BISA_DI_CLAIM
                        panelSeen = true
                        lastEvidence = if (attendancePoint != null) {
                            "attendance-biru:(${attendancePoint.x},${attendancePoint.y})"
                        } else {
                            "$TEMPLATE_CLAIM_GLOW:${glow.confidence}"
                        }
                        awareness.observeScreen("EVENT_7D")
                        BotLog.log("NEW", awareness.decisionLog(
                            "klaim-tiket-7d",
                            result = "panel=$panelType status=$status tap=${glowTaps + 1}",
                            evidence = lastEvidence,
                        ))
                        if (attendancePoint != null) {
                            tapPoint(attendancePoint, frame)
                        } else {
                            tapMatch(glow, frame)
                        }
                        glowTaps++
                        claimTapped = true
                        tapped = true
                    }
                    getYellow.isUsable() && close.isUsable() && getTaps < MAX_GET_TAPS -> {
                        // GET kuning = misi selesai, siap claim (COMEBACK
                        // terukur 1.0 @1426,629; GET abu NEW <=0.52).
                        // Tombol GO tidak pernah ditekan: membawa ke stage.
                        status = SevenDayTicketStatus.BISA_DI_CLAIM
                        panelSeen = true
                        lastEvidence = "$TEMPLATE_GET_YELLOW:${getYellow.confidence}"
                        awareness.observeScreen("EVENT_7D")
                        BotLog.log("NEW", awareness.decisionLog(
                            "klaim-get-7d",
                            result = "panel=$panelType status=$status tap=${getTaps + 1}",
                            evidence = lastEvidence,
                        ))
                        tapMatch(getYellow, frame)
                        getTaps++
                        claimTapped = true
                        tapped = true
                    }
                    close.isUsable() -> {
                        // Panel 7D terbuka (X terlihat), walau home_7d lobby
                        // tetap match di sekitar panel.
                        panelSeen = true
                        val now = clockMillis()
                        if (status == SevenDayTicketStatus.BELUM_DICEK ||
                            now - lastOcrAt >= SEVEN_DAY_OCR_INTERVAL_MS
                        ) {
                            lastOcrAt = now
                            val ocrStatus = SevenDayTicketChecklist.classifyOcrText(
                                ocr.read(frame).text,
                            )
                            if (ocrStatus != null) status = ocrStatus
                            else if (!status.terverifikasi && !claimTapped) {
                                status = SevenDayTicketStatus.TIDAK_TERBACA
                            }
                            lastEvidence = "ocr:status=$status"
                            BotLog.log("NEW", awareness.decisionLog(
                                "status-tiket-7d", result = "status=$status cek=$checks",
                                evidence = lastEvidence,
                            ))
                        }
                        when {
                            panelType != SevenDayPanel.UNKNOWN &&
                                attendancePoint == null && !getYellow.isUsable() &&
                                !status.terverifikasi -> {
                                // Panel dikenal, tidak ada tiket biru/GET
                                // kuning: attendance/streak hari ini sudah
                                // centang (Day3/Day4 screenshot James).
                                noClaimPolls++
                                if (noClaimPolls >= 2) {
                                    status = SevenDayTicketStatus.SUDAH_DI_CLAIM
                                    BotLog.log("NEW", awareness.decisionLog(
                                        "tiket-7d-sudah-di-claim",
                                        result = "panel=$panelType tidakAdaYangBisaClaim=true",
                                        evidence = "attendance-biru:null $TEMPLATE_GET_YELLOW:${getYellow.confidence}",
                                    ))
                                }
                            }
                            status.terverifikasi -> {
                                // Hanya status terverifikasi (rewards/OCR/
                                // panel dikenal tanpa claimable 2 poll) yang
                                // boleh menutup panel sebagai selesai. Tap
                                // klaim saja bukan bukti sudah di-claim.
                                if (closeTaps < MAX_CLOSE_TAPS) {
                                    BotLog.log("NEW", awareness.decisionLog(
                                        "tutup-panel-7d", result = "status=$status",
                                        evidence = "$TEMPLATE_YELLOW_CLOSE_X:${close.confidence}",
                                    ))
                                    tapMatch(close, frame)
                                    closeTaps++
                                    tapped = true
                                } else if (lobbyEvidence) {
                                    returnPoint = giftPoint
                                }
                            }
                            checks >= SevenDayTicketChecklist.MAX_SEVEN_DAY_CHECKS ->
                                fail("SEVEN_DAY_UNVERIFIED")
                            else -> {
                                // Belum terbaca: tutup, buka lagi cek terbatas.
                                checks++
                                tapMatch(close, frame)
                                closeTaps++
                                panelSeen = false
                                panelType = SevenDayPanel.UNKNOWN
                                panelOcrAttempts = 0
                                noClaimPolls = 0
                                pollsSinceOpenTap = Int.MAX_VALUE / 2
                                tapped = true
                            }
                        }
                    }
                    status.terverifikasi && lobbyEvidence -> {
                        awareness.observeScreen("LOBBY")
                        BotLog.log("NEW", awareness.decisionLog(
                            "lobby-sesudah-7d", result = "status=$status",
                            evidence = "$TEMPLATE_GIFTBOX:${gift.confidence}" +
                                " $TEMPLATE_HOME_7D:${home7d.confidence}" +
                                " $TEMPLATE_HOME_GACHA:${gacha.confidence}",
                        ))
                        returnPoint = giftPoint
                    }
                    home7d.isUsable() && !panelSeen -> {
                        if (openTaps == 0 || pollsSinceOpenTap >= SEVEN_DAY_OPEN_RETRY_POLLS) {
                            if (openTaps >= MAX_SEVEN_DAY_OPEN_TAPS) {
                                BotLog.log("NEW", awareness.decisionLog(
                                    "7d-tidak-terbuka",
                                    result = "status=$status openTaps=$openTaps",
                                    evidence = "$TEMPLATE_HOME_7D:${home7d.confidence}",
                                ))
                                fail("SEVEN_DAY_OPEN_FAILED")
                            }
                            if (openTaps == 0) checks++
                            openTaps++
                            pollsSinceOpenTap = 0
                            lastEvidence = "$TEMPLATE_HOME_7D:${home7d.confidence}"
                            awareness.observeScreen("EVENT_7D")
                            BotLog.log("NEW", awareness.decisionLog(
                                "buka-7d",
                                result = "cek=$checks tap=$openTaps status=$status",
                                evidence = lastEvidence,
                            ))
                            // Retry kedua di titik atas ikon yang sama
                            // (dalam bounds template 84x70), bukan titik buta.
                            val center = home7d.centerPoint()!!
                            tapPoint(
                                if (openTaps == 2) {
                                    ScreenPoint(center.x, center.y - SEVEN_DAY_RETRY_OFFSET_Y)
                                } else {
                                    center
                                },
                                frame,
                            )
                            tapped = true
                        }
                    }
                    (gift.isUsable() || gacha.isUsable()) && openTaps == 0 -> {
                        lobbyIdlePolls++
                        if (lobbyIdlePolls >= SEVEN_DAY_NOT_FOUND_POLLS) {
                            status = SevenDayTicketStatus.TIDAK_DITEMUKAN
                            BotLog.log("NEW", awareness.decisionLog(
                                "7d-tidak-ditemukan", result = "status=$status",
                                evidence = "$TEMPLATE_GIFTBOX:${gift.confidence}" +
                                    " $TEMPLATE_HOME_7D:${home7d.confidence}",
                            ))
                            fail("SEVEN_DAY_NOT_FOUND")
                        }
                    }
                }
            } finally {
                recycle(frame)
            }
            if (returnPoint != null) return returnPoint
            if (!tapped && totalPolls % 10 == 0) {
                BotLog.log("NEW", awareness.decisionLog(
                    "idle-7d",
                    result = "polls=$totalPolls status=$status openTaps=$openTaps" +
                        " panel=$panelSeen rewardsTaps=$rewardsTaps closeTaps=$closeTaps",
                    evidence = "$TEMPLATE_HOME_7D:$lastHome7dScore" +
                        " $TEMPLATE_GIFTBOX:$lastGiftScore" +
                        " $TEMPLATE_HOME_GACHA:$lastGachaScore",
                    event = "heartbeat",
                ))
            }
            delay(if (tapped) activeConfig.postTapDelayMs else activeConfig.pollIntervalMs)
        }
        BotLog.log("NEW", awareness.decisionLog(
            "7d-timeout", result = "status=$status checks=$checks openTaps=$openTaps",
            evidence = lastEvidence,
        ))
        fail(if (status.terverifikasi) "SEVEN_DAY_RETURN_TIMEOUT" else "SEVEN_DAY_UNVERIFIED")
    }

    private suspend fun claimGiftBox(
        giftBoxPoint: ScreenPoint,
        templates: BotTemplates,
        activeConfig: AutoBotConfig,
        extraKeywords: List<String>,
        networkErrorHits: IntArray,
        awareness: NewAwareness,
    ): GiftBoxOutcome {
        awareness.observeScreen("GIFT_BOX")
        // Aturan terminal Gift Box (James 2026-12-13): kosong = sudah
        // di-claim = selesai sekali jalan; sisa isi sesudah Accept All
        // + OK = claim manual, dicatat lalu lanjut. Buka ulang hanya
        // bila popup sesudah lobby terbukti menghalangi (header Gift
        // Box TIDAK terbuka), maks MAX_GIFTBOX_REOPENS kali. Dulu X
        // pada Gift Box yang sudah terbuka dianggap popup: tutup ->
        // buka lagi berulang (log HP 06:17, header 0.976 accept 0.399).
        var openTaps = 1
        BotLog.log("NEW", awareness.decisionLog(
            "giftbox-buka", result = "tap=$openTaps",
            evidence = "titik=(${giftBoxPoint.x},${giftBoxPoint.y})",
        ))
        inputController.tap(giftBoxPoint, LANDSCAPE_WIDTH, LANDSCAPE_HEIGHT)
        delay(activeConfig.postTapDelayMs)

        // Screenshot gagal HP v0.7.11: Gift Box terbuka, dialog
        // "Accept all gifts?" CANCEL/OK, ACCEPT ALL di belakang
        // (giftbox_accept_all terukur 0.9848, popup_ok 0.8889,
        // giftbox_header 0.9871 pada screenshot itu). Dialog OK harus
        // didahulukan dari ACCEPT ALL yang masih terlihat di belakang.
        val deadline = clockMillis() + activeConfig.giftBoxTimeoutMs
        var acceptTaps = 0
        var okTaps = 0
        var rewardsTaps = 0
        var confirmedOk = false
        var claimEvidence = false
        var bannerDismissals = 0
        var reopenGiftBox = false
        var totalPolls = 0
        var pollsSinceAccept = Int.MAX_VALUE / 2
        var lastAcceptScore: Float? = null
        var lastOkScore: Float? = null
        var lastHeaderScore: Float? = null
        var giftState = GiftBoxState.UNKNOWN
        var emptyEvidence = false
        var leftoverEvidence = false
        var emptyPolls = 0
        var leftoverPolls = 0

        while (clockMillis() < deadline) {
            val frame = frameSource.capture()
            totalPolls++
            pollsSinceAccept++
            var done = false
            var tappedSomething = false
            var retriedNetworkError = false
            try {
                val header = findGiftBoxHeader(frame, templates.giftBoxHeader, activeConfig)
                val acceptAll = findAcceptAll(frame, templates.acceptAll, activeConfig)
                val okBtn = findGreenOk(frame, templates.greenOk, activeConfig)
                val rewards = findRewardsObtained(frame, templates.rewardsObtained, activeConfig)
                val closeBtn = findCloseX(frame, templates.yellowCloseX, activeConfig)
                lastAcceptScore = acceptAll.confidence
                lastOkScore = okBtn.confidence
                lastHeaderScore = header.confidence
                val giftBoxOpen = header.isUsable() || acceptAll.isUsable()
                val acceptActive = acceptAll.isUsable() &&
                    isAcceptAllButtonActive(frame, acceptAll.bounds)
                val classified = GiftBoxClassifier.classify(
                    headerUsable = header.isUsable(),
                    acceptAllUsable = acceptAll.isUsable(),
                    acceptAllActive = acceptActive,
                    okUsable = okBtn.isUsable(),
                    rewardsUsable = rewards.isUsable(),
                    claimEvidence = claimEvidence,
                    acceptTaps = acceptTaps,
                    confirmedOk = confirmedOk,
                )
                if (!(header.isUsable() && !acceptAll.isUsable() &&
                        acceptTaps == 0 && !confirmedOk)
                ) {
                    emptyPolls = 0
                }
                if (!(confirmedOk && acceptTaps > 0 && acceptActive)) {
                    leftoverPolls = 0
                }
                if (classified != giftState) {
                    BotLog.log("NEW", BotContract.transitionLog(
                        mode = "NEW",
                        from = "GIFT_BOX_$giftState",
                        to = "GIFT_BOX_$classified",
                        action = "classify-giftbox",
                        evidence = "$TEMPLATE_GIFTBOX_HEADER:${header.confidence}" +
                            " $TEMPLATE_ACCEPT_ALL:${acceptAll.confidence}" +
                            " $TEMPLATE_GREEN_OK:${okBtn.confidence}",
                    ))
                    giftState = classified
                }

                when {
                    reopenGiftBox -> {
                        openTaps++
                        BotLog.log("NEW", awareness.decisionLog(
                            "giftbox-buka-ulang",
                            result = "tap=$openTaps maks=${1 + MAX_GIFTBOX_REOPENS}",
                            evidence = "popup-sesudah-lobby-sudah-ditutup",
                        ))
                        inputController.tap(giftBoxPoint, LANDSCAPE_WIDTH, LANDSCAPE_HEIGHT)
                        reopenGiftBox = false
                        tappedSomething = true
                    }
                    rewards.isUsable() && (acceptTaps > 0 || confirmedOk) -> {
                        claimEvidence = true
                        if (rewardsTaps < MAX_REWARDS_TAPS) {
                            BotLog.log("NEW", awareness.decisionLog(
                                "giftbox-rewards", result = "tap=${rewardsTaps + 1}",
                                evidence = "$TEMPLATE_REWARDS_OBTAINED:${rewards.confidence}",
                            ))
                            tapPoint(ScreenPoint(REWARDS_OK_X, REWARDS_OK_Y), frame)
                            rewardsTaps++
                            tappedSomething = true
                        } else if (closeBtn.isUsable()) {
                            tapMatch(closeBtn, frame)
                            done = true
                        } else {
                            done = true
                        }
                    }
                    okBtn.isUsable() && (acceptTaps > 0 || giftBoxOpen) -> {
                        // Dialog konfirmasi "Accept all gifts?" -> OK.
                        if (handleNetworkErrorModal(frame, okBtn, extraKeywords, networkErrorHits)) {
                            retriedNetworkError = true
                        } else if (okTaps < MAX_OK_TAPS) {
                            val dialogText = ocr.read(frame).text.orEmpty().lowercase()
                            if ("all gifts accepted" in dialogText) claimEvidence = true
                            BotLog.log("NEW", awareness.decisionLog(
                                "giftbox-accept-ok",
                                result = "tap=${okTaps + 1}" +
                                    if ("unclaimed gift" in dialogText) " dialog=unclaimed-gift"
                                    else if ("all gifts accepted" in dialogText) " dialog=all-accepted"
                                    else " dialog=accept-all-confirm",
                                evidence = "$TEMPLATE_GREEN_OK:${okBtn.confidence}" +
                                    " $TEMPLATE_ACCEPT_ALL:${acceptAll.confidence}",
                            ))
                            tapMatch(okBtn, frame)
                            okTaps++
                            confirmedOk = true
                            tappedSomething = true
                        } else if (closeBtn.isUsable()) {
                            tapMatch(closeBtn, frame)
                            done = true
                        }
                    }
                    confirmedOk && acceptTaps > 0 && acceptActive -> {
                        // Sisa isi sesudah Accept All + OK terverifikasi:
                        // claim manual oleh James. Tunggu 2 poll untuk
                        // lag render, tanpa tap apa pun, lalu terminal.
                        leftoverPolls++
                        if (leftoverPolls >= GIFTBOX_TERMINAL_POLLS) {
                            leftoverEvidence = true
                            BotLog.log("NEW", awareness.decisionLog(
                                "giftbox-sisa-claim-manual",
                                result = "sisa-untuk-claim-manual acceptTaps=$acceptTaps okTaps=$okTaps",
                                evidence = "$TEMPLATE_GIFTBOX_HEADER:${header.confidence}" +
                                    " $TEMPLATE_ACCEPT_ALL:${acceptAll.confidence}" +
                                    " $TEMPLATE_GREEN_OK:${okBtn.confidence}",
                            ))
                            if (closeBtn.isUsable()) tapMatch(closeBtn, frame)
                            done = true
                        }
                    }
                    confirmedOk && header.isUsable() && !acceptAll.isUsable() -> {
                        // Postcondition: sesudah OK dialog, ACCEPT ALL hilang
                        // dari Gift Box yang masih terbuka = claim terproses.
                        claimEvidence = true
                        if (closeBtn.isUsable()) tapMatch(closeBtn, frame)
                        done = true
                    }
                    confirmedOk && closeBtn.isUsable() -> {
                        BotLog.log("NEW", awareness.decisionLog(
                            "giftbox-tutup", result = "sesudahOk=true",
                            evidence = "$TEMPLATE_YELLOW_CLOSE_X:${closeBtn.confidence}",
                        ))
                        tapMatch(closeBtn, frame)
                        done = true
                    }
                    confirmedOk && acceptAll.isUsable() && !acceptActive -> {
                        // ACCEPT ALL jadi abu sesudah OK: claim terbukti.
                        claimEvidence = true
                        if (closeBtn.isUsable()) tapMatch(closeBtn, frame)
                        done = true
                    }
                    acceptActive -> {
                        if (acceptTaps == 0 || pollsSinceAccept >= GIFTBOX_ACCEPT_RETRY_POLLS) {
                            if (acceptTaps >= MAX_ACCEPT_TAPS) {
                                fail("GIFTBOX_CLAIM_TIMEOUT")
                            }
                            BotLog.log("NEW", awareness.decisionLog(
                                "giftbox-accept-all", result = "tap=${acceptTaps + 1}",
                                evidence = "$TEMPLATE_ACCEPT_ALL:${acceptAll.confidence}" +
                                    " $TEMPLATE_GIFTBOX_HEADER:${header.confidence}",
                            ))
                            tapMatch(acceptAll, frame)
                            acceptTaps++
                            pollsSinceAccept = 0
                            tappedSomething = true
                        }
                    }
                    acceptAll.isUsable() -> {
                        // ACCEPT ALL abu/disabled: kosong/sudah claim
                        // (belum pernah Accept) atau claim terbukti
                        // (sesudah Accept). Terminal, jangan buka ulang.
                        if (acceptTaps == 0) {
                            emptyEvidence = true
                            BotLog.log("NEW", awareness.decisionLog(
                                "giftbox-kosong-sudah-claim",
                                result = "acceptAllAbu=true",
                                evidence = "$TEMPLATE_GIFTBOX_HEADER:${header.confidence}" +
                                    " $TEMPLATE_ACCEPT_ALL:${acceptAll.confidence}",
                            ))
                        } else {
                            claimEvidence = true
                        }
                        if (closeBtn.isUsable()) tapMatch(closeBtn, frame)
                        done = true
                    }
                    header.isUsable() && !acceptAll.isUsable() &&
                        acceptTaps == 0 && !confirmedOk -> {
                        // Gift Box terbuka, Accept All tidak ada:
                        // kosong = sudah di-claim. Tunggu 2 poll untuk
                        // lag render tombol, lalu selesai sekali jalan.
                        // X di layar ini adalah X Gift Box, BUKAN popup.
                        emptyPolls++
                        if (emptyPolls >= GIFTBOX_TERMINAL_POLLS) {
                            emptyEvidence = true
                            BotLog.log("NEW", awareness.decisionLog(
                                "giftbox-kosong-sudah-claim",
                                result = "headerTerbuka=true acceptAllTidakAda=true polls=$emptyPolls",
                                evidence = "$TEMPLATE_GIFTBOX_HEADER:${header.confidence}" +
                                    " $TEMPLATE_ACCEPT_ALL:${acceptAll.confidence}" +
                                    " $TEMPLATE_YELLOW_CLOSE_X:${closeBtn.confidence}",
                            ))
                            if (closeBtn.isUsable()) tapMatch(closeBtn, frame)
                            done = true
                        }
                    }
                    closeBtn.isUsable() && !header.isUsable() &&
                        !acceptAll.isUsable() && acceptTaps == 0 && !confirmedOk -> {
                        // Hanya di sini buka ulang dibenarkan: Gift Box
                        // belum terbuka (header tidak ada) dan popup
                        // sesudah lobby menghalangi. Batas jelas.
                        val ocrResult = ocr.read(frame)
                        val text = ocrResult.text.orEmpty()
                        if (ocrResult.status == OcrStatus.SUCCESS &&
                            (text.contains("0/200", ignoreCase = true) ||
                                text.contains("no gift", ignoreCase = true))
                        ) {
                            emptyEvidence = true
                            BotLog.log("NEW", awareness.decisionLog(
                                "giftbox-kosong-sudah-claim",
                                result = "ocrKosong=true",
                                evidence = "$TEMPLATE_GIFTBOX_HEADER:${header.confidence}" +
                                    " $TEMPLATE_ACCEPT_ALL:${acceptAll.confidence}",
                            ))
                            tapMatch(closeBtn, frame)
                            done = true
                        } else if (bannerDismissals < MAX_GIFTBOX_REOPENS) {
                            bannerDismissals++
                            BotLog.log("NEW", awareness.decisionLog(
                                "popup-sesudah-lobby",
                                result = "tutup=$bannerDismissals/$MAX_GIFTBOX_REOPENS",
                                evidence = "$TEMPLATE_YELLOW_CLOSE_X:${closeBtn.confidence}" +
                                    " $TEMPLATE_GIFTBOX_HEADER:${header.confidence}",
                            ))
                            tapMatch(closeBtn, frame)
                            reopenGiftBox = true
                            tappedSomething = true
                        } else {
                            BotLog.log("NEW", awareness.decisionLog(
                                "giftbox-gagal",
                                result = "alasan=GIFTBOX_POPUP_BLOCKED tutup=$bannerDismissals",
                                evidence = "$TEMPLATE_YELLOW_CLOSE_X:${closeBtn.confidence}" +
                                    " $TEMPLATE_GIFTBOX_HEADER:${header.confidence}",
                            ))
                            fail("GIFTBOX_POPUP_BLOCKED")
                        }
                    }
                }
            } finally {
                recycle(frame)
            }

            if (done) {
                val outcome = when {
                    leftoverEvidence -> GiftBoxOutcome.LEFTOVER_MANUAL_CLAIM
                    claimEvidence || (acceptTaps > 0 && confirmedOk) -> GiftBoxOutcome.CLAIMED_VERIFIED
                    emptyEvidence && acceptTaps == 0 -> GiftBoxOutcome.EMPTY_NO_PENDING
                    else -> fail("GIFTBOX_NEEDS_REVIEW")
                }
                BotLog.log("NEW", awareness.decisionLog(
                    "giftbox-selesai",
                    result = "outcome=$outcome openTaps=$openTaps acceptTaps=$acceptTaps" +
                        " okTaps=$okTaps claimEvidence=$claimEvidence",
                    evidence = "$TEMPLATE_GIFTBOX_HEADER:$lastHeaderScore" +
                        " $TEMPLATE_ACCEPT_ALL:$lastAcceptScore" +
                        " $TEMPLATE_GREEN_OK:$lastOkScore",
                ))
                BotLog.log("NEW", BotContract.transitionLog(
                    mode = "NEW",
                    from = "GIFT_BOX_$giftState",
                    to = "GIFT_BOX_$outcome",
                    action = "giftbox-terminal",
                    result = "verified",
                ))
                return outcome
            }
            if (!tappedSomething && !retriedNetworkError && totalPolls % 10 == 0) {
                BotLog.log("NEW", awareness.decisionLog(
                    "idle-giftbox",
                    result = "polls=$totalPolls acceptTaps=$acceptTaps okTaps=$okTaps",
                    evidence = "$TEMPLATE_GIFTBOX_HEADER:$lastHeaderScore" +
                        " $TEMPLATE_ACCEPT_ALL:$lastAcceptScore" +
                        " $TEMPLATE_GREEN_OK:$lastOkScore",
                    event = "heartbeat",
                ))
            }
            delay(
                when {
                    retriedNetworkError -> activeConfig.networkRetryDelayMs
                    tappedSomething -> activeConfig.postTapDelayMs
                    else -> activeConfig.pollIntervalMs
                },
            )
        }

        fail(if (acceptTaps > 0 || confirmedOk) "GIFTBOX_CLAIM_TIMEOUT" else "GIFTBOX_OPEN_TIMEOUT")
    }

    private suspend fun handleNetworkErrorModal(
        frame: Bitmap,
        okMatch: MatchResult,
        extraKeywords: List<String>,
        networkErrorHits: IntArray,
    ): Boolean {
        if (!hasNetworkErrorDialog(frame, extraKeywords)) return false
        networkErrorHits[0]++
        if (networkErrorHits[0] >= 2) fail("NETWORK_ERROR")
        tapMatch(okMatch, frame)
        return true
    }

    /**
     * Menangani layar Terms of Use dengan verifikasi, bukan tap buta.
     *
     * Aturan (perbaikan log HP 2026-12-12: checkbox ditekan berulang pada
     * titik yang sama karena jeda 150ms terlalu cepat dan tidak ada
     * verifikasi — checkbox adalah toggle, tap kedua mematikan centang):
     * 1. Satu tap per checkbox, lalu TUNGGU: tap berikutnya hanya sesudah
     *    frame segar membuktikan checkbox itu tercentang.
     * 2. Satu pengamatan "masih belum tercentang" adalah bacaan basi,
     *    bukan bukti tap gagal — tap ulang hanya sesudah dua pengamatan
     *    segar berturut-turut, maks 2 tap per checkbox.
     * 3. Agree tidak ditekan sebelum semua checkbox terverifikasi
     *    tercentang; Agree maks 2 tap, lalu gagal tertutup.
     * 4. Scroll tidak menghapus riwayat centang yang terverifikasi.
     * 5. Setiap aksi dicatat di BotLog sebagai keputusan (bukan cuma
     *    "Tap (x,y)" mentah) supaya bisa diaudit dari log.
     */
    private suspend fun tryHandleTermsOfUse(
        frame: Bitmap,
        progress: TermsProgress,
        awareness: NewAwareness,
    ): TermsAction {
        val layout = termsDetector(frame)
        if (layout == null || !isTermsOfUseVerifiedByOcr(frame, layout, ocr)) {
            noteTermsScreenAbsent(progress, awareness)
            return TermsAction.NONE
        }
        // Layar Terms terbukti: overlay hilang sepanjang sesi ini
        // (seperti PassiveTermsWatcher), bukan hanya sesaat saat tap.
        // Dulu overlay muncul lagi selama settle 900ms/capture dan
        // menghalangi checkbox/Agree (laporan James 2026-12-13).
        hideOverlayForTerms(progress, awareness)
        if (progress.totalActions >= MAX_TERMS_ACTIONS) {
            BotLog.log(
                "NEW",
                awareness.decisionLog(
                    "terms-gagal",
                    result = "alasan=TERMS_ACCEPT_TIMEOUT totalAksi=${progress.totalActions}",
                ),
            )
            fail("TERMS_ACCEPT_TIMEOUT")
        }

        // 1. Verifikasi checkbox yang baru saja ditekan, dari frame segar.
        val pendingKey = progress.pendingKey
        if (pendingKey != null) {
            val pendingCenter = progress.pendingCenter
            val pending = layout.checkboxes.firstOrNull { termsCheckboxKey(it) == pendingKey }
            if (pending == null) {
                progress.pendingKey = null
                progress.pendingCenter = null
                progress.unverifiedKeys += pendingKey
                BotLog.log(
                    "NEW",
                    awareness.decisionLog(
                        "terms-tidak-terverifikasi",
                        result = "titik=(${pendingCenter?.x},${pendingCenter?.y})",
                        evidence = "checkbox-hilang-dari-layout",
                    ),
                )
            } else if (pending.isChecked) {
                progress.verifiedChecked += pendingKey
                progress.pendingKey = null
                progress.pendingCenter = null
                progress.pendingUncheckedObservations = 0
                BotLog.log(
                    "NEW",
                    awareness.decisionLog(
                        "terms-terverifikasi-tercentang",
                        result = "titik=(${pending.center.x},${pending.center.y})",
                        evidence = "tercentang-setelah-tap-${progress.checkboxTapCounts[pendingKey] ?: 1}x",
                    ),
                )
            } else {
                progress.pendingUncheckedObservations++
                if (progress.pendingUncheckedObservations < TERMS_UNCHECKED_OBSERVATIONS_TO_RETRY) {
                    return TermsAction.VERIFY_WAIT
                }
                progress.pendingUncheckedObservations = 0
                val taps = progress.checkboxTapCounts[pendingKey] ?: 0
                if (taps >= MAX_CHECKBOX_RETRIES) {
                    BotLog.log(
                        "NEW",
                        awareness.decisionLog(
                            "terms-gagal",
                            result = "alasan=TERMS_CHECKBOX_NOT_VERIFIED titik=(${pending.center.x},${pending.center.y}) tap=$taps",
                            evidence = "tidak-terverifikasi-setelah-$taps-tap",
                        ),
                    )
                    fail("TERMS_CHECKBOX_NOT_VERIFIED")
                }
                tapPoint(pending.center, frame, PORTRAIT_WIDTH, PORTRAIT_HEIGHT)
                progress.checkboxTapCounts[pendingKey] = taps + 1
                progress.totalActions++
                BotLog.log(
                    "NEW",
                    awareness.decisionLog(
                        "terms-centang-ulang",
                        result = "titik=(${pending.center.x},${pending.center.y}) tap=${taps + 1}",
                        evidence = "dua-pengamatan-segar-belum-tercentang",
                    ),
                )
                return TermsAction.TAPPED_CHECKBOX
            }
        }

        // 2. Checkbox berikut yang belum terverifikasi tercentang.
        val stuckCheckbox = layout.checkboxes.firstOrNull { cb ->
            !cb.isChecked && (progress.checkboxTapCounts[termsCheckboxKey(cb)] ?: 0) >= MAX_CHECKBOX_RETRIES
        }
        if (stuckCheckbox != null) {
            BotLog.log(
                "NEW",
                awareness.decisionLog(
                    "terms-gagal",
                    result = "alasan=TERMS_CHECKBOX_NOT_VERIFIED titik=(${stuckCheckbox.center.x},${stuckCheckbox.center.y})",
                    evidence = "tap-maks-tanpa-verifikasi",
                ),
            )
            fail("TERMS_CHECKBOX_NOT_VERIFIED")
        }
        // Checkbox terverifikasi yang terlihat lepas lagi diketuk ulang
        // (maks 2 tap total, dijaga stuckCheckbox di atas).
        val targetCheckbox = layout.checkboxes.firstOrNull { cb -> !cb.isChecked }
        if (targetCheckbox != null) {
            val key = termsCheckboxKey(targetCheckbox)
            progress.verifiedChecked -= key
            tapPoint(targetCheckbox.center, frame, PORTRAIT_WIDTH, PORTRAIT_HEIGHT)
            progress.checkboxTapCounts[key] = (progress.checkboxTapCounts[key] ?: 0) + 1
            progress.pendingKey = key
            progress.pendingCenter = targetCheckbox.center
            progress.pendingUncheckedObservations = 0
            progress.totalActions++
            BotLog.log(
                "NEW",
                awareness.decisionLog(
                    "terms-centang",
                    result = "titik=(${targetCheckbox.center.x},${targetCheckbox.center.y}) tap=${progress.checkboxTapCounts[key]}",
                    evidence = "checkbox-belum-tercentang",
                ),
            )
            return TermsAction.TAPPED_CHECKBOX
        }

        // 3. Agree: hanya bila tidak ada yang menunggu / gagal verifikasi.
        if (progress.unverifiedKeys.isNotEmpty()) {
            BotLog.log(
                "NEW",
                awareness.decisionLog(
                    "terms-gagal",
                    result = "alasan=TERMS_CHECKBOX_NOT_VERIFIED belum-terverifikasi=${progress.unverifiedKeys.size}",
                    evidence = "checkbox-hilang-sebelum-terverifikasi",
                ),
            )
            fail("TERMS_CHECKBOX_NOT_VERIFIED")
        }
        val agreePoint = layout.agreeCenter
        if (agreePoint != null) {
            if (progress.agreeTaps >= MAX_AGREE_TAPS) {
                BotLog.log(
                    "NEW",
                    awareness.decisionLog(
                        "terms-gagal",
                        result = "alasan=TERMS_AGREE_NOT_CONFIRMED tap-agree=${progress.agreeTaps}",
                        evidence = "layar-terms-masih-ada",
                    ),
                )
                fail("TERMS_AGREE_NOT_CONFIRMED")
            }
            tapPoint(agreePoint, frame, PORTRAIT_WIDTH, PORTRAIT_HEIGHT)
            progress.agreeTaps++
            progress.totalActions++
            BotLog.log(
                "NEW",
                awareness.decisionLog(
                    "terms-agree",
                    result = "titik=(${agreePoint.x},${agreePoint.y}) tap=${progress.agreeTaps}",
                    evidence = "semua-checkbox-terverifikasi",
                ),
            )
            return TermsAction.TAPPED_AGREE
        }

        if (progress.scrollAttempts < MAX_TERMS_SCROLLS) {
            val width = frame.width.takeIf { it > 0 } ?: PORTRAIT_WIDTH
            val height = frame.height.takeIf { it > 0 } ?: PORTRAIT_HEIGHT
            inputController.swipe(
                from = ScreenPoint(width / 2, (height * 0.75f).toInt()),
                to = ScreenPoint(width / 2, (height * 0.35f).toInt()),
                durationMs = 300L,
                displayWidth = width,
                displayHeight = height,
            )
            // Scroll tidak menghapus riwayat: checkbox yang sudah
            // terverifikasi tetap terverifikasi sesudah layar bergeser.
            progress.scrollAttempts++
            progress.totalActions++
            return TermsAction.SCROLLED
        }

        fail("TERMS_AGREE_NOT_FOUND")
    }

    private suspend fun hideOverlayForTerms(
        progress: TermsProgress,
        awareness: NewAwareness,
    ) {
        progress.termsAbsentPolls = 0
        awareness.observeScreen("TERMS")
        if (progress.overlayHiddenForTerms) return
        if (OverlayVisibilityGate.acquireHidden()) {
            progress.overlayHiddenForTerms = true
            BotLog.log(
                "NEW",
                awareness.decisionLog(
                    "terms-overlay-sembunyi",
                    result = "overlay-disembunyikan-selama-terms",
                    evidence = "layar-terms-terdeteksi",
                ),
            )
        }
    }

    /**
     * Layar Terms tidak terlihat pada poll ini. Overlay baru
     * dimunculkan sesudah [TERMS_ABSENT_POLLS_TO_RESTORE] poll
     * berturut-turut tanpa Terms, supaya satu frame loading/OCR
     * gagal di tengah sesi tidak membuat overlay kedip muncul-hilang.
     */
    private fun noteTermsScreenAbsent(
        progress: TermsProgress,
        awareness: NewAwareness,
    ) {
        if (!progress.overlayHiddenForTerms) return
        progress.termsAbsentPolls++
        if (progress.termsAbsentPolls >= TERMS_ABSENT_POLLS_TO_RESTORE) {
            restoreOverlayAfterTerms(progress, awareness, "layar-terms-sudah-lewat")
        }
    }

    /** Munculkan lagi overlay (tombol Stop kembali terjangkau). */
    private fun restoreOverlayAfterTerms(
        progress: TermsProgress,
        awareness: NewAwareness,
        reason: String,
    ) {
        if (!progress.overlayHiddenForTerms) return
        progress.overlayHiddenForTerms = false
        progress.termsAbsentPolls = 0
        OverlayVisibilityGate.releaseHidden()
        BotLog.log(
            "NEW",
            awareness.decisionLog(
                "terms-overlay-muncul",
                result = "overlay-ditampilkan-lagi",
                evidence = reason,
            ),
        )
    }

    private suspend fun hasNetworkErrorDialog(frame: Bitmap, extraKeywords: List<String>): Boolean {
        val ocrResult = ocr.read(frame, modalRoiIfLandscape(frame))
        return ocrResult.status == OcrStatus.SUCCESS &&
            isNetworkErrorText(ocrResult.text.orEmpty(), extraKeywords)
    }

    private fun modalRoiIfLandscape(frame: Bitmap): Rect? =
        if (frame.width == LANDSCAPE_WIDTH && frame.height == LANDSCAPE_HEIGHT) {
            Rect(634, 240, 1706, 720)
        } else {
            null
        }

    private fun findTapToStart(frame: Bitmap, template: Template, activeConfig: AutoBotConfig): MatchResult =
        findInLandscapeRoi(
            frame = frame,
            template = template,
            minConfidence = activeConfig.tapToStartConfidence,
        ) { Rect(512, 520, 1828, 1060) }

    private fun findGuestLogin(frame: Bitmap, template: Template, activeConfig: AutoBotConfig): MatchResult =
        findInLandscapeRoi(
            frame = frame,
            template = template,
            minConfidence = activeConfig.guestLoginConfidence,
        ) { Rect(1000, 902, 1416, 1018) }

    private fun findGuestConfirm(frame: Bitmap, template: Template, activeConfig: AutoBotConfig): MatchResult =
        findInLandscapeRoi(
            frame = frame,
            template = template,
            minConfidence = activeConfig.guestConfirmConfidence,
        ) { Rect(921, 575, 1496, 733) }

    private fun findCloseX(frame: Bitmap, template: Template, activeConfig: AutoBotConfig): MatchResult =
        findInLandscapeRoi(
            frame = frame,
            template = template,
            minConfidence = activeConfig.popupCloseConfidence,
        ) { Rect(1219, 0, 2340, 520) }

    private fun findGreenOk(frame: Bitmap, template: Template, activeConfig: AutoBotConfig): MatchResult =
        findInLandscapeRoi(
            frame = frame,
            template = template,
            minConfidence = activeConfig.okButtonConfidence,
        ) { Rect(415, 340, 1926, 1050) }

    private fun findGiftBox(frame: Bitmap, template: Template, activeConfig: AutoBotConfig): MatchResult =
        findInLandscapeRoi(
            frame = frame,
            template = template,
            minConfidence = activeConfig.giftBoxConfidence,
        ) { Rect(1560, 800, 2169, 1080) }

    private fun findHome7d(
        frame: Bitmap, template: Template, activeConfig: AutoBotConfig,
        fallbackToFull: Boolean = false,
    ): MatchResult =
        findInLandscapeRoi(frame, template, activeConfig.sevenDayConfidence, fallbackToFull) {
            Rect(2080, 180, 2287, 740)
        }

    private fun findHomeGacha(
        frame: Bitmap, template: Template, activeConfig: AutoBotConfig,
        fallbackToFull: Boolean = false,
    ): MatchResult =
        findInLandscapeRoi(frame, template, activeConfig.sevenDayConfidence, fallbackToFull) {
            Rect(1456, 258, 1690, 355)
        }

    private fun findClaimGlow(frame: Bitmap, template: Template, activeConfig: AutoBotConfig): MatchResult =
        findInLandscapeRoi(frame, template, activeConfig.sevenDayConfidence) {
            // Strip attendance penuh 7 slot (878..1826,876); ROI lama
            // x700-1200 hanya mencakup slot Day1-2.
            Rect(780, 760, 1980, 990)
        }

    private fun findGetYellow(frame: Bitmap, template: Template, activeConfig: AutoBotConfig): MatchResult =
        findInLandscapeRoi(frame, template, activeConfig.sevenDayConfidence) {
            Rect(1200, 380, 1650, 800)
        }

    /** Slot attendance/streak 7 titik tetap strip bawah panel 7D.
     *  Claimable = tiket biru jenuh (blue-dominance rata-rata > 0.10);
     *  terukur claimable +0.25, abu-abu -0.07, centang -0.21. */
    private fun findAttendanceClaimPoint(frame: Bitmap): ScreenPoint? {
        if (frame.width != LANDSCAPE_WIDTH || frame.height != LANDSCAPE_HEIGHT) return null
        var best: ScreenPoint? = null
        var bestScore = ATTENDANCE_BLUE_THRESHOLD
        for (slot in 0 until ATTENDANCE_SLOTS) {
            val cx = ATTENDANCE_FIRST_SLOT_X + slot * ATTENDANCE_SLOT_STEP_X
            var sum = 0f
            var count = 0
            var y = ATTENDANCE_SLOT_Y - 40
            while (y < ATTENDANCE_SLOT_Y + 40) {
                var x = cx - 40
                while (x < cx + 40) {
                    val pixel = runCatching { frame.getPixel(x, y) }.getOrDefault(0)
                    val r = (pixel shr 16) and 0xFF
                    val b = pixel and 0xFF
                    sum += (b - r) / 255f
                    count++
                    x += 4
                }
                y += 4
            }
            val score = if (count > 0) sum / count else 0f
            if (score > bestScore) {
                bestScore = score
                best = ScreenPoint(cx, ATTENDANCE_SLOT_Y)
            }
        }
        return best
    }

    private fun findRewardsObtained(frame: Bitmap, template: Template, activeConfig: AutoBotConfig): MatchResult =
        findInLandscapeRoi(frame, template, activeConfig.sevenDayConfidence) {
            Rect(853, 298, 1563, 520)
        }

    private fun findGiftBoxHeader(frame: Bitmap, template: Template, activeConfig: AutoBotConfig): MatchResult =
        findInLandscapeRoi(
            frame = frame,
            template = template,
            minConfidence = activeConfig.acceptAllConfidence,
        ) { Rect(400, 40, 1100, 260) }

    private fun findAcceptAll(frame: Bitmap, template: Template, activeConfig: AutoBotConfig): MatchResult =
        findInLandscapeRoi(
            frame = frame,
            template = template,
            minConfidence = activeConfig.acceptAllConfidence,
        ) { Rect(1316, 740, 2145, 1060) }

    private inline fun findInLandscapeRoi(
        frame: Bitmap,
        template: Template,
        minConfidence: Float,
        fallbackToFull: Boolean = false,
        roiProvider: () -> Rect,
    ): MatchResult {
        val effectiveRoi = if (frame.width == LANDSCAPE_WIDTH && frame.height == LANDSCAPE_HEIGHT) {
            roiProvider()
        } else {
            null
        }
        val result = matcher.findInRegion(frame, template, minConfidence, effectiveRoi)
        if (!result.isUsable() && fallbackToFull && effectiveRoi != null) {
            return matcher.findInRegion(frame, template, minConfidence, null)
        }
        return result
    }

    private fun isAcceptAllButtonActive(frame: Bitmap, bounds: Rect?): Boolean {
        if (bounds == null || frame.isRecycled || frame.width <= 0 || frame.height <= 0) return true
        val left = bounds.left.coerceIn(0, frame.width - 1)
        val right = bounds.right.coerceIn(left + 1, frame.width)
        val top = bounds.top.coerceIn(0, frame.height - 1)
        val bottom = bounds.bottom.coerceIn(top + 1, frame.height)
        val stepX = ((right - left) / 6).coerceAtLeast(1)
        val stepY = ((bottom - top) / 4).coerceAtLeast(1)
        var nonZeroPixels = 0
        var vividPixels = 0
        var y = top
        while (y < bottom) {
            var x = left
            while (x < right) {
                val pixel = runCatching { frame.getPixel(x, y) }.getOrDefault(0)
                if (pixel != 0) {
                    nonZeroPixels++
                    if (isVividButtonPixel(pixel)) {
                        vividPixels++
                    }
                }
                x += stepX
            }
            y += stepY
        }
        // In unit tests with blank stub bitmaps, nonZeroPixels == 0; treat as active.
        if (nonZeroPixels == 0) return true
        return vividPixels.toFloat() / nonZeroPixels.toFloat() >= 0.15f
    }

    private suspend fun tapPoint(
        point: ScreenPoint,
        frame: Bitmap,
        defaultWidth: Int = LANDSCAPE_WIDTH,
        defaultHeight: Int = LANDSCAPE_HEIGHT,
    ) {
        val width = frame.width.takeIf { it > 0 } ?: defaultWidth
        val height = frame.height.takeIf { it > 0 } ?: defaultHeight
        BotLog.log("NEW", "Tap (${point.x},${point.y}) frame=${width}x$height")
        inputController.tap(point, width, height)
    }

    /** guest_confirm adalah banner teks; tombol konfirmasinya di titik tetap pack. */
    private suspend fun tapLoginMatch(confirm: MatchResult, login: MatchResult?, frame: Bitmap) {
        if (confirm.isUsable()) {
            BotLog.log("NEW", "Guest confirm match skor=${confirm.confidence}")
            tapPoint(ScreenPoint(GUEST_CONFIRM_TAP_X, GUEST_CONFIRM_TAP_Y), frame)
        } else {
            tapMatch(login!!, frame)
        }
    }

    private suspend fun tapMatch(match: MatchResult, frame: Bitmap) {
        BotLog.log("NEW", "Template match=${match.found} skor=${match.confidence}")
        val point = match.centerPoint() ?: fail("TEMPLATE_NOT_FOUND")
        tapPoint(point, frame)
    }

    private fun resolveRequiredTemplates(): BotTemplates = BotTemplates(
        tapToStart = templateResolver.resolve(TEMPLATE_TAP_TO_START) ?: fail("TEMPLATE_MISSING"),
        yellowCloseX = templateResolver.resolve(TEMPLATE_YELLOW_CLOSE_X) ?: fail("TEMPLATE_MISSING"),
        greenOk = templateResolver.resolve(TEMPLATE_GREEN_OK) ?: fail("TEMPLATE_MISSING"),
        giftBox = templateResolver.resolve(TEMPLATE_GIFTBOX) ?: fail("TEMPLATE_MISSING"),
        acceptAll = templateResolver.resolve(TEMPLATE_ACCEPT_ALL) ?: fail("TEMPLATE_MISSING"),
        loginGuest = templateResolver.resolve(TEMPLATE_LOGIN_GUEST) ?: fail("TEMPLATE_MISSING"),
        guestConfirm = templateResolver.resolve(TEMPLATE_GUEST_CONFIRM) ?: fail("TEMPLATE_MISSING"),
        home7d = templateResolver.resolve(TEMPLATE_HOME_7D) ?: fail("TEMPLATE_MISSING"),
        homeGacha = templateResolver.resolve(TEMPLATE_HOME_GACHA) ?: fail("TEMPLATE_MISSING"),
        claimGlow = templateResolver.resolve(TEMPLATE_CLAIM_GLOW) ?: fail("TEMPLATE_MISSING"),
        rewardsObtained = templateResolver.resolve(TEMPLATE_REWARDS_OBTAINED) ?: fail("TEMPLATE_MISSING"),
        giftBoxHeader = templateResolver.resolve(TEMPLATE_GIFTBOX_HEADER) ?: fail("TEMPLATE_MISSING"),
        getYellow = templateResolver.resolve(TEMPLATE_GET_YELLOW) ?: fail("TEMPLATE_MISSING"),
    )

    private fun MatchResult.isUsable(): Boolean = found && bounds != null

    private fun MatchResult.centerPoint(): ScreenPoint? =
        bounds?.let { ScreenPoint(it.centerX(), it.centerY()) }

    private fun recycle(frame: Bitmap) {
        if (!frame.isRecycled) frame.recycle()
    }

    private fun Throwable.toErrorCode(): String = when (this) {
        is BotFailure -> errorCode
        is ProfileSwapException -> if (rollbackRequired) "PROFILE_ROLLBACK_REQUIRED" else "PROFILE_SWAP_FAILED"
        is GameProcessException -> errorCode
        else -> "AUTOMATION_FAILED"
    }

    private fun fail(errorCode: String): Nothing = throw BotFailure(errorCode)

    private class BotFailure(val errorCode: String) : IllegalStateException(errorCode)

    private data class BotTemplates(
        val tapToStart: Template,
        val yellowCloseX: Template,
        val greenOk: Template,
        val giftBox: Template,
        val acceptAll: Template,
        val loginGuest: Template,
        val guestConfirm: Template,
        val home7d: Template,
        val homeGacha: Template,
        val claimGlow: Template,
        val rewardsObtained: Template,
        val giftBoxHeader: Template,
        val getYellow: Template,
    )

    private class TermsProgress(
        var totalActions: Int = 0,
        var scrollAttempts: Int = 0,
        val checkboxTapCounts: MutableMap<String, Int> = mutableMapOf(),
        /** Kunci checkbox yang sudah terverifikasi tercentang di frame segar. */
        val verifiedChecked: MutableSet<String> = mutableSetOf(),
        /** Checkbox yang baru ditekan dan menunggu verifikasi tercentang. */
        var pendingKey: String? = null,
        var pendingCenter: ScreenPoint? = null,
        var pendingUncheckedObservations: Int = 0,
        /** Checkbox yang hilang dari layout sebelum terverifikasi. */
        val unverifiedKeys: MutableSet<String> = mutableSetOf(),
        var agreeTaps: Int = 0,
        /** Overlay sedang ditahan sembunyi sepanjang sesi Terms ini. */
        var overlayHiddenForTerms: Boolean = false,
        /** Poll berturut-turut tanpa layar Terms sesudah sesi Terms. */
        var termsAbsentPolls: Int = 0,
    )

    private enum class TermsAction {
        NONE,
        TAPPED_CHECKBOX,
        TAPPED_AGREE,
        SCROLLED,
        /** Satu pengamatan "belum tercentang" belum cukup bukti: tunggu settle. */
        VERIFY_WAIT,
    }

    companion object {
        const val PORTRAIT_WIDTH = DisplayProfiles.PORTRAIT_WIDTH
        const val PORTRAIT_HEIGHT = DisplayProfiles.PORTRAIT_HEIGHT
        const val LANDSCAPE_WIDTH = DisplayProfiles.LANDSCAPE_WIDTH
        const val LANDSCAPE_HEIGHT = DisplayProfiles.LANDSCAPE_HEIGHT
        const val TEMPLATE_TAP_TO_START = "tap_to_start"
        const val TEMPLATE_YELLOW_CLOSE_X = "tutup_popup"
        const val TEMPLATE_GREEN_OK = "popup_ok"
        const val TEMPLATE_GIFTBOX = "home_giftbox"
        const val TEMPLATE_ACCEPT_ALL = "giftbox_accept_all"
        const val TEMPLATE_LOGIN_GUEST = "login_guest"
        const val TEMPLATE_GUEST_CONFIRM = "guest_confirm"
        const val TEMPLATE_HOME_7D = "home_7d"
        const val TEMPLATE_HOME_GACHA = "home_gacha"
        const val TEMPLATE_CLAIM_GLOW = "new_players_glow"
        const val TEMPLATE_REWARDS_OBTAINED = "rewards_obtained"
        const val TEMPLATE_GIFTBOX_HEADER = "giftbox_header"
        const val TEMPLATE_GET_YELLOW = "comeback_get_yellow"
        private const val NETWORK_OCR_POLL_INTERVAL = 8
        private const val MAX_LOGIN_TAPS = 6
        private const val POPUP_PROGRESS_EXTENSION_MS = 60_000L
        private const val SEVEN_DAY_OCR_INTERVAL_MS = 1_000L
        private const val SEVEN_DAY_NOT_FOUND_POLLS = 30
        private const val LOBBY_IDLE_TIMEOUT_MS = 75_000L
        private const val GIFTBOX_NEAR_SCORE = 0.65f
        private const val GIFTBOX_NEAR_POLLS = 10
        private const val MAX_SEVEN_DAY_OPEN_TAPS = 3
        private const val SEVEN_DAY_OPEN_RETRY_POLLS = 8
        private const val SEVEN_DAY_RETRY_OFFSET_Y = 24
        private const val MAX_GLOW_TAPS = 2
        private const val MAX_GET_TAPS = 3
        private const val MAX_PANEL_OCR_ATTEMPTS = 3
        private const val REWARDS_OK_X = 1210
        private const val REWARDS_OK_Y = 814
        private const val ATTENDANCE_SLOTS = 7
        private const val ATTENDANCE_FIRST_SLOT_X = 878
        private const val ATTENDANCE_SLOT_STEP_X = 158
        private const val ATTENDANCE_SLOT_Y = 876
        private const val ATTENDANCE_BLUE_THRESHOLD = 0.10f
        private const val MAX_REWARDS_TAPS = 2
        private const val MAX_CLOSE_TAPS = 3
        private const val MAX_ACCEPT_TAPS = 3
        private const val MAX_OK_TAPS = 3
        private const val GIFTBOX_ACCEPT_RETRY_POLLS = 25
        /** Poll terminal kosong/sisa berturut-turut sebelum selesai. */
        private const val GIFTBOX_TERMINAL_POLLS = 2
        /** Maks buka ulang Gift Box, hanya untuk popup penghalang. */
        private const val MAX_GIFTBOX_REOPENS = 2
        // Titik tengah ikon Gift Box dari ROI pack 1679,833+198x179.
        private const val GIFTBOX_PACK_CENTER_X = 1778
        private const val GIFTBOX_PACK_CENTER_Y = 922
        private const val GUEST_CONFIRM_TAP_X = 1356
        private const val GUEST_CONFIRM_TAP_Y = 812
        private const val MAX_TERMS_ACTIONS = 16
        private const val MAX_CHECKBOX_RETRIES = 2
        private const val MAX_TERMS_SCROLLS = 2
        /** Jeda settle Terms: di bawah ini centang belum sempat tergambar. */
        private const val TERMS_MIN_SETTLE_MS = 600L
        private const val TERMS_MAX_SETTLE_MS = 2_000L
        private const val MAX_AGREE_TAPS = 2
        /** Tap ulang hanya sesudah sekian pengamatan segar belum tercentang. */
        private const val TERMS_UNCHECKED_OBSERVATIONS_TO_RETRY = 2
        /** Poll tanpa Terms berturut-turut sebelum overlay dimunculkan lagi. */
        private const val TERMS_ABSENT_POLLS_TO_RESTORE = 2

        private val ERROR_CODE_PATTERN = Regex("[A-Z0-9_]{1,64}")

        fun defaultTaskDefinitions(): List<TaskDefinition> = listOf(
            TaskDefinition(
                taskType = TaskType.DAILY_LOGIN,
                actions = listOf(
                    TemplateAction(
                        id = "bot-tap-start",
                        templateId = TEMPLATE_TAP_TO_START,
                        tapOffset = ScreenPoint(0, 0),
                        minConfidence = 0.78f,
                        timeoutMs = 45_000L,
                        retryLimit = 3,
                    ),
                ),
                expectedConfirmationText = "GIFTBOX",
            ),
            TaskDefinition(
                taskType = TaskType.EVENTS,
                actions = listOf(
                    TemplateAction(
                        id = "bot-giftbox-claim",
                        templateId = TEMPLATE_ACCEPT_ALL,
                        tapOffset = ScreenPoint(0, 0),
                        minConfidence = 0.80f,
                        timeoutMs = 30_000L,
                        retryLimit = 3,
                    ),
                ),
                expectedConfirmationText = "OK",
            ),
        )
    }
}

internal fun isVividButtonPixel(argb: Int): Boolean {
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF
    val maxChannel = maxOf(r, g, b)
    val minChannel = minOf(r, g, b)
    return maxChannel >= 140 && (maxChannel - minChannel) >= 50
}

private val NETWORK_ERROR_KEYWORDS = listOf(
    "network error",
    "connection error",
    "connection failed",
    "unable to connect",
    "cannot connect",
    "failed to connect",
    "check your network",
    "server error",
    "session expired",
    "communication error",
    "unstable network",
    "authentication failed",
    "auth failed",
    "failed to authenticate",
    "authorization failed",
    "login failed",
    "verification failed",
)

internal fun isNetworkErrorText(
    text: String,
    extraKeywords: List<String> = emptyList(),
): Boolean {
    val normalized = text.lowercase()
    return NETWORK_ERROR_KEYWORDS.any { keyword -> normalized.contains(keyword) } ||
        extraKeywords.any { keyword ->
            val trimmed = keyword.trim().lowercase()
            trimmed.isNotEmpty() && normalized.contains(trimmed)
        }
}
