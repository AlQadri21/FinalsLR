package com.finals.lr.automation.bot

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BotLogTest {
    @Test
    fun writesTimestampedLinesAndRotatesAtLimit() {
        val dir = Files.createTempDirectory("botlog-test").toFile()
        try {
            BotLog.initWithDir(dir)
            BotLog.log("BOT", "Start mode=REROLL")
            BotLog.error("BOT", "Gagal", IllegalStateException("contoh"))
            BotLog.flushBlocking()
            val tail = BotLog.readTail()
            assertTrue(tail.contains("I/BOT: Start mode=REROLL"))
            assertTrue(tail.contains("E/BOT: Gagal"))
            assertTrue(tail.contains("IllegalStateException"))

            // Isi melewati batas rotasi: file aktif tidak boleh membengkak jauh.
            val chunk = "x".repeat(4096)
            repeat(200) { BotLog.log("BOT", chunk) }
            BotLog.flushBlocking(10_000)
            val active = File(dir, "bot.log")
            assertTrue(active.exists())
            assertTrue(active.length() <= BotLog.MAX_BYTES + 8192)
            assertTrue(File(dir, "bot.log.1").exists())

            BotLog.clear()
            BotLog.flushBlocking()
            assertTrue(BotLog.readTail().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
