package de.cleandroid.pro.shizuku

import android.content.Context
import android.os.Build
import androidx.annotation.Keep
import de.cleandroid.pro.domain.safety.ShellCommandValidator
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's privileged shell process (UID 2000) via Shizuku.bindUserService().
 * Avoids deprecated hidden APIs, re-validates every request server-side against ShellCommandValidator,
 * and enforces a strict per-command timeout so no single package can ever freeze the queue.
 */
@Keep
class CleanDroidShizukuUserService : ICleanDroidShellService.Stub {

    @Keep
    constructor() : super()

    @Keep
    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context) : super()

    companion object {
        private const val COMMAND_TIMEOUT_SECONDS = 12L
    }

    override fun clearAppCacheOnly(packageName: String?): String {
        val pkg = packageName.orEmpty()
        val validation = ShellCommandValidator.validatePackageForCacheClear(pkg)
        if (validation is ShellCommandValidator.ValidationResult.Denied) {
            return "EXIT:126|DENIED:${validation.reason}"
        }
        val argv = (validation as ShellCommandValidator.ValidationResult.Allowed).argv
        return executeAllowlistedProcess(argv)
    }

    override fun trimSystemCaches(targetBytes: Long): String {
        val validation = ShellCommandValidator.validateTrimCaches(targetBytes)
        if (validation is ShellCommandValidator.ValidationResult.Denied) {
            return "EXIT:126|DENIED:${validation.reason}"
        }
        val argv = (validation as ShellCommandValidator.ValidationResult.Allowed).argv
        return executeAllowlistedProcess(argv)
    }

    override fun runDiagnosticProbe(): String {
        val sdkInt = Build.VERSION.SDK_INT
        val release = Build.VERSION.RELEASE ?: "unknown"
        // Read-only probe checking pm clear help text for `--cache-only` availability on this Android build
        val helpOutput = executeAllowlistedProcess(listOf("pm", "clear"))
        val supportsCacheOnly = helpOutput.contains("--cache-only", ignoreCase = true) || sdkInt >= 34
        return "EXIT:0|SDK=$sdkInt;RELEASE=$release;UID=${android.os.Process.myUid()};CACHE_ONLY_FLAG=$supportsCacheOnly"
    }

    override fun destroy() {
        exitProcess(0)
    }

    private fun executeAllowlistedProcess(argv: List<String>): String {
        return try {
            val process = ProcessBuilder(argv)
                .redirectErrorStream(true)
                .start()
            // Never allow child commands (pm/cmd) to block waiting for stdin
            runCatching { process.outputStream.close() }

            val outputBuilder = StringBuilder()
            val readerThread = Thread {
                runCatching {
                    BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                        val buffer = CharArray(2048)
                        while (true) {
                            val read = reader.read(buffer)
                            if (read <= 0) break
                            outputBuilder.append(buffer, 0, read)
                        }
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }

            val finished = process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                readerThread.join(500L)
                return "EXIT:124|TIMEOUT:Befehl nach ${COMMAND_TIMEOUT_SECONDS}s abgebrochen"
            }

            readerThread.join(1_000L)
            val exitCode = process.exitValue()
            "EXIT:$exitCode|${outputBuilder.toString().trim()}"
        } catch (e: Exception) {
            "EXIT:1|EXCEPTION:${e.javaClass.simpleName}:${e.message}"
        }
    }
}
