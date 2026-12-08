package com.finals.lr.ui.overlay

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View

internal class OverlayHaptics(context: Context) {
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    fun click(view: View? = null) {
        view?.performHapticFeedback(
            HapticFeedbackConstants.KEYBOARD_TAP,
            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING,
        )
        vibrateEffect(
            predefinedId = VibrationEffect.EFFECT_CLICK,
            fallbackDurationMs = 20L,
            fallbackAmplitude = 150,
        )
    }

    fun hold(view: View? = null) {
        view?.performHapticFeedback(
            HapticFeedbackConstants.LONG_PRESS,
            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING,
        )
        vibrateEffect(
            predefinedId = VibrationEffect.EFFECT_HEAVY_CLICK,
            fallbackDurationMs = 55L,
            fallbackAmplitude = 230,
        )
    }

    private fun vibrateEffect(
        predefinedId: Int,
        fallbackDurationMs: Long,
        fallbackAmplitude: Int,
    ) {
        val active = vibrator ?: return
        if (!active.hasVibrator()) return
        runCatching {
            active.vibrate(VibrationEffect.createPredefined(predefinedId))
        }.onFailure {
            runCatching {
                active.vibrate(VibrationEffect.createOneShot(fallbackDurationMs, fallbackAmplitude))
            }
        }
    }
}
