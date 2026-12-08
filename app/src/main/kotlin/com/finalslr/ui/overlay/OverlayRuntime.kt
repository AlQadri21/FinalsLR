package com.finals.lr.ui.overlay

import kotlinx.coroutines.CoroutineScope

object OverlayRuntime {
    @Volatile
    var factory: OverlayDependenciesFactory? = null

    fun create(scope: CoroutineScope): OverlayDependencies =
        requireNotNull(factory) { "Overlay dependencies are not configured" }.create(scope)
}
