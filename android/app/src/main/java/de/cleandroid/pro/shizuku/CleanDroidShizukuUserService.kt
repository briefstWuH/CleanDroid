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
        private const val PER_APP_TIMEOUT_SECONDS = 20L
        private const val TRIM_CACHES_TIMEOUT_SECONDS = 90L
        private const val PROBE_TIMEOUT_SECONDS = 5L
    }

    override fun clearAppCacheOnly(packageName: String?): String {
        val pkg = packageName.orEmpty()
        val validation = ShellCommandValidator.validatePackageForCacheClear(pkg)
        if (validation is ShellCommandValidator.ValidationResult.Denied) {
            return "EXIT:126|DENIED:${validation.reason}"
        }
        val argv = (validation as ShellCommandValidator.ValidationResult.Allowed).argv
        return executeAllowlistedProcess(toDirectCmdArgv(argv), PER_APP_TIMEOUT_SECONDS)
    }

    override fun trimSystemCaches(targetBytes: Long): String {
        val validation = ShellCommandValidator.validateTrimCaches(targetBytes)
        if (validation is ShellCommandValidator.ValidationResult.Denied) {
            return "EXIT:126|DENIED:${validation.reason}"
        }
        val argv = (validation as ShellCommandValidator.ValidationResult.Allowed).argv
        return executeAllowlistedProcess(toDirectCmdArgv(argv), TRIM_CACHES_TIMEOUT_SECONDS)
    }

    override fun runDiagnosticProbe(): String {
        val sdkInt = Build.VERSION.SDK_INT
        val release = Build.VERSION.RELEASE ?: "unknown"
        val uid = android.os.Process.myUid()
        val pid = android.os.Process.myPid()
        val cmdExists = java.io.File("/system/bin/cmd").canExecute()
        val pmExists = java.io.File("/system/bin/pm").canExecute()
        val devNullExists = java.io.File("/dev/null").exists()

        val startMs = System.currentTimeMillis()
        val pathProbe = executeAllowlistedProcess(
            listOf("/system/bin/cmd", "package", "path", "de.cleandroid.pro"),
            PROBE_TIMEOUT_SECONDS
        )
        val probeMs = System.currentTimeMillis() - startMs

        val helpOutput = executeAllowlistedProcess(
            listOf("/system/bin/cmd", "package", "help"),
            PROBE_TIMEOUT_SECONDS
        )
        val supportsCacheOnly = helpOutput.contains("--cache-only", ignoreCase = true) || sdkInt >= 34
        return "EXIT:0|SDK=$sdkInt;REL=$release;UID=$uid;PID=$pid;cmd=$cmdExists;pm=$pmExists;devNull=$devNullExists;CACHE_ONLY_FLAG=$supportsCacheOnly;pathProbeMs=$probeMs;pathOut=${pathProbe.take(120)}"
    }

    override fun destroy() {
        exitProcess(0)
    }

    /**
     * Translates allowlisted `pm <args...>` directly to `/system/bin/cmd package <args...>`
     * to avoid spawning an extra `/system/bin/sh` wrapper process inside Shizuku's UserService.
     */
    private fun toDirectCmdArgv(pmArgv: List<String>): List<String> {
        return if (pmArgv.firstOrNull() == "pm") {
            listOf("/system/bin/cmd", "package") + pmArgv.drop(1)
        } else {
            pmArgv
        }
    }

    private fun executeAllowlistedProcess(argv: List<String>, timeoutSeconds: Long): String {
        val startMs = System.currentTimeMillis()
        val uid = android.os.Process.myUid()
        val pid = android.os.Process.myPid()
        val cmdText = argv.joinToString(" ")
        return try {
            val builder = ProcessBuilder(argv)
                .redirectErrorStream(true)
            val devNull = java.io.File("/dev/null")
            if (devNull.exists()) {
                builder.redirectInput(ProcessBuilder.Redirect.from(devNull))
            }
            val process = builder.start()
            if (!devNull.exists()) {
                runCatching { process.outputStream.close() }
            }

            val outputBuilder = StringBuilder()
            val readerThread = Thread {
                runCatching {
                    BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                        val buffer = CharArray(2048)
                        while (true) {
                            val read = reader.read(buffer)
                            if (read <= 0) break
                            synchronized(outputBuilder) {
                                outputBuilder.append(buffer, 0, read)
                            }
                        }
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }

            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            val elapsedMs = System.currentTimeMillis() - startMs
            if (!finished) {
                process.destroyForcibly()
                readerThread.join(400L)
                val partial = synchronized(outputBuilder) { outputBuilder.toString().trim() }
                val partialInfo = if (partial.isNotEmpty()) " out='$partial'" else " out=<leer>"
                return "EXIT:124|TIMEOUT(${timeoutSeconds}s/${elapsedMs}ms uid=$uid pid=$pid cmd='$cmdText'$partialInfo)"
            }

            readerThread.join(1_000L)
            val exitCode = process.exitValue()
            val out = synchronized(outputBuilder) { outputBuilder.toString().trim() }
            val safeOut = out.ifBlank { "<leer>" }
            "EXIT:$exitCode|ok=${exitCode == 0} rc=$exitCode (${elapsedMs}ms uid=$uid pid=$pid) cmd='$cmdText' out='$safeOut'"
        } catch (e: Exception) {
            val elapsedMs = System.currentTimeMillis() - startMs
            "EXIT:1|EXCEPTION(${elapsedMs}ms uid=$uid pid=$pid cmd='$cmdText'):${e.javaClass.simpleName}:${e.message}"
        }
    }
}
