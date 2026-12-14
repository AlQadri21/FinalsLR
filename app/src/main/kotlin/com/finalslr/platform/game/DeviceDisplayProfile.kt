package com.finals.lr.platform.game

import com.finals.lr.domain.model.DisplayProfiles

import android.content.Context
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager

data class DeviceDisplayProfile(
    val width: Int,
    val height: Int,
    val density: Int,
) {
    init {
        require(width > 0 && height > 0 && density > 0) {
            "Display dimensions and density must be positive"
        }
    }

    val isSupported: Boolean
        get() = (width == TARGET_WIDTH && height == TARGET_HEIGHT) ||
            (width == TARGET_HEIGHT && height == TARGET_WIDTH) ||
            DisplayProfiles.isEmulatorSize(width, height)

    fun requireSupported() {
        if (!isSupported) {
            throw UnsupportedDisplayProfileException(
                "Unsupported display profile ${width}x${height}; expected " +
                    "${TARGET_WIDTH}x${TARGET_HEIGHT} (HP) atau " +
                    "${DisplayProfiles.EMULATOR_PORTRAIT_PROFILE} (emulator)",
            )
        }
    }

    companion object {
        const val TARGET_WIDTH = DisplayProfiles.PORTRAIT_WIDTH
        const val TARGET_HEIGHT = DisplayProfiles.PORTRAIT_HEIGHT

        fun from(context: Context): DeviceDisplayProfile {
            val metrics = context.resources.displayMetrics
            val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            if (windowManager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = windowManager.maximumWindowMetrics.bounds
                return DeviceDisplayProfile(
                    width = bounds.width(),
                    height = bounds.height(),
                    density = metrics.densityDpi,
                )
            }
            if (windowManager != null) {
                val realMetrics = DisplayMetrics()
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay.getRealMetrics(realMetrics)
                return DeviceDisplayProfile(
                    width = realMetrics.widthPixels,
                    height = realMetrics.heightPixels,
                    density = realMetrics.densityDpi,
                )
            }
            return DeviceDisplayProfile(
                width = metrics.widthPixels,
                height = metrics.heightPixels,
                density = metrics.densityDpi,
            )
        }
    }
}

class UnsupportedDisplayProfileException(
    message: String,
) : IllegalStateException(message)
