package com.finals.lr.ui.mascot

import android.animation.Animator
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import com.finals.lr.R

/**
 * Brown, assembled from the eight parts of the `u32` atlas and animated per
 * limb. No extra frames exist: every reaction is a transform on a part.
 *
 * Touch rules (docs/design/05-maskot-brown.md R2): this view consumes nothing.
 * The host window asks [hitsTouchablePart] whether a gesture actually landed on
 * Brown, so the transparent corners of his window never swallow a tap.
 */
class BrownMascotView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    fun interface Listener {
        fun onPoke(pokeCount: Int, tier: Int, rage: Boolean)
    }

    var listener: Listener? = null

    /** Set false for reduced-motion, power save, or while the matcher runs. */
    var animationsEnabled: Boolean = true
        set(value) {
            field = value
            if (value) startIdle() else stopIdle()
        }

    private val density = resources.displayMetrics.density
    private val scale = BrownRig.RENDER_SCALE * density
    private val parts = LinkedHashMap<RigPart, ImageView>()
    private val idleAnimators = mutableListOf<Animator>()
    private var reaction: AnimatorSet? = null

    private var pokeCount = 0
    private var totalPokes = 0
    private var lastPokeAt = 0L
    private val hitRect = Rect()

    init {
        clipChildren = false
        clipToPadding = false
        RigPart.DRAW_ORDER.forEach { part -> parts[part] = addPart(part) }
    }

    private fun addPart(part: RigPart): ImageView {
        val view = ImageView(context)
        view.setImageResource(drawableFor(part))
        view.scaleType = ImageView.ScaleType.FIT_XY
        view.isClickable = false
        view.isFocusable = false
        if (part == RigPart.SHADOW) view.alpha = 0.5f
        val params = LayoutParams((part.width * scale).toInt(), (part.height * scale).toInt())
        params.leftMargin = (part.x * scale).toInt()
        params.topMargin = (part.y * scale).toInt()
        addView(view, params)
        view.pivotX = part.pivotX * part.width * scale
        view.pivotY = part.pivotY * part.height * scale
        return view
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            (BrownRig.CANVAS_WIDTH * scale).toInt(),
            (BrownRig.CANVAS_HEIGHT * scale).toInt(),
        )
        measureChildren(widthMeasureSpec, heightMeasureSpec)
    }

    // ── reactions ──────────────────────────────────────────────────────────

    fun poke(nowMs: Long = System.currentTimeMillis()) {
        pokeCount = MascotReaction.nextPokeCount(pokeCount, lastPokeAt, nowMs)
        lastPokeAt = nowMs
        totalPokes++
        val tier = MascotReaction.tierFor(pokeCount)
        val rage = MascotReaction.isRage(pokeCount)
        setHead(annoyed = true)
        if (rage) playRage() else playSquash()
        listener?.onPoke(pokeCount, tier, rage)
    }

    fun forgetPokes() {
        pokeCount = 0
        setHead(annoyed = false)
    }

    fun totalPokeCount(): Int = totalPokes

    fun playCheer() = play(
        ObjectAnimator.ofFloat(this, TRANSLATION_Y, 0f, -26f * density, 0f).apply {
            duration = 620L
            interpolator = OvershootInterpolator(1.2f)
        },
    )

    fun playSad() {
        setHead(annoyed = false)
        play(
            AnimatorSet().apply {
                playTogether(
                    ObjectAnimator.ofFloat(this@BrownMascotView, TRANSLATION_Y, 0f, 5f * density),
                    ObjectAnimator.ofFloat(this@BrownMascotView, ROTATION, 0f, -4f),
                    ObjectAnimator.ofFloat(this@BrownMascotView, SCALE_Y, 1f, 0.94f),
                )
                duration = 400L
            },
        )
    }

    fun resetPose() {
        reaction?.cancel()
        translationY = 0f
        rotation = 0f
        scaleX = 1f
        scaleY = 1f
        setHead(annoyed = false)
        startIdle()
    }

    private fun playSquash() = play(
        AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(this@BrownMascotView, SCALE_X, 1f, 1.16f, 0.94f, 1f),
                ObjectAnimator.ofFloat(this@BrownMascotView, SCALE_Y, 1f, 0.84f, 1.08f, 1f),
                ObjectAnimator.ofFloat(head, ROTATION, 0f, -13f, 11f, -7f, 0f),
            )
            duration = 420L
            interpolator = OvershootInterpolator(1.1f)
        },
    )

    private fun playRage() = play(
        AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(
                    this@BrownMascotView, TRANSLATION_X,
                    0f, -3f, 3f, -3f, 3f, -3f, 3f, -2f, 2f, 0f,
                ),
                ObjectAnimator.ofFloat(
                    this@BrownMascotView, ROTATION,
                    0f, -3f, 3f, -2f, 2f, -3f, 3f, -1.5f, 1.5f, 0f,
                ),
            )
            duration = 960L
        },
    )

    private fun play(animator: Animator) {
        if (!animationsEnabled) return
        reaction?.cancel()
        reaction = (animator as? AnimatorSet ?: AnimatorSet().apply { play(animator) }).also { it.start() }
    }

    private val head: ImageView get() = parts.getValue(RigPart.HEAD)

    private fun setHead(annoyed: Boolean) {
        head.setImageResource(
            if (annoyed) R.drawable.brown_head_annoyed else R.drawable.brown_head_idle,
        )
    }

    // ── idle ───────────────────────────────────────────────────────────────

    private fun startIdle() {
        if (!animationsEnabled || idleAnimators.isNotEmpty()) return
        idleAnimators += loop(parts.getValue(RigPart.TORSO), TRANSLATION_Y, 0f, -1.5f * density, 3400L)
        idleAnimators += loop(head, ROTATION, -1.6f, 1.4f, 4200L)
        idleAnimators += loop(parts.getValue(RigPart.CAPE), ROTATION, -1.4f, 2.2f, 3000L)
        idleAnimators += loop(parts.getValue(RigPart.ARM_LEFT), ROTATION, 2f, -5f, 3800L)
        idleAnimators += loop(parts.getValue(RigPart.ARM_RIGHT), ROTATION, -2f, 5f, 3800L)
        idleAnimators.forEach { it.start() }
    }

    private fun stopIdle() {
        idleAnimators.forEach { it.cancel() }
        idleAnimators.clear()
    }

    private fun loop(target: View, property: String, from: Float, to: Float, ms: Long): Animator =
        ObjectAnimator.ofFloat(target, property, from, to).apply {
            duration = ms
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startIdle()
    }

    override fun onDetachedFromWindow() {
        stopIdle()
        reaction?.cancel()
        super.onDetachedFromWindow()
    }

    // ── touch ──────────────────────────────────────────────────────────────

    /** True when the point lands on a part that is allowed to take taps. */
    fun hitsTouchablePart(x: Float, y: Float): Boolean = parts.any { (part, view) ->
        if (!part.touchable) {
            false
        } else {
            view.getHitRect(hitRect)
            hitRect.contains(x.toInt(), y.toInt())
        }
    }

    // No onTouchEvent override on purpose: this view and its parts stay
    // non-clickable so the host window's drag handler receives every gesture.
    // hitsTouchablePart is what decides whether a gesture was aimed at Brown.

    private fun drawableFor(part: RigPart): Int = when (part) {
        RigPart.SHADOW -> R.drawable.brown_shadow
        RigPart.CAPE -> R.drawable.brown_cape
        RigPart.LEG_LEFT -> R.drawable.brown_leg_left
        RigPart.LEG_RIGHT -> R.drawable.brown_leg_right
        RigPart.TORSO -> R.drawable.brown_torso
        RigPart.ARM_LEFT -> R.drawable.brown_arm_left
        RigPart.ARM_RIGHT -> R.drawable.brown_arm_right
        RigPart.HEAD -> R.drawable.brown_head_idle
    }

    private companion object {
        const val TRANSLATION_X = "translationX"
        const val TRANSLATION_Y = "translationY"
        const val ROTATION = "rotation"
        const val SCALE_X = "scaleX"
        const val SCALE_Y = "scaleY"
    }
}
