package com.finals.lr.platform.game

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.finals.lr.platform.root.CaptureScreen
import com.finals.lr.platform.root.RootCommand
import com.finals.lr.platform.root.RootResult
import com.finals.lr.platform.root.RootShell
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class GameDeviceSmokeTest {
    @Test
    fun syntheticScreenshotIsDecodedAndTemporaryFileIsDeleted() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shell = SyntheticScreenshotRootShell()

        val bitmap = RootScreenCapture(context, shell).capture()

        assertEquals(2, bitmap.width)
        assertEquals(3, bitmap.height)
        assertFalse(shell.outputFile!!.exists())
        bitmap.recycle()
    }

    @Test
    fun authorizedRedmiUsesSupportedDisplayProfile() {
        assumeTrue(Build.DEVICE.equals("begonia", ignoreCase = true))
        val context = ApplicationProvider.getApplicationContext<Context>()

        DeviceDisplayProfile.from(context).requireSupported()
    }

    private class SyntheticScreenshotRootShell : RootShell {
        var outputFile: File? = null
            private set

        override suspend fun execute(command: RootCommand): RootResult {
            val capture = command as? CaptureScreen
                ?: error("Synthetic screenshot test received an unexpected root command")
            outputFile = File(capture.outputPath)
            check(outputFile!!.parentFile?.isDirectory == true || outputFile!!.parentFile?.mkdirs() == true)
            Bitmap.createBitmap(2, 3, Bitmap.Config.ARGB_8888).useBitmap { bitmap ->
                File(outputFile!!.path).outputStream().use { stream ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
                }
            }
            return RootResult(exitCode = 0, output = "")
        }

        private inline fun <T> Bitmap.useBitmap(block: (Bitmap) -> T): T =
            try {
                block(this)
            } finally {
                recycle()
            }
    }
}
