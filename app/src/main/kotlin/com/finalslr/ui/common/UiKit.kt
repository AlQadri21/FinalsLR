package com.finals.lr.ui.common

import android.content.Context
import android.content.res.ColorStateList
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

internal object UiKit {
    // Design tokens aligned with OLED Dark Mode & >=4.5:1 WCAG AA contrast
    val BG_CANVAS = Color.rgb(2, 6, 23)          // #020617
    val BG_SURFACE = Color.rgb(15, 23, 42)       // #0F172A
    val BG_SURFACE_ELEVATED = Color.rgb(30, 41, 59) // #1E293B
    val OVERLAY_BG = Color.argb(244, 15, 23, 42)
    val BORDER_SUBTLE = Color.rgb(51, 65, 85)    // #334155
    val ACCENT_PRIMARY = Color.rgb(46, 230, 197) // #2EE6C5
    val ACCENT_ON_PRIMARY = Color.rgb(4, 47, 46) // #042F2E
    val ACCENT_MUTED = Color.rgb(17, 56, 54)     // #113836
    val WARNING_BG = Color.rgb(66, 46, 16)       // #422E10
    val WARNING_TEXT = Color.rgb(253, 211, 101)  // #FDD365
    val DANGER_BG = Color.rgb(69, 26, 35)        // #451A23
    val DANGER_TEXT = Color.rgb(253, 164, 175)   // #FDA4AF
    val TEXT_PRIMARY = Color.rgb(248, 250, 252)  // #F8FAFC
    val TEXT_SECONDARY = Color.rgb(203, 213, 225) // #CBD5E1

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
            letterSpacing = 0.08f
            setTextColor(ACCENT_PRIMARY)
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
            strokeColor = if (granted) Color.argb(96, 46, 230, 197) else Color.argb(96, 253, 211, 101),
        )
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(context, 48)
        setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10))
        if (onClick != null) setOnClickListener { onClick() }
    }

    fun primaryButton(context: Context, text: String, onClick: () -> Unit): Button =
        styledButton(context, text, ACCENT_PRIMARY, ACCENT_ON_PRIMARY, null, true, onClick)

    fun secondaryButton(context: Context, text: String, onClick: () -> Unit): Button =
        styledButton(context, text, BG_SURFACE_ELEVATED, TEXT_PRIMARY, BORDER_SUBTLE, false, onClick)

    fun dangerButton(context: Context, text: String, onClick: () -> Unit): Button =
        styledButton(context, text, DANGER_BG, DANGER_TEXT, Color.argb(96, 253, 164, 175), false, onClick)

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
