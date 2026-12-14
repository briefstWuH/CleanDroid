package de.cleandroid.pro.ui.viewmodel

import android.os.Environment
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import de.cleandroid.pro.CleanDroidApplication
import de.cleandroid.pro.accessibility.AccessibilityCacheQueue
import de.cleandroid.pro.accessibility.AccessibilityCleanState
import de.cleandroid.pro.accessibility.AccessibilityCleanTarget
import de.cleandroid.pro.data.local.CleanDroidSettings
import de.cleandroid.pro.data.local.CleaningHistoryEntity
import de.cleandroid.pro.data.local.ExclusionRuleEntity
import de.cleandroid.pro.domain.cleaner.CacheCleanerGateway
import de.cleandroid.pro.domain.cleaner.CleaningOrchestrator
import de.cleandroid.pro.domain.cleaner.StorageMeter
import de.cleandroid.pro.domain.model.CleaningExecutionReport
import de.cleandroid.pro.domain.model.DiagnosticCheck
import de.cleandroid.pro.domain.model.DryRunPlan
import de.cleandroid.pro.domain.model.FullScanResult
import de.cleandroid.pro.domain.model.ScheduleFrequency
import de.cleandroid.pro.domain.model.ShizukuConnectionState
import de.cleandroid.pro.domain.scanner.ScanProgress
import de.cleandroid.pro.util.PermissionHelper
import de.cleandroid.pro.worker.ScheduledCleanWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CleanDroidUiState(
    val isScanning: Boolean = false,
    val scanProgress: ScanProgress = ScanProgress("Bereit für Speicheranalyse", 0f),
    val scanResult: FullScanResult? = null,
    val pendingDryRunPlan: DryRunPlan? = null,
    val isCleaning: Boolean = false,
    val cleaningStatusText: String = "",
    val cleaningProgressFraction: Float = 0f,
    val cleaningCompletedCount: Int = 0,
    val cleaningTotalCount: Int = 0,
    val cleaningSucceededCount: Int = 0,
    val cleaningFailedCount: Int = 0,
    val cleaningElapsedSeconds: Int = 0,
    val cleaningLiveFreedBytes: Long = 0L,
    val cleaningLastDetail: String = "",
    val cleaningDebugLogs: List<String> = emptyList(),
    val selectedManualFilePaths: Set<String> = emptySet(),
    val pendingManualDeletePaths: List<String>? = null,
    val selectedAppPackages: Set<String> = emptySet(),
    val pendingGlobalTrimConfirm: Boolean = false,
    val isAccessibilityEnabled: Boolean = false,
    val pendingAccessibilityTargets: List<AccessibilityCleanTarget>? = null,
    val lastReport: CleaningExecutionReport? = null,
    val diagnosticChecks: List<DiagnosticCheck> = emptyList(),
    val isRunningDiagnostics: Boolean = false,
    val statusMessage: String? = null
)

class CleanDroidViewModel(
    private val app: CleanDroidApplication
) : ViewModel() {

    private val _uiState = MutableStateFlow(CleanDroidUiState())
    val uiState: StateFlow<CleanDroidUiState> = _uiState.asStateFlow()

    private var cleaningJob: Job? = null
    private var scanJob: Job? = null
    private var appRefreshJob: Job? = null

    val shizukuState: StateFlow<ShizukuConnectionState> = app.shizukuBridge.connectionState
    val accessibilityState: StateFlow<AccessibilityCleanState> = AccessibilityCacheQueue.state

    val history: StateFlow<List<CleaningHistoryEntity>> = app.database.historyDao()
        .observeAllHistory()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val totalFreedBytes: StateFlow<Long> = app.database.historyDao()
        .observeTotalFreedBytes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val exclusions: StateFlow<List<ExclusionRuleEntity>> = app.database.exclusionDao()
        .observeAllRules()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<CleanDroidSettings> = app.settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CleanDroidSettings())

    private val orchestrator = CleaningOrchestrator(
        cacheGateway = object : CacheCleanerGateway {
            override fun currentShizukuState(): ShizukuConnectionState = app.shizukuBridge.refreshConnectionState()
            override suspend fun clearAppCacheOnly(
                packageName: String,
                excludedPackages: Set<String>,
                managedProfilePackages: Set<String>
            ): Pair<Boolean, String> {
                val res = app.shizukuBridge.clearPackageCacheOnly(packageName, excludedPackages, managedProfilePackages)
                return res.success to res.output
            }

            override suspend fun trimSystemCaches(targetBytes: Long): Pair<Boolean, String> {
                val res = app.shizukuBridge.trimSystemCaches(targetBytes)
                return res.success to res.output
            }
        },
        storageMeter = object : StorageMeter {
            override fun availableBytes(): Long = app.scannerEngine.measureAvailableDataBytes()
        },
        allowedStorageRoot = Environment.getExternalStorageDirectory()
    )

    init {
        startFullScan()
        runDiagnostics()
        viewModelScope.launch {
            shizukuState.drop(1).collect {
                runDiagnostics()
            }
        }
        viewModelScope.launch {
            accessibilityState.collect { accState ->
                if (accState.lastFinishedReport != null) {
                    val report = AccessibilityCacheQueue.consumeFinishedReport() ?: return@collect
                    val freedMb = report.measuredFreedBytes / (1024.0 * 1024.0)
                    val freedLabel = if (freedMb >= 1024.0) {
                        String.format(java.util.Locale.GERMANY, "%.2f GB", freedMb / 1024.0)
                    } else {
                        String.format(java.util.Locale.GERMANY, "%.1f MB", freedMb)
                    }
                    val prefix = if (report.cancelled) "Auto-Cache abgebrochen" else "Auto-Cache abgeschlossen"
                    val summary = "$prefix: ${report.cleanedCount} geleert, ${report.alreadyEmptyCount} bereits leer, ${report.skippedCount} übersprungen · Real freigegeben: $freedLabel"

                    report.logs.forEach { appendDebugLog("AUTO-CACHE: $it") }
                    appendDebugLog("AUTO-CACHE ENDE: $summary")

                    app.database.historyDao().insert(
                        CleaningHistoryEntity(
                            timestampMillis = report.finishedAtMillis,
                            triggerSource = "ACCESSIBILITY_AUTO",
                            measuredFreedBytes = report.measuredFreedBytes,
                            estimatedFreedBytes = report.estimatedFreedBytes,
                            itemsCleanedCount = report.cleanedCount,
                            shizukuUsed = false,
                            dryRunVerified = true,
                            summary = summary
                        )
                    )

                    if (settings.value.notificationsEnabled && PermissionHelper.hasNotificationPermission(app)) {
                        ScheduledCleanWorker.postCompletionNotification(app, report.measuredFreedBytes, report.cleanedCount)
                    }

                    _uiState.update {
                        it.copy(
                            selectedAppPackages = emptySet(),
                            statusMessage = summary
                        )
                    }
                    // Refresh app caches quickly, then once more after installd finishes flushing StorageStatsManager
                    refreshAppCachesFast(delayMs = 450L, followUpDelayMs = 1_600L)
                }
            }
        }
    }

    private fun timestamped(line: String): String {
        val ts = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())
        return "[$ts] $line"
    }

    private fun appendDebugLog(line: String) {
        val entry = timestamped(line)
        _uiState.update { state ->
            state.copy(cleaningDebugLogs = (state.cleaningDebugLogs + entry).takeLast(120))
        }
    }

    fun buildFullDebugReport(): String {
        val state = _uiState.value
        val sb = StringBuilder()
        sb.appendLine("=== CleanDroid Pro Debug Report ===")
        sb.appendLine("App: v${de.cleandroid.pro.BuildConfig.VERSION_NAME} (code=${de.cleandroid.pro.BuildConfig.VERSION_CODE}, debug=${de.cleandroid.pro.BuildConfig.DEBUG})")
        sb.appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})")
        sb.appendLine("Shizuku: ${shizukuState.value.name} · Bind: ${app.shizukuBridge.lastBindDebugInfo}")
        sb.appendLine("Bedienungshilfe: enabled=${state.isAccessibilityEnabled} · connected=${accessibilityState.value.isServiceConnected} · running=${accessibilityState.value.isRunning}")
        sb.appendLine("Status: isCleaning=${state.isCleaning} · ${state.cleaningCompletedCount}/${state.cleaningTotalCount} · OK=${state.cleaningSucceededCount} · Fail/Fallback=${state.cleaningFailedCount}")
        if (!state.statusMessage.isNullOrBlank()) {
            sb.appendLine("Ergebnis: ${state.statusMessage}")
        }
        sb.appendLine()
        sb.appendLine("--- Diagnose ---")
        state.diagnosticChecks.forEach { chk ->
            sb.appendLine("[${if (chk.passed) "OK" else "FAIL"}] ${chk.title}: ${chk.detail}")
        }
        sb.appendLine()
        sb.appendLine("--- Live-Protokoll (${state.cleaningDebugLogs.size} Zeilen) ---")
        state.cleaningDebugLogs.forEach { sb.appendLine(it) }
        state.lastReport?.logs?.take(40)?.let { reportLogs ->
            if (reportLogs.isNotEmpty()) {
                sb.appendLine()
                sb.appendLine("--- Orchestrator-Log (Top 40) ---")
                reportLogs.forEach { sb.appendLine(it) }
            }
        }
        return sb.toString()
    }

    fun startFullScan(forceRestart: Boolean = false) {
        if (_uiState.value.isScanning && !forceRestart) return
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isScanning = true,
                    scanProgress = ScanProgress("Starte Speicheranalyse…", 0.02f)
                )
            }
            val currentExclusions = app.database.exclusionDao().getAllRulesSnapshot()
            val excludedPkgs = currentExclusions.filter { it.ruleType == "PACKAGE" }.map { it.targetValue }.toSet()
            val excludedPaths = currentExclusions.filter { it.ruleType == "PATH" }.map { it.targetValue }.toSet()
            val currentSettings = app.settingsRepository.currentSettings()

            val result = app.scannerEngine.runFullScan(
                excludedPackages = excludedPkgs,
                excludedPaths = excludedPaths,
                largeFileThresholdBytes = currentSettings.largeFileThresholdMb * 1024L * 1024L,
                oldApkDaysThreshold = currentSettings.oldApkDaysThreshold,
                excludeWorkProfile = currentSettings.excludeWorkProfileByDefault,
                onProgress = { progress ->
                    _uiState.update { it.copy(scanProgress = progress) }
                }
            )
            _uiState.update {
                it.copy(
                    isScanning = false,
                    scanResult = result,
                    selectedManualFilePaths = emptySet(),
                    pendingManualDeletePaths = null,
                    selectedAppPackages = emptySet()
                )
            }
        }
    }

    /**
     * Fast refresh of per-app cache sizes via StorageStatsManager (e.g. after returning from
     * Android App-Info dialog or completing Auto-Cache), without re-scanning all external files.
     */
    fun refreshAppCachesFast(delayMs: Long = 0L, followUpDelayMs: Long = 0L) {
        if (_uiState.value.isScanning || _uiState.value.isCleaning) return
        val existing = _uiState.value.scanResult ?: run {
            startFullScan()
            return
        }
        appRefreshJob?.cancel()
        appRefreshJob = viewModelScope.launch {
            if (delayMs > 0L) {
                kotlinx.coroutines.delay(delayMs)
            }
            suspend fun runPass(base: FullScanResult): FullScanResult {
                val rules = app.database.exclusionDao().getAllRulesSnapshot()
                val excludedPkgs = rules.filter { it.ruleType == "PACKAGE" }.map { it.targetValue }.toSet()
                val currentSettings = app.settingsRepository.currentSettings()
                return app.scannerEngine.refreshAppCachesOnly(
                    previous = base,
                    excludedPackages = excludedPkgs,
                    excludeWorkProfile = currentSettings.excludeWorkProfileByDefault
                )
            }

            val updatedFirst = runPass(existing)
            _uiState.update { it.copy(scanResult = updatedFirst) }

            if (followUpDelayMs > 0L) {
                kotlinx.coroutines.delay(followUpDelayMs)
                val latest = _uiState.value.scanResult ?: updatedFirst
                val updatedSecond = runPass(latest)
                _uiState.update { it.copy(scanResult = updatedSecond) }
            }
        }
    }

    fun prepareSafeOneClickDryRun() {
        val scan = _uiState.value.scanResult ?: return
        viewModelScope.launch {
            val rules = app.database.exclusionDao().getAllRulesSnapshot()
            val excludedPkgs = rules.filter { it.ruleType == "PACKAGE" }.map { it.targetValue }.toSet()
            val excludedPaths = rules.filter { it.ruleType == "PATH" }.map { it.targetValue }.toSet()

            val plan = orchestrator.buildSafeDryRunPlan(
                apps = scan.apps,
                files = scan.files,
                excludedPackages = excludedPkgs,
                excludedPaths = excludedPaths,
                includeAppCaches = true
            )
            _uiState.update { it.copy(pendingDryRunPlan = plan) }
        }
    }

    fun dismissDryRun() {
        _uiState.update { it.copy(pendingDryRunPlan = null) }
    }

    fun cancelCleaning() {
        cleaningJob?.cancel()
        cleaningJob = null
        appendDebugLog("Abbruch durch Benutzer angefordert (OK=${_uiState.value.cleaningSucceededCount}, Fail=${_uiState.value.cleaningFailedCount})")
        _uiState.update {
            it.copy(
                isCleaning = false,
                statusMessage = "Bereinigung durch Benutzer abgebrochen (${it.cleaningSucceededCount} bereits bereinigt)."
            )
        }
        startFullScan()
    }

    fun confirmAndExecuteDryRun() {
        val plan = _uiState.value.pendingDryRunPlan ?: return
        val scan = _uiState.value.scanResult ?: return
        cleaningJob?.cancel()
        cleaningJob = viewModelScope.launch {
            val rules = app.database.exclusionDao().getAllRulesSnapshot()
            val excludedPkgs = rules.filter { it.ruleType == "PACKAGE" }.map { it.targetValue }.toSet()
            val excludedPaths = rules.filter { it.ruleType == "PATH" }.map { it.targetValue }.toSet()
            val managedPkgs = scan.apps.filter { it.isWorkProfileOrManaged }.map { it.packageName }.toSet()

            val beforeAvailableSnapshot = app.scannerEngine.measureAvailableDataBytes()
            val cleanStartMs = System.currentTimeMillis()
            val headerLogs = listOf(
                timestamped("START v${de.cleandroid.pro.BuildConfig.VERSION_NAME}(code=${de.cleandroid.pro.BuildConfig.VERSION_CODE}) · Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})"),
                timestamped("Plan: ${plan.actions.size} Aktionen, ${plan.skippedItems.size} geschützt · Shizuku=${shizukuState.value.name} · Excl=${excludedPkgs.size} · Work=${managedPkgs.size} · FreeBefore=${beforeAvailableSnapshot / (1024 * 1024)} MB"),
                timestamped("Shizuku-Bind: ${app.shizukuBridge.lastBindDebugInfo}")
            )

            _uiState.update {
                it.copy(
                    pendingDryRunPlan = null,
                    isCleaning = true,
                    cleaningProgressFraction = 0f,
                    cleaningCompletedCount = 0,
                    cleaningTotalCount = plan.actions.size,
                    cleaningSucceededCount = 0,
                    cleaningFailedCount = 0,
                    cleaningElapsedSeconds = 0,
                    cleaningLiveFreedBytes = 0L,
                    cleaningStatusText = "Verbinde Shizuku UserService…",
                    cleaningLastDetail = "Starte Dry-Run-Ausführung (${plan.actions.size} Elemente)…",
                    cleaningDebugLogs = headerLogs,
                    statusMessage = null
                )
            }

            val tickerJob = launch {
                while (true) {
                    kotlinx.coroutines.delay(1_000L)
                    val elapsedSec = ((System.currentTimeMillis() - cleanStartMs) / 1000L).toInt()
                    val liveFreed = (app.scannerEngine.measureAvailableDataBytes() - beforeAvailableSnapshot).coerceAtLeast(0L)
                    _uiState.update { state ->
                        if (!state.isCleaning) state else state.copy(
                            cleaningElapsedSeconds = elapsedSec,
                            cleaningLiveFreedBytes = liveFreed
                        )
                    }
                }
            }

            try {
                var lastLoggedDetail = ""
                val report = orchestrator.executeReviewedPlan(
                    plan = plan.copy(dryRunReviewed = true),
                    excludedPackages = excludedPkgs,
                    excludedPaths = excludedPaths,
                    managedProfilePackages = managedPkgs,
                    onDetailedProgress = { update ->
                        val fraction = if (update.total > 0) {
                            (update.completed.toFloat() / update.total.toFloat()).coerceIn(0f, 1f)
                        } else 1f
                        val liveFreedNow = (app.scannerEngine.measureAvailableDataBytes() - beforeAvailableSnapshot).coerceAtLeast(0L)
                        val liveFreedMb = liveFreedNow / (1024L * 1024L)
                        val newLogLine = when {
                            !update.debugEntry.isNullOrBlank() -> timestamped("${update.debugEntry} [StatFs +${liveFreedMb} MB]")
                            update.lastDetail.isNotBlank() && update.lastDetail != lastLoggedDetail -> {
                                lastLoggedDetail = update.lastDetail
                                timestamped("[${update.completed}/${update.total}] ${update.lastDetail} [StatFs +${liveFreedMb} MB]")
                            }
                            else -> null
                        }
                        _uiState.update { state ->
                            state.copy(
                                cleaningProgressFraction = fraction,
                                cleaningCompletedCount = update.completed,
                                cleaningTotalCount = update.total,
                                cleaningSucceededCount = update.succeeded,
                                cleaningFailedCount = update.failed,
                                cleaningLiveFreedBytes = liveFreedNow,
                                cleaningStatusText = "Bereinige (${update.completed}/${update.total}): ${update.currentLabel}",
                                cleaningLastDetail = update.lastDetail,
                                cleaningDebugLogs = if (newLogLine != null) {
                                    (state.cleaningDebugLogs + newLogLine).takeLast(120)
                                } else {
                                    state.cleaningDebugLogs
                                }
                            )
                        }
                    }
                )

                appendDebugLog("ENDE: ${report.summary} (before=${report.availableBeforeBytes}, after=${report.availableAfterBytes})")

                app.database.historyDao().insert(
                    CleaningHistoryEntity(
                        timestampMillis = report.finishedAtMillis,
                        triggerSource = "MANUAL_ONE_CLICK",
                        measuredFreedBytes = report.measuredFreedBytes,
                        estimatedFreedBytes = report.estimatedFreedBytes,
                        itemsCleanedCount = report.succeededCount,
                        shizukuUsed = plan.usesShizuku,
                        dryRunVerified = true,
                        summary = report.summary
                    )
                )

                if (settings.value.notificationsEnabled && PermissionHelper.hasNotificationPermission(app)) {
                    ScheduledCleanWorker.postCompletionNotification(app, report.measuredFreedBytes, report.succeededCount)
                }

                _uiState.update {
                    it.copy(
                        isCleaning = false,
                        cleaningProgressFraction = 1f,
                        cleaningLiveFreedBytes = report.measuredFreedBytes,
                        selectedAppPackages = emptySet(),
                        lastReport = report,
                        statusMessage = report.summary
                    )
                }
                startFullScan()
            } catch (_: CancellationException) {
                _uiState.update { it.copy(isCleaning = false) }
            } catch (e: Exception) {
                appendDebugLog("EXCEPTION: ${e.javaClass.simpleName}: ${e.message}")
                _uiState.update {
                    it.copy(
                        isCleaning = false,
                        statusMessage = "Fehler bei der Bereinigung: ${e.message}"
                    )
                }
            } finally {
                tickerJob.cancel()
            }
        }
    }

    fun toggleManualFileSelection(path: String) {
        _uiState.update { state ->
            val updated = if (path in state.selectedManualFilePaths) {
                state.selectedManualFilePaths - path
            } else {
                state.selectedManualFilePaths + path
            }
            state.copy(selectedManualFilePaths = updated)
        }
    }

    fun selectAllManualFiles(paths: List<String>) {
        _uiState.update { state ->
            state.copy(selectedManualFilePaths = state.selectedManualFilePaths + paths)
        }
    }

    fun clearManualFileSelection() {
        _uiState.update { it.copy(selectedManualFilePaths = emptySet()) }
    }

    fun requestManualDeleteDryRun() {
        val selected = _uiState.value.selectedManualFilePaths.toList()
        if (selected.isEmpty()) return
        _uiState.update { it.copy(pendingManualDeletePaths = selected) }
    }

    fun dismissManualDeleteDialog() {
        _uiState.update { it.copy(pendingManualDeletePaths = null) }
    }

    fun toggleAppSelection(packageName: String) {
        _uiState.update { state ->
            val updated = if (packageName in state.selectedAppPackages) {
                state.selectedAppPackages - packageName
            } else {
                state.selectedAppPackages + packageName
            }
            state.copy(selectedAppPackages = updated)
        }
    }

    fun selectAllApps(packageNames: List<String>) {
        _uiState.update { state ->
            state.copy(selectedAppPackages = packageNames.toSet())
        }
    }

    fun clearAppSelection() {
        _uiState.update { it.copy(selectedAppPackages = emptySet()) }
    }

    fun prepareSelectedAppsCacheDryRun() {
        val scan = _uiState.value.scanResult ?: return
        val selectedPkgs = _uiState.value.selectedAppPackages
        if (selectedPkgs.isEmpty()) return
        viewModelScope.launch {
            val rules = app.database.exclusionDao().getAllRulesSnapshot()
            val excludedPkgs = rules.filter { it.ruleType == "PACKAGE" }.map { it.targetValue }.toSet()
            val excludedPaths = rules.filter { it.ruleType == "PATH" }.map { it.targetValue }.toSet()
            val chosenApps = scan.apps.filter { it.packageName in selectedPkgs && it.cacheBytes > 0L }
            if (chosenApps.isEmpty()) return@launch

            val plan = orchestrator.buildSafeDryRunPlan(
                apps = chosenApps,
                files = emptyList(),
                excludedPackages = excludedPkgs,
                excludedPaths = excludedPaths,
                includeAppCaches = true,
                minCacheBytesOverride = 1L
            )
            _uiState.update { it.copy(pendingDryRunPlan = plan) }
        }
    }

    fun requestAccessibilityCacheDryRun() {
        val scan = _uiState.value.scanResult ?: return
        val selectedPkgs = _uiState.value.selectedAppPackages
        if (selectedPkgs.isEmpty()) return
        val targets = scan.apps
            .filter {
                it.packageName in selectedPkgs &&
                    !it.isExcluded &&
                    !it.isWorkProfileOrManaged &&
                    it.cacheBytes > 0L
            }
            .sortedByDescending { it.cacheBytes }
            .map { AccessibilityCleanTarget(it.packageName, it.appName, it.cacheBytes) }
        if (targets.isEmpty()) return
        val enabled = PermissionHelper.isAccessibilityServiceEnabled(app)
        _uiState.update {
            it.copy(
                isAccessibilityEnabled = enabled,
                pendingAccessibilityTargets = targets
            )
        }
    }

    fun requestAllAppsAccessibilityDryRun() {
        val scan = _uiState.value.scanResult ?: return
        val targets = scan.apps
            .filter { !it.isExcluded && !it.isWorkProfileOrManaged && it.cacheBytes > 0L }
            .sortedByDescending { it.cacheBytes }
            .map { AccessibilityCleanTarget(it.packageName, it.appName, it.cacheBytes) }
        if (targets.isEmpty()) return
        val enabled = PermissionHelper.isAccessibilityServiceEnabled(app)
        _uiState.update {
            it.copy(
                isAccessibilityEnabled = enabled,
                pendingAccessibilityTargets = targets
            )
        }
    }

    fun dismissAccessibilityDryRun() {
        _uiState.update { it.copy(pendingAccessibilityTargets = null) }
    }

    fun confirmAndStartAccessibilityClean() {
        val targets = _uiState.value.pendingAccessibilityTargets.orEmpty()
        if (targets.isEmpty()) return
        val enabled = PermissionHelper.isAccessibilityServiceEnabled(app)
        if (!enabled) {
            _uiState.update {
                it.copy(
                    isAccessibilityEnabled = false,
                    statusMessage = "Bitte aktiviere zuerst die Bedienungshilfe-Automatik für CleanDroid Pro."
                )
            }
            return
        }
        val beforeBytes = app.scannerEngine.measureAvailableDataBytes()
        appendDebugLog("AUTO-CACHE START: ${targets.size} Apps · FreeBefore=${beforeBytes / (1024 * 1024)} MB · serviceConnected=${accessibilityState.value.isServiceConnected}")
        _uiState.update {
            it.copy(
                isAccessibilityEnabled = true,
                pendingAccessibilityTargets = null,
                statusMessage = null
            )
        }
        AccessibilityCacheQueue.startQueue(targets, beforeBytes)
    }

    fun cancelAccessibilityClean() {
        AccessibilityCacheQueue.cancelQueue { app.scannerEngine.measureAvailableDataBytes() }
    }

    fun requestGlobalTrimDryRun() {
        _uiState.update { it.copy(pendingGlobalTrimConfirm = true) }
    }

    fun dismissGlobalTrimDialog() {
        _uiState.update { it.copy(pendingGlobalTrimConfirm = false) }
    }

    fun confirmAndExecuteGlobalTrim() {
        val scan = _uiState.value.scanResult
        val hasManagedWorkProfile = scan?.apps?.any { it.isWorkProfileOrManaged } == true
        if (hasManagedWorkProfile) {
            _uiState.update {
                it.copy(
                    pendingGlobalTrimConfirm = false,
                    statusMessage = "Globales Cache-Trimming blockiert: Arbeitsprofil/Unternehmens-Apps erkannt."
                )
            }
            return
        }

        cleaningJob?.cancel()
        cleaningJob = viewModelScope.launch {
            val beforeSnapshot = app.scannerEngine.measureAvailableDataBytes()
            val startMs = System.currentTimeMillis()
            _uiState.update {
                it.copy(
                    pendingGlobalTrimConfirm = false,
                    isCleaning = true,
                    cleaningProgressFraction = 0f,
                    cleaningCompletedCount = 0,
                    cleaningTotalCount = 1,
                    cleaningSucceededCount = 0,
                    cleaningFailedCount = 0,
                    cleaningElapsedSeconds = 0,
                    cleaningLiveFreedBytes = 0L,
                    cleaningStatusText = "System-Cache-Trimming via Shizuku…",
                    cleaningLastDetail = "Führe cmd package trim-caches aus…",
                    cleaningDebugLogs = listOf(
                        timestamped("GLOBAL TRIM START (manuell bestätigt) · FreeBefore=${beforeSnapshot / (1024 * 1024)} MB")
                    ),
                    statusMessage = null
                )
            }

            val tickerJob = launch {
                while (true) {
                    kotlinx.coroutines.delay(1_000L)
                    val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
                    val liveFreed = (app.scannerEngine.measureAvailableDataBytes() - beforeSnapshot).coerceAtLeast(0L)
                    _uiState.update { s ->
                        if (!s.isCleaning) s else s.copy(
                            cleaningElapsedSeconds = elapsedSec,
                            cleaningLiveFreedBytes = liveFreed
                        )
                    }
                }
            }

            try {
                val res = app.shizukuBridge.trimSystemCaches(500L * 1024L * 1024L * 1024L)
                val afterSnapshot = app.scannerEngine.measureAvailableDataBytes()
                val freedBytes = (afterSnapshot - beforeSnapshot).coerceAtLeast(0L)
                val freedMb = freedBytes / (1024.0 * 1024.0)
                val freedLabel = if (freedMb >= 1024.0) "%.2f GB".format(freedMb / 1024.0) else "%.1f MB".format(freedMb)
                val summary = if (res.success || freedBytes >= 1024L * 1024L) {
                    "System-Cache-Trimming abgeschlossen, real freigegeben: $freedLabel"
                } else {
                    "System-Cache-Trimming fehlgeschlagen (${res.output})"
                }
                appendDebugLog("GLOBAL TRIM ENDE: ok=${res.success} · $summary · out=${res.output}")

                app.database.historyDao().insert(
                    CleaningHistoryEntity(
                        timestampMillis = System.currentTimeMillis(),
                        triggerSource = "SHIZUKU_TRIM_CACHES",
                        measuredFreedBytes = freedBytes,
                        estimatedFreedBytes = freedBytes,
                        itemsCleanedCount = if (res.success) 1 else 0,
                        shizukuUsed = true,
                        dryRunVerified = true,
                        summary = summary
                    )
                )

                _uiState.update {
                    it.copy(
                        isCleaning = false,
                        cleaningProgressFraction = 1f,
                        cleaningCompletedCount = 1,
                        cleaningSucceededCount = if (res.success) 1 else 0,
                        cleaningFailedCount = if (res.success) 0 else 1,
                        cleaningLiveFreedBytes = freedBytes,
                        selectedAppPackages = emptySet(),
                        lastReport = CleaningExecutionReport(
                            planId = "global-trim-${System.currentTimeMillis()}",
                            startedAtMillis = startMs,
                            finishedAtMillis = System.currentTimeMillis(),
                            availableBeforeBytes = beforeSnapshot,
                            availableAfterBytes = afterSnapshot,
                            measuredFreedBytes = freedBytes,
                            estimatedFreedBytes = freedBytes,
                            succeededCount = if (res.success) 1 else 0,
                            failedCount = if (res.success) 0 else 1,
                            fallbackRequiredPackages = emptyList(),
                            summary = summary,
                            logs = listOf(res.output)
                        ),
                        statusMessage = summary
                    )
                }
                startFullScan()
            } catch (_: CancellationException) {
                _uiState.update { it.copy(isCleaning = false) }
            } catch (e: Exception) {
                appendDebugLog("GLOBAL TRIM EXCEPTION: ${e.javaClass.simpleName}: ${e.message}")
                _uiState.update {
                    it.copy(
                        isCleaning = false,
                        statusMessage = "Fehler beim System-Cache-Trimming: ${e.message}"
                    )
                }
            } finally {
                tickerJob.cancel()
            }
        }
    }

    fun confirmAndDeleteSelectedFiles() {
        val targets = _uiState.value.pendingManualDeletePaths.orEmpty()
        if (targets.isEmpty()) return
        cleaningJob?.cancel()
        cleaningJob = viewModelScope.launch {
            val rules = app.database.exclusionDao().getAllRulesSnapshot()
            val excludedPaths = rules.filter { it.ruleType == "PATH" }.map { it.targetValue }.toSet()
            val beforeSnapshot = app.scannerEngine.measureAvailableDataBytes()
            val startMs = System.currentTimeMillis()

            _uiState.update {
                it.copy(
                    pendingManualDeletePaths = null,
                    isCleaning = true,
                    cleaningProgressFraction = 0f,
                    cleaningCompletedCount = 0,
                    cleaningTotalCount = targets.size,
                    cleaningSucceededCount = 0,
                    cleaningFailedCount = 0,
                    cleaningElapsedSeconds = 0,
                    cleaningLiveFreedBytes = 0L,
                    cleaningStatusText = "Lösche ausgewählte Dateien (0/${targets.size})…",
                    cleaningLastDetail = "Starte manuelle Bereinigung…",
                    cleaningDebugLogs = listOf(
                        timestamped("MANUELLE LÖSCHUNG START: ${targets.size} ausgewählte Dateien · FreeBefore=${beforeSnapshot / (1024 * 1024)} MB")
                    ),
                    statusMessage = null
                )
            }

            try {
                val report = orchestrator.executeManualFileDeletion(
                    paths = targets,
                    excludedPaths = excludedPaths,
                    onDetailedProgress = { update ->
                        val fraction = if (update.total > 0) {
                            (update.completed.toFloat() / update.total.toFloat()).coerceIn(0f, 1f)
                        } else 1f
                        val liveFreed = (app.scannerEngine.measureAvailableDataBytes() - beforeSnapshot).coerceAtLeast(0L)
                        val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
                        _uiState.update { state ->
                            state.copy(
                                cleaningProgressFraction = fraction,
                                cleaningCompletedCount = update.completed,
                                cleaningTotalCount = update.total,
                                cleaningSucceededCount = update.succeeded,
                                cleaningFailedCount = update.failed,
                                cleaningElapsedSeconds = elapsedSec,
                                cleaningLiveFreedBytes = liveFreed,
                                cleaningStatusText = "Lösche (${update.completed}/${update.total}): ${update.currentLabel}",
                                cleaningLastDetail = update.lastDetail,
                                cleaningDebugLogs = (state.cleaningDebugLogs + timestamped("[${update.completed}/${update.total}] ${update.lastDetail}")).takeLast(120)
                            )
                        }
                    }
                )

                appendDebugLog("ENDE MANUELL: ${report.summary}")

                app.database.historyDao().insert(
                    CleaningHistoryEntity(
                        timestampMillis = report.finishedAtMillis,
                        triggerSource = "MANUAL_SELECTION",
                        measuredFreedBytes = report.measuredFreedBytes,
                        estimatedFreedBytes = report.estimatedFreedBytes,
                        itemsCleanedCount = report.succeededCount,
                        shizukuUsed = false,
                        dryRunVerified = true,
                        summary = report.summary
                    )
                )

                _uiState.update {
                    it.copy(
                        isCleaning = false,
                        cleaningProgressFraction = 1f,
                        cleaningLiveFreedBytes = report.measuredFreedBytes,
                        selectedManualFilePaths = emptySet(),
                        lastReport = report,
                        statusMessage = report.summary
                    )
                }
                startFullScan()
            } catch (_: CancellationException) {
                _uiState.update { it.copy(isCleaning = false) }
            } catch (e: Exception) {
                appendDebugLog("EXCEPTION MANUELL: ${e.javaClass.simpleName}: ${e.message}")
                _uiState.update {
                    it.copy(
                        isCleaning = false,
                        statusMessage = "Fehler beim manuellen Löschen: ${e.message}"
                    )
                }
            }
        }
    }

    fun addExclusion(targetValue: String, ruleType: String, displayLabel: String) {
        val clean = targetValue.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            app.database.exclusionDao().upsert(
                ExclusionRuleEntity(
                    targetValue = clean,
                    ruleType = ruleType,
                    displayLabel = displayLabel.ifBlank { clean },
                    addedAtMillis = System.currentTimeMillis()
                )
            )
            startFullScan()
        }
    }

    fun removeExclusion(targetValue: String) {
        viewModelScope.launch {
            app.database.exclusionDao().deleteByTarget(targetValue)
            startFullScan()
        }
    }

    fun clearAllExclusions() {
        viewModelScope.launch {
            app.database.exclusionDao().deleteAll()
            startFullScan()
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            app.database.historyDao().clearHistory()
        }
    }

    fun updateSchedule(frequency: ScheduleFrequency) {
        viewModelScope.launch {
            app.settingsRepository.setScheduleFrequency(frequency)
            ScheduledCleanWorker.schedule(app, frequency)
        }
    }

    fun updateNotifications(enabled: Boolean) {
        viewModelScope.launch {
            app.settingsRepository.setNotificationsEnabled(enabled)
        }
    }

    fun requestShizukuPermission() {
        app.shizukuBridge.requestPermission()
    }

    fun refreshShizukuState() {
        app.shizukuBridge.refreshConnectionState()
        runDiagnostics()
    }

    fun runDiagnostics() {
        viewModelScope.launch {
            val accEnabled = PermissionHelper.isAccessibilityServiceEnabled(app)
            _uiState.update { it.copy(isRunningDiagnostics = true, isAccessibilityEnabled = accEnabled) }
            val checks = app.diagnosticsEngine.runAllChecks()
            _uiState.update {
                it.copy(
                    isRunningDiagnostics = false,
                    isAccessibilityEnabled = PermissionHelper.isAccessibilityServiceEnabled(app),
                    diagnosticChecks = checks
                )
            }
        }
    }
}

class CleanDroidViewModelFactory(
    private val app: CleanDroidApplication
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return CleanDroidViewModel(app) as T
    }
}
