package de.cleandroid.pro.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import de.cleandroid.pro.MainActivity

/**
 * Optional, strictly scoped AccessibilityService for clearing internal app caches on non-root
 * Android 14-17 devices (such as Pixel 8 Pro) via Android's official Settings UI.
 *
 * Strict safety invariants:
 * 1. Manifest & XML config restrict events strictly to `com.android.settings`.
 * 2. Completely idle unless a user-confirmed Dry-Run queue is actively running.
 * 3. Two-phase per-app state machine:
 *    - Phase 1 (WAIT_APP_INFO): Finds and clicks ONLY "Speicher und Cache" / "Storage & cache".
 *    - Phase 2 (WAIT_STORAGE_SCREEN): Finds and clicks ONLY "Cache leeren" / "Clear cache",
 *      verified via AccessibilityCacheMatcher against a hard denylist forbidding
 *      "Speicherinhalt löschen", "Daten löschen", "Clear storage", "Manage space", etc.
 * 4. Waits for storage size computation ("Wird berechnet…") before treating a disabled button as 0 B.
 * 5. Falls back to verified bounds tap via dispatchGesture if Android 17's Settings node rejects ACTION_CLICK.
 */
class CacheAccessibilityService : AccessibilityService() {

    private enum class StepPhase {
        IDLE,
        WAIT_APP_INFO,
        WAIT_STORAGE_SCREEN,
        WAIT_AFTER_CLICK
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var phase: StepPhase = StepPhase.IDLE
    private var activePackageName: String = ""
    private var stepLaunchElapsedMs: Long = 0L
    private var storageClickElapsedMs: Long = 0L
    private var scrollAttempts: Int = 0
    private var lastScrollElapsedMs: Long = 0L
    private var lastStorageDebugTrace: String = ""

    private val watchdogRunnable = Runnable {
        if (!AccessibilityCacheQueue.state.value.isRunning) return@Runnable
        val snapshot = captureCompactSettingsSnapshot()
        val reason = when (phase) {
            StepPhase.WAIT_APP_INFO -> "Speicher & Cache nicht gefunden (Timeout) $snapshot"
            StepPhase.WAIT_STORAGE_SCREEN -> "Cache leeren nicht verfügbar (Timeout) ${lastStorageDebugTrace.ifBlank { snapshot }}"
            StepPhase.WAIT_AFTER_CLICK -> "Cache geleert"
            StepPhase.IDLE -> "Übersprungen"
        }
        val wasClicked = phase == StepPhase.WAIT_AFTER_CLICK
        advanceToNext(cleaned = wasClicked, alreadyEmpty = false, detail = reason.trim())
    }

    private val postClickAdvanceRunnable = Runnable {
        if (!AccessibilityCacheQueue.state.value.isRunning) return@Runnable
        if (phase == StepPhase.WAIT_AFTER_CLICK) {
            advanceToNext(cleaned = true, alreadyEmpty = false, detail = "Cache geleert")
        }
    }

    private val pollWindowRunnable: Runnable = object : Runnable {
        override fun run() {
            if (!AccessibilityCacheQueue.state.value.isRunning) return
            if (phase == StepPhase.WAIT_APP_INFO || phase == StepPhase.WAIT_STORAGE_SCREEN) {
                processActiveWindow()
                if (phase == StepPhase.WAIT_APP_INFO || phase == StepPhase.WAIT_STORAGE_SCREEN) {
                    mainHandler.postDelayed(this, POLL_INTERVAL_MS)
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        AccessibilityCacheQueue.setServiceConnected(true)
        AccessibilityCacheQueue.onQueueStarted = {
            mainHandler.post { launchCurrentTarget() }
        }
        AccessibilityCacheQueue.onQueueCancelled = {
            mainHandler.post { stopAutomationAndReturnHome(returnToApp = false) }
        }
        if (AccessibilityCacheQueue.state.value.isRunning) {
            mainHandler.post { launchCurrentTarget() }
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanupCallbacks()
        AccessibilityCacheQueue.onQueueStarted = null
        AccessibilityCacheQueue.onQueueCancelled = null
        AccessibilityCacheQueue.setServiceConnected(false)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanupCallbacks()
        AccessibilityCacheQueue.onQueueStarted = null
        AccessibilityCacheQueue.onQueueCancelled = null
        AccessibilityCacheQueue.setServiceConnected(false)
        super.onDestroy()
    }

    override fun onInterrupt() {
        cleanupCallbacks()
        phase = StepPhase.IDLE
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!AccessibilityCacheQueue.state.value.isRunning) return
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg != SETTINGS_PACKAGE) return
        processActiveWindow()
    }

    private fun getSettingsRoots(): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        val active = rootInActiveWindow
        if (active != null && active.packageName?.toString() == SETTINGS_PACKAGE) {
            roots.add(active)
        }
        try {
            windows?.forEach { win ->
                val r = win.root
                if (r != null && r.packageName?.toString() == SETTINGS_PACKAGE && roots.none { it == r }) {
                    roots.add(r)
                }
            }
        } catch (_: Throwable) {
        }
        return roots
    }

    private fun processActiveWindow() {
        if (!AccessibilityCacheQueue.state.value.isRunning) return
        if (phase == StepPhase.IDLE || phase == StepPhase.WAIT_AFTER_CLICK) return

        val now = SystemClock.elapsedRealtime()
        if (phase == StepPhase.WAIT_APP_INFO && (now - stepLaunchElapsedMs) < MIN_SETTLE_MS) {
            return
        }
        if (phase == StepPhase.WAIT_STORAGE_SCREEN && (now - storageClickElapsedMs) < MIN_STORAGE_SETTLE_MS) {
            return
        }

        val roots = getSettingsRoots()
        if (roots.isEmpty()) return

        for (root in roots) {
            when (phase) {
                StepPhase.WAIT_APP_INFO -> {
                    if (handleAppInfoScreen(root, now)) return
                }
                StepPhase.WAIT_STORAGE_SCREEN -> {
                    if (handleStorageScreen(root, now)) return
                }
                else -> return
            }
        }
    }

    private fun launchCurrentTarget() {
        cleanupCallbacks()
        val target = AccessibilityCacheQueue.currentTarget()
        if (target == null) {
            stopAutomationAndReturnHome(returnToApp = true)
            return
        }

        activePackageName = target.packageName
        phase = StepPhase.WAIT_APP_INFO
        stepLaunchElapsedMs = SystemClock.elapsedRealtime()
        storageClickElapsedMs = 0L
        scrollAttempts = 0
        lastScrollElapsedMs = 0L
        lastStorageDebugTrace = ""

        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${target.packageName}")
        ).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TASK or
                Intent.FLAG_ACTIVITY_NO_ANIMATION
        )

        try {
            startActivity(intent)
            mainHandler.postDelayed(watchdogRunnable, PER_APP_WATCHDOG_MS)
            mainHandler.postDelayed(pollWindowRunnable, MIN_SETTLE_MS + 40L)
        } catch (e: Exception) {
            advanceToNext(
                cleaned = false,
                alreadyEmpty = false,
                detail = "App-Info konnte nicht geöffnet werden (${e.javaClass.simpleName})"
            )
        }
    }

    private fun handleAppInfoScreen(root: AccessibilityNodeInfo, now: Long): Boolean {
        val storageMatches = findAllMatchingNodes(root) { node ->
            AccessibilityCacheMatcher.isStorageSectionLabel(node.text) ||
                AccessibilityCacheMatcher.isStorageSectionLabel(node.contentDescription)
        }

        for (match in storageMatches) {
            val clickable = findClickableAncestor(match) ?: match
            val texts = collectSubtreeTexts(clickable)
            if (AccessibilityCacheMatcher.isSafeStorageSectionSubtree(texts) && clickable.isEnabled) {
                val clicked = clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK) ||
                    (clickable != match && match.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                if (clicked) {
                    phase = StepPhase.WAIT_STORAGE_SCREEN
                    storageClickElapsedMs = SystemClock.elapsedRealtime()
                    scrollAttempts = 0
                    lastScrollElapsedMs = 0L
                    mainHandler.removeCallbacks(pollWindowRunnable)
                    mainHandler.postDelayed(pollWindowRunnable, MIN_STORAGE_SETTLE_MS + 40L)
                    return true
                }
            }
        }

        // Scroll up to 4 times in case "Speicher und Cache" is below the fold on Android 17 App-Info
        if (scrollAttempts < 4 && (now - lastScrollElapsedMs) >= 420L) {
            scrollAttempts++
            lastScrollElapsedMs = now
            val scrolled = tryScrollContainerForward(root)
            if (!scrolled || scrollAttempts >= 2) {
                dispatchSafeScrollDownGesture()
            }
        }
        return false
    }

    private fun handleStorageScreen(root: AccessibilityNodeInfo, now: Long): Boolean {
        val elapsedOnStorage = now - storageClickElapsedMs

        val clearCacheMatches = findAllMatchingNodes(root) { node ->
            AccessibilityCacheMatcher.isClearCacheLabel(node.text) ||
                AccessibilityCacheMatcher.isClearCacheLabel(node.contentDescription) ||
                AccessibilityCacheMatcher.isClearCacheLabel(node.stateDescription)
        }

        if (clearCacheMatches.isEmpty()) {
            return false
        }

        var sawDisabledSafeCandidate = false

        for (match in clearCacheMatches) {
            val clickableAncestor = findClickableAncestor(match)
            val ancestorTexts = clickableAncestor?.let { collectSubtreeTexts(it) }.orEmpty()
            val matchTexts = collectSubtreeTexts(match)

            // On Android 17 Material 3 Expressive, the circular icon button can be a clickable sibling
            // inside the same single-button LinearLayout container as the "Cache leeren" TextView.
            val parent = match.parent
            val parentTexts = parent?.let { collectSubtreeTexts(it) }.orEmpty()
            val safeSiblingClickable: AccessibilityNodeInfo? =
                if (parent != null && AccessibilityCacheMatcher.isSafeClearCacheSubtree(parentTexts)) {
                    (0 until parent.childCount)
                        .mapNotNull { idx -> parent.getChild(idx) }
                        .firstOrNull { child -> isNodeActionClickable(child) }
                } else null

            val safeTarget: AccessibilityNodeInfo? = when {
                clickableAncestor != null && AccessibilityCacheMatcher.isSafeClearCacheSubtree(ancestorTexts) -> clickableAncestor
                safeSiblingClickable != null -> safeSiblingClickable
                AccessibilityCacheMatcher.isSafeClearCacheSubtree(matchTexts) -> match
                else -> null
            }

            if (safeTarget == null) {
                lastStorageDebugTrace = "matchBlocked(ancestor=${ancestorTexts.take(4)}, self=${matchTexts.take(4)})"
                continue
            }

            val isEnabled = match.isEnabled && safeTarget.isEnabled
            if (!isEnabled) {
                sawDisabledSafeCandidate = true
                lastStorageDebugTrace = "disabled(id=${safeTarget.viewIdResourceName}, elapsed=${elapsedOnStorage}ms)"
                continue
            }

            // 1. Try standard Accessibility ACTION_CLICK on verified safe target (and match node)
            var clicked = safeTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (!clicked && safeTarget != match) {
                clicked = match.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            if (clicked) {
                onClearCacheTriggered()
                return true
            }

            // 2. Fallback for Android 17 Compose/Material3 Expressive buttons that reject ACTION_CLICK:
            //    Tap the exact verified bounding box center of the "Cache leeren" node via dispatchGesture.
            val bounds = Rect()
            safeTarget.getBoundsInScreen(bounds)
            if (bounds.isEmpty) {
                match.getBoundsInScreen(bounds)
            }
            if (!bounds.isEmpty && bounds.width() > 4 && bounds.height() > 4) {
                if (dispatchSafeSingleTap(bounds.exactCenterX(), bounds.exactCenterY())) {
                    onClearCacheTriggered()
                    return true
                }
            }

            lastStorageDebugTrace = "clickFailed(id=${safeTarget.viewIdResourceName}, c=${safeTarget.isClickable}, b=$bounds)"
        }

        // Wait at least COMPUTE_GRACE_MS before declaring a disabled "Cache leeren" button as already 0 B,
        // because Android Settings temporarily disables it while "Wird berechnet…" runs.
        if (sawDisabledSafeCandidate && elapsedOnStorage >= COMPUTE_GRACE_MS && !isScreenStillComputing(root)) {
            advanceToNext(
                cleaned = false,
                alreadyEmpty = true,
                detail = "Cache bereits leer (0 B)"
            )
            return true
        }

        return false
    }

    private fun onClearCacheTriggered() {
        phase = StepPhase.WAIT_AFTER_CLICK
        mainHandler.removeCallbacks(watchdogRunnable)
        mainHandler.removeCallbacks(pollWindowRunnable)
        mainHandler.postDelayed(postClickAdvanceRunnable, POST_CLICK_SETTLE_MS)
    }

    private fun dispatchSafeSingleTap(x: Float, y: Float): Boolean {
        return try {
            val tapPath = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(tapPath, 0L, 65L)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(gesture, null, null)
        } catch (_: Throwable) {
            false
        }
    }

    private fun dispatchSafeScrollDownGesture(): Boolean {
        return try {
            val dm = resources.displayMetrics
            val x = dm.widthPixels * 0.5f
            val startY = dm.heightPixels * 0.78f
            val endY = dm.heightPixels * 0.26f
            val swipePath = Path().apply {
                moveTo(x, startY)
                lineTo(x, endY)
            }
            val stroke = GestureDescription.StrokeDescription(swipePath, 0L, 260L)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(gesture, null, null)
        } catch (_: Throwable) {
            false
        }
    }

    private fun isScreenStillComputing(root: AccessibilityNodeInfo): Boolean {
        val texts = collectSubtreeTexts(root)
        return texts.any { raw ->
            val norm = AccessibilityCacheMatcher.normalize(raw)
            norm.contains("wird berechnet") || norm.contains("computing") || norm.contains("calculating")
        }
    }

    private fun captureCompactSettingsSnapshot(): String {
        val roots = getSettingsRoots()
        if (roots.isEmpty()) return "[root=null]"
        val allItems = mutableListOf<String>()
        val clickableItems = mutableListOf<String>()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40 || allItems.size >= 80) return
            val label = (node.text ?: node.contentDescription ?: node.stateDescription)
                ?.toString()?.trim()?.replace("\n", " ")
            val shortId = node.viewIdResourceName?.substringAfterLast('/') ?: ""
            if (!label.isNullOrBlank()) {
                val flags = "c=${if (node.isClickable) 1 else 0},e=${if (node.isEnabled) 1 else 0}"
                val entry = if (shortId.isNotEmpty()) "$label($shortId,$flags)" else "$label($flags)"
                allItems.add(entry)
                if (isNodeActionClickable(node) && clickableItems.size < 12) {
                    clickableItems.add(entry)
                }
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
            }
        }
        roots.forEach { walk(it, 0) }
        val btnSummary = clickableItems.joinToString(" | ").take(240)
        val tailSummary = allItems.takeLast(12).joinToString(" | ").take(320)
        return "[BTN: $btnSummary] [TAIL(${allItems.size}): $tailSummary]"
    }

    private fun advanceToNext(cleaned: Boolean, alreadyEmpty: Boolean, detail: String) {
        cleanupCallbacks()
        phase = StepPhase.IDLE
        val next = AccessibilityCacheQueue.completeCurrentAndAdvance(
            cleaned = cleaned,
            alreadyEmpty = alreadyEmpty,
            detail = detail,
            measureAvailableAfterBytes = { measureAvailableDataBytes() }
        )
        if (next != null) {
            mainHandler.postDelayed({ launchCurrentTarget() }, BETWEEN_APPS_DELAY_MS)
        } else {
            stopAutomationAndReturnHome(returnToApp = true)
        }
    }

    private fun stopAutomationAndReturnHome(returnToApp: Boolean) {
        cleanupCallbacks()
        phase = StepPhase.IDLE
        activePackageName = ""
        if (returnToApp) {
            try {
                val returnIntent = Intent(this, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
                startActivity(returnIntent)
            } catch (_: Throwable) {
            }
        }
    }

    private fun cleanupCallbacks() {
        mainHandler.removeCallbacks(watchdogRunnable)
        mainHandler.removeCallbacks(postClickAdvanceRunnable)
        mainHandler.removeCallbacks(pollWindowRunnable)
    }

    private fun measureAvailableDataBytes(): Long {
        return try {
            StatFs(Environment.getDataDirectory().path).availableBytes
        } catch (_: Throwable) {
            0L
        }
    }

    private fun findAllMatchingNodes(
        root: AccessibilityNodeInfo?,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): List<AccessibilityNodeInfo> {
        val matches = mutableListOf<AccessibilityNodeInfo>()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40) return
            if (predicate(node)) {
                matches.add(node)
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
            }
        }
        walk(root, 0)
        return matches
    }

    private fun tryScrollContainerForward(root: AccessibilityNodeInfo?): Boolean {
        val scrollables = mutableListOf<AccessibilityNodeInfo>()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 30) return
            if (node.isScrollable) {
                scrollables.add(node)
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
            }
        }
        walk(root, 0)
        // Prefer RecyclerView / ListView / ScrollView before generic containers
        val sorted = scrollables.sortedByDescending { node ->
            val cls = node.className?.toString().orEmpty()
            when {
                cls.contains("RecyclerView", ignoreCase = true) -> 3
                cls.contains("ListView", ignoreCase = true) -> 2
                cls.contains("ScrollView", ignoreCase = true) -> 1
                else -> 0
            }
        }
        for (candidate in sorted) {
            if (candidate.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                return true
            }
        }
        return false
    }

    private fun isNodeActionClickable(node: AccessibilityNodeInfo): Boolean {
        if (node.isClickable) return true
        return node.actionList?.any { it.id == AccessibilityNodeInfo.ACTION_CLICK } == true
    }

    private fun findClickableAncestor(start: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = start
        var depth = 0
        while (current != null && depth < 8) {
            if (isNodeActionClickable(current)) return current
            current = current.parent
            depth++
        }
        return null
    }

    private fun collectSubtreeTexts(node: AccessibilityNodeInfo): List<CharSequence?> {
        val result = mutableListOf<CharSequence?>()
        fun walk(current: AccessibilityNodeInfo?, depth: Int) {
            if (current == null || depth > 8) return
            if (!current.text.isNullOrBlank()) result.add(current.text)
            if (!current.contentDescription.isNullOrBlank()) result.add(current.contentDescription)
            if (!current.stateDescription.isNullOrBlank()) result.add(current.stateDescription)
            for (i in 0 until current.childCount) {
                walk(current.getChild(i), depth + 1)
            }
        }
        walk(node, 0)
        return result
    }

    companion object {
        private const val SETTINGS_PACKAGE = "com.android.settings"
        private const val MIN_SETTLE_MS = 320L
        private const val MIN_STORAGE_SETTLE_MS = 220L
        private const val COMPUTE_GRACE_MS = 1_300L
        private const val POLL_INTERVAL_MS = 200L
        private const val POST_CLICK_SETTLE_MS = 550L
        private const val BETWEEN_APPS_DELAY_MS = 140L
        private const val PER_APP_WATCHDOG_MS = 6_000L
    }
}
