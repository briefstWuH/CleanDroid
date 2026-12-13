package de.cleandroid.pro.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import de.cleandroid.pro.BuildConfig
import de.cleandroid.pro.domain.model.ShizukuConnectionState
import de.cleandroid.pro.domain.safety.ShellCommandValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider
import kotlin.coroutines.resume

data class ShizukuExecutionResult(
    val success: Boolean,
    val exitCode: Int,
    val output: String,
    val requiresNativeFallback: Boolean,
    val serviceUnavailable: Boolean = false
)

/**
 * Manages Shizuku lifecycle, permission state, UserService binding, and safe allowlisted execution.
 * Gracefully degrades to native Android dialogs whenever Shizuku is unavailable or incompatible.
 */
class ShizukuBridge(private val context: Context) {

    companion object {
        const val SHIZUKU_PERMISSION_REQUEST_CODE = 1801
        private const val SHIZUKU_MANAGER_PKG = "moe.shizuku.privileged.api"
        private const val BIND_TIMEOUT_MS = 5_000L
        private const val IPC_CALL_TIMEOUT_MS = 8_000L
        private const val TRIM_CACHES_IPC_TIMEOUT_MS = 95_000L
    }

    private val _connectionState = MutableStateFlow(ShizukuConnectionState.BINDER_NOT_RUNNING)
    val connectionState: StateFlow<ShizukuConnectionState> = _connectionState.asStateFlow()

    private val bindMutex = Mutex()

    @Volatile
    private var boundService: ICleanDroidShellService? = null

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshConnectionState()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        boundService = null
        refreshConnectionState()
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
            if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
                refreshConnectionState()
            }
        }

    fun registerListeners() {
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)
        refreshConnectionState()
    }

    fun unregisterListeners() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionResultListener)
    }

    fun isShizukuAppInstalled(): Boolean {
        return try {
            context.packageManager.getPackageInfo(SHIZUKU_MANAGER_PKG, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    @Volatile
    private var lastBinderRequestMs: Long = 0L

    fun refreshConnectionState(): ShizukuConnectionState {
        val installed = isShizukuAppInstalled()
        if (installed && !Shizuku.pingBinder()) {
            val now = System.currentTimeMillis()
            if (now - lastBinderRequestMs > 3_000L) {
                lastBinderRequestMs = now
                runCatching { ShizukuProvider.requestBinderForNonProviderProcess(context) }
            }
        }
        val state = when {
            !installed -> ShizukuConnectionState.NOT_INSTALLED
            !Shizuku.pingBinder() -> ShizukuConnectionState.BINDER_NOT_RUNNING
            Shizuku.isPreV11() -> ShizukuConnectionState.UNSUPPORTED_VERSION
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED ->
                ShizukuConnectionState.PERMISSION_REQUIRED
            else -> ShizukuConnectionState.CONNECTED_READY
        }
        _connectionState.value = state
        return state
    }

    fun requestPermission() {
        if (Shizuku.pingBinder() && !Shizuku.isPreV11()) {
            Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
        }
    }

    suspend fun clearPackageCacheOnly(
        packageName: String,
        excludedPackages: Set<String>,
        managedProfilePackages: Set<String>
    ): ShizukuExecutionResult = withContext(Dispatchers.IO) {
        val validation = ShellCommandValidator.validatePackageForCacheClear(
            packageName = packageName,
            excludedPackages = excludedPackages,
            managedProfilePackages = managedProfilePackages
        )
        if (validation is ShellCommandValidator.ValidationResult.Denied) {
            return@withContext ShizukuExecutionResult(
                success = false,
                exitCode = 126,
                output = validation.reason,
                requiresNativeFallback = false
            )
        }

        val service = ensureBoundService()
            ?: return@withContext ShizukuExecutionResult(
                success = false,
                exitCode = -1,
                output = "Shizuku UserService nicht erreichbar – Fallback auf native Android-Dialoge.",
                requiresNativeFallback = true,
                serviceUnavailable = true
            )

        val rawResponse = runIpcWithTimeout(IPC_CALL_TIMEOUT_MS) {
            try {
                service.clearAppCacheOnly(packageName)
            } catch (e: Exception) {
                boundService = null
                "EXIT:-1|BINDER_ERROR:${e.message}"
            }
        } ?: run {
            boundService = null
            return@withContext ShizukuExecutionResult(
                success = false,
                exitCode = 124,
                output = "Zeitüberschreitung (8s) bei $packageName – übersprungen.",
                requiresNativeFallback = true
            )
        }

        parseServiceResponse(rawResponse)
    }

    suspend fun trimSystemCaches(targetBytes: Long): ShizukuExecutionResult = withContext(Dispatchers.IO) {
        val validation = ShellCommandValidator.validateTrimCaches(targetBytes)
        if (validation is ShellCommandValidator.ValidationResult.Denied) {
            return@withContext ShizukuExecutionResult(
                success = false,
                exitCode = 126,
                output = validation.reason,
                requiresNativeFallback = false
            )
        }

        val service = ensureBoundService()
            ?: return@withContext ShizukuExecutionResult(
                success = false,
                exitCode = -1,
                output = "Shizuku UserService nicht erreichbar.",
                requiresNativeFallback = true,
                serviceUnavailable = true
            )

        val rawResponse = runIpcWithTimeout(TRIM_CACHES_IPC_TIMEOUT_MS) {
            try {
                service.trimSystemCaches(targetBytes)
            } catch (e: Exception) {
                boundService = null
                "EXIT:-1|BINDER_ERROR:${e.message}"
            }
        } ?: run {
            boundService = null
            return@withContext ShizukuExecutionResult(
                success = false,
                exitCode = 124,
                output = "Zeitüberschreitung (95s) bei System-Cache-Trimming.",
                requiresNativeFallback = true
            )
        }

        parseServiceResponse(rawResponse)
    }

    suspend fun runDiagnosticProbe(): ShizukuExecutionResult = withContext(Dispatchers.IO) {
        val service = ensureBoundService()
            ?: return@withContext ShizukuExecutionResult(
                success = false,
                exitCode = -1,
                output = "Shizuku UserService nicht verbunden.",
                requiresNativeFallback = true,
                serviceUnavailable = true
            )
        val raw = runIpcWithTimeout(8_000L) {
            try {
                service.runDiagnosticProbe()
            } catch (e: Exception) {
                "EXIT:1|${e.message}"
            }
        } ?: "EXIT:124|TIMEOUT:Diagnose-Probe überschritt Zeitlimit"
        parseServiceResponse(raw)
    }

    private suspend fun runIpcWithTimeout(timeoutMs: Long, block: () -> String): String? {
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val worker = Thread {
                    val result = try {
                        block()
                    } catch (e: Exception) {
                        "EXIT:-1|BINDER_ERROR:${e.message}"
                    }
                    if (cont.isActive) {
                        cont.resume(result)
                    }
                }.apply {
                    isDaemon = true
                    name = "shizuku-ipc-call"
                    start()
                }
                cont.invokeOnCancellation {
                    worker.interrupt()
                }
            }
        }
    }

    @Volatile
    var lastBindDebugInfo: String = "Noch nicht gebunden"
        private set

    private suspend fun ensureBoundService(): ICleanDroidShellService? = bindMutex.withLock {
        val state = refreshConnectionState()
        if (state != ShizukuConnectionState.CONNECTED_READY) {
            boundService = null
            lastBindDebugInfo = "Abbruch: Shizuku-Status=$state"
            return@withLock null
        }
        boundService?.takeIf { it.asBinder().isBinderAlive }?.let {
            lastBindDebugInfo = "UserService wiederverwendet (v${BuildConfig.VERSION_CODE}, binderAlive=true)"
            return@withLock it
        }

        val bindStartMs = System.currentTimeMillis()
        val userServiceArgs = Shizuku.UserServiceArgs(
            ComponentName(context.packageName, CleanDroidShizukuUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shizuku_cache_worker")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)

        val result = withTimeoutOrNull(BIND_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                val connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                        val stub = service?.let { ICleanDroidShellService.Stub.asInterface(it) }
                        boundService = stub
                        if (cont.isActive) cont.resume(stub)
                    }

                    override fun onServiceDisconnected(name: ComponentName?) {
                        boundService = null
                    }
                }
                try {
                    Shizuku.bindUserService(userServiceArgs, connection)
                } catch (e: Exception) {
                    lastBindDebugInfo = "bindUserService Exception: ${e.javaClass.simpleName}: ${e.message}"
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
        val elapsedMs = System.currentTimeMillis() - bindStartMs
        lastBindDebugInfo = if (result != null) {
            "UserService neu gebunden in ${elapsedMs}ms (v${BuildConfig.VERSION_CODE}, shizukuUid=${runCatching { Shizuku.getUid() }.getOrDefault(-1)}, shizukuVer=${runCatching { Shizuku.getVersion() }.getOrDefault(-1)})"
        } else {
            "UserService Bind-Timeout nach ${elapsedMs}ms (v${BuildConfig.VERSION_CODE})"
        }
        return@withLock result
    }

    private fun parseServiceResponse(raw: String): ShizukuExecutionResult {
        val parts = raw.split("|", limit = 2)
        val exitCode = parts.firstOrNull()?.removePrefix("EXIT:")?.toIntOrNull() ?: 1
        val output = parts.getOrNull(1).orEmpty()
        val unsupportedFlag = output.contains("Unknown option", ignoreCase = true) ||
            output.contains("IllegalArgumentException", ignoreCase = true) ||
            output.contains("SecurityException", ignoreCase = true)
        return ShizukuExecutionResult(
            success = exitCode == 0 && !unsupportedFlag,
            exitCode = exitCode,
            output = output.ifBlank { if (exitCode == 0) "Success" else "Exit $exitCode" },
            requiresNativeFallback = exitCode != 0 || unsupportedFlag,
            serviceUnavailable = exitCode == -1 && output.startsWith("BINDER_ERROR:")
        )
    }
}
