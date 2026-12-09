package com.finals.lr.domain.runner

import com.finals.lr.domain.model.DisplayProfiles

import android.graphics.Bitmap
import android.graphics.Rect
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
import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.model.RunResult
import com.finals.lr.domain.model.ScreenPoint
import com.finals.lr.domain.model.TaskType
import com.finals.lr.platform.game.GameProcessController
import com.finals.lr.platform.game.InputController
import com.finals.lr.platform.game.ProfileSwitcher
import com.finals.lr.platform.game.ScreenCapture
import com.finals.lr.platform.game.SwapResult
import kotlinx.coroutines.flow.toList
import java.time.LocalDate

data class DryRunReport(
    val profileId: ProfileId,
    val succeeded: Boolean,
    val states: List<AutomationState>,
    val plannedTaps: List<ScreenPoint>,
    val errorCode: String?,
)

class SafeDryRunSimulator(
    private val frameProvider: () -> Bitmap,
    private val boundsProvider: () -> Rect = { Rect(480, 900, 600, 1020) },
    private val templateProvider: (String) -> Template = { id ->
        Template(id, DisplayProfiles.PORTRAIT_PROFILE, "/dry-run/$id.png")
    },
    private val localDate: () -> LocalDate = { LocalDate.of(2026, 12, 6) },
) {
    suspend fun simulate(profileId: ProfileId = ProfileId("dummy-001")): DryRunReport {
        val plannedTaps = mutableListOf<ScreenPoint>()
        val states = mutableListOf<AutomationState>()
        val inMemoryLedger = object : RunLedger {
            private val completed = mutableSetOf<TaskType>()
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
                        activeHash = Sha256Hasher.hash("DRY_RUN_DUMMY_PROFILE".toByteArray()),
                        backupPath = "/dry-run/backup.xml",
                    )
                },
                gameController = object : GameProcessController {
                    override suspend fun stop() = Unit
                    override suspend fun launch() = Unit
                    override suspend fun restart() = Unit
                },
                frameSource = object : ScreenCapture {
                    override suspend fun capture(): Bitmap = frameProvider()
                },
                inputController = object : InputController {
                    override suspend fun tap(point: ScreenPoint) {
                        plannedTaps += point
                    }
                    override suspend fun swipe(from: ScreenPoint, to: ScreenPoint, durationMs: Long) = Unit
                },
                matcher = object : TemplateMatcher {
                    override fun find(frame: Bitmap, template: Template, minConfidence: Float): MatchResult =
                        MatchResult(found = true, confidence = 1.0f, bounds = boundsProvider())
                },
                ocr = object : OcrEngine {
                    private var step = 0
                    override suspend fun read(frame: Bitmap, region: Rect?): OcrResult =
                        if (step++ == 0) OcrResult(OcrStatus.SUCCESS, "HOME")
                        else OcrResult(OcrStatus.SUCCESS, "CLAIMED")
                },
                templateResolver = TemplateResolver { id -> templateProvider(id) },
                ledger = inMemoryLedger,
                recovery = object : RecoveryManager {
                    override suspend fun recover(context: RunnerRecoveryContext) =
                        RecoveryResult(rollbackAttempted = false, rollbackSucceeded = true)
                },
                localDate = localDate,
            ),
        )

        val definitions = listOf(
            TaskDefinition(
                taskType = TaskType.DAILY_LOGIN,
                actions = listOf(
                    TemplateAction(
                        id = "dry-login-tap",
                        templateId = "dry-login-button",
                        tapOffset = ScreenPoint(0, 0),
                        timeoutMs = 1_000L,
                        retryLimit = 0,
                    ),
                ),
                expectedConfirmationText = "CLAIMED",
            ),
        )

        val events = runner.run(profileId, definitions).toList()
        var succeeded = false
        var errorCode: String? = null
        events.forEach { event ->
            when (event) {
                is RunEvent.StateChanged -> states += event.state
                is RunEvent.Completed -> succeeded = true
                is RunEvent.Failed -> errorCode = event.errorCode
                is RunEvent.TaskCompleted,
                is RunEvent.TaskSkipped,
                is RunEvent.AlreadyComplete,
                -> Unit
            }
        }
        return DryRunReport(
            profileId = profileId,
            succeeded = succeeded,
            states = states,
            plannedTaps = plannedTaps,
            errorCode = errorCode,
        )
    }
}
