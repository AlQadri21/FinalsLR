package com.finals.lr

import android.app.Application
import com.finals.lr.scheduler.TaskWorker
import com.finals.lr.ui.common.UiKit
import com.finals.lr.ui.overlay.OverlayDependenciesFactory
import com.finals.lr.ui.overlay.OverlayRuntime

class FinalsLRApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        UiKit.bind(this)
        // Jadwal dipasang ulang tiap aplikasi dibuka (alarm bisa hilang
        // sesudah reboot/force-stop); hanya NEW, tidak menjalankan bot.
        runCatching {
            container.dailyScheduler.currentConfig()?.takeIf { it.enabled }?.let {
                container.dailyScheduler.schedule(it)
            }
        }
        if (OverlayRuntime.factory == null) {
            OverlayRuntime.factory = OverlayDependenciesFactory { scope ->
                container.createOverlayDependencies(scope)
            }
        }
    }

    fun createTaskWorker(): TaskWorker = container.createTaskWorker()
}
