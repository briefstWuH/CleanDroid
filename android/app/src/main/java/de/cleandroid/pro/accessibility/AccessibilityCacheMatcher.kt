package de.cleandroid.pro.accessibility

import java.util.Locale

/**
 * Pure, unit-tested safety matcher for CleanDroid Pro's optional AccessibilityService.
 *
 * Security invariant:
 * - Only matches the "Speicher & Cache" / "Storage & cache" navigation row in App Info
 *   and the exact "Cache leeren" / "Clear cache" button in Storage & cache.
 * - Explicitly forbids clicking any node or container whose subtree mentions
 *   "Speicherinhalt", "Daten", "Clear storage", "Clear data", "Manage space",
 *   "Deinstallieren", "Beenden", or "Zurücksetzen".
 */
object AccessibilityCacheMatcher {

    private val FORBIDDEN_ACTION_KEYWORDS = listOf(
        "speicherinhalt",
        "clear storage",
        "clear data",
        "daten löschen",
        "daten leeren",
        "alle daten",
        "speicherplatz verwalten",
        "speicher verwalten",
        "manage space",
        "manage storage",
        "deinstall",
        "uninstall",
        "beenden erzwingen",
        "force stop",
        "stopp erzwingen",
        "zurücksetzen",
        "reset",
        "deaktivieren",
        "disable"
    )

    private val FORBIDDEN_CACHE_BUTTON_KEYWORDS = FORBIDDEN_ACTION_KEYWORDS + listOf(
        "daten",
        "user data",
        "app-daten",
        "speicherinhalt",
        "verwalten",
        "storage",
        "beenden",
        "stopp"
    )

    private val ALLOWED_STORAGE_SECTION_LABELS = setOf(
        "speicher und cache",
        "speicher & cache",
        "speicher",
        "storage & cache",
        "storage and cache",
        "storage"
    )

    private val ALLOWED_CLEAR_CACHE_LABELS = setOf(
        "cache leeren",
        "clear cache",
        "cache löschen",
        "cache-speicher leeren",
        "cache-speicher löschen"
    )

    fun normalize(raw: CharSequence?): String {
        if (raw == null) return ""
        return raw.toString()
            .replace("\u00AD", "")
            .replace("\u200B", "")
            .replace("\u200C", "")
            .replace("\u200D", "")
            .replace("\uFEFF", "")
            .replace('\u00A0', ' ')
            .trim()
            .replace(Regex("\\s+"), " ")
            .lowercase(Locale.ROOT)
    }

    /**
     * Hard denylist for any destructive or data-clearing label.
     * Used on the entire clickable container of a candidate "Cache leeren" button.
     */
    fun containsForbiddenStorageOrDataText(raw: CharSequence?): Boolean {
        val norm = normalize(raw)
        if (norm.isEmpty()) return false
        return FORBIDDEN_CACHE_BUTTON_KEYWORDS.any { keyword -> norm.contains(keyword) }
    }

    /**
     * Denylist for destructive actions when clicking the "Speicher & Cache" row in App Info.
     */
    fun containsForbiddenActionText(raw: CharSequence?): Boolean {
        val norm = normalize(raw)
        if (norm.isEmpty()) return false
        return FORBIDDEN_ACTION_KEYWORDS.any { keyword -> norm.contains(keyword) }
    }

    /**
     * Matches the App-Info row leading to the Storage & Cache screen.
     */
    fun isStorageSectionLabel(raw: CharSequence?): Boolean {
        val norm = normalize(raw)
        if (norm.isEmpty()) return false
        if (containsForbiddenActionText(norm)) return false
        if (norm.contains("löschen") || norm.contains("leeren") || norm.contains("clear") || norm.contains("delete")) {
            return false
        }
        return norm in ALLOWED_STORAGE_SECTION_LABELS
    }

    /**
     * Strictly matches ONLY the "Cache leeren" / "Clear cache" button (including Compose/M3
     * labels that may append a short accessibility role suffix like ", schaltfläche").
     */
    fun isClearCacheLabel(raw: CharSequence?): Boolean {
        val norm = normalize(raw)
        if (norm.isEmpty()) return false
        if (containsForbiddenStorageOrDataText(norm)) return false
        if (norm in ALLOWED_CLEAR_CACHE_LABELS) return true
        return ALLOWED_CLEAR_CACHE_LABELS.any { allowed ->
            norm.startsWith("$allowed,") || norm.startsWith("$allowed ") || norm.startsWith("$allowed(")
        }
    }

    /**
     * Verifies that an entire clickable container subtree is strictly safe to tap for "Cache leeren".
     */
    fun isSafeClearCacheSubtree(subtreeTexts: Collection<CharSequence?>): Boolean {
        if (subtreeTexts.isEmpty()) return false
        var hasExactCacheLabel = false
        for (item in subtreeTexts) {
            val norm = normalize(item)
            if (norm.isEmpty()) continue
            if (containsForbiddenStorageOrDataText(norm)) return false
            if (isClearCacheLabel(norm)) {
                hasExactCacheLabel = true
            }
        }
        return hasExactCacheLabel
    }

    /**
     * Verifies that an entire clickable row subtree is strictly safe to tap for "Speicher & Cache".
     */
    fun isSafeStorageSectionSubtree(subtreeTexts: Collection<CharSequence?>): Boolean {
        if (subtreeTexts.isEmpty()) return false
        var hasStorageSectionLabel = false
        for (item in subtreeTexts) {
            val norm = normalize(item)
            if (norm.isEmpty()) continue
            if (containsForbiddenActionText(norm)) return false
            if (isStorageSectionLabel(norm)) {
                hasStorageSectionLabel = true
            }
        }
        return hasStorageSectionLabel
    }
}
