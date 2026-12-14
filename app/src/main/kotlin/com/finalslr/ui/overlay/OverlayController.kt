package com.finals.lr.ui.overlay

import com.finals.lr.automation.bot.BotActivity
import com.finals.lr.automation.bot.BotLog
import com.finals.lr.automation.bot.FeatureRunGate
import com.finals.lr.automation.bot.StateLog
import com.finals.lr.automation.bot.NewConfig
import com.finals.lr.automation.bot.RerollFeatureConfig
import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.BotMode
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.runner.BotPacingConfig
import com.finals.lr.domain.runner.RunEvent
import com.finals.lr.platform.game.GameProcessException
import com.finals.lr.platform.game.ProfileSwapException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class OverlayController(
    private val dependencies: OverlayDependencies,
) {
    private val mutableState = MutableStateFlow(
        OverlayState(
            profileId = dependencies.queue.currentProfileId,
            state = AutomationState.CHECK_ROOT,
            queuePosition = dependencies.queue.currentPosition,
            lastError = null,
        ),
    )
    val state: StateFlow<OverlayState> = mutableState.asStateFlow()
    private var runJob: Job? = null

    suspend fun initialize(): OverlayState {
        if (mutableState.value.isRunning || mutableState.value.profileId != null) {
            return mutableState.value
        }
        val profileId = dependencies.queue.currentProfileId ?: dependencies.queue.next()
        update {
            it.copy(
                profileId = profileId,
                queuePosition = dependencies.queue.currentPosition,
            )
        }
        return mutableState.value
    }

    suspend fun dispatch(action: OverlayAction): OverlayState {
        when (action) {
            OverlayAction.Previous -> navigate(previous = true)
            OverlayAction.Next -> navigate(previous = false)
            OverlayAction.SwitchProfile -> switchProfileOnly()
            OverlayAction.Restart -> restart()
            OverlayAction.Start -> start()
            OverlayAction.Stop -> stop()
            OverlayAction.ToggleBot -> toggleBot()
        }
        return mutableState.value
    }

    /**
     * Ambil gerbang bot tunggal untuk sumber fitur tertentu. Bila
     * jadwal/sumber lain sedang jalan, start ditolak dengan kode jelas,
     * bukan jalan bersamaan.
     */
    private fun acquireBotGate(source: String = SOURCE_OVERLAY_NEW): Boolean {
        if (BotActivity.tryAcquire(source)) return true
        val running = BotActivity.runningFeature()
        val requested = FeatureRunGate.featureOf(source)
        update {
            it.copy(
                lastError = BOT_ALREADY_RUNNING_ERROR,
            )
        }
        if (running != null && requested != null) {
            BotLog.log("BOT", FeatureRunGate.lockedMessage(running, requested))
        }
        return false
    }

    private suspend fun navigate(previous: Boolean) {
        if (mutableState.value.isRunning) {
            update { it.copy(lastError = TASK_RUNNING_ERROR) }
            return
        }
        val profileId = if (previous) dependencies.queue.previous() else dependencies.queue.next()
        update {
            it.copy(
                profileId = profileId,
                queuePosition = dependencies.queue.currentPosition,
                lastError = if (profileId == null) NO_PROFILE_ERROR else null,
            )
        }
    }

    private suspend fun switchProfileOnly() {
        if (runJob?.isActive == true || mutableState.value.isRunning) {
            update { it.copy(lastError = TASK_RUNNING_ERROR) }
            return
        }
        val switcher = dependencies.profileSwitcher
        if (switcher == null) {
            update { it.copy(lastError = SWITCHER_UNAVAILABLE_ERROR) }
            return
        }
        val profileId = dependencies.queue.currentProfileId ?: dependencies.queue.next()
        if (profileId == null) {
            update {
                it.copy(
                    profileId = null,
                    queuePosition = dependencies.queue.currentPosition,
                    lastError = NO_PROFILE_ERROR,
                )
            }
            return
        }
        if (!acquireBotGate()) return
        update {
            it.copy(
                profileId = profileId,
                queuePosition = dependencies.queue.currentPosition,
                state = AutomationState.CHECK_ROOT,
                lastError = null,
                isRunning = true,
            )
        }
        runJob = dependencies.scope.launch {
            try {
                val rootAllowed = dependencies.rootCheck?.invoke() ?: true
                if (!rootAllowed) {
                    update { it.copy(state = AutomationState.FAILED, lastError = "ROOT_DENIED") }
                    return@launch
                }
                update { it.copy(state = AutomationState.STOP_GAME) }
                dependencies.gameController.stop()
                update { it.copy(state = AutomationState.SWAP_PROFILE) }
                switcher.switchTo(profileId)
                update { it.copy(state = AutomationState.VERIFY_PROFILE) }
                val settleDelayMs = dependencies.postSwapLaunchDelayMsProvider().coerceAtLeast(0L)
                if (settleDelayMs > 0L) {
                    delay(settleDelayMs)
                }
                update { it.copy(state = AutomationState.LAUNCH_GAME) }
                dependencies.gameController.launch()
                update { it.copy(state = AutomationState.FINISHED, lastError = null) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (swapError: ProfileSwapException) {
                val code = if (swapError.rollbackRequired) "PROFILE_ROLLBACK_REQUIRED" else "PROFILE_SWAP_FAILED"
                update { it.copy(state = AutomationState.FAILED, lastError = code) }
            } catch (procError: GameProcessException) {
                update { it.copy(state = AutomationState.FAILED, lastError = procError.errorCode) }
            } catch (error: Exception) {
                val code = when {
                    error.message?.contains("path is unavailable") == true -> "GAME_PATH_UNAVAILABLE"
                    error.message?.contains("not imported") == true -> "PROFILE_NOT_IMPORTED"
                    error is IllegalStateException && error.message?.contains("Stop the game") == true -> "GAME_STILL_RUNNING"
                    else -> "PROFILE_SWITCH_FAILED"
                }
                android.util.Log.w("FinalsLR", "Profile switch failed: ${error.javaClass.simpleName}: ${error.message}")
                update { it.copy(state = AutomationState.FAILED, lastError = code) }
            } finally {
                update { it.copy(isRunning = false) }
                runJob = null
            }
        }
    }

    private suspend fun restart() {
        if (BotActivity.isRunningByOther(SOURCE_OVERLAY_NEW) || BotActivity.isRunningByOther(SOURCE_OVERLAY_REROLL)) {
            update { it.copy(lastError = BOT_ALREADY_RUNNING_ERROR) }
            return
        }
        if (mutableState.value.isRunning) {
            update { it.copy(lastError = TASK_RUNNING_ERROR) }
            return
        }
        try {
            dependencies.gameController.restart()
            update { it.copy(state = AutomationState.LAUNCH_GAME, lastError = null) }
        } catch (_: Exception) {
            update { it.copy(lastError = "GAME_RESTART_FAILED") }
        }
    }

    private suspend fun start() {
        if (runJob?.isActive == true || mutableState.value.isRunning) return
        if (dependencies.modeProvider() == BotMode.REROLL) {
            startReroll(botLoop = false)
            return
        }
        val profileId = dependencies.queue.currentProfileId ?: dependencies.queue.next()
        if (profileId == null) {
            update {
                it.copy(
                    profileId = null,
                    queuePosition = dependencies.queue.currentPosition,
                    lastError = NO_PROFILE_ERROR,
                )
            }
            return
        }
        val definitions = dependencies.taskDefinitions()
        if (definitions.isEmpty()) {
            update { it.copy(profileId = profileId, lastError = TASKS_NOT_CONFIGURED_ERROR) }
            return
        }
        if (!acquireBotGate(FeatureRunGate.SOURCE_OVERLAY_NEW)) return
        val newCfg = dependencies.newConfigProvider()
        update {
            it.copy(
                profileId = profileId,
                queuePosition = dependencies.queue.currentPosition,
                state = AutomationState.CHECK_ROOT,
                lastError = null,
                isRunning = true,
                featureMode = BotMode.NEW,
                newStage = "Login",
                activeAccount = profileId.value,
                doneToday = 0,
                totalToday = newCfg.checkedAccountIds.size,
                claim7d = newCfg.claim7d,
                claimGiftBox = newCfg.claimGiftBox,
            )
        }
        runJob = dependencies.scope.launch {
            try {
                dependencies.runner.run(profileId, definitions).collect(::handleEvent)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                update { it.copy(state = AutomationState.FAILED, lastError = RUN_FAILED_ERROR) }
            } finally {
                update { it.copy(isRunning = false) }
                runJob = null
            }
        }
    }

    private suspend fun toggleBot() {
        if (mutableState.value.isBotActive || runJob?.isActive == true) {
            stop(botToggledOff = true)
            return
        }
        startBotLoop()
    }

    private suspend fun startBotLoop() {
        if (runJob?.isActive == true || mutableState.value.isRunning) return
        if (dependencies.modeProvider() == BotMode.REROLL) {
            startReroll(botLoop = true)
            return
        }
        val firstProfile = (dependencies.queue as? com.finals.lr.scheduler.ProfileQueue)?.let { it.resetCycle(); it.nextIncomplete(java.time.LocalDate.now()) } ?: dependencies.queue.currentProfileId ?: dependencies.queue.next()
        if (firstProfile == null) {
            update {
                it.copy(
                    profileId = null,
                    queuePosition = dependencies.queue.currentPosition,
                    lastError = NO_PROFILE_ERROR,
                    isBotActive = false,
                )
            }
            return
        }
        val definitions = dependencies.taskDefinitions()
        if (definitions.isEmpty()) {
            update {
                it.copy(
                    profileId = firstProfile,
                    lastError = TASKS_NOT_CONFIGURED_ERROR,
                    isBotActive = false,
                )
            }
            return
        }
        if (!acquireBotGate(FeatureRunGate.SOURCE_OVERLAY_NEW)) return
        val newCfg = dependencies.newConfigProvider()
        update {
            it.copy(
                profileId = firstProfile,
                queuePosition = dependencies.queue.currentPosition,
                state = AutomationState.CHECK_ROOT,
                lastError = null,
                isRunning = true,
                isBotActive = true,
                featureMode = BotMode.NEW,
                newStage = "Login",
                activeAccount = firstProfile.value,
                doneToday = 0,
                totalToday = newCfg.checkedAccountIds.size,
                claim7d = newCfg.claim7d,
                claimGiftBox = newCfg.claimGiftBox,
            )
        }
        runJob = dependencies.scope.launch {
            try {
                val activePacing = dependencies.pacingProvider()
                var activeId: ProfileId = firstProfile
                var processedLoginCount = 0
                var consecutiveNetworkErrors = 0
                while (true) {
                    update {
                        it.copy(
                            profileId = activeId,
                            queuePosition = dependencies.queue.currentPosition,
                            state = AutomationState.CHECK_ROOT,
                            lastError = null,
                            isRunning = true,
                            isBotActive = true,
                            activeAccount = activeId.value,
                        )
                    }
                    var fatalError: String? = null
                    var lastProfileError: String? = null
                    var skippedAsAlreadyComplete = false
                    dependencies.runner.run(activeId, definitions).collect { event ->
                        when (event) {
                            is RunEvent.StateChanged -> update { it.copy(state = event.state) }
                            is RunEvent.Failed -> {
                                lastProfileError = event.errorCode
                                if (event.errorCode == BotPacingConfig.NETWORK_ERROR_CODE) {
                                    consecutiveNetworkErrors++
                                } else {
                                    consecutiveNetworkErrors = 0
                                }
                                if (event.errorCode in FATAL_BOT_ERRORS) {
                                    fatalError = event.errorCode
                                }
                                update {
                                    it.copy(
                                        state = AutomationState.FAILED,
                                        lastError = event.errorCode,
                                    )
                                }
                            }
                            is RunEvent.Completed -> {
                                consecutiveNetworkErrors = 0
                                update {
                                    it.copy(
                                        profileId = event.profileId,
                                        state = AutomationState.MARK_PROFILE_COMPLETE,
                                        lastError = null,
                                        doneToday = if (it.totalToday > 0) (it.doneToday + 1).coerceAtMost(it.totalToday) else it.doneToday + 1,
                                    )
                                }
                            }
                            is RunEvent.AlreadyComplete -> {
                                skippedAsAlreadyComplete = true
                                consecutiveNetworkErrors = 0
                            }
                            is RunEvent.TaskCompleted,
                            is RunEvent.TaskSkipped,
                            -> Unit
                        }
                    }
                    if (!skippedAsAlreadyComplete) {
                        processedLoginCount++
                    }
                    if (fatalError != null) {
                        update {
                            it.copy(
                                state = AutomationState.FAILED,
                                lastError = fatalError,
                            )
                        }
                        break
                    }
                    if (activePacing.shouldHaltForNetworkErrors(consecutiveNetworkErrors)) {
                        update {
                            it.copy(
                                state = AutomationState.FAILED,
                                lastError = BotPacingConfig.NETWORK_RATE_LIMITED_CODE,
                            )
                        }
                        break
                    }
                    val nextId = (dependencies.queue as? com.finals.lr.scheduler.ProfileQueue)?.nextIncomplete(java.time.LocalDate.now()) ?: dependencies.queue.next()
                    if (nextId == null || nextId == activeId) {
                        update {
                            it.copy(
                                state = AutomationState.FINISHED,
                                lastError = null,
                            )
                        }
                        break
                    }
                    val waitMs = activePacing.delayBeforeNextProfile(
                        processedLoginCount = processedLoginCount,
                        lastErrorCode = lastProfileError,
                        skippedAsAlreadyComplete = skippedAsAlreadyComplete,
                    )
                    activeId = nextId
                    update {
                        it.copy(
                            profileId = activeId,
                            queuePosition = dependencies.queue.currentPosition,
                            state = AutomationState.NEXT_PROFILE,
                            lastError = null,
                        )
                    }
                    if (waitMs > 0L) {
                        delay(waitMs)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                update { it.copy(state = AutomationState.FAILED, lastError = RUN_FAILED_ERROR) }
            } finally {
                update { it.copy(isRunning = false, isBotActive = false) }
                runJob = null
            }
        }
    }

    /** REROLL tidak memakai antrean profil; engine yang mengulang percobaan. */
    private fun startReroll(botLoop: Boolean) {
        if (!acquireBotGate(FeatureRunGate.SOURCE_OVERLAY_REROLL)) return
        val rerollId = ProfileId("reroll")
        val cfg = dependencies.rerollConfigProvider()
        update {
            it.copy(
                profileId = rerollId,
                state = AutomationState.CHECK_ROOT,
                lastError = null,
                isRunning = true,
                isBotActive = botLoop,
                featureMode = BotMode.REROLL,
                rerollStage = "Reset",
                rerollAttempt = 0,
                rerollMaxAttempts = cfg.maxAttemptsClamped,
                rerollTargets = cfg.targets,
                lastCard = null,
                pullMode = cfg.pullMode.label,
                backupFolder = cfg.backupFolder,
            )
        }
        runJob = dependencies.scope.launch {
            try {
                dependencies.runner.run(rerollId, emptyList()).collect(::handleEvent)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                update { it.copy(state = AutomationState.FAILED, lastError = RUN_FAILED_ERROR) }
            } finally {
                update { it.copy(isRunning = false, isBotActive = false) }
                runJob = null
            }
        }
    }

    private suspend fun stop(botToggledOff: Boolean = false) {
        val activeJob = runJob
        if (activeJob?.isActive != true) {
            update { it.copy(isRunning = false, isBotActive = false) }
            return
        }
        // Batalkan coroutine bot (NEW/REROLL/antrean akun). Aksi root yang
        // sedang berjalan dibiarkan selesai satu langkah aman, tidak ada
        // aksi baru sesudah pembatalan. Stop satu fitur tidak menyentuh
        // setting, progres, atau log fitur lain (R10): hanya state jalan
        // fitur ini yang direset.
        activeJob.cancelAndJoin()
        runJob = null
        BotLog.log(
            "BOT",
            StateLog.summary(
                mode = dependencies.modeProvider().label,
                done = emptyList(),
                failed = null,
                reason = "dihentikan-pengguna",
            ),
        )
        update {
            it.copy(
                state = AutomationState.CHECK_ROOT,
                lastError = null,
                isRunning = false,
                isBotActive = false,
                featureMode = null,
                newStage = null,
                rerollStage = null,
            )
        }
    }

    private fun handleEvent(event: RunEvent) {
        when (event) {
            is RunEvent.StateChanged -> update {
                val stage = if (it.featureMode == BotMode.NEW) {
                    FeatureOverlayState.newStageFor(event.state)
                } else {
                    null
                }
                val live = BotActivity.live.value
                val next = it.copy(
                    state = event.state,
                    newStage = stage ?: it.newStage,
                    rerollStage = if (it.featureMode == BotMode.REROLL) live.stage ?: it.rerollStage else it.rerollStage,
                    rerollAttempt = if (it.featureMode == BotMode.REROLL) live.attempt else it.rerollAttempt,
                    lastCard = live.lastCard ?: it.lastCard,
                )
                BotActivity.updateLive { l -> l.copy(feature = next.featureMode, stage = next.newStage ?: next.rerollStage, account = next.activeAccount, doneToday = next.doneToday, totalToday = next.totalToday) }
                next
            }
            is RunEvent.Failed -> update {
                it.copy(
                    state = AutomationState.FAILED,
                    lastError = event.errorCode,
                    isRunning = false,
                )
            }
            is RunEvent.Completed -> update {
                it.copy(
                    profileId = event.profileId,
                    state = AutomationState.FINISHED,
                    lastError = null,
                    isRunning = false,
                    doneToday = if (it.totalToday > 0) (it.doneToday + 1).coerceAtMost(it.totalToday) else it.doneToday,
                )
            }
            is RunEvent.TaskCompleted,
            is RunEvent.TaskSkipped,
            is RunEvent.AlreadyComplete,
            -> Unit
        }
    }

    private inline fun update(transform: (OverlayState) -> OverlayState) {
        mutableState.value = transform(mutableState.value)
        // Gerbang hanya diambil lewat tryAcquire di jalur start; update
        // state tidak boleh diam-diam menambah sumber jalan. Saat overlay
        // kembali idle, gerbang milik overlay dilepas (semua sumber fitur
        // + sumber lama, supaya tidak ada gerbang yang tertinggal).
        if (!mutableState.value.isRunning && !mutableState.value.isBotActive) {
            BotActivity.release(FeatureRunGate.SOURCE_OVERLAY_NEW)
            BotActivity.release(FeatureRunGate.SOURCE_OVERLAY_REROLL)
            BotActivity.release(FeatureRunGate.SOURCE_OVERLAY_LEGACY)
        }
    }

    private companion object {
        const val SOURCE_OVERLAY_NEW = FeatureRunGate.SOURCE_OVERLAY_NEW
        const val SOURCE_OVERLAY_REROLL = FeatureRunGate.SOURCE_OVERLAY_REROLL
        const val SOURCE = FeatureRunGate.SOURCE_OVERLAY_LEGACY
        const val TASK_RUNNING_ERROR = "TASK_RUNNING"
        const val NO_PROFILE_ERROR = "NO_PROFILE_SELECTED"
        const val TASKS_NOT_CONFIGURED_ERROR = "TASKS_NOT_CONFIGURED"
        const val SWITCHER_UNAVAILABLE_ERROR = "SWITCHER_UNAVAILABLE"
        const val RUN_FAILED_ERROR = "RUN_FAILED"
        const val BOT_ALREADY_RUNNING_ERROR = "BOT_ALREADY_RUNNING"
        val FATAL_BOT_ERRORS = setOf("ROOT_DENIED", "PERMISSION_DENIED", "PROFILE_ROLLBACK_REQUIRED")
    }
}
