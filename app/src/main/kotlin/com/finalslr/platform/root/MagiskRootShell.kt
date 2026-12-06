package com.finals.lr.platform.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class MagiskRootShell internal constructor(
    private val processRunner: RootProcessRunner = JvmRootProcessRunner(),
) : RootShell {
    override suspend fun execute(command: RootCommand): RootResult {
        val encoded = RootCommandEncoder.encode(command)
        return processRunner.run(encoded, COMMAND_TIMEOUT_MS)
    }

    private companion object {
        const val COMMAND_TIMEOUT_MS = 8_000L
    }
}

private class JvmRootProcessRunner : RootProcessRunner {
    override suspend fun run(shellCommand: String, timeoutMs: Long): RootResult = withContext(Dispatchers.IO) {
        val process = try {
            ProcessBuilder("su", "-c", shellCommand)
                .redirectErrorStream(true)
                .start()
        } catch (_: Exception) {
            return@withContext RootResult(
                exitCode = null,
                output = "",
                errorCode = "ROOT_PROCESS_UNAVAILABLE",
            )
        }

        val outputFuture = CompletableFuture.supplyAsync {
            process.inputStream.use(::readBoundedOutput)
        }
        val finished = try {
            process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            process.destroyForcibly()
            return@withContext RootResult(null, "", errorCode = "ROOT_PROCESS_INTERRUPTED")
        }

        if (!finished) {
            process.destroyForcibly()
            process.waitFor(1, TimeUnit.SECONDS)
            return@withContext RootResult(
                exitCode = null,
                output = outputFuture.getSafely(),
                timedOut = true,
                errorCode = "ROOT_COMMAND_TIMEOUT",
            )
        }

        RootResult(
            exitCode = process.exitValue(),
            output = outputFuture.getSafely(),
        )
    }

    private fun readBoundedOutput(input: InputStream): String {
        val output = ByteArrayOutputStream(MAX_OUTPUT_BYTES)
        val buffer = ByteArray(2_048)
        var total = 0
        while (total <= MAX_OUTPUT_BYTES) {
            val requested = minOf(buffer.size, MAX_OUTPUT_BYTES + 1 - total)
            val count = input.read(buffer, 0, requested)
            if (count < 0) break
            output.write(buffer, 0, count)
            total += count
        }
        val bytes = output.toByteArray()
        return String(bytes.copyOf(minOf(bytes.size, MAX_OUTPUT_BYTES)), StandardCharsets.UTF_8)
    }

    private fun CompletableFuture<String>.getSafely(): String =
        try {
            get(1, TimeUnit.SECONDS)
        } catch (_: Exception) {
            ""
        }

    private companion object {
        const val MAX_OUTPUT_BYTES = 16 * 1024
    }
}
