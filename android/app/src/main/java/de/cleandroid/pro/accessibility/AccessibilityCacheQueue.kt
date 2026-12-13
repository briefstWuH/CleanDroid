package de.cleandroid.pro.accessibility

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class AccessibilityCleanTarget(
    val packageName: String,
    val appName: String,
    val estimatedCacheBytes: Long
)

data class AccessibilityCleanReport(
    val startedAtMillis: Long,
    val finishedAtMillis: Long,
    val totalRequested: Int,
    val cleanedCount: Int,
    val alreadyEmptyCount: Int,
    val skippedCount: Int,
    val cancelled: Boolean,
    val availableBeforeBytes: Long,
    val availableAfterBytes: Long,
    val measuredFreedBytes: Long,
    val estimatedFreedBytes: Long,
    val logs: List<String>
)

data class AccessibilityCleanState(
    val isServiceConnected: Boolean = false,
    val isRunning: Boolean = false,
    val currentIndex: Int = 0,
    val totalCount: Int = 0,
    val currentAppName: String = "",
    val currentPackageName: String = "",
    val cleanedCount: Int = 0,
    val alreadyEmptyCount: Int = 0,
    val skippedCount: Int = 0,
    val lastFinishedReport: AccessibilityCleanReport? = null
)

/**
 * In-process coordinator between CleanDroidViewModel and CacheAccessibilityService.
 * Strictly idle until the user explicitly confirms a Dry-Run queue.
 */
object AccessibilityCacheQueue {

    private val _state = MutableStateFlow(AccessibilityCleanState())
    val state: StateFlow<AccessibilityCleanState> = _state.asStateFlow()

    @Volatile
    private var queue: List<AccessibilityCleanTarget> = emptyList()

    @Volatile
    private var startedAtMillis: Long = 0L

    @Volatile
    private var availableBeforeBytes: Long = 0L

    @Volatile
    private var estimatedTotalBytes: Long = 0L

    private val sessionLogs = mutableListOf<String>()

    @Volatile
    var onQueueStarted: (() -> Unit)? = null

    @Volatile
    var onQueueCancelled: (() -> Unit)? = null

    fun setServiceConnected(connected: Boolean) {
        _state.update { it.copy(isServiceConnected = connected) }
    }

    @Synchronized
    fun startQueue(
        targets: List<AccessibilityCleanTarget>,
        availableBeforeBytes: Long
    ): Boolean {
        if (targets.isEmpty()) return false
        queue = targets
        startedAtMillis = System.currentTimeMillis()
        this.availableBeforeBytes = availableBeforeBytes
        estimatedTotalBytes = targets.sumOf { it.estimatedCacheBytes }
        sessionLogs.clear()
        sessionLogs.add("Auto-Cache gestartet: ${targets.size} ausgewählte App(s)")

        val first = targets.first()
        _state.value = _state.value.copy(
            isRunning = true,
            currentIndex = 0,
            totalCount = targets.size,
            currentAppName = first.appName,
            currentPackageName = first.packageName,
            cleanedCount = 0,
            alreadyEmptyCount = 0,
            skippedCount = 0,
            lastFinishedReport = null
        )
        onQueueStarted?.invoke()
        return true
    }

    @Synchronized
    fun currentTarget(): AccessibilityCleanTarget? {
        val st = _state.value
        if (!st.isRunning) return null
        return queue.getOrNull(st.currentIndex)
    }

    @Synchronized
    fun completeCurrentAndAdvance(
        cleaned: Boolean,
        alreadyEmpty: Boolean,
        detail: String,
        measureAvailableAfterBytes: () -> Long
    ): AccessibilityCleanTarget? {
        val st = _state.value
        if (!st.isRunning) return null
        val cur = queue.getOrNull(st.currentIndex)
        if (cur != null) {
            sessionLogs.add("[${st.currentIndex + 1}/${queue.size}] ${cur.appName}: $detail")
        }

        val nextCleaned = st.cleanedCount + if (cleaned) 1 else 0
        val nextAlreadyEmpty = st.alreadyEmptyCount + if (!cleaned && alreadyEmpty) 1 else 0
        val nextSkipped = st.skippedCount + if (!cleaned && !alreadyEmpty) 1 else 0
        val nextIndex = st.currentIndex + 1

        if (nextIndex >= queue.size) {
            finishInternal(
                cleanedCount = nextCleaned,
                alreadyEmptyCount = nextAlreadyEmpty,
                skippedCount = nextSkipped,
                cancelled = false,
                availableAfterBytes = measureAvailableAfterBytes()
            )
            return null
        }

        val next = queue[nextIndex]
        _state.update {
            it.copy(
                currentIndex = nextIndex,
                currentAppName = next.appName,
                currentPackageName = next.packageName,
                cleanedCount = nextCleaned,
                alreadyEmptyCount = nextAlreadyEmpty,
                skippedCount = nextSkipped
            )
        }
        return next
    }

    @Synchronized
    fun cancelQueue(measureAvailableAfterBytes: () -> Long) {
        val st = _state.value
        if (!st.isRunning) return
        sessionLogs.add("Auto-Cache durch Benutzer abgebrochen (${st.cleanedCount} geleert)")
        finishInternal(
            cleanedCount = st.cleanedCount,
            alreadyEmptyCount = st.alreadyEmptyCount,
            skippedCount = st.skippedCount,
            cancelled = true,
            availableAfterBytes = measureAvailableAfterBytes()
        )
        onQueueCancelled?.invoke()
    }

    @Synchronized
    private fun finishInternal(
        cleanedCount: Int,
        alreadyEmptyCount: Int,
        skippedCount: Int,
        cancelled: Boolean,
        availableAfterBytes: Long
    ) {
        val freed = (availableAfterBytes - availableBeforeBytes).coerceAtLeast(0L)
        val report = AccessibilityCleanReport(
            startedAtMillis = startedAtMillis,
            finishedAtMillis = System.currentTimeMillis(),
            totalRequested = queue.size,
            cleanedCount = cleanedCount,
            alreadyEmptyCount = alreadyEmptyCount,
            skippedCount = skippedCount,
            cancelled = cancelled,
            availableBeforeBytes = availableBeforeBytes,
            availableAfterBytes = availableAfterBytes,
            measuredFreedBytes = freed,
            estimatedFreedBytes = estimatedTotalBytes,
            logs = sessionLogs.toList()
        )
        queue = emptyList()
        _state.update {
            it.copy(
                isRunning = false,
                currentAppName = "",
                currentPackageName = "",
                cleanedCount = cleanedCount,
                alreadyEmptyCount = alreadyEmptyCount,
                skippedCount = skippedCount,
                lastFinishedReport = report
            )
        }
    }

    fun consumeFinishedReport(): AccessibilityCleanReport? {
        val report = _state.value.lastFinishedReport ?: return null
        _state.update { it.copy(lastFinishedReport = null) }
        return report
    }
}
