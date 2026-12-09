package com.finals.lr.domain

import android.graphics.Bitmap
import android.graphics.Rect
import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.model.TaskType
import com.finals.lr.domain.runner.DailyTaskDependencies
import com.finals.lr.domain.runner.DailyTaskRunner
import com.finals.lr.domain.runner.RunEvent
import com.finals.lr.domain.runner.RunnerPreflight
import com.finals.lr.domain.runner.SafeDryRunSimulator
import com.finals.lr.domain.runner.TaskDefinition
import com.finals.lr.domain.runner.TaskStateMachine
import com.finals.lr.domain.runner.TemplateResolver
import com.finals.lr.automation.ocr.OcrEngine
import com.finals.lr.automation.ocr.OcrResult
import com.finals.lr.automation.ocr.OcrStatus
import com.finals.lr.automation.recovery.RecoveryManager
import com.finals.lr.automation.recovery.RecoveryResult
import com.finals.lr.automation.template.MatchResult
import com.finals.lr.automation.template.Template
import com.finals.lr.automation.template.TemplateAction
import com.finals.lr.automation.template.TemplateMatcher
import com.finals.lr.data.db.RunLedger
import com.finals.lr.data.vault.Sha256Hasher
import com.finals.lr.domain.model.RunResult
import com.finals.lr.domain.model.ScreenPoint
import com.finals.lr.platform.game.GameProcessController
import com.finals.lr.platform.game.InputController
import com.finals.lr.platform.game.ProfileSwitcher
import com.finals.lr.platform.game.ScreenCapture
import com.finals.lr.platform.game.SwapResult
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SafeDryRunSimulatorTest {
    @Test
    fun simulatorCompletesFullSafetySequenceWithoutTouchingDevice() = runBlocking {
        val simulator = SafeDryRunSimulator(
            frameProvider = { allocateStub(Bitmap::class.java) as Bitmap },
            boundsProvider = { allocateStub(Rect::class.java) as Rect },
        )

        val report = simulator.simulate(ProfileId("dummy-001"))

        assertTrue(report.succeeded)
        assertNull(report.errorCode)
        assertEquals(1, report.plannedTaps.size)
        assertEquals(AutomationState.FINISHED, report.states.last())
    }

    @Test
    fun dailyTaskRunnerWithStateMachineFactoryCanRunMultipleProfilesSequentially() = runBlocking {
        val completed = mutableSetOf<Pair<String, TaskType>>()
        val runner = DailyTaskRunner(
            DailyTaskDependencies(
                stateMachine = TaskStateMachine(),
                preflight = object : RunnerPreflight {
                    override suspend fun checkRoot() = true
                    override suspend fun checkPermissions() = true
                },
                profileSwitcher = object : ProfileSwitcher {
                    override suspend fun switchTo(profileId: ProfileId) = SwapResult(
                        profileId = profileId,
                        activeHash = Sha256Hasher.hash(profileId.value.toByteArray()),
                        backupPath = "/backup/dummy.xml",
                    )
                },
                gameController = object : GameProcessController {
                    override suspend fun stop() = Unit
                    override suspend fun launch() = Unit
                    override suspend fun restart() = Unit
                },
                frameSource = object : ScreenCapture {
                    override suspend fun capture(): Bitmap = allocateStub(Bitmap::class.java) as Bitmap
                },
                inputController = object : InputController {
                    override suspend fun tap(point: ScreenPoint) = Unit
                    override suspend fun swipe(from: ScreenPoint, to: ScreenPoint, durationMs: Long) = Unit
                },
                matcher = object : TemplateMatcher {
                    override fun find(frame: Bitmap, template: Template, minConfidence: Float) =
                        MatchResult(true, 1f, allocateStub(Rect::class.java) as Rect)
                },
                ocr = object : OcrEngine {
                    private var count = 0
                    override suspend fun read(frame: Bitmap, region: Rect?) =
                        if (count++ % 2 == 0) OcrResult(OcrStatus.SUCCESS, "HOME")
                        else OcrResult(OcrStatus.SUCCESS, "CONFIRMED")
                },
                templateResolver = TemplateResolver { id -> Template(id, "1080x2340", "/dummy/$id.png") },
                ledger = object : RunLedger {
                    override suspend fun isComplete(profileId: ProfileId, localDate: LocalDate, taskType: TaskType) =
                        (profileId.value to taskType) in completed
                    override suspend fun markComplete(profileId: ProfileId, localDate: LocalDate, taskType: TaskType, result: RunResult) {
                        completed += profileId.value to taskType
                    }
                    override suspend fun recordFailure(
                        profileId: ProfileId,
                        localDate: LocalDate,
                        taskType: TaskType,
                        state: AutomationState,
                        errorCode: String,
                    ) = Unit
                },
                recovery = object : RecoveryManager {
                    override suspend fun recover(context: com.finals.lr.domain.runner.RunnerRecoveryContext) =
                        RecoveryResult(false, true)
                },
                localDate = { LocalDate.of(2026, 12, 6) },
                stateMachineFactory = ::TaskStateMachine,
            ),
        )
        val definition = listOf(
            TaskDefinition(
                taskType = TaskType.DAILY_LOGIN,
                actions = listOf(TemplateAction("a1", "t1", ScreenPoint(0, 0), timeoutMs = 1_000, retryLimit = 0)),
                expectedConfirmationText = "CONFIRMED",
            ),
        )

        val first = runner.run(ProfileId("dummy-001"), definition).toList()
        val second = runner.run(ProfileId("dummy-002"), definition).toList()

        assertTrue(first.any { it == RunEvent.Completed(ProfileId("dummy-001")) })
        assertTrue(second.any { it == RunEvent.Completed(ProfileId("dummy-002")) })
    }

    private fun allocateStub(type: Class<*>): Any {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val field = unsafeClass.getDeclaredField("theUnsafe")
        field.isAccessible = true
        val unsafe = field.get(null)
        return unsafeClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, type)
    }
}
