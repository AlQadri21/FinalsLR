package com.finals.lr.automation.bot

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
    val bootTimeoutMs: Long = 45_000L,
    val popupTimeoutMs: Long = 90_000L,
    val giftBoxTimeoutMs: Long = 30_000L,
    val pollIntervalMs: Long = 180L,
    val postTapDelayMs: Long = 500L,
    val networkRetryDelayMs: Long = 2_500L,
    val maxPopupTaps: Int = 24,
    val maxConsecutiveIdlePolls: Int = 36,
    val tapToStartConfidence: Float = 0.78f,
    val popupCloseConfidence: Float = 0.80f,
    val okButtonConfidence: Float = 0.84f,
    val giftBoxConfidence: Float = 0.80f,
    val acceptAllConfidence: Float = 0.80f,
    val autoAcceptTerms: Boolean = true,
    val termsCheckboxDelayMs: Long = 350L,
    val postSwapLaunchDelayMs: Long = 1_500L,
    val dontShowTodayEnabled: Boolean = true,
    val dontShowTodayCheckboxOffsetX: Int = 48,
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
        val activeConfig = configProvider()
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
            waitForGameAndEnter(templates, activeConfig, extraKeywords, networkErrorHits, termsProgress)

            // Phase 2: Close all daily login / attendance / event / sale popups until clean Lobby
            transitionTo(AutomationState.LOGIN_DAILY)
            val giftBoxPoint = dismissPopupsUntilLobby(
                templates = templates,
                activeConfig = activeConfig,
                extraKeywords = extraKeywords,
                networkErrorHits = networkErrorHits,
                termsProgress = termsProgress,
            )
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

            // Phase 3: Open Gift Box & claim all rewards
            activeTaskType = TaskType.EVENTS
            transitionTo(AutomationState.OPEN_EVENT)
            transitionTo(AutomationState.CLAIM_TASKS)
            if (!giftDone) {
                claimGiftBox(giftBoxPoint, templates, activeConfig, extraKeywords, networkErrorHits)
                ledger.markComplete(
                    profileId = profileId,
                    localDate = today,
                    taskType = TaskType.EVENTS,
                    result = RunResult(TaskType.EVENTS, true, clockMillis()),
                )
                emit(RunEvent.TaskCompleted(TaskType.EVENTS))
            } else {
                emit(RunEvent.TaskSkipped(TaskType.EVENTS))
            }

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
        }
    }

    private suspend fun waitForGameAndEnter(
        templates: BotTemplates,
        activeConfig: AutoBotConfig,
        extraKeywords: List<String>,
        networkErrorHits: IntArray,
        termsProgress: TermsProgress,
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
                    termsAction = tryHandleTermsOfUse(frame, termsProgress)
                }
                if (termsAction == TermsAction.NONE) {
                    val tapStart = findTapToStart(frame, templates.tapToStart, activeConfig)
                    if (tapStart.isUsable()) {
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
                    if (termsAction == TermsAction.TAPPED_CHECKBOX) {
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
    ): ScreenPoint {
        val deadline = clockMillis() + activeConfig.popupTimeoutMs
        var popupTaps = 0
        var consecutiveIdle = 0
        var dontShowCheckedForPopup = false

        while (clockMillis() < deadline && popupTaps <= activeConfig.maxPopupTaps) {
            val frame = frameSource.capture()
            var lobbyGiftPoint: ScreenPoint? = null
            var tappedPopup = false
            var tappedDontShow = false
            var retriedNetworkError = false
            var termsAction = TermsAction.NONE
            try {
                if (activeConfig.autoAcceptTerms) {
                    termsAction = tryHandleTermsOfUse(frame, termsProgress)
                }
                if (termsAction == TermsAction.NONE) {
                    val okMatch = findGreenOk(frame, templates.greenOk, activeConfig)
                    val closeMatch = if (!okMatch.isUsable()) {
                        findCloseX(frame, templates.yellowCloseX, activeConfig)
                    } else {
                        null
                    }
                    val giftMatch = if (!okMatch.isUsable() && closeMatch?.isUsable() != true) {
                        findGiftBox(frame, templates.giftBox, activeConfig)
                    } else {
                        null
                    }
                    val startMatch = if (!okMatch.isUsable() && closeMatch?.isUsable() != true && giftMatch?.isUsable() != true) {
                        findTapToStart(frame, templates.tapToStart, activeConfig)
                    } else {
                        null
                    }

                    if (activeConfig.dontShowTodayEnabled && !dontShowCheckedForPopup &&
                        (okMatch.isUsable() || closeMatch?.isUsable() == true)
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
                                    "Centang don't-show checkbox di (${point.x},${point.y})",
                                )
                                tapPoint(point, frame)
                                delay(activeConfig.postTapDelayMs)
                            }
                            dontShowCheckedForPopup = true
                            tappedDontShow = true
                        }
                    }

                    when {
                        tappedDontShow -> Unit
                        okMatch.isUsable() -> {
                            if (handleNetworkErrorModal(frame, okMatch, extraKeywords, networkErrorHits)) {
                                retriedNetworkError = true
                            } else {
                                tapMatch(okMatch, frame)
                                tappedPopup = true
                            }
                        }
                        closeMatch?.isUsable() == true -> {
                            tapMatch(closeMatch, frame)
                            tappedPopup = true
                        }
                        giftMatch?.isUsable() == true -> {
                            lobbyGiftPoint = giftMatch.centerPoint()
                        }
                        startMatch?.isUsable() == true -> {
                            tapMatch(startMatch, frame)
                            tappedPopup = true
                        }
                        consecutiveIdle > 0 && consecutiveIdle % NETWORK_OCR_POLL_INTERVAL == 0 -> {
                            if (hasNetworkErrorDialog(frame, extraKeywords)) {
                                networkErrorHits[0]++
                                if (networkErrorHits[0] >= 2) fail("NETWORK_ERROR")
                                retriedNetworkError = true
                            }
                        }
                    }
                }
            } finally {
                recycle(frame)
            }

            if (termsAction != TermsAction.NONE) {
                consecutiveIdle = 0
                delay(
                    if (termsAction == TermsAction.TAPPED_CHECKBOX) {
                        activeConfig.termsCheckboxDelayMs
                    } else {
                        activeConfig.postTapDelayMs
                    },
                )
                continue
            }

            if (lobbyGiftPoint != null) return lobbyGiftPoint

            if (tappedDontShow) {
                consecutiveIdle = 0
                delay(activeConfig.postTapDelayMs)
            } else if (retriedNetworkError) {
                consecutiveIdle = 0
                delay(activeConfig.networkRetryDelayMs)
            } else if (tappedPopup) {
                dontShowCheckedForPopup = false
                popupTaps++
                consecutiveIdle = 0
                delay(activeConfig.postTapDelayMs)
            } else {
                consecutiveIdle++
                if (consecutiveIdle > activeConfig.maxConsecutiveIdlePolls) {
                    fail("POPUP_STUCK_TIMEOUT")
                }
                delay(activeConfig.pollIntervalMs)
            }
        }
        fail("POPUP_DISMISS_TIMEOUT")
    }

    private suspend fun claimGiftBox(
        giftBoxPoint: ScreenPoint,
        templates: BotTemplates,
        activeConfig: AutoBotConfig,
        extraKeywords: List<String>,
        networkErrorHits: IntArray,
    ) {
        inputController.tap(giftBoxPoint, LANDSCAPE_WIDTH, LANDSCAPE_HEIGHT)
        delay(activeConfig.postTapDelayMs)

        val deadline = clockMillis() + activeConfig.giftBoxTimeoutMs
        var tappedAcceptAll = false
        var confirmedOk = false

        while (clockMillis() < deadline) {
            val frame = frameSource.capture()
            var done = false
            var tappedSomething = false
            var retriedNetworkError = false
            try {
                if (!tappedAcceptAll) {
                    val acceptAll = findAcceptAll(frame, templates.acceptAll, activeConfig)
                    if (acceptAll.isUsable() && isAcceptAllButtonActive(frame, acceptAll.bounds)) {
                        tapMatch(acceptAll, frame)
                        tappedAcceptAll = true
                        tappedSomething = true
                    } else if (acceptAll.isUsable()) {
                        // Button is greyed out / disabled -> Gift Box is empty; close immediately.
                        val closeBtn = findCloseX(frame, templates.yellowCloseX, activeConfig)
                        if (closeBtn.isUsable()) {
                            tapMatch(closeBtn, frame)
                        }
                        done = true
                    } else {
                        val closeBtn = findCloseX(frame, templates.yellowCloseX, activeConfig)
                        if (closeBtn.isUsable()) {
                            val ocrResult = ocr.read(frame)
                            val text = ocrResult.text.orEmpty()
                            if (ocrResult.status == OcrStatus.SUCCESS &&
                                (text.contains("0/200", ignoreCase = true) ||
                                    text.contains("no gift", ignoreCase = true))
                            ) {
                                tapMatch(closeBtn, frame)
                                done = true
                            }
                        }
                    }
                } else {
                    val okBtn = findGreenOk(frame, templates.greenOk, activeConfig)
                    if (okBtn.isUsable()) {
                        if (handleNetworkErrorModal(frame, okBtn, extraKeywords, networkErrorHits)) {
                            retriedNetworkError = true
                        } else {
                            tapMatch(okBtn, frame)
                            confirmedOk = true
                            tappedSomething = true
                        }
                    } else if (confirmedOk) {
                        val closeBtn = findCloseX(frame, templates.yellowCloseX, activeConfig)
                        if (closeBtn.isUsable()) {
                            tapMatch(closeBtn, frame)
                        }
                        done = true
                    } else {
                        // Some gift types claim immediately without an OK dialog; if ACCEPT ALL turned grey, exit cleanly.
                        val acceptAllAfter = findAcceptAll(frame, templates.acceptAll, activeConfig)
                        if (acceptAllAfter.isUsable() && !isAcceptAllButtonActive(frame, acceptAllAfter.bounds)) {
                            val closeBtn = findCloseX(frame, templates.yellowCloseX, activeConfig)
                            if (closeBtn.isUsable()) {
                                tapMatch(closeBtn, frame)
                            }
                            done = true
                        }
                    }
                }
            } finally {
                recycle(frame)
            }

            if (done) return
            delay(
                when {
                    retriedNetworkError -> activeConfig.networkRetryDelayMs
                    tappedSomething -> activeConfig.postTapDelayMs
                    else -> activeConfig.pollIntervalMs
                },
            )
        }

        if (!tappedAcceptAll) fail("GIFTBOX_OPEN_TIMEOUT")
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

    private suspend fun tryHandleTermsOfUse(
        frame: Bitmap,
        progress: TermsProgress,
    ): TermsAction {
        val layout = termsDetector(frame) ?: return TermsAction.NONE
        if (!isTermsOfUseVerifiedByOcr(frame, layout, ocr)) {
            return TermsAction.NONE
        }
        if (progress.totalActions >= MAX_TERMS_ACTIONS) {
            fail("TERMS_ACCEPT_TIMEOUT")
        }

        val targetCheckbox = layout.checkboxes.firstOrNull { cb ->
            val bucket = cb.center.y / 64
            !cb.isChecked && (progress.checkboxTapCounts[bucket] ?: 0) < MAX_CHECKBOX_RETRIES
        }
        if (targetCheckbox != null) {
            OverlayVisibilityGate.withOverlayHidden(forceHide = true) {
                tapPoint(targetCheckbox.center, frame, PORTRAIT_WIDTH, PORTRAIT_HEIGHT)
            }
            val bucket = targetCheckbox.center.y / 64
            progress.checkboxTapCounts[bucket] = (progress.checkboxTapCounts[bucket] ?: 0) + 1
            progress.totalActions++
            return TermsAction.TAPPED_CHECKBOX
        }

        val agreePoint = layout.agreeCenter
        if (agreePoint != null) {
            OverlayVisibilityGate.withOverlayHidden(forceHide = true) {
                tapPoint(agreePoint, frame, PORTRAIT_WIDTH, PORTRAIT_HEIGHT)
            }
            progress.totalActions++
            return TermsAction.TAPPED_AGREE
        }

        if (progress.scrollAttempts < MAX_TERMS_SCROLLS) {
            val width = frame.width.takeIf { it > 0 } ?: PORTRAIT_WIDTH
            val height = frame.height.takeIf { it > 0 } ?: PORTRAIT_HEIGHT
            OverlayVisibilityGate.withOverlayHidden(forceHide = true) {
                inputController.swipe(
                    from = ScreenPoint(width / 2, (height * 0.75f).toInt()),
                    to = ScreenPoint(width / 2, (height * 0.35f).toInt()),
                    durationMs = 300L,
                    displayWidth = width,
                    displayHeight = height,
                )
            }
            progress.checkboxTapCounts.clear()
            progress.scrollAttempts++
            progress.totalActions++
            return TermsAction.SCROLLED
        }

        fail("TERMS_AGREE_NOT_FOUND")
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
            fallbackToFull = true,
        ) { Rect(512, 520, 1828, 1060) }

    private fun findCloseX(frame: Bitmap, template: Template, activeConfig: AutoBotConfig): MatchResult =
        findInLandscapeRoi(
            frame = frame,
            template = template,
            minConfidence = activeConfig.popupCloseConfidence,
            fallbackToFull = true,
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
    )

    private class TermsProgress(
        var totalActions: Int = 0,
        var scrollAttempts: Int = 0,
        val checkboxTapCounts: MutableMap<Int, Int> = mutableMapOf(),
    )

    private enum class TermsAction {
        NONE,
        TAPPED_CHECKBOX,
        TAPPED_AGREE,
        SCROLLED,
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
        private const val NETWORK_OCR_POLL_INTERVAL = 4
        private const val MAX_TERMS_ACTIONS = 16
        private const val MAX_CHECKBOX_RETRIES = 2
        private const val MAX_TERMS_SCROLLS = 2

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
