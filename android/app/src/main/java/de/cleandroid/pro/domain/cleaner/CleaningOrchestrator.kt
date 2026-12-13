package de.cleandroid.pro.domain.cleaner

import de.cleandroid.pro.domain.model.AppStorageInfo
import de.cleandroid.pro.domain.model.CleaningExecutionReport
import de.cleandroid.pro.domain.model.CleaningMethod
import de.cleandroid.pro.domain.model.DryRunAction
import de.cleandroid.pro.domain.model.DryRunPlan
import de.cleandroid.pro.domain.model.ScanCategory
import de.cleandroid.pro.domain.model.ScannedFileItem
import de.cleandroid.pro.domain.model.ShizukuConnectionState
import de.cleandroid.pro.domain.safety.FileSafetyGuard
import de.cleandroid.pro.domain.safety.ShellCommandValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.coroutines.coroutineContext

interface CacheCleanerGateway {
    fun currentShizukuState(): ShizukuConnectionState
    suspend fun clearAppCacheOnly(
        packageName: String,
        excludedPackages: Set<String>,
        managedProfilePackages: Set<String>
    ): Pair<Boolean, String>

    suspend fun trimSystemCaches(targetBytes: Long): Pair<Boolean, String> =
        false to "System-Cache-Trimming nicht verfügbar"
}

interface StorageMeter {
    fun availableBytes(): Long
}

data class CleaningStepUpdate(
    val completed: Int,
    val total: Int,
    val currentLabel: String,
    val succeeded: Int,
    val failed: Int,
    val lastDetail: String,
    val debugEntry: String? = null
)

/**
 * Orchestrates mandatory Dry-Run planning and verified cleaning execution.
 *
 * Guarantees:
 * - Every cleaning operation requires an explicit DryRunPlan with `dryRunReviewed = true`.
 * - Measures real available storage bytes BEFORE and AFTER execution via StorageMeter (StatFs).
 * - Never performs recursive directory deletions; deletes single validated files only.
 * - Falls back cleanly to allowlisted `pm trim-caches` (only if no exclusions/work profile exist)
 *   or native Android app-info dialogs whenever per-app `pm clear --cache-only` times out or is unavailable.
 */
class CleaningOrchestrator(
    private val cacheGateway: CacheCleanerGateway,
    private val storageMeter: StorageMeter,
    private val allowedStorageRoot: File
) {

    companion object {
        private const val MIN_USER_APP_CACHE_BYTES = 256L * 1024L
        private const val MIN_SYSTEM_APP_CACHE_BYTES = 5L * 1024L * 1024L
        private const val SAFE_TRIM_TARGET_BYTES = 500L * 1024L * 1024L * 1024L
    }

    fun buildSafeDryRunPlan(
        apps: List<AppStorageInfo>,
        files: List<ScannedFileItem>,
        excludedPackages: Set<String>,
        excludedPaths: Set<String>,
        includeAppCaches: Boolean = true,
        minCacheBytesOverride: Long? = null
    ): DryRunPlan {
        val actions = mutableListOf<DryRunAction>()
        val skipped = mutableListOf<DryRunAction>()
        val shizukuReady = cacheGateway.currentShizukuState() == ShizukuConnectionState.CONNECTED_READY
        val managedPackages = apps.filter { it.isWorkProfileOrManaged }.map { it.packageName }.toSet()

        if (includeAppCaches) {
            val sortedByCache = apps.sortedByDescending { it.cacheBytes }
            for (app in sortedByCache) {
                val minThreshold = minCacheBytesOverride
                    ?: if (app.isSystemApp) MIN_SYSTEM_APP_CACHE_BYTES else MIN_USER_APP_CACHE_BYTES
                if (app.cacheBytes < minThreshold) continue
                val validation = ShellCommandValidator.validatePackageForCacheClear(
                    packageName = app.packageName,
                    excludedPackages = excludedPackages,
                    managedProfilePackages = managedPackages
                )
                when (validation) {
                    is ShellCommandValidator.ValidationResult.Denied -> {
                        skipped.add(
                            DryRunAction(
                                targetLabel = app.appName,
                                targetPathOrPackage = app.packageName,
                                category = ScanCategory.APP_CACHE,
                                estimatedBytes = app.cacheBytes,
                                method = CleaningMethod.SKIPPED_PROTECTED,
                                skipReason = validation.reason
                            )
                        )
                    }
                    is ShellCommandValidator.ValidationResult.Allowed -> {
                        if (shizukuReady) {
                            actions.add(
                                DryRunAction(
                                    targetLabel = app.appName,
                                    targetPathOrPackage = app.packageName,
                                    category = ScanCategory.APP_CACHE,
                                    estimatedBytes = app.cacheBytes,
                                    method = CleaningMethod.SHIZUKU_CACHE_ONLY,
                                    exactCommand = validation.canonicalCommand
                                )
                            )
                        } else {
                            actions.add(
                                DryRunAction(
                                    targetLabel = app.appName,
                                    targetPathOrPackage = app.packageName,
                                    category = ScanCategory.APP_CACHE,
                                    estimatedBytes = app.cacheBytes,
                                    method = CleaningMethod.NATIVE_ANDROID_FALLBACK,
                                    skipReason = "Shizuku nicht aktiv – nativer Android-Dialog als Fallback."
                                )
                            )
                        }
                    }
                }
            }
        }

        for (file in files) {
            val isExcluded = file.isExcluded ||
                excludedPaths.any { file.path.startsWith(it, ignoreCase = true) }

            if (!file.eligibleForSafeAutoClean || isExcluded || file.isDirectory) {
                skipped.add(
                    DryRunAction(
                        targetLabel = file.name,
                        targetPathOrPackage = file.path,
                        category = file.category,
                        estimatedBytes = file.sizeBytes,
                        method = CleaningMethod.SKIPPED_PROTECTED,
                        skipReason = when {
                            isExcluded -> "Auf Ausschlussliste"
                            file.isDirectory -> "Verzeichnisse werden nie automatisch rekursiv gelöscht"
                            file.isProtected -> "Geschützte Datei oder persönliches Verzeichnis"
                            else -> "Nur zur manuellen Prüfung freigegeben (${file.category.displayName})"
                        }
                    )
                )
            } else {
                actions.add(
                    DryRunAction(
                        targetLabel = file.name,
                        targetPathOrPackage = file.path,
                        category = file.category,
                        estimatedBytes = file.sizeBytes,
                        method = CleaningMethod.DIRECT_SAFE_DELETE
                    )
                )
            }
        }

        val estimated = actions
            .filter { it.method != CleaningMethod.NATIVE_ANDROID_FALLBACK }
            .sumOf { it.estimatedBytes }

        return DryRunPlan(
            planId = UUID.randomUUID().toString(),
            createdAtMillis = System.currentTimeMillis(),
            actions = actions,
            skippedItems = skipped,
            totalEstimatedBytes = estimated,
            usesShizuku = shizukuReady && actions.any { it.method == CleaningMethod.SHIZUKU_CACHE_ONLY },
            dryRunReviewed = false
        )
    }

    suspend fun executeReviewedPlan(
        plan: DryRunPlan,
        excludedPackages: Set<String>,
        excludedPaths: Set<String>,
        managedProfilePackages: Set<String>,
        onStepProgress: ((completed: Int, total: Int, currentLabel: String) -> Unit)? = null,
        onDetailedProgress: ((CleaningStepUpdate) -> Unit)? = null
    ): CleaningExecutionReport = withContext(Dispatchers.IO) {
        require(plan.dryRunReviewed) {
            "Sicherheitsabbruch: Dry-Run muss vor jeder Bereinigung explizit bestätigt werden."
        }

        val startedAt = System.currentTimeMillis()
        val beforeAvailable = storageMeter.availableBytes()
        val logs = mutableListOf<String>()
        val fallbackPackages = mutableListOf<String>()
        var succeeded = 0
        var failed = 0
        var consecutiveShizukuFailures = 0
        var consecutiveTimeouts = 0
        var shizukuCircuitBroken = false
        var trimmedCachesGlobally = false
        var lastDetail = "Starte sichere Bereinigung…"
        val total = plan.actions.size
        val totalShizukuActions = plan.actions.count { it.method == CleaningMethod.SHIZUKU_CACHE_ONLY }

        plan.actions.forEachIndexed { index, action ->
            coroutineContext.ensureActive()
            onStepProgress?.invoke(index + 1, total, action.targetLabel)
            onDetailedProgress?.invoke(
                CleaningStepUpdate(
                    completed = index,
                    total = total,
                    currentLabel = action.targetLabel,
                    succeeded = succeeded,
                    failed = failed,
                    lastDetail = lastDetail
                )
            )

            when (action.method) {
                CleaningMethod.SHIZUKU_CACHE_ONLY -> {
                    if (trimmedCachesGlobally) {
                        succeeded++
                        lastDetail = "${action.targetLabel}: Über System-Cache-Trimming bereinigt"
                    } else if (shizukuCircuitBroken) {
                        failed++
                        fallbackPackages.add(action.targetPathOrPackage)
                        lastDetail = "${action.targetLabel}: Nativer Android-Fallback"
                        logs.add("FALLBACK [Circuit-Breaker]: ${action.targetPathOrPackage}")
                    } else {
                        val (ok, output) = cacheGateway.clearAppCacheOnly(
                            packageName = action.targetPathOrPackage,
                            excludedPackages = excludedPackages,
                            managedProfilePackages = managedProfilePackages
                        )
                        if (ok) {
                            succeeded++
                            consecutiveShizukuFailures = 0
                            consecutiveTimeouts = 0
                            lastDetail = "${action.targetLabel}: Cache bereinigt"
                            logs.add("OK [Shizuku --cache-only]: ${action.targetPathOrPackage} ($output)")
                        } else {
                            failed++
                            fallbackPackages.add(action.targetPathOrPackage)
                            lastDetail = "${action.targetLabel}: $output"
                            logs.add("FALLBACK: ${action.targetPathOrPackage} -> $output")

                            val isTimeout = output.contains("TIMEOUT", ignoreCase = true) ||
                                output.contains("Zeitüberschreitung", ignoreCase = true)
                            val isServiceDead = output.contains("UserService nicht erreichbar") ||
                                output.contains("BINDER_ERROR")

                            if (isTimeout) consecutiveTimeouts++ else consecutiveTimeouts = 0
                            if (isServiceDead || isTimeout) consecutiveShizukuFailures++

                            // If Android's per-app `pm clear --cache-only` observer hangs twice in a row
                            // (or on a single-app selection), switch to safe `cmd package trim-caches`
                            // (only when no exclusions or work profile exist), or trip the circuit-breaker
                            // to native Android dialogs so we never stall for minutes.
                            if (consecutiveTimeouts >= 2 || (consecutiveTimeouts >= 1 && totalShizukuActions == 1)) {
                                val canSafelyTrimAllCaches = excludedPackages.isEmpty() && managedProfilePackages.isEmpty()
                                if (canSafelyTrimAllCaches) {
                                    onDetailedProgress?.invoke(
                                        CleaningStepUpdate(
                                            completed = index + 1,
                                            total = total,
                                            currentLabel = "System-Cache-Trimming (Shizuku)",
                                            succeeded = succeeded,
                                            failed = failed,
                                            lastDetail = "pm clear --cache-only blockiert – starte sicheres cmd package trim-caches…"
                                        )
                                    )
                                    val (trimOk, trimOut) = cacheGateway.trimSystemCaches(SAFE_TRIM_TARGET_BYTES)
                                    val freedSoFar = (storageMeter.availableBytes() - beforeAvailable).coerceAtLeast(0L)
                                    if (trimOk || freedSoFar >= 5L * 1024L * 1024L) {
                                        trimmedCachesGlobally = true
                                        succeeded += fallbackPackages.size
                                        failed = (failed - fallbackPackages.size).coerceAtLeast(0)
                                        fallbackPackages.clear()
                                        lastDetail = if (trimOk) {
                                            "System-Cache-Trimming via Shizuku erfolgreich ($trimOut)"
                                        } else {
                                            "System-Cache-Trimming hat ${formatBytes(freedSoFar)} freigegeben (Hintergrund-Abschluss; $trimOut)"
                                        }
                                        logs.add("OK [Shizuku trim-caches]: ${formatBytes(freedSoFar)} freigegeben ($trimOut)")
                                    } else {
                                        shizukuCircuitBroken = true
                                        lastDetail = "Shizuku trim-caches fehlgeschlagen ($trimOut) – nativer Android-Fallback."
                                        logs.add("FALLBACK [trim-caches]: $trimOut")
                                    }
                                } else {
                                    shizukuCircuitBroken = true
                                    lastDetail = "Einzel-Cache-Befehl blockiert; globales Trimming wegen Ausschlussliste/Arbeitsprofil deaktiviert – nativer Fallback."
                                    logs.add("HINWEIS: Circuit-Breaker nach 2 Timeouts ausgelöst (Ausschlüsse/Arbeitsprofil geschützt).")
                                }
                            } else if (consecutiveShizukuFailures >= 2 && isServiceDead) {
                                shizukuCircuitBroken = true
                                logs.add("HINWEIS: Shizuku UserService nicht erreichbar – verbleibende Apps auf nativen Fallback umgeleitet.")
                            }
                        }
                    }
                }

                CleaningMethod.DIRECT_SAFE_DELETE -> {
                    val file = File(action.targetPathOrPackage)
                    val verdict = FileSafetyGuard.evaluatePath(
                        rawPath = file.absolutePath,
                        fileSizeBytes = file.length(),
                        ageMillis = (System.currentTimeMillis() - file.lastModified()).coerceAtLeast(0L),
                        excludedPaths = excludedPaths
                    )
                    val safeHandle = FileSafetyGuard.isSafeToDeleteFile(file, allowedStorageRoot)
                    if (verdict.autoCleanAllowed && !verdict.isProtected && safeHandle) {
                        if (file.delete()) {
                            succeeded++
                            lastDetail = "${file.name}: Sicher entfernt"
                            logs.add("OK [Datei entfernt]: ${file.name}")
                        } else {
                            failed++
                            lastDetail = "${file.name}: Nicht löschbar"
                            logs.add("FEHLER [Nicht löschbar]: ${file.absolutePath}")
                        }
                    } else {
                        failed++
                        lastDetail = "${file.name}: Durch Sicherheitsprüfung blockiert"
                        logs.add("BLOCKIERT [Sicherheitsprüfung]: ${file.absolutePath} (${verdict.reason})")
                    }
                }

                CleaningMethod.NATIVE_ANDROID_FALLBACK -> {
                    fallbackPackages.add(action.targetPathOrPackage)
                    lastDetail = "${action.targetLabel}: Nativer Dialog"
                    logs.add("NATIVER DIALOG: ${action.targetPathOrPackage}")
                }

                CleaningMethod.SKIPPED_PROTECTED -> {
                    logs.add("ÜBERSPRUNGEN: ${action.targetPathOrPackage}")
                }
            }

            onDetailedProgress?.invoke(
                CleaningStepUpdate(
                    completed = index + 1,
                    total = total,
                    currentLabel = action.targetLabel,
                    succeeded = succeeded,
                    failed = failed,
                    lastDetail = lastDetail
                )
            )
        }

        val afterAvailable = storageMeter.availableBytes()
        val measuredFreed = (afterAvailable - beforeAvailable).coerceAtLeast(0L)
        val finishedAt = System.currentTimeMillis()

        val summaryText = if (trimmedCachesGlobally && measuredFreed < 1024L * 1024L) {
            "System-Cache-Trimming abgeschlossen (real freigegeben: ${formatBytes(measuredFreed)}). Rest-Caches laufender/geschützter Apps lassen sich auf Android 17 ohne Root nur einzeln über ‚Android-Dialog‘ leeren."
        } else {
            "$succeeded bereinigt, $failed fehlgeschlagen/Fallback, real freigegeben: ${formatBytes(measuredFreed)}"
        }

        CleaningExecutionReport(
            planId = plan.planId,
            startedAtMillis = startedAt,
            finishedAtMillis = finishedAt,
            availableBeforeBytes = beforeAvailable,
            availableAfterBytes = afterAvailable,
            measuredFreedBytes = measuredFreed,
            estimatedFreedBytes = plan.totalEstimatedBytes,
            succeededCount = succeeded,
            failedCount = failed,
            fallbackRequiredPackages = fallbackPackages,
            summary = summaryText,
            logs = logs
        )
    }

    /**
     * Executes explicit user-selected manual file deletions (e.g., APKs, unknown review files,
     * trashed files, or duplicate copies) after Dry-Run confirmation.
     * Strictly validates every single file against FileSafetyGuard (no directories, no symlinks,
     * no system or Android/data paths) and measures real freed storage via StatFs.
     */
    suspend fun executeManualFileDeletion(
        paths: List<String>,
        excludedPaths: Set<String>,
        onDetailedProgress: ((CleaningStepUpdate) -> Unit)? = null
    ): CleaningExecutionReport = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val beforeAvailable = storageMeter.availableBytes()
        val logs = mutableListOf<String>()
        var succeeded = 0
        var failed = 0
        var estimatedBytes = 0L
        var lastDetail = "Starte manuelle Löschung…"
        val total = paths.size

        paths.forEachIndexed { index, rawPath ->
            coroutineContext.ensureActive()
            val file = File(rawPath)
            val label = file.name.ifBlank { rawPath }
            onDetailedProgress?.invoke(
                CleaningStepUpdate(
                    completed = index,
                    total = total,
                    currentLabel = label,
                    succeeded = succeeded,
                    failed = failed,
                    lastDetail = lastDetail
                )
            )

            val (allowed, reason) = FileSafetyGuard.isManualDeleteAllowed(file.absolutePath, excludedPaths)
            val safeHandle = FileSafetyGuard.isSafeToDeleteFile(file, allowedStorageRoot)
            if (allowed && safeHandle) {
                val size = file.length()
                estimatedBytes += size
                if (file.delete()) {
                    succeeded++
                    lastDetail = "$label: Gelöscht (${formatBytes(size)})"
                    logs.add("OK [Manuell gelöscht]: ${file.absolutePath} (${formatBytes(size)})")
                } else {
                    failed++
                    lastDetail = "$label: Konnte nicht gelöscht werden (Berechtigung/Sperre)"
                    logs.add("FEHLER [Nicht löschbar]: ${file.absolutePath}")
                }
            } else {
                failed++
                val blockReason = if (!allowed) reason else "Kein regulärer Dateipfad (Verzeichnis/Symlink/nicht vorhanden)"
                lastDetail = "$label: Blockiert ($blockReason)"
                logs.add("BLOCKIERT [Manuell]: ${file.absolutePath} ($blockReason)")
            }

            onDetailedProgress?.invoke(
                CleaningStepUpdate(
                    completed = index + 1,
                    total = total,
                    currentLabel = label,
                    succeeded = succeeded,
                    failed = failed,
                    lastDetail = lastDetail
                )
            )
        }

        if (succeeded > 0) {
            kotlinx.coroutines.delay(250L)
        }
        val afterAvailable = storageMeter.availableBytes()
        val measuredFreed = (afterAvailable - beforeAvailable).coerceAtLeast(0L)
        val finishedAt = System.currentTimeMillis()

        CleaningExecutionReport(
            planId = "manual-${UUID.randomUUID()}",
            startedAtMillis = startedAt,
            finishedAtMillis = finishedAt,
            availableBeforeBytes = beforeAvailable,
            availableAfterBytes = afterAvailable,
            measuredFreedBytes = measuredFreed,
            estimatedFreedBytes = estimatedBytes,
            succeededCount = succeeded,
            failedCount = failed,
            fallbackRequiredPackages = emptyList(),
            summary = "Manuell gelöscht: $succeeded Dateien ($failed übersprungen/blockiert), real freigegeben: ${formatBytes(measuredFreed)}",
            logs = logs
        )
    }

    private fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) "%.2f GB".format(mb / 1024.0) else "%.1f MB".format(mb)
    }
}
