package com.finals.lr.platform.game

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.finals.lr.platform.root.CaptureScreen
import com.finals.lr.platform.root.CaptureScreenRaw
import com.finals.lr.domain.model.ActiveDisplayMapping
import com.finals.lr.domain.model.DisplayMapping
import com.finals.lr.domain.model.DisplayProfiles
import com.finals.lr.platform.root.RootShell
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.util.UUID

interface ScreenCapture {
    /** Frame ternormalisasi ke kanvas kanonik HP (2340x1080/1080x2340). */
    suspend fun capture(): Bitmap

    /**
     * Frame perangkat apa adanya tanpa normalisasi. Untuk screenshot
     * error: di emulator harus 1280x720/720x1280 asli supaya bisa
     * dipakai kalibrasi, bukan hasil upscale. Di HP identik dengan
     * [capture] karena profil HP adalah kanvas kanonik itu sendiri.
     */
    suspend fun captureRawDeviceFrame(): Bitmap = capture()
}

internal data class RawScreencapHeader(
    val width: Int,
    val height: Int,
    val format: Int,
    val headerSize: Int,
    val pixelByteCount: Int,
)

internal object RawScreencapDecoder {
    const val FORMAT_RGBA_8888 = 1
    const val FORMAT_RGBX_8888 = 2
    private const val MAX_DIMENSION = 4096

    fun parseHeader(bytes: ByteArray, length: Int = bytes.size): RawScreencapHeader? {
        if (length < 16 || length > bytes.size) return null
        val width = readIntLe(bytes, 0)
        val height = readIntLe(bytes, 4)
        val format = readIntLe(bytes, 8)
        if (width !in 1..MAX_DIMENSION || height !in 1..MAX_DIMENSION) return null
        if (format != FORMAT_RGBA_8888 && format != FORMAT_RGBX_8888) return null

        val pixelBytesLong = width.toLong() * height.toLong() * 4L
        val headerSize = when (length.toLong()) {
            pixelBytesLong + 16L -> 16
            pixelBytesLong + 12L -> 12
            else -> return null
        }
        return RawScreencapHeader(
            width = width,
            height = height,
            format = format,
            headerSize = headerSize,
            pixelByteCount = pixelBytesLong.toInt(),
        )
    }

    private fun readIntLe(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}

class RootScreenCapture(
    context: Context,
    private val rootShell: RootShell,
    private val preferRawCapture: Boolean = false,
    private val onProfileChanged: (DisplayMapping) -> Unit = {},
) : ScreenCapture {

    @Volatile
    private var lastProfileName: String? = null
    private val captureDirectory: File = File(
        requireNotNull(context.getExternalFilesDir(null)) {
            "App-specific external storage is unavailable"
        },
        CAPTURE_DIRECTORY_NAME,
    )

    @Volatile
    private var rawSupported = true
    private val rawBufferLock = Any()
    private var rawBuffer: ByteArray = ByteArray(0)

    override suspend fun capture(): Bitmap =
        normalizeToDisplayProfile(captureDeviceFrame())

    override suspend fun captureRawDeviceFrame(): Bitmap = captureDeviceFrame()

    private suspend fun captureDeviceFrame(): Bitmap {
        require(captureDirectory.isDirectory || captureDirectory.mkdirs()) {
            "Could not create app-specific capture directory"
        }
        val frame = if (preferRawCapture && rawSupported) {
            captureRawOrNull() ?: run {
                rawSupported = false
                capturePng()
            }
        } else {
            capturePng()
        }
        // Deteksi profil dari ukuran frame asli: HP identity, emulator
        // 1280x720/720x1280 dipetakan ke kanvas kanonik. Log hanya saat
        // profil berubah supaya log rapi tidak banjir.
        ActiveDisplayMapping.observeFrame(frame.width, frame.height)?.let { mapping ->
            if (mapping.profileName != lastProfileName) {
                lastProfileName = mapping.profileName
                onProfileChanged(mapping)
            }
        }
        return frame
    }

    private suspend fun captureRawOrNull(): Bitmap? {
        val rawFile = File(captureDirectory, "capture-${UUID.randomUUID()}.raw")
        try {
            val result = rootShell.execute(CaptureScreenRaw(rawFile.canonicalPath))
            if (result.timedOut) {
                throw GameProcessException("SCREEN_CAPTURE_TIMEOUT")
            }
            if (!result.succeeded || !rawFile.isFile) {
                return null
            }
            val fileLenLong = rawFile.length()
            if (fileLenLong < 16L || fileLenLong > MAX_RAW_CAPTURE_BYTES) {
                return null
            }
            val fileLen = fileLenLong.toInt()
            synchronized(rawBufferLock) {
                if (rawBuffer.size < fileLen) {
                    rawBuffer = ByteArray(fileLen)
                }
                var offset = 0
                FileInputStream(rawFile).use { input ->
                    while (offset < fileLen) {
                        val read = input.read(rawBuffer, offset, fileLen - offset)
                        if (read <= 0) return null
                        offset += read
                    }
                }
                val header = RawScreencapDecoder.parseHeader(rawBuffer, fileLen) ?: return null
                val bitmap = Bitmap.createBitmap(header.width, header.height, Bitmap.Config.ARGB_8888)
                bitmap.copyPixelsFromBuffer(
                    ByteBuffer.wrap(rawBuffer, header.headerSize, header.pixelByteCount),
                )
                if (header.format == RawScreencapDecoder.FORMAT_RGBX_8888) {
                    bitmap.setHasAlpha(false)
                }
                return bitmap
            }
        } finally {
            rawFile.delete()
        }
    }

    private suspend fun capturePng(): Bitmap {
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

    /**
     * Samakan frame profil dikenal ke kanvas kanonik HP (1080x2340 /
     * 2340x1080) supaya template, ROI, OCR, dan koordinat tap selalu
     * satu bahasa. Emulator 1280x720/720x1280 di-stretch anisotropik;
     * tap dipetakan balik oleh RootInputController. Frame ukuran
     * tidak dikenal dibiarkan apa adanya dan akan ditolak matcher.
     */
    private fun normalizeToDisplayProfile(frame: Bitmap): Bitmap {
        if (DisplayProfiles.isTargetSize(frame.width, frame.height)) return frame
        val (targetWidth, targetHeight) =
            DisplayProfiles.targetSize(frame.width, frame.height) ?: return frame
        val scaled = Bitmap.createScaledBitmap(frame, targetWidth, targetHeight, true)
        if (scaled !== frame) frame.recycle()
        return scaled
    }

    private companion object {
        const val CAPTURE_DIRECTORY_NAME = "captures"
        const val MAX_RAW_CAPTURE_BYTES = 64L * 1024L * 1024L
    }
}
