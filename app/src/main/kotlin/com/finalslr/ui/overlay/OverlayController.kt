package com.finals.lr.ui.overlay

import com.finals.lr.automation.bot.BotActivity
import com.finals.lr.automation.bot.BotLog
import com.finals.lr.automation.bot.StateLog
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
        val firstProfile = dependencies.queue.currentProfileId ?: dependencies.queue.next()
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
        update {
            it.copy(
                profileId = firstProfile,
                queuePosition = dependencies.queue.currentPosition,
                state = AutomationState.CHECK_ROOT,
                lastError = null,
                isRunning = true,
                isBotActive = true,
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
                    val nextId = dependencies.queue.next()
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
        val rerollId = ProfileId("reroll")
        update {
            it.copy(
                profileId = rerollId,
                state = AutomationState.CHECK_ROOT,
                lastError = null,
                isRunning = true,
                isBotActive = botLoop,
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
        // aksi baru sesudah pembatalan.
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
            )
        }
    }

    private fun handleEvent(event: RunEvent) {
        when (event) {
            is RunEvent.StateChanged -> update { it.copy(state = event.state) }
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
        BotActivity.setRunning(
            SOURCE,
            mutableState.value.isRunning || mutableState.value.isBotActive,
        )
    }

    private companion object {
        const val SOURCE = "overlay"
        const val TASK_RUNNING_ERROR = "TASK_RUNNING"
        const val NO_PROFILE_ERROR = "NO_PROFILE_SELECTED"
        const val TASKS_NOT_CONFIGURED_ERROR = "TASKS_NOT_CONFIGURED"
        const val SWITCHER_UNAVAILABLE_ERROR = "SWITCHER_UNAVAILABLE"
        const val RUN_FAILED_ERROR = "RUN_FAILED"
        val FATAL_BOT_ERRORS = setOf("ROOT_DENIED", "PERMISSION_DENIED", "PROFILE_ROLLBACK_REQUIRED")
    }
}
