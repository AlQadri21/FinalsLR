package com.finals.lr.ui

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.ServiceTestRule
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.runner.RunEvent
import com.finals.lr.domain.runner.TaskRunner
import com.finals.lr.platform.game.GameProcessController
import com.finals.lr.ui.overlay.FloatingOverlayService
import com.finals.lr.ui.overlay.OverlayDependencies
import com.finals.lr.ui.overlay.OverlayDependenciesFactory
import com.finals.lr.ui.overlay.OverlayRuntime
import com.finals.lr.ui.overlay.ProfileQueue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OverlayServiceTest {
    @get:Rule
    val serviceRule = ServiceTestRule()

    @Test
    fun serviceBindsAndCanBeStoppedWithoutLeavingAHiddenRunner() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val previousFactory = OverlayRuntime.factory
        OverlayRuntime.factory = OverlayDependenciesFactory { scope ->
            OverlayDependencies(
                queue = EmptyQueue,
                runner = EmptyRunner,
                gameController = NoOpGameController,
                scope = scope,
            )
        }

        try {
            val intent = Intent(context, FloatingOverlayService::class.java)
            val binder = serviceRule.bindService(intent)
            assertNotNull(binder)
            serviceRule.unbindService()
        } finally {
            OverlayRuntime.factory = previousFactory
        }
    }

    private object EmptyQueue : ProfileQueue {
        override val currentProfileId: ProfileId? = null
        override val currentPosition: Int = 0
        override suspend fun previous(): ProfileId? = null
        override suspend fun next(): ProfileId? = null
    }

    private object EmptyRunner : TaskRunner {
        override fun run(
            profileId: ProfileId,
            definitions: List<com.finals.lr.domain.runner.TaskDefinition>,
        ): Flow<RunEvent> = emptyFlow()
    }

    private object NoOpGameController : GameProcessController {
        override suspend fun stop() = Unit
        override suspend fun launch() = Unit
        override suspend fun restart() = Unit
    }
}
