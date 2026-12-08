package com.finals.lr.ui.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.finals.lr.R
import com.finals.lr.ui.mascot.BrownMascotView
import com.finals.lr.ui.mascot.MascotReaction

/**
 * Brown's own window.
 *
 * Separate from the control panel on purpose: he moves under his own steam and
 * has to be draggable apart from the controls, and a window of his own is the
 * only way the panel's touch target stays exactly the panel. The host is a
 * fixed 184x156 dp because a wrap_content window anchored top-left would shift
 * every time the speech bubble's text changed length, making him hop.
 *
 * Rules enforced here rather than left to the caller:
 *  - R2 touches land on his pixels only; the transparent corners fall through.
 *  - R3 he never sits over a control: [keepClearOf] parks him above it.
 *  - R5 he hides with the rest of the overlay for a capture, because he moves
 *    and so cannot be masked as a static region.
 *  - R7 animations stop when the system asks, or while the matcher runs.
 *
 * See docs/design/05-maskot-brown.md.
 */
class MascotWindow(
    private val context: Context,
    private val windowManager: WindowManager,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var root: FrameLayout? = null
    private var mascot: BrownMascotView? = null
    private var speech: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var speechClear: Runnable? = null

    val isAttached: Boolean get() = root != null

    fun attach(): Boolean {
        if (root != null) return true
        if (!Settings.canDrawOverlays(context)) return false
        val view = LayoutInflater.from(context)
            .inflate(R.layout.overlay_mascot, null) as FrameLayout
        val mascotView = view.findViewById<BrownMascotView>(R.id.mascot)
        val speechView = view.findViewById<TextView>(R.id.mascotSpeech)
        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(DEFAULT_X_DP)
            y = dp(DEFAULT_Y_DP)
        }

        mascotView.listener = BrownMascotView.Listener { count, tier, rage ->
            val line = if (MascotReaction.isEasterEgg(mascotView.totalPokeCount())) {
                context.getString(R.string.mascot_easter_egg)
            } else {
                pokeLine(count, tier, rage)
            }
            say(line, mad = rage)
        }
        view.setOnTouchListener(
            DragHandler(
                windowManager = windowManager,
                params = layout,
                slopPx = ViewConfiguration.get(context).scaledTouchSlop,
                // The tap already passed shouldHandle, so it landed on his body;
                // the reaction line comes back through the listener above.
                onTap = { _, _ -> mascotView.poke() },
                shouldHandle = { x, y -> mascotView.hitsTouchablePart(x, y) },
                onDragStart = { say(context.getString(R.string.mascot_drag_start), mad = false) },
                onDragEnd = { say(context.getString(R.string.mascot_drag_end), mad = false) },
            ),
        )

        return runCatching { windowManager.addView(view, layout) }
            .onSuccess {
                root = view
                mascot = mascotView
                speech = speechView
                params = layout
                applySystemMotionPreference()
            }
            .isSuccess
    }

    fun detach() {
        speechClear?.let(handler::removeCallbacks)
        speechClear = null
        mascot?.animationsEnabled = false
        mascot?.listener = null
        root?.let { view -> runCatching { windowManager.removeView(view) } }
        root = null
        mascot = null
        speech = null
        params = null
    }

    /** R5: he moves, so for a capture he is hidden rather than masked. */
    fun setVisible(visible: Boolean) {
        root?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        // The perf budget says all mascot animation pauses while the matcher
        // runs, and a hidden window is exactly when that is.
        mascot?.animationsEnabled = visible && systemAllowsMotion()
    }

    /** The rectangle he occupies on screen, or none while he is hidden. */
    fun occupiedRegion(): ScreenRegion? {
        val view = root ?: return null
        if (view.visibility != View.VISIBLE) return null
        if (view.width <= 0 || view.height <= 0) return null
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        return ScreenRegion(
            left = location[0],
            top = location[1],
            right = location[0] + view.width,
            bottom = location[1] + view.height,
        )
    }

    /**
     * R1/R3: never on top of a control. If he overlaps the given rectangle by
     * more than [OVERLAP_LIMIT] of his own area, he steps above it and says so.
     */
    fun keepClearOf(control: ScreenRegion?) {
        val view = root ?: return
        val layout = params ?: return
        if (control == null) return
        val mine = occupiedRegion() ?: return
        if (mine.area <= 0L || !mine.intersects(control)) return
        val sharedWidth = (minOf(mine.right, control.right) - maxOf(mine.left, control.left)).toLong()
        val sharedHeight = (minOf(mine.bottom, control.bottom) - maxOf(mine.top, control.top)).toLong()
        val shared = sharedWidth * sharedHeight
        if (shared.toFloat() / mine.area.toFloat() <= OVERLAP_LIMIT) return
        layout.y = (control.top - view.height - dp(GAP_DP)).coerceAtLeast(0)
        runCatching { windowManager.updateViewLayout(view, layout) }
        say(context.getString(R.string.mascot_move_aside), mad = false)
    }

    fun playCheer() {
        mascot?.playCheer()
        say(context.getString(R.string.mascot_cheer), mad = false)
    }

    fun playSad() {
        mascot?.playSad()
        say(context.getString(R.string.mascot_sad), mad = false)
    }

    fun sayLaunching() = say(context.getString(R.string.mascot_launch), mad = false)

    fun applySystemMotionPreference() {
        mascot?.animationsEnabled = systemAllowsMotion()
    }

    /** R7: "reduce motion" means static, not slower. */
    private fun systemAllowsMotion(): Boolean = Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    ) != 0f

    private fun pokeLine(count: Int, tier: Int, rage: Boolean): String {
        val arrayId = when {
            rage -> R.array.mascot_poke_tier_3
            tier >= 2 -> R.array.mascot_poke_tier_2
            tier == 1 -> R.array.mascot_poke_tier_1
            else -> R.array.mascot_poke_tier_0
        }
        val lines = context.resources.getStringArray(arrayId)
        if (lines.isEmpty()) return ""
        return lines[count % lines.size]
    }

    /**
     * R6: speech never carries information that is not also in the badge and the
     * notification, so it is safe to drop after a couple of seconds.
     */
    private fun say(text: String, mad: Boolean) {
        val bubble = speech ?: return
        if (text.isEmpty()) return
        bubble.text = text
        bubble.setBackgroundResource(
            if (mad) R.drawable.bg_speech_mad else R.drawable.bg_speech,
        )
        bubble.setTextColor(
            context.getColor(if (mad) R.color.speech_fg_mad else R.color.speech_fg),
        )
        bubble.visibility = View.VISIBLE
        speechClear?.let(handler::removeCallbacks)
        val clear = Runnable { speech?.visibility = View.INVISIBLE }
        speechClear = clear
        handler.postDelayed(clear, MascotReaction.RESET_WINDOW_MS)
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        const val DEFAULT_X_DP = 240
        const val DEFAULT_Y_DP = 120
        const val GAP_DP = 6
        const val OVERLAP_LIMIT = 0.10f
    }
}
