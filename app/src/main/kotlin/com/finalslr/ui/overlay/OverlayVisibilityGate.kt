package com.finals.lr.ui.overlay

import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicInteger

object OverlayVisibilityGate {
    @Volatile
    private var setVisibleCallback: ((Boolean) -> Unit)? = null

    @Volatile
    private var obstructingCheck: () -> Boolean = { true }

    private val hideDepth = AtomicInteger(0)

    fun register(
        isObstructing: () -> Boolean = { true },
        callback: (Boolean) -> Unit,
    ) {
        hideDepth.set(0)
        obstructingCheck = isObstructing
        setVisibleCallback = callback
    }

    fun unregister() {
        hideDepth.set(0)
        setVisibleCallback = null
        obstructingCheck = { true }
    }

    suspend fun <T> withOverlayHidden(
        forceHide: Boolean = false,
        block: suspend () -> T,
    ): T {
        val callback = setVisibleCallback ?: return block()
        if (!forceHide && !obstructingCheck()) return block()
        val depth = hideDepth.incrementAndGet()
        if (depth == 1) {
            callback(false)
            delay(45L)
        }
        return try {
            block()
        } finally {
            if (hideDepth.decrementAndGet() <= 0) {
                hideDepth.set(0)
                callback(true)
            }
        }
    }
}
