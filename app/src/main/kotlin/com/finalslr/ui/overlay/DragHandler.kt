package com.finals.lr.ui.overlay

import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs

/**
 * Drag a floating window, and tell a tap apart from a drag.
 *
 * [onTap] only fires when the pointer stayed inside [slopPx], so the bubble and
 * the mascot can be both draggable and tappable without a mode switch. It is
 * given the down point in the view's own coordinates, which the mascot needs
 * to tell a body part from the empty corner of its window.
 */
class DragHandler(
    private val windowManager: WindowManager,
    private val params: WindowManager.LayoutParams,
    private val slopPx: Int,
    private val onTap: (x: Float, y: Float) -> Unit,
    /** Return false to let the gesture fall through untouched. */
    private val shouldHandle: (x: Float, y: Float) -> Boolean = { _, _ -> true },
    private val onLongPress: (() -> Unit)? = null,
    private val onDragStart: () -> Unit = {},
    private val onDragEnd: (deltaX: Float) -> Unit = {},
    private val longPressMillis: Long = 600L,
) : View.OnTouchListener {

    private var startX = 0
    private var startY = 0
    private var touchX = 0f
    private var touchY = 0f
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var longPressFired = false
    private var longPressRunnable: Runnable? = null

    override fun onTouch(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!shouldHandle(event.x, event.y)) return false
                startX = params.x
                startY = params.y
                touchX = event.rawX
                touchY = event.rawY
                downX = event.x
                downY = event.y
                dragging = false
                longPressFired = false
                onLongPress?.let { action ->
                    val runnable = Runnable {
                        if (!dragging) {
                            longPressFired = true
                            action()
                        }
                    }
                    longPressRunnable = runnable
                    view.postDelayed(runnable, longPressMillis)
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - touchX
                val dy = event.rawY - touchY
                if (!dragging && (abs(dx) > slopPx || abs(dy) > slopPx)) {
                    dragging = true
                    cancelLongPress(view)
                    onDragStart()
                }
                if (dragging) {
                    params.x = startX + dx.toInt()
                    params.y = startY + dy.toInt()
                    runCatching { windowManager.updateViewLayout(view, params) }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                cancelLongPress(view)
                if (dragging) {
                    onDragEnd(event.rawX - touchX)
                } else if (!longPressFired) {
                    onTap(downX, downY)
                }
                dragging = false
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelLongPress(view)
                dragging = false
                return true
            }
        }
        return false
    }

    private fun cancelLongPress(view: View) {
        longPressRunnable?.let { view.removeCallbacks(it) }
        longPressRunnable = null
    }
}
