package com.finals.lr.platform.game

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.finals.lr.platform.root.CaptureScreen
import com.finals.lr.platform.root.RootShell
import java.io.File
import java.util.UUID

interface ScreenCapture {
    suspend fun capture(): Bitmap
}

class RootScreenCapture(
    context: Context,
    private val rootShell: RootShell,
) : ScreenCapture {
    private val captureDirectory: File = File(
        requireNotNull(context.getExternalFilesDir(null)) {
            "App-specific external storage is unavailable"
        },
        CAPTURE_DIRECTORY_NAME,
    )

    override suspend fun capture(): Bitmap {
        require(captureDirectory.isDirectory || captureDirectory.mkdirs()) {
            "Could not create app-specific capture directory"
        }
        val screenshot = File(captureDirectory, "capture-${UUID.randomUUID()}.png")
        try {
            val result = rootShell.execute(CaptureScreen(screenshot.canonicalPath))
            if (!result.succeeded) {
                throw GameProcessException(
                    if (result.timedOut) "SCREEN_CAPTURE_TIMEOUT" else "SCREEN_CAPTURE_FAILED",
                )
            }
            return BitmapFactory.decodeFile(screenshot.absolutePath)
                ?: throw GameProcessException("SCREEN_CAPTURE_INVALID_IMAGE")
        } finally {
            screenshot.delete()
        }
    }

    private companion object {
        const val CAPTURE_DIRECTORY_NAME = "captures"
    }
}
