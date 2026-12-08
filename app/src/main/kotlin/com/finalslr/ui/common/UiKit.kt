package com.finals.lr.ui.common

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.finals.lr.R

internal object UiKit {
    // "Verdant Overlay" tokens. The values live in res/values/colors.xml and are
    // only read here, so the palette has exactly one source.
    // See docs/design/02-design-tokens.md for the measured contrast ratios.
    private var appResources: Resources? = null

    /** Called once from FinalsLRApplication.onCreate, before any view is built. */
    fun bind(context: Context) {
        appResources = context.applicationContext.resources
    }

    private fun token(id: Int): Int {
        val res = appResources
            ?: throw IllegalStateException("UiKit.bind(context) was never called")
        return res.getColor(id, null)
    }

    val BG_CANVAS: Int get() = token(R.color.ink_900)
    val BG_SURFACE: Int get() = token(R.color.ink_850)
    val BG_SURFACE_ELEVATED: Int get() = token(R.color.ink_700)
    val OVERLAY_BG: Int get() = token(R.color.card_bg)
    val SURFACE_1: Int get() = token(R.color.surface_1)
    val SURFACE_2: Int get() = token(R.color.surface_2)
    val SURFACE_3: Int get() = token(R.color.surface_3)
    val BORDER_SUBTLE: Int get() = token(R.color.border_subtle)
    val BORDER_STRONG: Int get() = token(R.color.border_strong)
    val ACCENT_PRIMARY: Int get() = token(R.color.green_400)
    val ACCENT_SOFT: Int get() = token(R.color.green_300)
    val ACCENT_ON_PRIMARY: Int get() = token(R.color.text_inverse)
    val ACCENT_MUTED: Int get() = token(R.color.accent_fill_soft)
    val ACCENT_STROKE: Int get() = token(R.color.accent_stroke_soft)
    val WARNING_BG: Int get() = token(R.color.warn_fill)
    val WARNING_STROKE: Int get() = token(R.color.warn_stroke)
    val WARNING_TEXT: Int get() = token(R.color.amber_400)
    val DANGER_BG: Int get() = token(R.color.danger_fill)
    val DANGER_STROKE: Int get() = token(R.color.danger_stroke)
    val DANGER_TEXT: Int get() = token(R.color.red_300)
    val TEXT_PRIMARY: Int get() = token(R.color.text_primary)
    val TEXT_SECONDARY: Int get() = token(R.color.text_secondary)
    val TEXT_TERTIARY: Int get() = token(R.color.text_tertiary)

    val STATE_IDLE: Int get() = token(R.color.state_idle)
    val STATE_RUNNING: Int get() = token(R.color.state_running)
    val STATE_OK: Int get() = token(R.color.state_ok)
    val STATE_WARN: Int get() = token(R.color.state_warn)
    val STATE_FAIL: Int get() = token(R.color.state_fail)

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun applySafeInsets(target: View, baseHorizontalDp: Int = 16, baseTopDp: Int = 16, baseBottomDp: Int = 24) {
        val baseH = dp(target.context, baseHorizontalDp)
        val baseT = dp(target.context, baseTopDp)
        val baseB = dp(target.context, baseBottomDp)
        target.setPadding(baseH, baseT, baseH, baseB)
        target.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(baseH + bars.left, baseT + bars.top, baseH + bars.right, baseB + bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(
                    baseH + insets.systemWindowInsetLeft,
                    baseT + insets.systemWindowInsetTop,
                    baseH + insets.systemWindowInsetRight,
                    baseB + insets.systemWindowInsetBottom,
                )
            }
            insets
        }
    }

    /** The accent gradient used for one primary action per surface. */
    fun gradientAccent(context: Context, radiusDp: Int = 12): GradientDrawable =
        (context.getDrawable(R.drawable.grad_accent) as GradientDrawable).apply {
            mutate()
            cornerRadius = dp(context, radiusDp).toFloat()
        }

    /** A 1 dp hairline rule that fades out at both ends. */
    fun hairline(context: Context): Drawable =
        context.getDrawable(R.drawable.grad_hairline)!!

    fun roundedDrawable(
        fillColor: Int,
        radiusDp: Int,
        context: Context,
        strokeColor: Int? = null,
        strokeWidthDp: Int = 1,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(context, radiusDp).toFloat()
        setColor(fillColor)
        if (strokeColor != null) {
            setStroke(dp(context, strokeWidthDp).coerceAtLeast(1), strokeColor)
        }
    }

    fun rippleDrawable(
        context: Context,
        fillColor: Int,
        radiusDp: Int,
        strokeColor: Int? = null,
        rippleColor: Int = Color.argb(56, 255, 255, 255),
    ): Drawable {
        val content = roundedDrawable(fillColor, radiusDp, context, strokeColor)
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, content)
    }

    fun card(context: Context, bottomMarginDp: Int = 16): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(BG_SURFACE, 16, context, BORDER_SUBTLE)
            setPadding(dp(context, 16), dp(context, 16), dp(context, 16), dp(context, 16))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(context, bottomMarginDp)
            }
        }

    fun cardTitle(context: Context, text: String): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.14f
            isAllCaps = true
            setTextColor(TEXT_TERTIARY)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(context, 8)
            }
        }

    fun heading(context: Context, text: String, sizeSp: Float = 24f): TextView =
        TextView(context).apply {
            this.text = text
            textSize = sizeSp
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(TEXT_PRIMARY)
        }

    fun subtitle(context: Context, text: String, topMarginDp: Int = 4): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 14f
            setTextColor(TEXT_SECONDARY)
            setLineSpacing(dp(context, 3).toFloat(), 1f)
            if (topMarginDp > 0) {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(context, topMarginDp) }
            }
        }

    fun pillBadge(
        context: Context,
        text: String,
        bgColor: Int = ACCENT_MUTED,
        textColor: Int = ACCENT_PRIMARY,
    ): TextView = TextView(context).apply {
        this.text = text
        textSize = 12f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(textColor)
        background = roundedDrawable(bgColor, 999, context)
        setPadding(dp(context, 12), dp(context, 6), dp(context, 12), dp(context, 6))
    }

    fun statusChip(
        context: Context,
        title: String,
        granted: Boolean,
        onClick: (() -> Unit)? = null,
    ): TextView = TextView(context).apply {
        val stateLabel = if (granted) "Aktif" else "Izin"
        text = "$title · $stateLabel"
        contentDescription = "$title: $stateLabel"
        textSize = 13f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(if (granted) ACCENT_PRIMARY else WARNING_TEXT)
        background = rippleDrawable(
            context = context,
            fillColor = if (granted) ACCENT_MUTED else WARNING_BG,
            radiusDp = 12,
            strokeColor = if (granted) ACCENT_STROKE else WARNING_STROKE,
        )
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(context, 48)
        setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10))
        if (onClick != null) setOnClickListener { onClick() }
    }

    /** One per surface. The gradient is what marks it as the primary action. */
    fun primaryButton(context: Context, text: String, onClick: () -> Unit): Button =
        styledButton(context, text, ACCENT_PRIMARY, ACCENT_ON_PRIMARY, null, true, onClick).apply {
            val fill = gradientAccent(context, 12)
            background = RippleDrawable(
                ColorStateList.valueOf(Color.argb(56, 4, 21, 12)),
                fill,
                fill,
            )
        }

    fun secondaryButton(context: Context, text: String, onClick: () -> Unit): Button =
        styledButton(context, text, BG_SURFACE_ELEVATED, TEXT_PRIMARY, BORDER_SUBTLE, false, onClick)

    fun dangerButton(context: Context, text: String, onClick: () -> Unit): Button =
        styledButton(context, text, DANGER_BG, DANGER_TEXT, DANGER_STROKE, false, onClick)

    private fun styledButton(
        context: Context,
        text: String,
        fillColor: Int,
        textColor: Int,
        strokeColor: Int?,
        bold: Boolean,
        onClick: () -> Unit,
    ): Button = Button(context).apply {
        this.text = text
        isAllCaps = false
        textSize = 14f
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(textColor)
        background = rippleDrawable(context, fillColor, 12, strokeColor)
        stateListAnimator = null
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        minHeight = dp(context, 48)
        setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12))
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = dp(context, 8)
        }
    }
}
