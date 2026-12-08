package com.finals.lr

import android.app.Application
import com.finals.lr.scheduler.TaskWorker
import com.finals.lr.ui.overlay.OverlayDependenciesFactory
import com.finals.lr.ui.overlay.OverlayRuntime

class FinalsLRApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        if (OverlayRuntime.factory == null) {
            OverlayRuntime.factory = OverlayDependenciesFactory { scope ->
                container.createOverlayDependencies(scope)
            }
        }
    }

    fun createTaskWorker(): TaskWorker = container.createTaskWorker()
}
