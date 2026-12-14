package com.finals.lr.automation.recovery

import android.graphics.Bitmap
import com.finals.lr.domain.runner.ProfileRollback
import com.finals.lr.domain.runner.RunnerRecoveryContext
import com.finals.lr.platform.game.GameProcessController
import com.finals.lr.platform.game.ScreenCapture
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

interface RecoveryManager {
    suspend fun recover(context: RunnerRecoveryContext): RecoveryResult
}

data class RecoveryResult(
    val rollbackAttempted: Boolean,
    val rollbackSucceeded: Boolean,
    val screenshotPath: String? = null,
)

class SafeRecoveryManager(
    private val gameController: GameProcessController,
    private val frameSource: ScreenCapture,
    private val rollback: ProfileRollback,
    private val failureCaptureDirectory: File? = null,
    private val onFailureScreenshot: (String) -> Unit = {},
    private val bitmapWriter: (Bitmap, File) -> Unit = { bitmap, target ->
        FileOutputStream(target).use { stream ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                "Could not encode failure screenshot"
            }
            stream.fd.sync()
        }
    },
) : RecoveryManager {
    override suspend fun recover(context: RunnerRecoveryContext): RecoveryResult {
        val swap = context.swapResult
        // Screenshot gagal selalu diambil, walau swap tidak terjadi.
        val savedScreenshotPath = runCatching {
            // Frame perangkat apa adanya: di emulator screenshot error
            // harus 1280x720/720x1280 asli untuk kalibrasi, bukan
            // upscale kanvas HP. Di HP hasilnya identik.
            val frame = frameSource.captureRawDeviceFrame()
            try {
                persistFailureScreenshot(frame, context)
            } finally {
                runCatching { if (!frame.isRecycled) frame.recycle() }
            }
        }.getOrNull()
        if (swap == null) return RecoveryResult(false, true, savedScreenshotPath)

        val stopped = runCatching {
            gameController.stop()
            true
        }.getOrDefault(false)
        if (!stopped) return RecoveryResult(true, false, savedScreenshotPath)
        val restored = runCatching { rollback.restore(swap) }.getOrDefault(false)
        return RecoveryResult(
            rollbackAttempted = true,
            rollbackSucceeded = restored,
            screenshotPath = savedScreenshotPath,
        )
    }

    private fun persistFailureScreenshot(frame: Bitmap, context: RunnerRecoveryContext): String? {
        val directory = failureCaptureDirectory ?: return null
        if (!directory.exists() && !directory.mkdirs()) return null
        if (!directory.isDirectory) return null
        val safeState = context.state.name.lowercase()
        val safeError = context.errorCode.lowercase().replace(Regex("[^a-z0-9_-]+"), "_").take(32)
        val fileName = "failure-${System.currentTimeMillis()}-$safeState-$safeError-${UUID.randomUUID().toString().take(8)}.png"
        val temporary = File(directory, ".$fileName.tmp")
        val destination = File(directory, fileName)
        return try {
            bitmapWriter(frame, temporary)
            check(temporary.renameTo(destination)) { "Could not save failure screenshot" }
            onFailureScreenshot(
                "screenshot-error berkas=$fileName ukuran=${frame.width}x${frame.height} " +
                    "state=${context.state.name.lowercase()} error=${context.errorCode}",
            )
            // Simpan 20 screenshot gagal terakhir saja.
            directory.listFiles()?.filter { it.isFile && it.name.endsWith(".png") }
                ?.sortedByDescending { it.lastModified() }?.drop(20)?.forEach { it.delete() }
            destination.canonicalPath
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }
}
