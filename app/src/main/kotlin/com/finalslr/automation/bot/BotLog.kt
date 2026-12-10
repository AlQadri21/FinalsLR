package com.finals.lr.automation.bot

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Log bot persisten ala PGTools: satu file berputar di
 * `filesDir/bot-logs/bot.log` (rotasi ke `bot.log.1`).
 *
 * Tulis async lewat executor satu thread agar loop bot tidak menunggu I/O.
 * Semua kegagalan tulis ditelan: logging tidak boleh menjatuhkan bot.
 * Pemanggil TIDAK boleh mencatat isi file profil/kredensial/token.
 */
object BotLog {
    const val MAX_BYTES: Long = 512L * 1024L
    private const val DIR_NAME = "bot-logs"
    private const val FILE_NAME = "bot.log"

    @Volatile
    private var logDir: File? = null

    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "finalslr-bot-log").apply { isDaemon = true }
    }
    private val stampFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        runCatching {
            val dir = File(context.applicationContext.filesDir, DIR_NAME)
            dir.mkdirs()
            logDir = dir
        }
    }

    /** Untuk unit test / inisialisasi manual. */
    internal fun initWithDir(dir: File) {
        runCatching {
            dir.mkdirs()
            logDir = dir
        }
    }

    fun logFile(): File? = logDir?.let { File(it, FILE_NAME) }

    fun log(tag: String, message: String) {
        enqueue("I", tag, message, null)
    }

    fun error(tag: String, message: String, throwable: Throwable? = null) {
        enqueue("E", tag, message, throwable)
    }

    private fun enqueue(level: String, tag: String, message: String, throwable: Throwable?) {
        val dir = logDir ?: return
        val line = buildString {
            append(synchronized(stampFormat) { stampFormat.format(Date()) })
            append(' ').append(level).append('/').append(tag).append(": ")
            append(message.replace('\n', ' '))
            if (throwable != null) {
                append(" | ").append(throwable.javaClass.simpleName)
                throwable.message?.let { append(": ").append(it.replace('\n', ' ')) }
                throwable.stackTrace.take(5).forEach { frame ->
                    append("\n    at ").append(frame.toString())
                }
            }
            append('\n')
        }
        runCatching {
            writer.execute {
                runCatching {
                    val file = File(dir, FILE_NAME)
                    if (file.exists() && file.length() + line.length > MAX_BYTES) {
                        val rotated = File(dir, "$FILE_NAME.1")
                        rotated.delete()
                        file.renameTo(rotated)
                    }
                    file.appendText(line)
                }
            }
        }
    }

    /** Baca ekor log (file aktif + rotasi bila perlu), maks [maxChars] karakter. */
    fun readTail(maxChars: Int = 60_000): String {
        val dir = logDir ?: return ""
        return runCatching {
            val current = File(dir, FILE_NAME)
            val rotated = File(dir, "$FILE_NAME.1")
            val text = buildString {
                if (rotated.exists()) append(rotated.readText())
                if (current.exists()) append(current.readText())
            }
            if (text.length <= maxChars) text else text.takeLast(maxChars)
        }.getOrDefault("")
    }

    /** Seluruh log (rotasi + aktif) untuk ekspor keseluruhan. */
    fun readAll(): String = readTail(Int.MAX_VALUE)

    fun clear() {
        val dir = logDir ?: return
        runCatching {
            writer.execute {
                runCatching {
                    File(dir, FILE_NAME).delete()
                    File(dir, "$FILE_NAME.1").delete()
                }
            }
        }
    }

    /** Tunggu antrean tulis selesai (untuk UI salin/lihat dan unit test). */
    fun flushBlocking(timeoutMs: Long = 2_000L) {
        runCatching {
            val latch = java.util.concurrent.CountDownLatch(1)
            writer.execute { latch.countDown() }
            latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }
}
