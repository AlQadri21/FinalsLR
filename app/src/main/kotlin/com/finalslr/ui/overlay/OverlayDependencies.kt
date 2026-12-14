package com.finals.lr.ui.overlay

import com.finals.lr.automation.bot.NewConfig
import com.finals.lr.automation.bot.PassiveTermsWatcher
import com.finals.lr.automation.bot.RerollFeatureConfig
import com.finals.lr.domain.runner.BotPacingConfig
import com.finals.lr.domain.runner.TaskDefinition
import com.finals.lr.domain.model.BotMode
import com.finals.lr.domain.runner.TaskRunner
import com.finals.lr.platform.game.GameProcessController
import com.finals.lr.platform.game.ProfileSwitcher
import kotlinx.coroutines.CoroutineScope

data class OverlayDependencies(
    val queue: ProfileQueue,
    val runner: TaskRunner,
    val taskDefinitions: () -> List<TaskDefinition> = { emptyList() },
    val gameController: GameProcessController,
    val scope: CoroutineScope,
    val profileSwitcher: ProfileSwitcher? = null,
    val rootCheck: (suspend () -> Boolean)? = null,
    val pacing: BotPacingConfig = BotPacingConfig.NONE,
    val pacingProvider: () -> BotPacingConfig = { pacing },
    val postSwapLaunchDelayMsProvider: () -> Long = { 0L },
    val modeProvider: () -> BotMode = { BotMode.NEW },
    val passiveTermsWatcherFactory: ((isBusy: () -> Boolean) -> PassiveTermsWatcher)? = null,
    /** Setting turunan fitur aktif, untuk pill/panel overlay (v0.7.18). */
    val newConfigProvider: () -> NewConfig = { NewConfig() },
    val rerollConfigProvider: () -> RerollFeatureConfig = { RerollFeatureConfig() },
)

fun interface OverlayDependenciesFactory {
    fun create(scope: CoroutineScope): OverlayDependencies
}
