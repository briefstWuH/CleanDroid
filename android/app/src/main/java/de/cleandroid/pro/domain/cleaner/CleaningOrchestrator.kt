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
    val lastDetail: String
)

/**
 * Orchestrates mandatory Dry-Run planning and verified cleaning execution.
 *
 * Guarantees:
 * - Every cleaning operation requires an explicit DryRunPlan with `dryRunReviewed = true`.
 * - Measures real available storage bytes BEFORE and AFTER execution via StorageMeter (StatFs).
 * - Never performs recursive directory deletions; deletes single validated files only.
 * - Falls back cleanly to native Android app-info dialogs when Shizuku is unavailable.
 */
class CleaningOrchestrator(
    private val cacheGateway: CacheCleanerGateway,
    private val storageMeter: StorageMeter,
    private val allowedStorageRoot: File
) {

    companion object {
        private const val MIN_USER_APP_CACHE_BYTES = 256L * 1024L
        private const val MIN_SYSTEM_APP_CACHE_BYTES = 5L * 1024L * 1024L
    }

    fun buildSafeDryRunPlan(
        apps: List<AppStorageInfo>,
        files: List<ScannedFileItem>,
        excludedPackages: Set<String>,
        excludedPaths: Set<String>,
        includeAppCaches: Boolean = true
    ): DryRunPlan {
        val actions = mutableListOf<DryRunAction>()
        val skipped = mutableListOf<DryRunAction>()
        val shizukuReady = cacheGateway.currentShizukuState() == ShizukuConnectionState.CONNECTED_READY
        val managedPackages = apps.filter { it.isWorkProfileOrManaged }.map { it.packageName }.toSet()

        if (includeAppCaches) {
            val sortedByCache = apps.sortedByDescending { it.cacheBytes }
            for (app in sortedByCache) {
                val minThreshold = if (app.isSystemApp) MIN_SYSTEM_APP_CACHE_BYTES else MIN_USER_APP_CACHE_BYTES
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
        var shizukuCircuitBroken = false
        var lastDetail = "Starte sichere Bereinigung…"
        val total = plan.actions.size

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
                    if (shizukuCircuitBroken) {
                        failed++
                        fallbackPackages.add(action.targetPathOrPackage)
                        lastDetail = "${action.targetLabel}: Nativer Fallback (Shizuku-Dienst unterbrochen)"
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
                            lastDetail = "${action.targetLabel}: Cache bereinigt"
                            logs.add("OK [Shizuku --cache-only]: ${action.targetPathOrPackage} ($output)")
                        } else {
                            failed++
                            fallbackPackages.add(action.targetPathOrPackage)
                            lastDetail = "${action.targetLabel}: $output"
                            logs.add("FALLBACK: ${action.targetPathOrPackage} -> $output")
                            if (output.contains("UserService nicht erreichbar") ||
                                output.contains("BINDER_ERROR")
                            ) {
                                consecutiveShizukuFailures++
                                if (consecutiveShizukuFailures >= 2) {
                                    shizukuCircuitBroken = true
                                    logs.add("HINWEIS: Shizuku UserService nicht erreichbar – verbleibende Apps auf nativen Fallback umgeleitet.")
                                }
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
            summary = "$succeeded bereinigt, $failed fehlgeschlagen/Fallback, real freigegeben: ${formatBytes(measuredFreed)}",
            logs = logs
        )
    }

    private fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) "%.2f GB".format(mb / 1024.0) else "%.1f MB".format(mb)
    }
}
