package com.finals.lr.domain.runner

import com.finals.lr.automation.ocr.OcrEngine
import com.finals.lr.automation.template.Template
import com.finals.lr.automation.template.TemplateMatcher
import com.finals.lr.automation.recovery.RecoveryManager
import com.finals.lr.data.db.RunLedger
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.platform.game.GameProcessController
import com.finals.lr.platform.game.InputController
import com.finals.lr.platform.game.ProfileSwitcher
import com.finals.lr.platform.game.ScreenCapture
import com.finals.lr.platform.game.SwapResult
import com.finals.lr.platform.root.RootAccessResult
import com.finals.lr.platform.root.RootStatusChecker
import java.time.LocalDate

data class DailyTaskDependencies(
    val stateMachine: TaskStateMachine,
    val preflight: RunnerPreflight,
    val profileSwitcher: ProfileSwitcher,
    val gameController: GameProcessController,
    val frameSource: ScreenCapture,
    val inputController: InputController,
    val matcher: TemplateMatcher,
    val ocr: OcrEngine,
    val templateResolver: TemplateResolver,
    val ledger: RunLedger,
    val recovery: RecoveryManager,
    val homeConfirmationText: String = "HOME",
    val localDate: () -> LocalDate = { LocalDate.now() },
    val clockMillis: () -> Long = { System.currentTimeMillis() },
    val homeWaitTimeoutMs: Long = 30_000L,
    val pollIntervalMs: Long = 250L,
    val stateMachineFactory: (() -> TaskStateMachine)? = null,
) {
    init {
        require(homeConfirmationText.isNotBlank()) { "Home confirmation text must not be blank" }
        require(homeWaitTimeoutMs > 0L) { "Home wait timeout must be positive" }
        require(pollIntervalMs >= 0L) { "Poll interval cannot be negative" }
    }
}

interface RunnerPreflight {
    suspend fun checkRoot(): Boolean
    suspend fun checkPermissions(): Boolean
}

class RootAndPermissionPreflight(
    private val rootStatusChecker: RootStatusChecker,
    private val permissionsGranted: suspend () -> Boolean,
) : RunnerPreflight {
    override suspend fun checkRoot(): Boolean =
        rootStatusChecker.check() == RootAccessResult.Granted

    override suspend fun checkPermissions(): Boolean = permissionsGranted()
}

fun interface TemplateResolver {
    fun resolve(templateId: String): Template?
}

fun interface ProfileRollback {
    suspend fun restore(swapResult: SwapResult): Boolean
}

data class RunnerRecoveryContext(
    val profileId: ProfileId,
    val state: com.finals.lr.domain.model.AutomationState,
    val errorCode: String,
    val swapResult: SwapResult?,
)
