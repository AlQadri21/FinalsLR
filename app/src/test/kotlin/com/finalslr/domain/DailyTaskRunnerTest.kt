package com.finals.lr.domain

import android.graphics.Bitmap
import android.graphics.Rect
import com.finals.lr.automation.ocr.OcrEngine
import com.finals.lr.automation.ocr.OcrResult
import com.finals.lr.automation.ocr.OcrStatus
import com.finals.lr.automation.template.MatchResult
import com.finals.lr.automation.template.Template
import com.finals.lr.automation.template.TemplateAction
import com.finals.lr.automation.template.TemplateMatcher
import com.finals.lr.data.db.RunLedger
import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.model.RunResult
import com.finals.lr.domain.model.ScreenPoint
import com.finals.lr.domain.model.TaskType
import com.finals.lr.domain.runner.DailyTaskDependencies
import com.finals.lr.domain.runner.DailyTaskRunner
import com.finals.lr.domain.runner.RunEvent
import com.finals.lr.domain.runner.RunnerRecoveryContext
import com.finals.lr.domain.runner.RunnerPreflight
import com.finals.lr.domain.runner.TemplateResolver
import com.finals.lr.domain.runner.TaskDefinition
import com.finals.lr.domain.runner.TaskStateMachine
import com.finals.lr.automation.recovery.RecoveryManager
import com.finals.lr.automation.recovery.RecoveryResult
import com.finals.lr.platform.game.GameProcessController
import com.finals.lr.platform.game.GameProcessException
import com.finals.lr.platform.game.ProfileSwitcher
import com.finals.lr.platform.game.ProfileSwapException
import com.finals.lr.platform.game.ScreenCapture
import com.finals.lr.platform.game.SwapResult
import com.finals.lr.platform.game.InputController
import com.finals.lr.data.vault.Sha256Hasher
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DailyTaskRunnerTest {
    @Test
    fun happyPathChecksSafetySwapsVerifiesAndMarksEachTaskComplete() = runBlocking {
        val harness = Harness()

        val events = harness.runner.run(PROFILE_ID, definitions()).toList()

        assertTrue(events.any { it == RunEvent.Completed(PROFILE_ID) })
        assertTrue(events.any { it == RunEvent.StateChanged(AutomationState.FINISHED) })
        assertEquals(3, harness.input.tapCount)
        assertEquals(3, harness.ledger.completed.size)
        assertEquals(listOf("root", "permissions", "stop", "switch", "launch"), harness.operations)
        assertFalse(harness.recovery.called)
    }

    @Test
    fun missingTemplateStopsBeforeInputAndRecordsFailure() = runBlocking {
        val harness = Harness(missingTemplate = true)

        val events = harness.runner.run(PROFILE_ID, definitions()).toList()

        assertTrue(events.any { (it as? RunEvent.Failed)?.errorCode == "TEMPLATE_MISSING" })
        assertEquals(0, harness.input.tapCount)
        assertEquals(1, harness.ledger.failures.size)
        assertTrue(harness.recovery.called)
    }

    @Test
    fun rootDeniedPreventsEveryGameOperation() = runBlocking {
        val harness = Harness(rootReady = false)

        val events = harness.runner.run(PROFILE_ID, definitions()).toList()

        assertTrue(events.any { (it as? RunEvent.Failed)?.errorCode == "ROOT_DENIED" })
        assertEquals(listOf("root"), harness.operations)
        assertEquals(0, harness.input.tapCount)
        assertTrue(harness.ledger.failures.single().second == "ROOT_DENIED")
    }

    @Test
    fun ambiguousOcrStopsAndNeverMarksTaskComplete() = runBlocking {
        val harness = Harness(ocrResults = listOf(
            OcrResult(OcrStatus.SUCCESS, "HOME"),
            OcrResult(OcrStatus.AMBIGUOUS, null, listOf("Login", "Logln")),
        ))

        val events = harness.runner.run(PROFILE_ID, definitions()).toList()

        assertTrue(events.any { (it as? RunEvent.Failed)?.errorCode == "OCR_AMBIGUOUS" })
        assertTrue(harness.ledger.completed.isEmpty())
        assertTrue(harness.recovery.called)
    }

    @Test
    fun actionTimeoutEmitsFailureAndRunsRecovery() = runBlocking {
        val harness = Harness(matcherDelayMs = 100)
        val shortAction = action(timeoutMs = 5)

        val events = harness.runner.run(
            PROFILE_ID,
            listOf(definition(TaskType.DAILY_LOGIN, shortAction)),
        ).toList()

        assertTrue("events were $events", events.any { (it as? RunEvent.Failed)?.errorCode == "TASK_TIMEOUT" })
        assertEquals(0, harness.input.tapCount)
        assertTrue(harness.recovery.called)
    }

    @Test
    fun gameCrashStopsRunAndRequestsRollbackRecovery() = runBlocking {
        val harness = Harness(launchError = GameProcessException("GAME_CRASH"))

        val events = harness.runner.run(PROFILE_ID, definitions()).toList()

        assertTrue(events.any { (it as? RunEvent.Failed)?.errorCode == "GAME_CRASH" })
        assertTrue(harness.recovery.context?.swapResult != null)
        assertTrue(harness.ledger.failures.isNotEmpty())
    }

    @Test
    fun rollbackFailureIsReportedAsRecoveryRequired() = runBlocking {
        val harness = Harness(
            switchError = ProfileSwapException(
                "rollback required",
                rollbackRequired = true,
                cause = IllegalStateException("dummy failure"),
            ),
        )

        val events = harness.runner.run(PROFILE_ID, definitions()).toList()

        assertTrue(events.any { (it as? RunEvent.Failed)?.rollbackRequired == true })
        assertTrue(harness.recovery.called)
    }

    @Test
    fun cancellationAfterProfileSwapRunsRecoveryBeforePropagating() = runBlocking {
        val harness = Harness(blockOnCapture = true)
        val job = launch {
            harness.runner.run(PROFILE_ID, definitions()).collect { }
        }

        harness.frameEntered.await()
        job.cancelAndJoin()

        assertTrue(harness.recovery.called)
        assertTrue(harness.recovery.context?.swapResult != null)
        assertEquals(1, harness.ledger.failures.size)
    }

    @Test
    fun waitForHomePollsPastEmptyAndSplashFramesBeforeSucceeding() = runBlocking {
        val harness = Harness(
            ocrResults = listOf(
                OcrResult(OcrStatus.EMPTY, null),
                OcrResult(OcrStatus.SUCCESS, "LINE RANGERS LOADING"),
                OcrResult(OcrStatus.SUCCESS, "HOME"),
            ),
            pollIntervalMs = 1L,
            homeWaitTimeoutMs = 500L,
        )

        val events = harness.runner.run(PROFILE_ID, definitions()).toList()

        assertTrue("events were $events", events.any { it == RunEvent.Completed(PROFILE_ID) })
        assertEquals(3, harness.ledger.completed.size)
    }

    private class Harness(
        private val missingTemplate: Boolean = false,
        ocrResults: List<OcrResult> = listOf(OcrResult(OcrStatus.SUCCESS, "HOME")),
        private val matcherDelayMs: Long = 0,
        private val rootReady: Boolean = true,
        private val permissionsReady: Boolean = true,
        private val launchError: Throwable? = null,
        private val switchError: Throwable? = null,
        private val recoveryResult: RecoveryResult = RecoveryResult(false, true),
        blockOnCapture: Boolean = false,
        homeWaitTimeoutMs: Long = 30_000L,
        pollIntervalMs: Long = 250L,
    ) {
        val operations = mutableListOf<String>()
        val input = FakeInput()
        val ledger = FakeLedger()
        val recovery = FakeRecovery(recoveryResult)
        val frameEntered = CompletableDeferred<Unit>()
        private val frameGate = if (blockOnCapture) CompletableDeferred<Unit>() else null
        private val results = ArrayDeque(ocrResults)
        private val template = Template("fixture", "1080x1920", "/dummy/fixture.png")
        val runner = DailyTaskRunner(
            DailyTaskDependencies(
                stateMachine = TaskStateMachine(),
                preflight = object : RunnerPreflight {
                    override suspend fun checkRoot(): Boolean {
                        operations += "root"
                        return rootReady
                    }
                    override suspend fun checkPermissions(): Boolean {
                        operations += "permissions"
                        return permissionsReady
                    }
                },
                profileSwitcher = object : ProfileSwitcher {
                    override suspend fun switchTo(profileId: ProfileId): SwapResult {
                        operations += "switch"
                        switchError?.let { throw it }
                        return SwapResult(profileId, Sha256Hasher.hash("profile".toByteArray()), "/backup/dummy.xml")
                    }
                },
                gameController = object : GameProcessController {
                    override suspend fun stop() {
                        operations += "stop"
                    }
                    override suspend fun launch() {
                        operations += "launch"
                        launchError?.let { throw it }
                    }
                    override suspend fun restart() = Unit
                },
                frameSource = object : ScreenCapture {
                    override suspend fun capture(): Bitmap {
                        if (frameGate != null) {
                            frameEntered.complete(Unit)
                            frameGate.await()
                        }
                        return blankBitmap()
                    }
                },
                inputController = input,
                matcher = object : TemplateMatcher {
                    override fun find(
                        frame: Bitmap,
                        template: Template,
                        minConfidence: Float,
                    ): MatchResult {
                        if (matcherDelayMs > 0) runBlocking { delay(matcherDelayMs) }
                        return MatchResult(true, 1f, blankRect())
                    }
                },
                ocr = object : OcrEngine {
                    override suspend fun read(frame: Bitmap, region: Rect?): OcrResult =
                        if (results.isEmpty()) OcrResult(OcrStatus.SUCCESS, "CONFIRMED") else results.removeFirst()
                },
                templateResolver = TemplateResolver { id -> if (missingTemplate) null else template.takeIf { it.id == id } },
                ledger = ledger,
                recovery = recovery,
                localDate = { LocalDate.of(2026, 12, 6) },
                clockMillis = { 1_800_000_000_000L },
                homeWaitTimeoutMs = homeWaitTimeoutMs,
                pollIntervalMs = pollIntervalMs,
            ),
        )
    }

    private class FakeInput : InputController {
        var tapCount = 0
        override suspend fun tap(point: ScreenPoint) {
            tapCount++
        }
        override suspend fun swipe(from: ScreenPoint, to: ScreenPoint, durationMs: Long) = Unit
    }

    private class FakeLedger : RunLedger {
        val completed = mutableListOf<TaskType>()
        val failures = mutableListOf<Pair<TaskType, String>>()
        override suspend fun isComplete(profileId: ProfileId, localDate: LocalDate, taskType: TaskType) = false
        override suspend fun markComplete(profileId: ProfileId, localDate: LocalDate, taskType: TaskType, result: RunResult) {
            completed += taskType
        }
        override suspend fun recordFailure(
            profileId: ProfileId,
            localDate: LocalDate,
            taskType: TaskType,
            state: AutomationState,
            errorCode: String,
        ) {
            failures += taskType to errorCode
        }
    }

    private class FakeRecovery(
        private val result: RecoveryResult,
    ) : RecoveryManager {
        var called = false
        var context: RunnerRecoveryContext? = null
        override suspend fun recover(context: RunnerRecoveryContext): RecoveryResult {
            called = true
            this.context = context
            return result
        }
    }

    private fun definitions() = listOf(
        definition(TaskType.DAILY_LOGIN),
        definition(TaskType.EVENTS),
        definition(TaskType.MISSIONS),
    )

    private fun definition(taskType: TaskType, action: TemplateAction = action()) =
        TaskDefinition(taskType, listOf(action), expectedConfirmationText = "CONFIRMED")

    private fun action(timeoutMs: Long = 1_000) = TemplateAction(
        id = "fixture-action",
        templateId = "fixture",
        tapOffset = ScreenPoint(0, 0),
        timeoutMs = timeoutMs,
        retryLimit = 0,
    )

    companion object {
        private val PROFILE_ID = ProfileId("dummy-001")

        private fun blankBitmap(): Bitmap =
            allocateAndroidStub(Bitmap::class.java) as Bitmap

        private fun blankRect(): Rect =
            allocateAndroidStub(Rect::class.java) as Rect

        private fun allocateAndroidStub(type: Class<*>): Any {
            val unsafeClass = Class.forName("sun.misc.Unsafe")
            val field = unsafeClass.getDeclaredField("theUnsafe")
            field.isAccessible = true
            val unsafe = field.get(null)
            return unsafeClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, type)
        }
    }
}
