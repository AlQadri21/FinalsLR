package com.finals.lr.ui.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/**
 * The bubble's progress ring. Starts at twelve o'clock, runs clockwise.
 *
 * When a phase cannot be measured (a wait with a timeout rather than a step),
 * [indeterminate] sweeps a short arc instead of lying about how far along we are.
 */
class ProgressRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val strokeWidthPx = 3f * resources.displayMetrics.density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeWidthPx
        color = Color.argb(26, 255, 255, 255)
    }

    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeWidthPx
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }

    private val bounds = RectF()

    var progress: Int = 0
        set(value) {
            val clamped = value.coerceIn(0, 100)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    var indeterminate: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (value) startSpin() else stopSpin()
                invalidate()
            }
        }

    private var spinDegrees = 0f

    fun setRingColor(color: Int) {
        if (progressPaint.color != color) {
            progressPaint.color = color
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val inset = strokeWidthPx / 2f
        bounds.set(inset, inset, width - inset, height - inset)
        canvas.drawArc(bounds, 0f, 360f, false, trackPaint)
        if (indeterminate) {
            canvas.drawArc(bounds, spinDegrees - 90f, 90f, false, progressPaint)
        } else if (progress > 0) {
            canvas.drawArc(bounds, -90f, 360f * progress / 100f, false, progressPaint)
        }
    }

    private val spinner = object : Runnable {
        override fun run() {
            spinDegrees = (spinDegrees + 6f) % 360f
            invalidate()
            if (indeterminate && isAttachedToWindow) postDelayed(this, 24L)
        }
    }

    private fun startSpin() = post(spinner)

    private fun stopSpin() = removeCallbacks(spinner)

    override fun onDetachedFromWindow() {
        stopSpin()
        super.onDetachedFromWindow()
    }
}
