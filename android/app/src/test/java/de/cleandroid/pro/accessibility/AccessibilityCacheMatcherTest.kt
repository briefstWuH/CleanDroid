package de.cleandroid.pro.accessibility

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityCacheMatcherTest {

    @Test
    fun matchesGermanAndEnglishClearCacheLabelsOnly() {
        assertTrue(AccessibilityCacheMatcher.isClearCacheLabel("Cache leeren"))
        assertTrue(AccessibilityCacheMatcher.isClearCacheLabel("  CACHE   LEEREN "))
        assertTrue(AccessibilityCacheMatcher.isClearCacheLabel("Cache\u00ADleeren"))
        assertTrue(AccessibilityCacheMatcher.isClearCacheLabel("Cache leeren, Schaltfläche"))
        assertTrue(AccessibilityCacheMatcher.isClearCacheLabel("Clear cache"))
        assertTrue(AccessibilityCacheMatcher.isClearCacheLabel("Cache löschen"))
    }

    @Test
    fun strictlyRejectsStorageAndUserDataButtons() {
        val forbidden = listOf(
            "Speicherinhalt löschen",
            "Daten löschen",
            "Clear storage",
            "Clear data",
            "Speicherplatz verwalten",
            "Manage space",
            "Alle Daten löschen",
            "Deinstallieren",
            "Uninstall",
            "Beenden erzwingen",
            "Force stop",
            "Zurücksetzen",
            "Speicher und Cache",
            "Cache leeren und Daten löschen"
        )
        forbidden.forEach { label ->
            assertFalse("Expected '$label' to be rejected as Clear Cache", AccessibilityCacheMatcher.isClearCacheLabel(label))
        }
    }

    @Test
    fun matchesStorageSectionRowSafely() {
        assertTrue(AccessibilityCacheMatcher.isStorageSectionLabel("Speicher und Cache"))
        assertTrue(AccessibilityCacheMatcher.isStorageSectionLabel("Speicher & Cache"))
        assertTrue(AccessibilityCacheMatcher.isStorageSectionLabel("Storage & cache"))
        assertTrue(AccessibilityCacheMatcher.isStorageSectionLabel("Storage and cache"))

        // Bare "Speicher" / "Storage" opens Media-Auswahl on Android 17 and must NOT be matched
        assertFalse(AccessibilityCacheMatcher.isStorageSectionLabel("Speicher"))
        assertFalse(AccessibilityCacheMatcher.isStorageSectionLabel("Storage"))
        assertFalse(AccessibilityCacheMatcher.isStorageSectionLabel("Speicherinhalt löschen"))
        assertFalse(AccessibilityCacheMatcher.isStorageSectionLabel("Speicherplatz verwalten"))
        assertFalse(AccessibilityCacheMatcher.isStorageSectionLabel("Clear storage"))
        assertFalse(AccessibilityCacheMatcher.isStorageSectionLabel("Cache leeren"))
    }

    @Test
    fun rejectsParentContainerContainingBothClearStorageAndClearCache() {
        val dangerousParentTexts = listOf("Speicherinhalt löschen", "Cache leeren")
        assertFalse(AccessibilityCacheMatcher.isSafeClearCacheSubtree(dangerousParentTexts))

        val safeSingleButtonTexts = listOf("Cache leeren")
        assertTrue(AccessibilityCacheMatcher.isSafeClearCacheSubtree(safeSingleButtonTexts))

        val safeStorageRowTexts = listOf("Speicher und Cache", "276 MB im internen Speicher belegt")
        assertTrue(AccessibilityCacheMatcher.isSafeStorageSectionSubtree(safeStorageRowTexts))
    }
}
