package dev.kryvanta.olyvexis.shizuku

import android.util.Log
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal object ProcessRunner {
    private const val TAG = "Olyvexis/Process"

    fun run(
        command: Array<String>,
        timeoutMs: Long,
        threadPrefix: String,
        errorFallback: String = "Execution failed",
    ): ShellResult = try {
        val process = ProcessBuilder(*command).start()
        process.outputStream.close()
        var stdout = ""
        var stderr = ""
        val outReader = thread(name = "$threadPrefix-out") {
            stdout = runCatching { process.inputStream.bufferedReader().use { it.readText() } }.getOrDefault("")
        }
        val errReader = thread(name = "$threadPrefix-err") {
            stderr = runCatching { process.errorStream.bufferedReader().use { it.readText() } }.getOrDefault("")
        }
        val bounded = timeoutMs.coerceIn(500L, 60_000L)
        if (process.waitFor(bounded, TimeUnit.MILLISECONDS)) {
            outReader.join()
            errReader.join()
            ShellResult(process.exitValue(), stdout.trimEnd(), stderr.trimEnd())
        } else {
            process.destroyForcibly()
            outReader.join(500)
            errReader.join(500)
            ShellResult(ShellResult.EXIT_TIMEOUT, stdout.trimEnd(), "Timed out after $bounded ms")
        }
    } catch (e: Exception) {
        Log.w(TAG, "Command failed", e)
        ShellResult(ShellResult.EXIT_ERROR, "", e.message ?: errorFallback)
    }
}
