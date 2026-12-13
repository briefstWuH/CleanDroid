package de.cleandroid.pro.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Intent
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
 * 4. Watchdog timeout prevents hanging on unusual system apps and always returns to CleanDroid Pro.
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

    private val watchdogRunnable = Runnable {
        if (!AccessibilityCacheQueue.state.value.isRunning) return@Runnable
        val reason = when (phase) {
            StepPhase.WAIT_APP_INFO -> "Speicher & Cache nicht gefunden (Timeout)"
            StepPhase.WAIT_STORAGE_SCREEN -> "Cache leeren nicht verfügbar (Timeout)"
            StepPhase.WAIT_AFTER_CLICK -> "Cache geleert"
            StepPhase.IDLE -> "Übersprungen"
        }
        val wasClicked = phase == StepPhase.WAIT_AFTER_CLICK
        advanceToNext(cleaned = wasClicked, alreadyEmpty = false, detail = reason)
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

        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != SETTINGS_PACKAGE) return
        when (phase) {
            StepPhase.WAIT_APP_INFO -> handleAppInfoScreen(root, now)
            StepPhase.WAIT_STORAGE_SCREEN -> handleStorageScreen(root)
            else -> Unit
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

    private fun handleAppInfoScreen(root: AccessibilityNodeInfo, now: Long) {
        val storageMatch = findFirstMatchingNode(root) { node ->
            AccessibilityCacheMatcher.isStorageSectionLabel(node.text) ||
                AccessibilityCacheMatcher.isStorageSectionLabel(node.contentDescription)
        }

        if (storageMatch != null) {
            val clickable = findClickableAncestor(storageMatch)
            if (clickable != null) {
                val texts = collectSubtreeTexts(clickable)
                if (AccessibilityCacheMatcher.isSafeStorageSectionSubtree(texts) && clickable.isEnabled) {
                    val clicked = clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    if (clicked) {
                        phase = StepPhase.WAIT_STORAGE_SCREEN
                        storageClickElapsedMs = SystemClock.elapsedRealtime()
                        mainHandler.removeCallbacks(pollWindowRunnable)
                        mainHandler.postDelayed(pollWindowRunnable, MIN_STORAGE_SETTLE_MS + 40L)
                        return
                    }
                }
            }
            return
        }

        // Scroll once or twice in case "Speicher & Cache" is below the fold on smaller displays
        if (scrollAttempts < 2 && (now - lastScrollElapsedMs) >= 450L) {
            val scrollable = findFirstScrollable(root)
            if (scrollable != null) {
                scrollAttempts++
                lastScrollElapsedMs = now
                scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            }
        }
    }

    private fun handleStorageScreen(root: AccessibilityNodeInfo) {
        val clearCacheMatch = findFirstMatchingNode(root) { node ->
            AccessibilityCacheMatcher.isClearCacheLabel(node.text) ||
                AccessibilityCacheMatcher.isClearCacheLabel(node.contentDescription)
        } ?: return

        val clickable = findClickableAncestor(clearCacheMatch) ?: return
        val subtreeTexts = collectSubtreeTexts(clickable)

        // HARD SAFETY INVARIANT: Never tap if the clickable container contains any forbidden word
        // (e.g., "Speicherinhalt", "Daten", "Clear storage", "Manage space")
        if (!AccessibilityCacheMatcher.isSafeClearCacheSubtree(subtreeTexts)) {
            advanceToNext(
                cleaned = false,
                alreadyEmpty = false,
                detail = "Sicherheitsstopp: Button-Container enthielt geschützte Beschriftung"
            )
            return
        }

        val isEnabled = clearCacheMatch.isEnabled && clickable.isEnabled
        if (!isEnabled) {
            advanceToNext(
                cleaned = false,
                alreadyEmpty = true,
                detail = "Cache bereits leer (0 B)"
            )
            return
        }

        val clicked = clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        if (clicked) {
            phase = StepPhase.WAIT_AFTER_CLICK
            mainHandler.removeCallbacks(watchdogRunnable)
            mainHandler.removeCallbacks(pollWindowRunnable)
            mainHandler.postDelayed(postClickAdvanceRunnable, POST_CLICK_SETTLE_MS)
        }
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

    private fun findFirstMatchingNode(
        node: AccessibilityNodeInfo?,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        if (predicate(node)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findFirstMatchingNode(child, predicate)
            if (found != null) return found
        }
        return null
    }

    private fun findFirstScrollable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findFirstScrollable(child)
            if (found != null) return found
        }
        return null
    }

    private fun findClickableAncestor(start: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = start
        var depth = 0
        while (current != null && depth < 6) {
            if (current.isClickable) return current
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
        private const val POLL_INTERVAL_MS = 220L
        private const val POST_CLICK_SETTLE_MS = 480L
        private const val BETWEEN_APPS_DELAY_MS = 140L
        private const val PER_APP_WATCHDOG_MS = 5_500L
    }
}
