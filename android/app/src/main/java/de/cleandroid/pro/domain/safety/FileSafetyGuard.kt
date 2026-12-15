package de.cleandroid.pro.domain.safety

import de.cleandroid.pro.domain.model.ScanCategory
import java.io.File

/**
 * Enforces file-level safety invariants before any scan classification or deletion.
 *
 * Invariants:
 * - Never deletes system directories (/system, /vendor, /data, /apex, /proc, /sys, /dev, /oem, /product).
 * - Strictly shields personal media, camera folders, documents, and messenger backups
 *   (DCIM, Pictures, Movies, Documents, Music, Recordings, WhatsApp Databases/Media, Signal, Telegram).
 * - Never deletes Android/data or Android/obb app private user data.
 * - Rejects path traversal ("..") and symlinks pointing outside user storage.
 * - Unknown non-media files are strictly marked manualReviewOnly.
 */
object FileSafetyGuard {

    private val PROTECTED_SYSTEM_PREFIXES = listOf(
        "/system",
        "/vendor",
        "/product",
        "/system_ext",
        "/apex",
        "/data",
        "/proc",
        "/sys",
        "/dev",
        "/oem",
        "/odm",
        "/mnt/vendor",
        "/efs",
        "/persist",
        "/cache"
    )

    private val PROTECTED_PERSONAL_SUBDIRS = listOf(
        "/dcim",
        "/pictures",
        "/movies",
        "/documents",
        "/music",
        "/recordings",
        "/podcasts",
        "/audiobooks",
        "/alarms",
        "/ringtones",
        "/notifications",
        "/whatsapp/databases",
        "/whatsapp/backups",
        "/whatsapp/media",
        "/signal",
        "/telegram",
        "/android/data",
        "/android/obb"
    )

    private val PROTECTED_PATH_SEGMENTS = listOf(
        "/whatsapp/databases",
        "/whatsapp/backups",
        "/whatsapp/media",
        "/whatsapp images",
        "/whatsapp video",
        "/whatsapp voice notes",
        "/whatsapp audio",
        "/whatsapp documents",
        "/signal/backups",
        "/telegram images",
        "/telegram video",
        "/telegram documents"
    )

    private val PERSONAL_MEDIA_EXTENSIONS = setOf(
        // Photos & RAW camera images
        "jpg", "jpeg", "png", "webp", "heic", "heif", "avif", "bmp", "tif", "tiff", "dng", "raw", "arw", "cr2", "nef", "gif",
        // Videos
        "mp4", "mkv", "mov", "m4v", "avi", "webm", "3gp", "ts",
        // Audio & Voice recordings
        "mp3", "flac", "wav", "ogg", "m4a", "opus", "aac", "wma",
        // Documents & E-Books
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "txt", "md", "csv", "rtf", "epub",
        // Keys, Contacts, Calendars, Databases & Encrypted Messenger Backups (WhatsApp/Signal)
        "kdbx", "key", "pem", "p12", "vcf", "ics", "db", "sqlite", "sqlite3", "crypt12", "crypt14", "crypt15"
    )

    private val SAFE_TEMP_EXTENSIONS = setOf(
        "tmp", "temp", "bak", "old", "log", "cache", "dmp"
    )

    private val INCOMPLETE_DOWNLOAD_EXTENSIONS = setOf(
        "crdownload", "part", "partial", "download", "!ut", "opdownload"
    )

    private val APK_EXTENSIONS = setOf("apk", "apkm", "xapk", "apks")

    data class PathVerdict(
        val normalizedPath: String,
        val isProtected: Boolean,
        val category: ScanCategory,
        val autoCleanAllowed: Boolean,
        val reason: String
    )

    /**
     * Returns true if a directory path belongs to protected personal media, documents,
     * app-private data, or messenger backup/media folders that should never be scanned for deletion.
     */
    fun isProtectedPersonalDirectory(rawPath: String): Boolean {
        val normalized = rawPath.trim().replace("//", "/").lowercase()
        val relativeUserPath = extractUserStorageRelativePath(normalized)
        if (relativeUserPath != null) {
            if (PROTECTED_PERSONAL_SUBDIRS.any { sub ->
                    relativeUserPath == sub || relativeUserPath.startsWith("$sub/")
                }
            ) {
                return true
            }
        }
        return PROTECTED_PATH_SEGMENTS.any { seg ->
            normalized.endsWith(seg) || normalized.contains("$seg/")
        }
    }

    /**
     * Returns true if a file is a personal photo, video, audio file, document, database,
     * or encrypted messenger backup — either by directory or by file extension.
     */
    fun isPersonalMediaOrBackup(rawPath: String): Boolean {
        val normalized = rawPath.trim().replace("//", "/")
        if (isProtectedPersonalDirectory(normalized)) return true
        val fileName = normalized.substringAfterLast('/')
        val lowerName = fileName.lowercase()
        if (lowerName.startsWith("msgstore") && lowerName.contains(".db")) return true
        val extension = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()
        return extension in PERSONAL_MEDIA_EXTENSIONS
    }

    fun evaluatePath(
        rawPath: String,
        fileSizeBytes: Long,
        ageMillis: Long,
        excludedPaths: Set<String> = emptySet(),
        largeFileThresholdBytes: Long = 100L * 1024L * 1024L,
        oldApkAgeMillis: Long = 14L * 24L * 60L * 60L * 1000L,
        incompleteDownloadMinAgeMillis: Long = 24L * 60L * 60L * 1000L
    ): PathVerdict {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty() || trimmed.contains("..") || trimmed.contains('\u0000')) {
            return PathVerdict(
                normalizedPath = trimmed,
                isProtected = true,
                category = ScanCategory.UNKNOWN_REVIEW,
                autoCleanAllowed = false,
                reason = "Ungültiger Pfad oder Path-Traversal erkannt – strikt blockiert."
            )
        }

        val normalized = trimmed.replace("//", "/")
        val lower = normalized.lowercase()

        // 1. Check protected system prefixes
        if (PROTECTED_SYSTEM_PREFIXES.any { lower == it || lower.startsWith("$it/") }) {
            return PathVerdict(
                normalizedPath = normalized,
                isProtected = true,
                category = ScanCategory.UNKNOWN_REVIEW,
                autoCleanAllowed = false,
                reason = "Geschütztes Systemverzeichnis – Löschung ausgeschlossen."
            )
        }

        // 2. Check user-configured exclusion paths
        if (excludedPaths.any { ex ->
                val normEx = ex.trim().lowercase().trimEnd('/')
                normEx.isNotEmpty() && (lower == normEx || lower.startsWith("$normEx/"))
            }
        ) {
            return PathVerdict(
                normalizedPath = normalized,
                isProtected = true,
                category = ScanCategory.UNKNOWN_REVIEW,
                autoCleanAllowed = false,
                reason = "Pfad befindet sich auf der konfigurierten Ausschlussliste."
            )
        }

        // 3. Strictly protect personal directories, messenger backups, and Android/data + Android/obb
        if (isProtectedPersonalDirectory(normalized)) {
            return PathVerdict(
                normalizedPath = normalized,
                isProtected = true,
                category = ScanCategory.UNKNOWN_REVIEW,
                autoCleanAllowed = false,
                reason = "Persönliches Medien-, Dokument- oder Messenger-Backup-Verzeichnis – strikt geschützt."
            )
        }

        val fileName = normalized.substringAfterLast('/')
        val extension = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()

        // 4. Strictly protect personal media, documents, keys, databases & WhatsApp backups regardless of folder
        if (isPersonalMediaOrBackup(normalized)) {
            return PathVerdict(
                normalizedPath = normalized,
                isProtected = true,
                category = ScanCategory.UNKNOWN_REVIEW,
                autoCleanAllowed = false,
                reason = "Persönliche Medien-, Dokument- oder Backup-Datei (.$extension) – strikt geschützt."
            )
        }

        // 5. Incomplete downloads in Download/ older than 24h
        val inDownloadDir = lower.contains("/download/") || lower.contains("/downloads/")
        if (inDownloadDir && extension in INCOMPLETE_DOWNLOAD_EXTENSIONS) {
            val safeToClean = ageMillis >= incompleteDownloadMinAgeMillis
            return PathVerdict(
                normalizedPath = normalized,
                isProtected = !safeToClean,
                category = ScanCategory.INCOMPLETE_DOWNLOAD,
                autoCleanAllowed = safeToClean,
                reason = if (safeToClean) {
                    "Abgebrochener Download (> 24 Std. alt)."
                } else {
                    "Aktiver oder kürzlicher Download (< 24 Std.) – vorerst geschützt."
                }
            )
        }

        // 6. Old APK installers
        if (extension in APK_EXTENSIONS) {
            val isOld = ageMillis >= oldApkAgeMillis
            return PathVerdict(
                normalizedPath = normalized,
                isProtected = !isOld,
                category = ScanCategory.OLD_APK,
                autoCleanAllowed = isOld,
                reason = if (isOld) {
                    "Alte APK-Installationsdatei (älter als 14 Tage)."
                } else {
                    "Aktuelle APK-Datei (< 14 Tage) – nur zur manuellen Prüfung."
                }
            )
        }

        // 7. Temporary / log / cache files
        if (extension in SAFE_TEMP_EXTENSIONS || fileName.equals("thumbs.db", ignoreCase = true)) {
            return PathVerdict(
                normalizedPath = normalized,
                isProtected = false,
                category = ScanCategory.SAFE_TEMP,
                autoCleanAllowed = true,
                reason = "Sichere temporäre Datei oder Log-Datei (.$extension)."
            )
        }

        // 8. Large non-media files (manual review only)
        if (fileSizeBytes >= largeFileThresholdBytes) {
            return PathVerdict(
                normalizedPath = normalized,
                isProtected = false,
                category = ScanCategory.LARGE_FILE,
                autoCleanAllowed = false,
                reason = "Große Nicht-Medien-Datei ab ${largeFileThresholdBytes / (1024 * 1024)} MB – ausschließlich manuelle Prüfung."
            )
        }

        // 9. Unknown non-media files are NEVER auto-deleted
        return PathVerdict(
            normalizedPath = normalized,
            isProtected = false,
            category = ScanCategory.UNKNOWN_REVIEW,
            autoCleanAllowed = false,
            reason = "Unbekannter Dateityp – grundsätzlich nur zur manuellen Prüfung angezeigt."
        )
    }

    /**
     * Validates an explicit user-confirmed manual file deletion.
     * Strictly forbids system partitions, Android/data, Android/obb, personal photos/videos/documents,
     * messenger backups, path traversal, and excluded paths.
     */
    fun isManualDeleteAllowed(
        rawPath: String,
        excludedPaths: Set<String> = emptySet()
    ): Pair<Boolean, String> {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty() || trimmed.contains("..") || trimmed.contains('\u0000')) {
            return false to "Ungültiger Pfad oder Path-Traversal blockiert."
        }
        val normalized = trimmed.replace("//", "/")
        val lower = normalized.lowercase()

        if (PROTECTED_SYSTEM_PREFIXES.any { lower == it || lower.startsWith("$it/") }) {
            return false to "Geschütztes Systemverzeichnis darf auch manuell nicht gelöscht werden."
        }
        if (excludedPaths.any { ex ->
                val normEx = ex.trim().lowercase().trimEnd('/')
                normEx.isNotEmpty() && (lower == normEx || lower.startsWith("$normEx/"))
            }
        ) {
            return false to "Datei befindet sich auf der konfigurierten Ausschlussliste."
        }
        if (isPersonalMediaOrBackup(normalized)) {
            return false to "Persönliche Fotos, Videos, Dokumente & Messenger-Backups sind strikt geschützt."
        }
        return true to "Manuelle Einzeldatei-Löschung nach Benutzerbestätigung erlaubt."
    }

    /**
     * Prevents symlink escape and ensures canonical path stays inside allowed storage root.
     */
    fun isSafeToDeleteFile(file: File, allowedRoot: File): Boolean {
        return try {
            if (!file.exists()) return false
            val canonicalRoot = allowedRoot.canonicalFile
            val canonicalTarget = file.canonicalFile
            val insideRoot = canonicalTarget.path.startsWith(canonicalRoot.path + File.separator)
            val isSymlink = file.absoluteFile.canonicalPath != file.absoluteFile.toPath().normalize().toString()
            insideRoot && !isSymlink && file.isFile
        } catch (_: Exception) {
            false
        }
    }

    private fun extractUserStorageRelativePath(lowerPath: String): String? {
        val prefixes = listOf("/storage/emulated/0", "/sdcard")
        for (prefix in prefixes) {
            if (lowerPath == prefix) return ""
            if (lowerPath.startsWith("$prefix/")) {
                return lowerPath.removePrefix(prefix)
            }
        }
        return null
    }
}
