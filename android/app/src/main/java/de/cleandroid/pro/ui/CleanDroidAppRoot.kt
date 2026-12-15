package de.cleandroid.pro.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.cleandroid.pro.accessibility.AccessibilityCleanState
import de.cleandroid.pro.accessibility.AccessibilityCleanTarget
import de.cleandroid.pro.data.local.CleaningHistoryEntity
import de.cleandroid.pro.data.local.ExclusionRuleEntity
import de.cleandroid.pro.domain.model.CleaningMethod
import de.cleandroid.pro.domain.model.DiagnosticCheck
import de.cleandroid.pro.domain.model.DryRunPlan
import de.cleandroid.pro.domain.model.ScanCategory
import de.cleandroid.pro.domain.model.ScheduleFrequency
import de.cleandroid.pro.domain.model.ShizukuConnectionState
import de.cleandroid.pro.ui.theme.AmberReview
import de.cleandroid.pro.ui.theme.CrimsonBlocked
import de.cleandroid.pro.ui.theme.EmeraldSafe
import de.cleandroid.pro.ui.theme.ObsidianCanvas
import de.cleandroid.pro.ui.theme.SkyAccent
import de.cleandroid.pro.ui.theme.SlateSurface
import de.cleandroid.pro.ui.viewmodel.CleanDroidUiState
import de.cleandroid.pro.ui.viewmodel.CleanDroidViewModel
import de.cleandroid.pro.util.PermissionHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanDroidAppRoot(viewModel: CleanDroidViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val shizukuState by viewModel.shizukuState.collectAsStateWithLifecycle()
    val accessibilityState by viewModel.accessibilityState.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val totalFreed by viewModel.totalFreedBytes.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val exclusions by viewModel.exclusions.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    var wasPaused by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    wasPaused = true
                }
                Lifecycle.Event.ON_RESUME -> {
                    viewModel.refreshShizukuState()
                    if (wasPaused) {
                        wasPaused = false
                        viewModel.refreshAppCachesFast(delayMs = 350L, followUpDelayMs = 1_400L)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var selectedTab by remember { mutableIntStateOf(0) }

    Scaffold(
        containerColor = ObsidianCanvas,
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("CleanDroid Pro", fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "v${de.cleandroid.pro.BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFF64748B)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = ObsidianCanvas,
                    titleContentColor = Color(0xFFF1F5F9)
                ),
                actions = {
                    TextButton(
                        onClick = { viewModel.startFullScan() },
                        enabled = !uiState.isScanning && !uiState.isCleaning
                    ) {
                        Text(if (uiState.isScanning) "Scannt…" else "Neu scannen", color = SkyAccent)
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(containerColor = SlateSurface) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Outlined.Storage, contentDescription = "Übersicht") },
                    label = { Text("Übersicht") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Outlined.Apps, contentDescription = "Apps") },
                    label = { Text("Apps") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Outlined.Shield, contentDescription = "Diagnose") },
                    label = { Text("Diagnose") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Outlined.History, contentDescription = "Historie") },
                    label = { Text("Historie") }
                )
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding).fillMaxSize()) {
            when (selectedTab) {
                0 -> DashboardTab(
                    uiState = uiState,
                    shizukuState = shizukuState,
                    onStartDryRun = { viewModel.prepareSafeOneClickDryRun() },
                    onCancelCleaning = { viewModel.cancelCleaning() },
                    onRequestGlobalTrim = { viewModel.requestGlobalTrimDryRun() },
                    onToggleManualFile = { viewModel.toggleManualFileSelection(it) },
                    onSelectAllManualFiles = { viewModel.selectAllManualFiles(it) },
                    onClearManualSelection = { viewModel.clearManualFileSelection() },
                    onRequestManualDelete = { viewModel.requestManualDeleteDryRun() }
                )
                1 -> AppsTab(
                    uiState = uiState,
                    shizukuState = shizukuState,
                    accessibilityState = accessibilityState,
                    exclusions = exclusions,
                    onToggleApp = { viewModel.toggleAppSelection(it) },
                    onSelectAllApps = { viewModel.selectAllApps(it) },
                    onClearAppSelection = { viewModel.clearAppSelection() },
                    onCleanSelectedApps = { viewModel.prepareSelectedAppsCacheDryRun() },
                    onStartSelectedAccessibility = { viewModel.requestAccessibilityCacheDryRun() },
                    onStartAllAccessibility = { viewModel.requestAllAppsAccessibilityDryRun() },
                    onCancelAccessibility = { viewModel.cancelAccessibilityClean() },
                    onRequestGlobalTrim = { viewModel.requestGlobalTrimDryRun() },
                    onCancelCleaning = { viewModel.cancelCleaning() },
                    onExcludePackage = { pkg, name -> viewModel.addExclusion(pkg, "PACKAGE", name) },
                    onRemoveExclusion = { pkg -> viewModel.removeExclusion(pkg) },
                    onClearAllExclusions = { viewModel.clearAllExclusions() }
                )
                2 -> DiagnosticsAndSetupTab(
                    checks = uiState.diagnosticChecks,
                    debugLogs = uiState.cleaningDebugLogs,
                    shizukuState = shizukuState,
                    isAccessibilityEnabled = uiState.isAccessibilityEnabled,
                    scheduleFrequency = settings.scheduleFrequency,
                    notificationsEnabled = settings.notificationsEnabled,
                    onRequestShizuku = { viewModel.requestShizukuPermission() },
                    onRefreshDiagnostics = { viewModel.refreshShizukuState() },
                    onScheduleChange = { viewModel.updateSchedule(it) },
                    onNotificationsChange = { viewModel.updateNotifications(it) },
                    onBuildDebugReport = { viewModel.buildFullDebugReport() }
                )
                3 -> HistoryTab(
                    history = history,
                    totalFreedBytes = totalFreed,
                    onClearHistory = { viewModel.clearHistory() }
                )
            }
        }
    }

    val excludedPackageCount = exclusions.count { it.ruleType == "PACKAGE" }

    uiState.pendingDryRunPlan?.let { plan ->
        DryRunReviewDialog(
            plan = plan,
            excludedPackageCount = excludedPackageCount,
            onDismiss = { viewModel.dismissDryRun() },
            onConfirm = { viewModel.confirmAndExecuteDryRun() }
        )
    }

    uiState.pendingManualDeletePaths?.let { paths ->
        val sizeLookup = buildMap<String, Long> {
            uiState.scanResult?.files?.forEach { put(it.path, it.sizeBytes) }
            uiState.scanResult?.duplicateGroups?.forEach { g ->
                g.files.forEach { put(it.path, it.sizeBytes) }
            }
        }
        val totalSelectedBytes = paths.sumOf { sizeLookup[it] ?: 0L }
        ManualDeleteConfirmDialog(
            paths = paths,
            totalBytes = totalSelectedBytes,
            onDismiss = { viewModel.dismissManualDeleteDialog() },
            onConfirm = { viewModel.confirmAndDeleteSelectedFiles() }
        )
    }
    if (uiState.pendingGlobalTrimConfirm) {
        GlobalTrimConfirmDialog(
            excludedCount = excludedPackageCount,
            onDismiss = { viewModel.dismissGlobalTrimDialog() },
            onConfirm = { viewModel.confirmAndExecuteGlobalTrim() }
        )
    }

    uiState.pendingAccessibilityTargets?.let { targets ->
        AccessibilityDryRunDialog(
            targets = targets,
            isAccessibilityEnabled = uiState.isAccessibilityEnabled,
            onDismiss = { viewModel.dismissAccessibilityDryRun() },
            onConfirm = { viewModel.confirmAndStartAccessibilityClean() }
        )
    }
}

@Composable
private fun DashboardTab(
    uiState: CleanDroidUiState,
    shizukuState: ShizukuConnectionState,
    onStartDryRun: () -> Unit,
    onCancelCleaning: () -> Unit,
    onRequestGlobalTrim: () -> Unit,
    onToggleManualFile: (String) -> Unit,
    onSelectAllManualFiles: (List<String>) -> Unit,
    onClearManualSelection: () -> Unit,
    onRequestManualDelete: () -> Unit
) {
    val overview = uiState.scanResult?.storageOverview
    val animatedFraction by animateFloatAsState(
        targetValue = overview?.usedFraction ?: 0f,
        animationSpec = tween(durationMillis = 750, easing = FastOutSlowInEasing),
        label = "storageRing"
    )

    val scanForBar = uiState.scanResult
    var activeFilter by remember { mutableStateOf<ScanCategory?>(null) }
    val sizeLookupForBar = remember(scanForBar) {
        buildMap<String, Long> {
            scanForBar?.files?.forEach { put(it.path, it.sizeBytes) }
            scanForBar?.duplicateGroups?.forEach { g -> g.files.forEach { put(it.path, it.sizeBytes) } }
        }
    }
    val selectedCount = uiState.selectedManualFilePaths.size
    val selectedBytes = uiState.selectedManualFilePaths.sumOf { sizeLookupForBar[it] ?: 0L }

    Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            top = 16.dp,
            end = 16.dp,
            bottom = if (selectedCount > 0) 96.dp else 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (uiState.isScanning || uiState.isCleaning) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SlateSurface, RoundedCornerShape(14.dp))
                        .border(1.dp, Color(0xFF293347), RoundedCornerShape(14.dp))
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = SkyAccent
                            )
                            Text(
                                text = if (uiState.isCleaning) uiState.cleaningStatusText else uiState.scanProgress.phase,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                        if (uiState.isCleaning) {
                            TextButton(onClick = onCancelCleaning) {
                                Text("Abbrechen", color = CrimsonBlocked)
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    if (uiState.isCleaning && uiState.cleaningCompletedCount == 0) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = SkyAccent,
                            trackColor = Color(0xFF1B2230)
                        )
                    } else {
                        val targetProgress = if (uiState.isCleaning) {
                            uiState.cleaningProgressFraction
                        } else {
                            uiState.scanProgress.progressFraction
                        }
                        LinearProgressIndicator(
                            progress = { targetProgress },
                            modifier = Modifier.fillMaxWidth(),
                            color = SkyAccent,
                            trackColor = Color(0xFF1B2230)
                        )
                    }

                    if (uiState.isCleaning) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Laufzeit: ${uiState.cleaningElapsedSeconds} s · Real freigegeben (live): ${formatBytes(uiState.cleaningLiveFreedBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = EmeraldSafe
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "OK: ${uiState.cleaningSucceededCount} · Übersprungen/Fallback: ${uiState.cleaningFailedCount} · ${(uiState.cleaningProgressFraction * 100).toInt()} %",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFF94A3B8)
                        )
                    }
                }
            }
        }

        val statusMsg = uiState.statusMessage
        if (!uiState.isCleaning && !statusMsg.isNullOrBlank()) {
            item {
                val context = LocalContext.current
                val fallbackPkgs = uiState.lastReport?.fallbackRequiredPackages.orEmpty()
                val freedBytes = uiState.lastReport?.measuredFreedBytes ?: 0L
                val hadOnlyFallbacks = (uiState.lastReport?.succeededCount ?: 1) == 0 && freedBytes == 0L && fallbackPkgs.isNotEmpty()
                val accentColor = if (hadOnlyFallbacks) AmberReview else EmeraldSafe
                val bgColor = if (hadOnlyFallbacks) Color(0xFF271D0E) else Color(0xFF0E2419)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(bgColor, RoundedCornerShape(14.dp))
                        .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    Text(
                        text = if (hadOnlyFallbacks) "Nativer Android-Fallback erforderlich" else "Bereinigungsbericht",
                        style = MaterialTheme.typography.labelMedium,
                        color = accentColor,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = statusMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFE2E8F0)
                    )
                    if (fallbackPkgs.isNotEmpty()) {
                        val hasWorkProfile = uiState.scanResult?.apps?.any { it.isWorkProfileOrManaged } == true
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                context.startActivity(PermissionHelper.createNativeAppDetailsIntent(fallbackPkgs.first()))
                            }) {
                                Text("App-Cache-Dialog", color = SkyAccent, maxLines = 1, softWrap = false)
                            }
                            if (shizukuState == ShizukuConnectionState.CONNECTED_READY && !hasWorkProfile) {
                                Button(
                                    onClick = onRequestGlobalTrim,
                                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldSafe, contentColor = Color(0xFF052E16))
                                ) {
                                    Text("Alle Caches trimmen", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                }
                            } else {
                                OutlinedButton(onClick = {
                                    context.startActivity(PermissionHelper.createNativeStorageManagerIntent())
                                }) {
                                    Text("Speichermanager", color = SkyAccent, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SlateSurface, RoundedCornerShape(16.dp))
                    .border(1.dp, Color(0xFF293347), RoundedCornerShape(16.dp))
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(188.dp)) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokeWidth = 16.dp.toPx()
                        val diameter = size.minDimension - strokeWidth
                        val topLeft = Offset(strokeWidth / 2f, strokeWidth / 2f)
                        drawArc(
                            color = Color(0xFF1F2937),
                            startAngle = 140f,
                            sweepAngle = 260f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = Size(diameter, diameter),
                            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                        )
                        drawArc(
                            color = SkyAccent,
                            startAngle = 140f,
                            sweepAngle = 260f * animatedFraction,
                            useCenter = false,
                            topLeft = topLeft,
                            size = Size(diameter, diameter),
                            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "${(animatedFraction * 100).toInt()} %",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = overview?.let { "${formatGb(it.usedBytes)} / ${formatGb(it.totalBytes)}" } ?: "–",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF94A3B8)
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                Text(
                    text = "Sicher bereinigbar: ${formatBytes(overview?.safeReclaimableBytes ?: 0L)}",
                    style = MaterialTheme.typography.titleMedium,
                    color = EmeraldSafe,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Shizuku: ${shizukuState.name} · Dry-Run vor jeder Löschung aktiv",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (shizukuState == ShizukuConnectionState.CONNECTED_READY) Color(0xFF94A3B8) else AmberReview
                )
                if (shizukuState == ShizukuConnectionState.BINDER_NOT_RUNNING) {
                    val ctx = LocalContext.current
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { openShizukuApp(ctx) }) {
                        Text("Shizuku-App öffnen (Dienst starten)", color = AmberReview, maxLines = 1, softWrap = false)
                    }
                }
                Spacer(Modifier.height(16.dp))

                Button(
                    onClick = onStartDryRun,
                    enabled = !uiState.isScanning && !uiState.isCleaning && (overview?.safeReclaimableBytes ?: 0L) > 0L,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldSafe, contentColor = Color(0xFF052E16))
                ) {
                    Icon(Icons.Outlined.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("One-Click Sichere Bereinigung (Dry-Run)", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        uiState.scanResult?.let { scan ->
            val filterOptions: List<Pair<ScanCategory?, String>> = listOf(
                null to "Alle (${scan.files.size})",
                ScanCategory.OLD_APK to "APKs (${scan.files.count { it.category == ScanCategory.OLD_APK }})",
                ScanCategory.SAFE_TEMP to "Temp (${scan.files.count { it.category == ScanCategory.SAFE_TEMP }})",
                ScanCategory.INCOMPLETE_DOWNLOAD to "Downloads (${scan.files.count { it.category == ScanCategory.INCOMPLETE_DOWNLOAD }})",
                ScanCategory.LARGE_FILE to "Groß (${scan.files.count { it.category == ScanCategory.LARGE_FILE }})",
                ScanCategory.UNKNOWN_REVIEW to "Prüfung (${scan.files.count { it.category == ScanCategory.UNKNOWN_REVIEW }})"
            )
            val filteredFiles = if (activeFilter == null) {
                scan.files
            } else {
                scan.files.filter { it.category == activeFilter }
            }
            val selectableFiles = filteredFiles.filter {
                !it.isDirectory && !it.isExcluded && (!it.isProtected || it.category == ScanCategory.OLD_APK)
            }
            val selectablePaths = selectableFiles.map { it.path }
            val allFilesSelected = selectablePaths.isNotEmpty() && selectablePaths.all { it in uiState.selectedManualFilePaths }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0E2419), RoundedCornerShape(12.dp))
                        .border(1.dp, EmeraldSafe.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Medien- & Backup-Schutz aktiv",
                        style = MaterialTheme.typography.labelMedium,
                        color = EmeraldSafe,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Fotos, Videos (DCIM/Pictures/Movies), Dokumente, Musik & WhatsApp-Backups werden strikt geschützt und nie zum Löschen angeboten.",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFCBD5E1)
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Bereinigbare Dateien (${filteredFiles.size}, ${scan.duplicateGroups.size} Duplikatgruppen)",
                        style = MaterialTheme.typography.titleSmall,
                        color = Color(0xFF94A3B8),
                        modifier = Modifier.weight(1f)
                    )
                    if (selectablePaths.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                if (allFilesSelected) onClearManualSelection()
                                else onSelectAllManualFiles(selectablePaths)
                            },
                            enabled = !uiState.isCleaning && !uiState.isScanning
                        ) {
                            Text(
                                text = if (allFilesSelected) "Keine wählen" else "Alle anhaken (${selectablePaths.size})",
                                color = SkyAccent,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            if (scan.files.isNotEmpty()) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(filterOptions) { (cat, label) ->
                            val isSelected = activeFilter == cat
                            OutlinedButton(
                                onClick = { activeFilter = cat },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = label,
                                    color = if (isSelected) SkyAccent else Color(0xFF94A3B8),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }

            items(filteredFiles, key = { it.path }) { file ->
                val canSelect = !file.isDirectory && !file.isExcluded && (!file.isProtected || file.category == ScanCategory.OLD_APK)
                val isChecked = file.path in uiState.selectedManualFilePaths
                val shortPath = file.path
                    .removePrefix("/storage/emulated/0/")
                    .removePrefix("/sdcard/")

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (isChecked) Color(0xFF1A2538) else SlateSurface,
                            RoundedCornerShape(12.dp)
                        )
                        .border(
                            1.dp,
                            if (isChecked) SkyAccent.copy(alpha = 0.65f) else Color(0xFF293347),
                            RoundedCornerShape(12.dp)
                        )
                        .clickable(enabled = canSelect && !uiState.isCleaning) {
                            onToggleManualFile(file.path)
                        }
                        .padding(start = 6.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = isChecked,
                        onCheckedChange = if (canSelect && !uiState.isCleaning) {
                            { onToggleManualFile(file.path) }
                        } else null,
                        enabled = canSelect && !uiState.isCleaning,
                        colors = CheckboxDefaults.colors(
                            checkedColor = SkyAccent,
                            uncheckedColor = Color(0xFF64748B),
                            checkmarkColor = Color(0xFF0B0E14)
                        )
                    )
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = file.name,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = shortPath,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF64748B),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${file.category.displayName} · ${if (file.eligibleForSafeAutoClean) "Sicher" else if (file.isDirectory) "Verzeichnis (geschützt)" else "Manuell auswählbar"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (file.eligibleForSafeAutoClean) EmeraldSafe else AmberReview
                        )
                    }
                    Text(
                        text = formatBytes(file.sizeBytes),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            if (scan.duplicateGroups.isNotEmpty()) {
                val duplicateCopyPaths = scan.duplicateGroups.flatMap { group ->
                    group.files.drop(1).map { it.path }
                }
                val allCopiesSelected = duplicateCopyPaths.isNotEmpty() && duplicateCopyPaths.all { it in uiState.selectedManualFilePaths }

                item {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Duplikatgruppen (SHA-256 · ${scan.duplicateGroups.size} Gruppen)",
                            style = MaterialTheme.typography.titleSmall,
                            color = Color(0xFF94A3B8),
                            modifier = Modifier.weight(1f)
                        )
                        if (duplicateCopyPaths.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    if (allCopiesSelected) {
                                        duplicateCopyPaths.forEach { path ->
                                            if (path in uiState.selectedManualFilePaths) onToggleManualFile(path)
                                        }
                                    } else {
                                        onSelectAllManualFiles(duplicateCopyPaths)
                                    }
                                },
                                enabled = !uiState.isCleaning
                            ) {
                                Text(
                                    text = if (allCopiesSelected) "Kopien abwählen" else "Alle Kopien anhaken (${duplicateCopyPaths.size})",
                                    color = AmberReview,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                }

                items(scan.duplicateGroups, key = { it.sha256 }) { group ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SlateSurface, RoundedCornerShape(12.dp))
                            .border(1.dp, Color(0xFF293347), RoundedCornerShape(12.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "SHA-256 ${group.sha256.take(12)}… · Einsparung: ${formatBytes(group.potentialSavingsBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = SkyAccent
                        )
                        group.files.forEachIndexed { idx, dupFile ->
                            val isOriginal = idx == 0
                            val isChecked = dupFile.path in uiState.selectedManualFilePaths
                            val relPath = dupFile.path
                                .removePrefix("/storage/emulated/0/")
                                .removePrefix("/sdcard/")
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isOriginal && !uiState.isCleaning) {
                                        onToggleManualFile(dupFile.path)
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isOriginal) {
                                    Text(
                                        text = "ORIG",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = EmeraldSafe,
                                        modifier = Modifier.padding(horizontal = 8.dp)
                                    )
                                } else {
                                    Checkbox(
                                        checked = isChecked,
                                        onCheckedChange = { onToggleManualFile(dupFile.path) },
                                        enabled = !uiState.isCleaning,
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = AmberReview,
                                            uncheckedColor = Color(0xFF64748B),
                                            checkmarkColor = Color(0xFF0B0E14)
                                        )
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = dupFile.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = relPath,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF64748B),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = formatBytes(dupFile.sizeBytes),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFF94A3B8)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (selectedCount > 0 && !uiState.isCleaning) {
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .background(Color(0xFF2A1419), RoundedCornerShape(14.dp))
                .border(1.dp, CrimsonBlocked.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "$selectedCount ausgewählt · ${formatBytes(selectedBytes)}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFFEE2E2)
                )
                Text(
                    text = "Löschen nach Dry-Run-Bestätigung",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFFCA5A5)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onClearManualSelection) {
                    Text("Leeren", color = Color(0xFFCBD5E1))
                }
                Button(
                    onClick = onRequestManualDelete,
                    enabled = !uiState.isScanning,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CrimsonBlocked,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Löschen", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    }
}

@Composable
private fun AppsTab(
    uiState: CleanDroidUiState,
    shizukuState: ShizukuConnectionState,
    accessibilityState: AccessibilityCleanState,
    exclusions: List<ExclusionRuleEntity>,
    onToggleApp: (String) -> Unit,
    onSelectAllApps: (List<String>) -> Unit,
    onClearAppSelection: () -> Unit,
    onCleanSelectedApps: () -> Unit,
    onStartSelectedAccessibility: () -> Unit,
    onStartAllAccessibility: () -> Unit,
    onCancelAccessibility: () -> Unit,
    onRequestGlobalTrim: () -> Unit,
    onCancelCleaning: () -> Unit,
    onExcludePackage: (String, String) -> Unit,
    onRemoveExclusion: (String) -> Unit,
    onClearAllExclusions: () -> Unit
) {
    val context = LocalContext.current
    var sortByCache by remember { mutableStateOf(true) }
    var searchQuery by remember { mutableStateOf("") }
    val rawApps = uiState.scanResult?.apps.orEmpty()
    val sortedApps = remember(rawApps, sortByCache, searchQuery) {
        val q = searchQuery.trim()
        val filtered = if (q.isEmpty()) {
            rawApps
        } else {
            rawApps.filter {
                it.appName.contains(q, ignoreCase = true) ||
                    it.packageName.contains(q, ignoreCase = true)
            }
        }
        if (sortByCache) {
            filtered.sortedByDescending { it.cacheBytes }
        } else {
            filtered.sortedByDescending { it.totalBytes }
        }
    }
    val selectableApps = remember(sortedApps) {
        sortedApps.filter { !it.isExcluded && !it.isWorkProfileOrManaged && it.cacheBytes > 0L }
    }
    val selectablePackages = remember(selectableApps) { selectableApps.map { it.packageName } }
    val totalCleanableCache = remember(selectableApps) { selectableApps.sumOf { it.cacheBytes } }
    val allSelected = selectablePackages.isNotEmpty() && selectablePackages.all { it in uiState.selectedAppPackages }

    val selectedApps = sortedApps.filter { it.packageName in uiState.selectedAppPackages }
    val selectedCount = selectedApps.size
    val selectedCacheBytes = selectedApps.sumOf { it.cacheBytes }
    val isAnyCleaningActive = uiState.isCleaning || accessibilityState.isRunning

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = 16.dp,
                end = 16.dp,
                bottom = if (selectedCount > 0 && !isAnyCleaningActive) 128.dp else 16.dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (accessibilityState.isRunning) {
                item {
                    val progress = if (accessibilityState.totalCount > 0) {
                        (accessibilityState.currentIndex.toFloat() / accessibilityState.totalCount.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0E2419), RoundedCornerShape(14.dp))
                            .border(1.dp, EmeraldSafe.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                            .padding(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = EmeraldSafe
                                )
                                Text(
                                    text = "Auto-Cache (${accessibilityState.currentIndex + 1}/${accessibilityState.totalCount}): ${accessibilityState.currentAppName}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            TextButton(onClick = onCancelAccessibility) {
                                Text("Abbrechen", color = CrimsonBlocked, maxLines = 1, softWrap = false)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                            color = EmeraldSafe,
                            trackColor = Color(0xFF1B2230)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Geleert: ${accessibilityState.cleanedCount} · Bereits leer: ${accessibilityState.alreadyEmptyCount} · Übersprungen: ${accessibilityState.skippedCount}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFF86EFAC)
                        )
                    }
                }
            }

            if (uiState.isCleaning) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SlateSurface, RoundedCornerShape(14.dp))
                            .border(1.dp, Color(0xFF293347), RoundedCornerShape(14.dp))
                            .padding(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = SkyAccent
                                )
                                Text(
                                    text = uiState.cleaningStatusText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            TextButton(onClick = onCancelCleaning) {
                                Text("Abbrechen", color = CrimsonBlocked, maxLines = 1, softWrap = false)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        if (uiState.cleaningCompletedCount == 0) {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = SkyAccent,
                                trackColor = Color(0xFF1B2230)
                            )
                        } else {
                            LinearProgressIndicator(
                                progress = { uiState.cleaningProgressFraction },
                                modifier = Modifier.fillMaxWidth(),
                                color = SkyAccent,
                                trackColor = Color(0xFF1B2230)
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Laufzeit: ${uiState.cleaningElapsedSeconds} s · Freigegeben: ${formatBytes(uiState.cleaningLiveFreedBytes)} · OK: ${uiState.cleaningSucceededCount}/${uiState.cleaningTotalCount}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = EmeraldSafe
                        )
                    }
                }
            }

            val appsStatusMsg = uiState.statusMessage
            if (!uiState.isCleaning && !appsStatusMsg.isNullOrBlank()) {
                item {
                    val fallbackPkgs = uiState.lastReport?.fallbackRequiredPackages.orEmpty()
                    val freedBytes = uiState.lastReport?.measuredFreedBytes ?: 0L
                    val hadOnlyFallbacks = (uiState.lastReport?.succeededCount ?: 1) == 0 && freedBytes < 1024L * 1024L && fallbackPkgs.isNotEmpty()
                    val hasWorkProfile = rawApps.any { it.isWorkProfileOrManaged }
                    val accentColor = if (hadOnlyFallbacks) AmberReview else EmeraldSafe
                    val bgColor = if (hadOnlyFallbacks) Color(0xFF271D0E) else Color(0xFF0E2419)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(bgColor, RoundedCornerShape(14.dp))
                            .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                            .padding(12.dp)
                    ) {
                        Text(
                            text = if (hadOnlyFallbacks) "Android 17: Einzel-Cache blockiert" else "Bereinigungsbericht",
                            style = MaterialTheme.typography.labelMedium,
                            color = accentColor,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (hadOnlyFallbacks) {
                                "Android 17 erlaubt ohne Root kein direktes Leeren interner Einzel-App-Caches (und bei aktiven Ausschlüssen wird globales Trimming geschützt pausiert). Nutze den Android-Dialog oder globales Shizuku-Trimming."
                            } else {
                                appsStatusMsg
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFE2E8F0)
                        )
                        if (fallbackPkgs.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        context.startActivity(PermissionHelper.createNativeAppDetailsIntent(fallbackPkgs.first()))
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text("App-Cache-Dialog", color = SkyAccent, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                                }
                                if (shizukuState == ShizukuConnectionState.CONNECTED_READY && !hasWorkProfile) {
                                    Button(
                                        onClick = onRequestGlobalTrim,
                                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldSafe, contentColor = Color(0xFF052E16)),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        Text("Alle Caches trimmen", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (exclusions.isNotEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF271D0E), RoundedCornerShape(14.dp))
                            .border(1.dp, AmberReview.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Ausschlussliste (${exclusions.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = AmberReview,
                                fontWeight = FontWeight.SemiBold
                            )
                            TextButton(
                                onClick = onClearAllExclusions,
                                enabled = !uiState.isCleaning,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text("Alle freigeben", color = EmeraldSafe, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                            }
                        }
                        Text(
                            text = "Solange Ausschlüsse aktiv sind, wird automatisches globales Shizuku-Trimming zum Schutz pausiert.",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFFDE68A)
                        )
                        exclusions.forEach { rule ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "• ${rule.displayLabel}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFE2E8F0),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = { onRemoveExclusion(rule.targetValue) },
                                    enabled = !uiState.isCleaning,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text("Freigeben", color = SkyAccent, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
            }

            item {
                val hasWorkProfile = rawApps.any { it.isWorkProfileOrManaged }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SlateSurface, RoundedCornerShape(14.dp))
                        .border(1.dp, Color(0xFF293347), RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Apps (${sortedApps.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Bereinigbarer Cache: ${formatBytes(totalCleanableCache)}",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = SkyAccent
                            )
                        }
                        if (selectablePackages.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    if (allSelected) onClearAppSelection()
                                    else onSelectAllApps(selectablePackages)
                                },
                                enabled = !uiState.isCleaning && !uiState.isScanning
                            ) {
                                Text(
                                    text = if (allSelected) "Keine wählen" else "Alle anhaken (${selectablePackages.size})",
                                    color = EmeraldSafe,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    if (totalCleanableCache > 0L) {
                        Button(
                            onClick = onStartAllAccessibility,
                            enabled = !isAnyCleaningActive && !uiState.isScanning,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = EmeraldSafe,
                                contentColor = Color(0xFF052E16)
                            )
                        ) {
                            Icon(Icons.Outlined.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(
                                text = if (uiState.isAccessibilityEnabled) {
                                    "Alle App-Caches automatisch leeren (ohne Root)"
                                } else {
                                    "Auto-Cache ohne Root einrichten & starten"
                                },
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (shizukuState == ShizukuConnectionState.CONNECTED_READY && !hasWorkProfile && totalCleanableCache > 0L) {
                        OutlinedButton(
                            onClick = onRequestGlobalTrim,
                            enabled = !isAnyCleaningActive && !uiState.isScanning,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Alle App-Caches via Shizuku trimmen",
                                color = SkyAccent,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { sortByCache = true },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "Nach Cache",
                                color = if (sortByCache) SkyAccent else Color(0xFF94A3B8),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        OutlinedButton(
                            onClick = { sortByCache = false },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "Nach Gesamtgröße",
                                color = if (!sortByCache) SkyAccent else Color(0xFF94A3B8),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("App suchen (Name oder Paket)…", color = Color(0xFF64748B)) },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, tint = Color(0xFF64748B)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SkyAccent,
                            unfocusedBorderColor = Color(0xFF293347),
                            focusedTextColor = Color(0xFFF1F5F9),
                            unfocusedTextColor = Color(0xFFF1F5F9)
                        )
                    )
                }
            }

            items(sortedApps, key = { it.packageName }) { app ->
                val canSelect = !app.isExcluded && !app.isWorkProfileOrManaged && app.cacheBytes > 0L
                val isChecked = app.packageName in uiState.selectedAppPackages

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (isChecked) Color(0xFF132620) else SlateSurface,
                            RoundedCornerShape(12.dp)
                        )
                        .border(
                            1.dp,
                            if (isChecked) EmeraldSafe.copy(alpha = 0.65f) else Color(0xFF293347),
                            RoundedCornerShape(12.dp)
                        )
                        .clickable(enabled = canSelect && !uiState.isCleaning) {
                            onToggleApp(app.packageName)
                        }
                        .padding(start = 6.dp, end = 14.dp, top = 10.dp, bottom = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = isChecked,
                            onCheckedChange = if (canSelect && !uiState.isCleaning) {
                                { onToggleApp(app.packageName) }
                            } else null,
                            enabled = canSelect && !uiState.isCleaning,
                            colors = CheckboxDefaults.colors(
                                checkedColor = EmeraldSafe,
                                uncheckedColor = Color(0xFF64748B),
                                checkmarkColor = Color(0xFF052E16)
                            )
                        )
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = app.appName,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = app.packageName,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF94A3B8),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = formatBytes(app.totalBytes),
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    Text(
                        text = "Cache: ${formatBytes(app.cacheBytes)} · Daten: ${formatBytes(app.dataBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = SkyAccent,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 48.dp, top = 2.dp)
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 48.dp, top = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when {
                                app.isWorkProfileOrManaged -> "Arbeitsprofil geschützt"
                                app.isExcluded -> "Ausgeschlossen"
                                else -> ""
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberReview,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = {
                                    context.startActivity(PermissionHelper.createNativeAppDetailsIntent(app.packageName))
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "Android-Dialog",
                                    color = SkyAccent,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            if (!app.isWorkProfileOrManaged) {
                                if (app.isExcluded) {
                                    TextButton(
                                        onClick = { onRemoveExclusion(app.packageName) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = "Freigeben",
                                            color = EmeraldSafe,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                } else {
                                    TextButton(
                                        onClick = { onExcludePackage(app.packageName, app.appName) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = "Ausschließen",
                                            color = AmberReview,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (selectedCount > 0 && !isAnyCleaningActive) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .background(Color(0xFF0E2419), RoundedCornerShape(14.dp))
                    .border(1.dp, EmeraldSafe.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "$selectedCount Apps · ${formatBytes(selectedCacheBytes)}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFDCFCE7),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Nur App-Cache (Dry-Run)",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF86EFAC),
                            maxLines = 1
                        )
                    }
                    TextButton(
                        onClick = onClearAppSelection,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("Auswahl leeren", color = Color(0xFFCBD5E1), style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onStartSelectedAccessibility,
                        enabled = !uiState.isScanning,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldSafe,
                            contentColor = Color(0xFF052E16)
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Outlined.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("Auto-Cache", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = onCleanSelectedApps,
                        enabled = !uiState.isScanning,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text("Shizuku-Cache", color = SkyAccent, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsAndSetupTab(
    checks: List<DiagnosticCheck>,
    debugLogs: List<String>,
    shizukuState: ShizukuConnectionState,
    isAccessibilityEnabled: Boolean,
    scheduleFrequency: ScheduleFrequency,
    notificationsEnabled: Boolean,
    onRequestShizuku: () -> Unit,
    onRefreshDiagnostics: () -> Unit,
    onScheduleChange: (ScheduleFrequency) -> Unit,
    onNotificationsChange: (Boolean) -> Unit,
    onBuildDebugReport: () -> String
) {
    val context = LocalContext.current
    var copiedDiag by remember { mutableIntStateOf(0) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SlateSurface, RoundedCornerShape(14.dp))
                    .border(1.dp, Color(0xFF293347), RoundedCornerShape(14.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Einrichtungsassistent & Berechtigungen", fontWeight = FontWeight.SemiBold)
                OutlinedButton(
                    onClick = { context.startActivity(PermissionHelper.createUsageAccessIntent()) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("1. Nutzungszugriff (StorageStatsManager) öffnen") }
                OutlinedButton(
                    onClick = { context.startActivity(PermissionHelper.createAllFilesAccessIntent(context)) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("2. Speicherzugriff (MANAGE_EXTERNAL_STORAGE) öffnen") }
                Button(
                    onClick = {
                        when (shizukuState) {
                            ShizukuConnectionState.BINDER_NOT_RUNNING -> openShizukuApp(context)
                            ShizukuConnectionState.PERMISSION_REQUIRED -> onRequestShizuku()
                            else -> onRefreshDiagnostics()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = when (shizukuState) {
                            ShizukuConnectionState.CONNECTED_READY -> EmeraldSafe
                            ShizukuConnectionState.BINDER_NOT_RUNNING -> AmberReview
                            else -> SkyAccent
                        },
                        contentColor = Color(0xFF0B0E14)
                    )
                ) {
                    Text(
                        text = when (shizukuState) {
                            ShizukuConnectionState.BINDER_NOT_RUNNING -> "3. Shizuku-App öffnen (Dienst starten)"
                            ShizukuConnectionState.PERMISSION_REQUIRED -> "3. Shizuku-Berechtigung anfordern"
                            ShizukuConnectionState.CONNECTED_READY -> "3. Shizuku verbunden (CONNECTED_READY)"
                            else -> "3. Shizuku prüfen (${shizukuState.name})"
                        },
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = { context.startActivity(PermissionHelper.createOwnAppInfoIntent(context)) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "4a. App-Info öffnen (3-Punkte → Eingeschränkte Einstellungen)",
                        maxLines = 2
                    )
                }
                Button(
                    onClick = { context.startActivity(PermissionHelper.createAccessibilitySettingsIntent()) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isAccessibilityEnabled) EmeraldSafe else SkyAccent,
                        contentColor = Color(0xFF0B0E14)
                    )
                ) {
                    Text(
                        text = if (isAccessibilityEnabled) {
                            "4b. Bedienungshilfe-Automatik aktiv ✓"
                        } else {
                            "4b. Bedienungshilfe-Automatik aktivieren (ohne Root)"
                        },
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = { context.startActivity(PermissionHelper.createNativeStorageManagerIntent()) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Nativen Android-Speichermanager (Fallback) öffnen") }
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SlateSurface, RoundedCornerShape(14.dp))
                    .border(1.dp, Color(0xFF293347), RoundedCornerShape(14.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Automatische Bereinigung (WorkManager)", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ScheduleFrequency.entries.forEach { freq ->
                        val label = when (freq) {
                            ScheduleFrequency.OFF -> "Aus"
                            ScheduleFrequency.DAILY -> "Täglich"
                            ScheduleFrequency.WEEKLY -> "Wöchentlich"
                        }
                        OutlinedButton(onClick = { onScheduleChange(freq) }) {
                            Text(
                                text = label,
                                color = if (scheduleFrequency == freq) EmeraldSafe else Color(0xFF94A3B8),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Benachrichtigung nach Bereinigung")
                    Switch(checked = notificationsEnabled, onCheckedChange = onNotificationsChange)
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Diagnosemodus", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        copyToClipboard(context, onBuildDebugReport())
                        copiedDiag++
                    }) {
                        Text(
                            if (copiedDiag > 0) "Kopiert ✓" else "Debug kopieren",
                            color = EmeraldSafe
                        )
                    }
                    TextButton(onClick = onRefreshDiagnostics) { Text("Erneut prüfen", color = SkyAccent) }
                }
            }
        }

        items(checks) { check ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SlateSurface, RoundedCornerShape(12.dp))
                    .border(1.dp, Color(0xFF293347), RoundedCornerShape(12.dp))
                    .padding(14.dp)
            ) {
                Text(
                    text = "${if (check.passed) "OK" else "PRÜFEN"} · ${check.title}",
                    color = if (check.passed) EmeraldSafe else AmberReview,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(check.detail, style = MaterialTheme.typography.bodySmall, color = Color(0xFFCBD5E1))
                check.recommendation?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = SkyAccent)
                }
            }
        }

        if (debugLogs.isNotEmpty()) {
            item {
                DebugConsoleBox(
                    logs = debugLogs.takeLast(40),
                    copiedCounter = copiedDiag,
                    onCopy = {
                        copyToClipboard(context, onBuildDebugReport())
                        copiedDiag++
                    }
                )
            }
        }
    }
}

@Composable
private fun HistoryTab(
    history: List<CleaningHistoryEntity>,
    totalFreedBytes: Long,
    onClearHistory: () -> Unit
) {
    val formatter = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SlateSurface, RoundedCornerShape(14.dp))
                    .border(1.dp, Color(0xFF293347), RoundedCornerShape(14.dp))
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Real freigegebener Speicher (Gesamt)", color = Color(0xFF94A3B8), style = MaterialTheme.typography.bodySmall)
                    Text(
                        formatBytes(totalFreedBytes),
                        style = MaterialTheme.typography.headlineMedium,
                        color = EmeraldSafe,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
                if (history.isNotEmpty()) {
                    TextButton(onClick = onClearHistory) {
                        Text("Leeren", color = Color(0xFF94A3B8), maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        if (history.isEmpty()) {
            item {
                Text(
                    text = "Noch keine Bereinigungen protokolliert. Starte eine sichere Bereinigung über Übersicht oder Apps.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94A3B8),
                    modifier = Modifier.padding(8.dp)
                )
            }
        } else {
            items(history) { item ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SlateSurface, RoundedCornerShape(12.dp))
                        .border(1.dp, Color(0xFF293347), RoundedCornerShape(12.dp))
                        .padding(14.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatter.format(Date(item.timestampMillis)), fontFamily = FontFamily.Monospace)
                        Text(formatBytes(item.measuredFreedBytes), color = EmeraldSafe, fontFamily = FontFamily.Monospace)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(item.summary, style = MaterialTheme.typography.bodySmall, color = Color(0xFFCBD5E1))
                }
            }
        }
    }
}

@Composable
private fun DryRunReviewDialog(
    plan: DryRunPlan,
    excludedPackageCount: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SlateSurface,
        title = { Text("Dry-Run-Vorschau vor Bereinigung", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Geplante sichere Aktionen: ${plan.actions.size} · Geschützte/übersprungene Elemente: ${plan.skippedItems.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94A3B8)
                )
                Text(
                    "Geschätzte Freigabe: ${formatBytes(plan.totalEstimatedBytes)}",
                    color = EmeraldSafe,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace
                )
                HorizontalDivider(color = Color(0xFF293347))
                plan.actions.take(6).forEach { act ->
                    Text(
                        text = "• ${act.targetLabel} (${act.method.name})${act.exactCommand?.let { "\n  $it" } ?: ""}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
                if (excludedPackageCount > 0 && plan.actions.any { it.method == CleaningMethod.SHIZUKU_CACHE_ONLY }) {
                    Text(
                        "Hinweis: $excludedPackageCount aktive App-Ausschlüsse. Falls Android 17 den Einzel-Befehl blockiert, pausiert der Schutz das automatische System-Trimming.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AmberReview
                    )
                }
                if (plan.actions.any { it.method == CleaningMethod.NATIVE_ANDROID_FALLBACK }) {
                    Text(
                        "Hinweis: Ohne aktives Shizuku werden App-Caches über native Android-Dialoge angeboten.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AmberReview
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldSafe, contentColor = Color(0xFF052E16))
            ) { Text("Sicher ausführen") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen", color = CrimsonBlocked) }
        }
    )
}

@Composable
private fun ManualDeleteConfirmDialog(
    paths: List<String>,
    totalBytes: Long,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SlateSurface,
        title = { Text("Ausgewählte Dateien löschen (Dry-Run)", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Du löschst ${paths.size} manuell ausgewählte Datei(en) dauerhaft aus dem Benutzerspeicher. Systemverzeichnisse und App-Daten bleiben strikt geschützt.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFCBD5E1)
                )
                Text(
                    text = "Geschätzte Freigabe: ${formatBytes(totalBytes)}",
                    color = AmberReview,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace
                )
                HorizontalDivider(color = Color(0xFF293347))
                paths.take(8).forEach { p ->
                    val short = p.removePrefix("/storage/emulated/0/").removePrefix("/sdcard/")
                    Text(
                        text = "• $short",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (paths.size > 8) {
                    Text(
                        text = "… und ${paths.size - 8} weitere Dateien",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF94A3B8)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = CrimsonBlocked, contentColor = Color.White)
            ) {
                Text("${paths.size} Dateien löschen")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen", color = Color(0xFF94A3B8)) }
        }
    )
}

@Composable
private fun GlobalTrimConfirmDialog(
    excludedCount: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SlateSurface,
        title = { Text("Alle App-Caches global trimmen (Dry-Run)", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Führt den offiziellen Shizuku-Befehl 'cmd package trim-caches' aus. Es werden ausschließlich App-Caches geleert – niemals Benutzerdaten, Logins, Fotos oder Datenbanken.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFCBD5E1)
                )
                if (excludedCount > 0) {
                    Text(
                        text = "Hinweis: Du hast aktuell $excludedCount ausgeschlossene App(s). Androids globales System-Trimming nimmt Ausschlüsse nicht aus (Userdaten bleiben aber 100 % unberührt).",
                        style = MaterialTheme.typography.bodySmall,
                        color = AmberReview
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldSafe, contentColor = Color(0xFF052E16))
            ) {
                Text("Jetzt global trimmen")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen", color = Color(0xFF94A3B8)) }
        }
    )
}

@Composable
private fun AccessibilityDryRunDialog(
    targets: List<AccessibilityCleanTarget>,
    isAccessibilityEnabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val context = LocalContext.current
    val totalEstimatedBytes = targets.sumOf { it.estimatedCacheBytes }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SlateSurface,
        title = { Text("Auto-Cache ohne Root (Dry-Run)", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Öffnet für ${targets.size} ausgewählte App(s) nacheinander die offizielle Android-App-Info und tippt ausschließlich auf „Speicher und Cache“ → „Cache leeren“.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFCBD5E1)
                )
                Text(
                    text = "Geschätzter Cache: ${formatBytes(totalEstimatedBytes)}",
                    color = EmeraldSafe,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "Sicherheitsgarantie: „Speicherinhalt löschen“, „Daten löschen“, Logins, Arbeitsprofile und ausgeschlossene Apps sind strikt blockiert.",
                    style = MaterialTheme.typography.labelSmall,
                    color = SkyAccent
                )
                HorizontalDivider(color = Color(0xFF293347))
                targets.take(6).forEach { target ->
                    Text(
                        text = "• ${target.appName} (${formatBytes(target.estimatedCacheBytes)})",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (targets.size > 6) {
                    Text(
                        text = "… und ${targets.size - 6} weitere Apps",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF94A3B8)
                    )
                }
                if (!isAccessibilityEnabled) {
                    HorizontalDivider(color = Color(0xFF293347))
                    Text(
                        text = "Einmalige Einrichtung (Android 13–17 Sideload-Schutz):",
                        style = MaterialTheme.typography.labelMedium,
                        color = AmberReview,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedButton(
                        onClick = { context.startActivity(PermissionHelper.createOwnAppInfoIntent(context)) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "1. App-Info → 3-Punkte → Eingeschränkte Einst.",
                            color = AmberReview,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        onClick = { context.startActivity(PermissionHelper.createAccessibilitySettingsIntent()) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = SkyAccent, contentColor = Color(0xFF0B0E14))
                    ) {
                        Text(
                            text = "2. Bedienungshilfe „CleanDroid Pro“ aktivieren",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = isAccessibilityEnabled,
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldSafe, contentColor = Color(0xFF052E16))
            ) {
                Text("Auto-Cache starten (${targets.size})")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen", color = Color(0xFF94A3B8)) }
        }
    )
}

@Composable
private fun DebugConsoleBox(
    logs: List<String>,
    copiedCounter: Int,
    onCopy: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF070A10), RoundedCornerShape(10.dp))
            .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "DEBUG-LOG (Build v${de.cleandroid.pro.BuildConfig.VERSION_NAME})",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = Color(0xFF94A3B8)
            )
            TextButton(onClick = onCopy) {
                Text(
                    text = if (copiedCounter > 0) "Log kopiert ✓" else "Debug-Log kopieren",
                    style = MaterialTheme.typography.labelSmall,
                    color = EmeraldSafe
                )
            }
        }
        logs.forEach { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = when {
                    line.contains("TIMEOUT", ignoreCase = true) || line.contains("EXCEPTION", ignoreCase = true) -> AmberReview
                    line.contains("OK [") || line.contains("erfolgreich", ignoreCase = true) -> EmeraldSafe
                    else -> Color(0xFFCBD5E1)
                }
            )
        }
    }
}

private fun copyToClipboard(context: android.content.Context, text: String) {
    val cm = context.getSystemService(android.content.ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(android.content.ClipData.newPlainText("CleanDroid Pro Debug Log", text))
}

private fun openShizukuApp(context: android.content.Context) {
    val launchIntent = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
    if (launchIntent != null) {
        context.startActivity(launchIntent)
    } else {
        context.startActivity(PermissionHelper.createNativeStorageManagerIntent())
    }
}

private fun formatBytes(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L * 1024L -> String.format(Locale.GERMANY, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> String.format(Locale.GERMANY, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.GERMANY, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

private fun formatGb(bytes: Long): String =
    String.format(Locale.GERMANY, "%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
