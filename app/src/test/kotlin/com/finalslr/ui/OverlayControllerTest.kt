package com.finals.lr.ui

import com.finals.lr.automation.bot.BotActivity
import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.model.ScreenPoint
import com.finals.lr.domain.model.TaskType
import com.finals.lr.automation.template.TemplateAction
import com.finals.lr.domain.runner.BotPacingConfig
import com.finals.lr.domain.runner.RunEvent
import com.finals.lr.domain.runner.TaskDefinition
import com.finals.lr.domain.runner.TaskRunner
import com.finals.lr.platform.game.GameProcessController
import com.finals.lr.platform.game.ProfileSwitcher
import com.finals.lr.platform.game.SwapResult
import com.finals.lr.ui.overlay.OverlayAction
import com.finals.lr.ui.overlay.OverlayController
import com.finals.lr.ui.overlay.OverlayDependencies
import com.finals.lr.ui.overlay.ProfileQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test

class OverlayControllerTest {
    @Before fun setUpGate() = BotActivity.clearForTest()
    @After fun tearDownGate() = BotActivity.clearForTest()

    @Test
    fun startRejectedWhileScheduledBotHoldsGate() = runBlocking {
        val harness = OverlayHarness()
        assertTrue(BotActivity.tryAcquire("jadwal"))
        val state = harness.controller.dispatch(OverlayAction.Start)
        assertEquals("BOT_ALREADY_RUNNING", state.lastError)
        assertFalse(state.isRunning)
        assertEquals(0, harness.runner.calls)
        Unit
    }

    @Test
    fun previousAndNextAreRejectedWhileTaskIsRunning() = runBlocking {
        val harness = OverlayHarness(blockRunner = true)
        harness.controller.dispatch(OverlayAction.Start)

        val previousState = harness.controller.dispatch(OverlayAction.Previous)
        val nextState = harness.controller.dispatch(OverlayAction.Next)

        assertEquals("TASK_RUNNING", previousState.lastError)
        assertEquals("TASK_RUNNING", nextState.lastError)
        assertEquals(0, harness.queue.navigationCalls)
        harness.controller.dispatch(OverlayAction.Stop)
        Unit
    }

    @Test
    fun previousAndNextUpdateObservableProfileSelectionWhenIdle() = runBlocking {
        val harness = OverlayHarness()

        val nextState = harness.controller.dispatch(OverlayAction.Next)
        val previousState = harness.controller.dispatch(OverlayAction.Previous)

        assertEquals(ProfileId("dummy-002"), nextState.profileId)
        assertEquals(ProfileId("dummy-001"), previousState.profileId)
        assertEquals(previousState, harness.controller.state.value)
    }

    @Test
    fun restartDelegatesToGameController() = runBlocking {
        val harness = OverlayHarness()

        harness.controller.dispatch(OverlayAction.Restart)

        assertEquals(1, harness.game.restartCalls)
    }

    @Test
    fun stopCancelsRunningTaskAndClearsRunningState() = runBlocking {
        val harness = OverlayHarness(blockRunner = true)
        harness.controller.dispatch(OverlayAction.Start)
        assertTrue(harness.controller.state.value.isRunning)

        val state = harness.controller.dispatch(OverlayAction.Stop)

        assertTrue(harness.runner.cancelled)
        assertFalse(state.isRunning)
    }

    @Test
    fun runnerEventsUpdateOverlayState() = runBlocking {
        val harness = OverlayHarness(
            runEvents = listOf(
                RunEvent.StateChanged(AutomationState.LOGIN_DAILY),
                RunEvent.Completed(ProfileId("dummy-001")),
            ),
        )

        val state = harness.controller.dispatch(OverlayAction.Start)

        assertEquals(AutomationState.FINISHED, state.state)
        assertFalse(state.isRunning)
    }

    @Test
    fun initializeAndStartAutoSelectFirstProfileWhenInitiallyUnselected() = runBlocking {
        val queue = UnselectedQueue(listOf(ProfileId("dummy-001"), ProfileId("dummy-002")))
        val runner = FakeRunner(
            block = false,
            events = listOf(RunEvent.Completed(ProfileId("dummy-001"))),
        )
        val controller = OverlayController(
            OverlayDependencies(
                queue = queue,
                runner = runner,
                taskDefinitions = { listOf(dummyTaskDefinition()) },
                gameController = FakeGameController(),
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            ),
        )

        val initialized = controller.initialize()
        val started = controller.dispatch(OverlayAction.Start)

        assertEquals(ProfileId("dummy-001"), initialized.profileId)
        assertEquals(1, initialized.queuePosition)
        assertEquals(AutomationState.FINISHED, started.state)
    }

    @Test
    fun startReportsNoProfileSelectedWhenQueueIsEmpty() = runBlocking {
        val emptyQueue = UnselectedQueue(emptyList())
        val controller = OverlayController(
            OverlayDependencies(
                queue = emptyQueue,
                runner = FakeRunner(block = false, events = emptyList()),
                taskDefinitions = { listOf(dummyTaskDefinition()) },
                gameController = FakeGameController(),
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            ),
        )

        val state = controller.dispatch(OverlayAction.Start)

        assertEquals("NO_PROFILE_SELECTED", state.lastError)
        assertFalse(state.isRunning)
    }

    @Test
    fun switchProfileStopsGameSwapsAndLaunchesWithoutNeedingTaskTemplates() = runBlocking {
        val operations = mutableListOf<String>()
        val game = object : GameProcessController {
            override suspend fun stop() {
                operations += "stop"
            }
            override suspend fun launch() {
                operations += "launch"
            }
            override suspend fun restart() = Unit
        }
        val switcher = object : ProfileSwitcher {
            override suspend fun switchTo(profileId: ProfileId): SwapResult {
                operations += "swap:${profileId.value}"
                return SwapResult(profileId, "a".repeat(64), "/backup/prev.xml")
            }
        }
        val controller = OverlayController(
            OverlayDependencies(
                queue = FakeQueue(),
                runner = FakeRunner(block = false, events = emptyList()),
                taskDefinitions = { emptyList() },
                gameController = game,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                profileSwitcher = switcher,
                rootCheck = {
                    operations += "root"
                    true
                },
            ),
        )

        val state = controller.dispatch(OverlayAction.SwitchProfile)

        assertEquals(listOf("root", "stop", "swap:dummy-001", "launch"), operations)
        assertEquals(AutomationState.FINISHED, state.state)
        assertFalse(state.isRunning)
    }

    @Test
    fun switchProfileWaitsPostSwapSettleDelayBetweenSwapAndLaunch() = runBlocking {
        val operations = mutableListOf<String>()
        var swapFinishedNs = 0L
        var launchStartedNs = 0L
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val game = object : GameProcessController {
                override suspend fun stop() {
                    operations += "stop"
                }
                override suspend fun launch() {
                    launchStartedNs = System.nanoTime()
                    operations += "launch"
                }
                override suspend fun restart() = Unit
            }
            val switcher = object : ProfileSwitcher {
                override suspend fun switchTo(profileId: ProfileId): SwapResult {
                    operations += "swap:${profileId.value}"
                    swapFinishedNs = System.nanoTime()
                    return SwapResult(profileId, "a".repeat(64), "/backup/prev.xml")
                }
            }
            val controller = OverlayController(
                OverlayDependencies(
                    queue = FakeQueue(),
                    runner = FakeRunner(block = false, events = emptyList()),
                    taskDefinitions = { emptyList() },
                    gameController = game,
                    scope = scope,
                    profileSwitcher = switcher,
                    rootCheck = { true },
                    postSwapLaunchDelayMsProvider = { 50L },
                ),
            )

            controller.dispatch(OverlayAction.SwitchProfile)
            var waited = 0
            while (controller.state.value.isRunning && waited < 100) {
                kotlinx.coroutines.delay(10L)
                waited++
            }

            assertFalse(controller.state.value.isRunning)
            assertEquals(AutomationState.FINISHED, controller.state.value.state)
            assertEquals(listOf("stop", "swap:dummy-001", "launch"), operations)
            val gapMs = (launchStartedNs - swapFinishedNs) / 1_000_000L
            assertTrue("Expected >= 35ms gap between swap and launch, got ${gapMs}ms", gapMs >= 35L)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun switchProfileReportsRootDeniedWhenSuperuserIsUnavailable() = runBlocking {
        val controller = OverlayController(
            OverlayDependencies(
                queue = FakeQueue(),
                runner = FakeRunner(block = false, events = emptyList()),
                taskDefinitions = { emptyList() },
                gameController = FakeGameController(),
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                profileSwitcher = object : ProfileSwitcher {
                    override suspend fun switchTo(profileId: ProfileId): SwapResult =
                        SwapResult(profileId, "a".repeat(64), "/backup/prev.xml")
                },
                rootCheck = { false },
            ),
        )

        val state = controller.dispatch(OverlayAction.SwitchProfile)

        assertEquals(AutomationState.FAILED, state.state)
        assertEquals("ROOT_DENIED", state.lastError)
        assertFalse(state.isRunning)
    }

    @Test
    fun toggleBotRunsSequentiallyThroughRemainingProfilesAndStopsAtEnd() = runBlocking {
        val ranProfiles = mutableListOf<ProfileId>()
        val runner = object : TaskRunner {
            override fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> = flow {
                ranProfiles += profileId
                emit(RunEvent.StateChanged(AutomationState.LOGIN_DAILY))
                emit(RunEvent.Completed(profileId))
            }
        }
        val controller = OverlayController(
            OverlayDependencies(
                queue = FakeQueue(),
                runner = runner,
                taskDefinitions = { listOf(dummyTaskDefinition()) },
                gameController = FakeGameController(),
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            ),
        )

        val finalState = controller.dispatch(OverlayAction.ToggleBot)

        assertEquals(listOf(ProfileId("dummy-001"), ProfileId("dummy-002")), ranProfiles)
        assertEquals(ProfileId("dummy-002"), finalState.profileId)
        assertEquals(AutomationState.FINISHED, finalState.state)
        assertFalse(finalState.isRunning)
        assertFalse(finalState.isBotActive)
    }

    @Test
    fun toggleBotAgainStopsRunningBotCleanly() = runBlocking {
        val harness = OverlayHarness(blockRunner = true)

        val onState = harness.controller.dispatch(OverlayAction.ToggleBot)
        assertTrue(onState.isRunning)
        assertTrue(onState.isBotActive)

        val offState = harness.controller.dispatch(OverlayAction.ToggleBot)

        assertTrue(harness.runner.cancelled)
        assertFalse(offState.isRunning)
        assertFalse(offState.isBotActive)
        assertEquals(null, offState.lastError)
    }

    @Test
    fun toggleBotStopsImmediatelyOnFatalRootError() = runBlocking {
        val ranProfiles = mutableListOf<ProfileId>()
        val runner = object : TaskRunner {
            override fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> = flow {
                ranProfiles += profileId
                emit(RunEvent.Failed(profileId, AutomationState.CHECK_ROOT, "ROOT_DENIED", rollbackRequired = false))
            }
        }
        val controller = OverlayController(
            OverlayDependencies(
                queue = FakeQueue(),
                runner = runner,
                taskDefinitions = { listOf(dummyTaskDefinition()) },
                gameController = FakeGameController(),
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            ),
        )

        val state = controller.dispatch(OverlayAction.ToggleBot)

        assertEquals(listOf(ProfileId("dummy-001")), ranProfiles)
        assertEquals(AutomationState.FAILED, state.state)
        assertEquals("ROOT_DENIED", state.lastError)
        assertFalse(state.isBotActive)
        assertFalse(state.isRunning)
    }

    @Test
    fun nonFatalNetworkErrorSkipsToNextProfileAndResetsCounterOnSuccess() = runBlocking {
        val queue = MultiProfileQueue(listOf(ProfileId("p-1"), ProfileId("p-2"), ProfileId("p-3"), ProfileId("p-4")))
        val ranProfiles = mutableListOf<ProfileId>()
        val runner = object : TaskRunner {
            override fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> = flow {
                ranProfiles += profileId
                when (profileId.value) {
                    "p-1", "p-3" -> emit(
                        RunEvent.Failed(profileId, AutomationState.LOGIN_DAILY, "NETWORK_ERROR", rollbackRequired = false),
                    )
                    else -> emit(RunEvent.Completed(profileId))
                }
            }
        }
        val controller = OverlayController(
            OverlayDependencies(
                queue = queue,
                runner = runner,
                taskDefinitions = { listOf(dummyTaskDefinition()) },
                gameController = FakeGameController(),
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                pacing = BotPacingConfig(maxConsecutiveNetworkErrors = 2),
            ),
        )

        val finalState = controller.dispatch(OverlayAction.ToggleBot)

        assertEquals(listOf(ProfileId("p-1"), ProfileId("p-2"), ProfileId("p-3"), ProfileId("p-4")), ranProfiles)
        assertEquals(AutomationState.FINISHED, finalState.state)
        assertFalse(finalState.isBotActive)
    }

    @Test
    fun haltsBotWithRateLimitedErrorAfterMaxConsecutiveNetworkErrors() = runBlocking {
        val queue = MultiProfileQueue(listOf(ProfileId("p-1"), ProfileId("p-2"), ProfileId("p-3"), ProfileId("p-4")))
        val ranProfiles = mutableListOf<ProfileId>()
        val runner = object : TaskRunner {
            override fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> = flow {
                ranProfiles += profileId
                emit(RunEvent.Failed(profileId, AutomationState.LOGIN_DAILY, "NETWORK_ERROR", rollbackRequired = false))
            }
        }
        val controller = OverlayController(
            OverlayDependencies(
                queue = queue,
                runner = runner,
                taskDefinitions = { listOf(dummyTaskDefinition()) },
                gameController = FakeGameController(),
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                pacing = BotPacingConfig(maxConsecutiveNetworkErrors = 3),
            ),
        )

        val finalState = controller.dispatch(OverlayAction.ToggleBot)

        assertEquals(listOf(ProfileId("p-1"), ProfileId("p-2"), ProfileId("p-3")), ranProfiles)
        assertEquals(AutomationState.FAILED, finalState.state)
        assertEquals(BotPacingConfig.NETWORK_RATE_LIMITED_CODE, finalState.lastError)
        assertFalse(finalState.isBotActive)
        assertFalse(finalState.isRunning)
    }

    @Test
    fun pacingConfigComputesInterProfileBatchAndNetworkBackoffDelays() {
        val pacing = BotPacingConfig.DEFAULT

        assertEquals(0L, pacing.delayBeforeNextProfile(processedLoginCount = 1, lastErrorCode = null, skippedAsAlreadyComplete = true))
        assertEquals(4_000L, pacing.delayBeforeNextProfile(processedLoginCount = 1, lastErrorCode = null, skippedAsAlreadyComplete = false))
        assertEquals(20_000L, pacing.delayBeforeNextProfile(processedLoginCount = 10, lastErrorCode = null, skippedAsAlreadyComplete = false))
        assertEquals(
            16_000L,
            pacing.delayBeforeNextProfile(
                processedLoginCount = 3,
                lastErrorCode = BotPacingConfig.NETWORK_ERROR_CODE,
                skippedAsAlreadyComplete = false,
            ),
        )
    }

    private class MultiProfileQueue(
        private val ids: List<ProfileId>,
    ) : ProfileQueue {
        private var index = 0
        override val currentProfileId: ProfileId?
            get() = ids.getOrNull(index)
        override val currentPosition: Int
            get() = if (ids.isEmpty()) 0 else index + 1

        override suspend fun previous(): ProfileId? {
            if (ids.isEmpty()) return null
            index = (index - 1).coerceAtLeast(0)
            return currentProfileId
        }

        override suspend fun next(): ProfileId? {
            if (ids.isEmpty()) return null
            index = (index + 1).coerceAtMost(ids.lastIndex)
            return currentProfileId
        }
    }

    private class UnselectedQueue(
        private val ids: List<ProfileId>,
    ) : ProfileQueue {
        private var index = -1
        override val currentProfileId: ProfileId?
            get() = ids.getOrNull(index)
        override val currentPosition: Int
            get() = if (index < 0) 0 else index + 1

        override suspend fun previous(): ProfileId? {
            if (ids.isEmpty()) return null
            index = if (index <= 0) 0 else index - 1
            return currentProfileId
        }

        override suspend fun next(): ProfileId? {
            if (ids.isEmpty()) return null
            index = if (index < 0) 0 else (index + 1).coerceAtMost(ids.lastIndex)
            return currentProfileId
        }
    }

    private class OverlayHarness(
        blockRunner: Boolean = false,
        runEvents: List<RunEvent> = emptyList(),
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val queue = FakeQueue()
        val runner = FakeRunner(blockRunner, runEvents)
        val game = FakeGameController()
        val gameController: GameProcessController = game
        val controller = OverlayController(
            OverlayDependencies(
                queue = queue,
                runner = runner,
                taskDefinitions = { listOf(dummyTaskDefinition()) },
                gameController = gameController,
                scope = scope,
            ),
        )
    }

    private class FakeQueue : ProfileQueue {
        private val ids = listOf(ProfileId("dummy-001"), ProfileId("dummy-002"))
        private var index = 0
        var navigationCalls = 0
        override val currentProfileId: ProfileId
            get() = ids[index]
        override val currentPosition: Int
            get() = index + 1

        override suspend fun previous(): ProfileId {
            navigationCalls++
            index = (index - 1).coerceAtLeast(0)
            return currentProfileId
        }

        override suspend fun next(): ProfileId {
            navigationCalls++
            index = (index + 1).coerceAtMost(ids.lastIndex)
            return currentProfileId
        }
    }

    private class FakeRunner(
        private val block: Boolean,
        private val events: List<RunEvent>,
    ) : TaskRunner {
        var cancelled = false
        var calls = 0
        override fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> = flow {
            calls++
            try {
                events.forEach { emit(it) }
                if (block) awaitCancellation()
            } finally {
                cancelled = true
            }
        }
    }

    private class FakeGameController : GameProcessController {
        var restartCalls = 0
        override suspend fun stop() = Unit
        override suspend fun launch() = Unit
        override suspend fun restart() {
            restartCalls++
        }
    }
}

private fun dummyTaskDefinition() = TaskDefinition(
    taskType = TaskType.DAILY_LOGIN,
    actions = listOf(
        TemplateAction(
            id = "dummy-action",
            templateId = "dummy-template",
            tapOffset = ScreenPoint(0, 0),
            timeoutMs = 1_000,
            retryLimit = 0,
        ),
    ),
    expectedConfirmationText = "DONE",
)
