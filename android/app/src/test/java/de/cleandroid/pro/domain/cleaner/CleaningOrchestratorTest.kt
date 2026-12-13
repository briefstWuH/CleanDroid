package de.cleandroid.pro.domain.cleaner

import de.cleandroid.pro.domain.model.AppStorageInfo
import de.cleandroid.pro.domain.model.ScanCategory
import de.cleandroid.pro.domain.model.ScannedFileItem
import de.cleandroid.pro.domain.model.ShizukuConnectionState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CleaningOrchestratorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test(expected = IllegalArgumentException::class)
    fun `refuses execution if dry-run plan was not reviewed`() = runTest {
        val orchestrator = createOrchestrator(availableSequence = listOf(1000L, 2000L))
        val unreviewedPlan = orchestrator.buildSafeDryRunPlan(
            apps = emptyList(),
            files = emptyList(),
            excludedPackages = emptySet(),
            excludedPaths = emptySet()
        )
        orchestrator.executeReviewedPlan(
            plan = unreviewedPlan,
            excludedPackages = emptySet(),
            excludedPaths = emptySet(),
            managedProfilePackages = emptySet()
        )
    }

    @Test
    fun `deletes only safe temp files, skips protected media, and measures real freed bytes`() = runTest {
        val safeTemp = File(tempFolder.root, "buffer.tmp").apply { writeBytes(ByteArray(8192)) }
        val photo = File(tempFolder.root, "holiday.jpg").apply { writeBytes(ByteArray(8192)) }

        val items = listOf(
            ScannedFileItem(
                path = safeTemp.absolutePath,
                name = safeTemp.name,
                sizeBytes = safeTemp.length(),
                lastModifiedMillis = System.currentTimeMillis() - 100_000L,
                category = ScanCategory.SAFE_TEMP,
                reason = "Temp",
                isProtected = false
            ),
            ScannedFileItem(
                path = photo.absolutePath,
                name = photo.name,
                sizeBytes = photo.length(),
                lastModifiedMillis = System.currentTimeMillis() - 100_000L,
                category = ScanCategory.UNKNOWN_REVIEW,
                reason = "Foto geschützt",
                isProtected = true
            )
        )

        val apps = listOf(
            AppStorageInfo(
                packageName = "com.example.reader",
                appName = "Reader",
                appBytes = 40_000_000L,
                dataBytes = 10_000_000L,
                cacheBytes = 120_000_000L,
                isSystemApp = false,
                isWorkProfileOrManaged = false,
                isExcluded = false
            ),
            AppStorageInfo(
                packageName = "com.corp.managed",
                appName = "Corp Mail",
                appBytes = 50_000_000L,
                dataBytes = 20_000_000L,
                cacheBytes = 90_000_000L,
                isSystemApp = false,
                isWorkProfileOrManaged = true,
                isExcluded = false
            )
        )

        val orchestrator = createOrchestrator(
            availableSequence = listOf(50_000_000_000L, 50_120_008_192L)
        )

        val plan = orchestrator.buildSafeDryRunPlan(
            apps = apps,
            files = items,
            excludedPackages = emptySet(),
            excludedPaths = emptySet()
        )

        assertEquals(2, plan.actions.size)
        assertEquals(2, plan.skippedItems.size)

        val report = orchestrator.executeReviewedPlan(
            plan = plan.copy(dryRunReviewed = true),
            excludedPackages = emptySet(),
            excludedPaths = emptySet(),
            managedProfilePackages = setOf("com.corp.managed")
        )

        assertFalse(safeTemp.exists())
        assertTrue(photo.exists())
        assertEquals(2, report.succeededCount)
        assertEquals(120_008_192L, report.measuredFreedBytes)
    }

    @Test
    fun `switches to trimSystemCaches after two consecutive timeouts when no exclusions exist`() = runTest {
        var trimCalled = false
        val apps = listOf(
            AppStorageInfo("com.example.a", "App A", 10_000_000L, 5_000_000L, 40_000_000L, false, false, false),
            AppStorageInfo("com.example.b", "App B", 10_000_000L, 5_000_000L, 30_000_000L, false, false, false),
            AppStorageInfo("com.example.c", "App C", 10_000_000L, 5_000_000L, 20_000_000L, false, false, false)
        )
        val gateway = object : CacheCleanerGateway {
            override fun currentShizukuState() = ShizukuConnectionState.CONNECTED_READY
            override suspend fun clearAppCacheOnly(
                packageName: String,
                excludedPackages: Set<String>,
                managedProfilePackages: Set<String>
            ): Pair<Boolean, String> = false to "TIMEOUT:Befehl nach 8s abgebrochen"

            override suspend fun trimSystemCaches(targetBytes: Long): Pair<Boolean, String> {
                trimCalled = true
                return true to "Success"
            }
        }
        val meter = object : StorageMeter {
            private var calls = 0
            override fun availableBytes(): Long = if (calls++ == 0) 10_000_000_000L else 10_090_000_000L
        }
        val orchestrator = CleaningOrchestrator(gateway, meter, tempFolder.root)
        val plan = orchestrator.buildSafeDryRunPlan(apps, emptyList(), emptySet(), emptySet())
        val report = orchestrator.executeReviewedPlan(
            plan = plan.copy(dryRunReviewed = true),
            excludedPackages = emptySet(),
            excludedPaths = emptySet(),
            managedProfilePackages = emptySet()
        )

        assertTrue(trimCalled)
        assertEquals(3, report.succeededCount)
        assertEquals(0, report.failedCount)
        assertEquals(90_000_000L, report.measuredFreedBytes)
    }

    @Test
    fun `never runs global trimSystemCaches when work profile or excluded apps are present`() = runTest {
        var trimCalled = false
        val apps = listOf(
            AppStorageInfo("com.example.a", "App A", 10_000_000L, 5_000_000L, 40_000_000L, false, false, false),
            AppStorageInfo("com.example.b", "App B", 10_000_000L, 5_000_000L, 30_000_000L, false, false, false),
            AppStorageInfo("com.example.c", "App C", 10_000_000L, 5_000_000L, 20_000_000L, false, false, false)
        )
        val gateway = object : CacheCleanerGateway {
            override fun currentShizukuState() = ShizukuConnectionState.CONNECTED_READY
            override suspend fun clearAppCacheOnly(
                packageName: String,
                excludedPackages: Set<String>,
                managedProfilePackages: Set<String>
            ): Pair<Boolean, String> = false to "TIMEOUT:Befehl nach 8s abgebrochen"

            override suspend fun trimSystemCaches(targetBytes: Long): Pair<Boolean, String> {
                trimCalled = true
                return true to "Success"
            }
        }
        val meter = object : StorageMeter {
            override fun availableBytes(): Long = 10_000_000_000L
        }
        val orchestrator = CleaningOrchestrator(gateway, meter, tempFolder.root)
        val plan = orchestrator.buildSafeDryRunPlan(apps, emptyList(), setOf("com.protected.bank"), emptySet())
        val report = orchestrator.executeReviewedPlan(
            plan = plan.copy(dryRunReviewed = true),
            excludedPackages = setOf("com.protected.bank"),
            excludedPaths = emptySet(),
            managedProfilePackages = emptySet()
        )

        assertFalse(trimCalled)
        assertEquals(0, report.succeededCount)
        assertEquals(3, report.fallbackRequiredPackages.size)
    }

    @Test
    fun `manual deletion removes selected APKs and review files while blocking excluded paths`() = runTest {
        val apkFile = File(tempFolder.root, "old-build.apk").apply { writeBytes(ByteArray(16_384)) }
        val htmlFile = File(tempFolder.root, "slide.html").apply { writeBytes(ByteArray(8_192)) }
        val excludedFile = File(tempFolder.root, "keep.apk").apply { writeBytes(ByteArray(4_096)) }

        val orchestrator = createOrchestrator(
            availableSequence = listOf(10_000_000L, 10_024_576L)
        )
        val report = orchestrator.executeManualFileDeletion(
            paths = listOf(apkFile.absolutePath, htmlFile.absolutePath, excludedFile.absolutePath),
            excludedPaths = setOf(excludedFile.absolutePath)
        )

        assertFalse(apkFile.exists())
        assertFalse(htmlFile.exists())
        assertTrue(excludedFile.exists())
        assertEquals(2, report.succeededCount)
        assertEquals(1, report.failedCount)
        assertEquals(24_576L, report.measuredFreedBytes)
    }

    private fun createOrchestrator(availableSequence: List<Long>): CleaningOrchestrator {
        var idx = 0
        val meter = object : StorageMeter {
            override fun availableBytes(): Long {
                val value = availableSequence[idx.coerceAtMost(availableSequence.lastIndex)]
                idx++
                return value
            }
        }
        val gateway = object : CacheCleanerGateway {
            override fun currentShizukuState() = ShizukuConnectionState.CONNECTED_READY
            override suspend fun clearAppCacheOnly(
                packageName: String,
                excludedPackages: Set<String>,
                managedProfilePackages: Set<String>
            ): Pair<Boolean, String> = true to "Success"
        }
        return CleaningOrchestrator(gateway, meter, tempFolder.root)
    }
}
