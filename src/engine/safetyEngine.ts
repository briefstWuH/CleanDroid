export type ScanCategory =
  | 'APP_CACHE'
  | 'SAFE_TEMP'
  | 'OLD_APK'
  | 'INCOMPLETE_DOWNLOAD'
  | 'ORPHANED_DIR'
  | 'LARGE_FILE'
  | 'DUPLICATE_FILE'
  | 'UNKNOWN_REVIEW';

export type CleaningMethod =
  | 'SHIZUKU_CACHE_ONLY'
  | 'DIRECT_SAFE_DELETE'
  | 'NATIVE_ANDROID_FALLBACK'
  | 'SKIPPED_PROTECTED';

export type ShizukuState =
  | 'CONNECTED_READY'
  | 'PERMISSION_REQUIRED'
  | 'BINDER_NOT_RUNNING'
  | 'NOT_INSTALLED';

export type ScheduleFrequency = 'OFF' | 'DAILY' | 'WEEKLY';

export interface CategoryMeta {
  id: ScanCategory;
  label: string;
  autoCleanAllowed: boolean;
  manualReviewOnly: boolean;
}

export const CATEGORY_META: Record<ScanCategory, CategoryMeta> = {
  APP_CACHE: { id: 'APP_CACHE', label: 'App-Cache', autoCleanAllowed: true, manualReviewOnly: false },
  SAFE_TEMP: { id: 'SAFE_TEMP', label: 'Temporäre Dateien', autoCleanAllowed: true, manualReviewOnly: false },
  OLD_APK: { id: 'OLD_APK', label: 'Alte APK-Dateien', autoCleanAllowed: true, manualReviewOnly: false },
  INCOMPLETE_DOWNLOAD: { id: 'INCOMPLETE_DOWNLOAD', label: 'Unvollständige Downloads', autoCleanAllowed: true, manualReviewOnly: false },
  ORPHANED_DIR: { id: 'ORPHANED_DIR', label: 'Verwaiste Ordner', autoCleanAllowed: false, manualReviewOnly: true },
  LARGE_FILE: { id: 'LARGE_FILE', label: 'Große Dateien', autoCleanAllowed: false, manualReviewOnly: true },
  DUPLICATE_FILE: { id: 'DUPLICATE_FILE', label: 'Duplikate (SHA-256)', autoCleanAllowed: false, manualReviewOnly: true },
  UNKNOWN_REVIEW: { id: 'UNKNOWN_REVIEW', label: 'Unbekannt (Prüfung)', autoCleanAllowed: false, manualReviewOnly: true },
};

export interface AppEntry {
  packageName: string;
  appName: string;
  appBytes: number;
  dataBytes: number;
  cacheBytes: number;
  isSystemApp: boolean;
  isWorkProfileOrManaged: boolean;
}

export interface FileEntry {
  id: string;
  path: string;
  name: string;
  sizeBytes: number;
  ageDays: number;
  category: ScanCategory;
  reason: string;
  isProtected: boolean;
  isDirectory?: boolean;
  sha256?: string;
}

export interface DuplicateGroupEntry {
  id: string;
  sha256: string;
  fileSizeBytes: number;
  files: { path: string; name: string; modifiedLabel: string }[];
}

export interface ExclusionRule {
  id: string;
  targetValue: string;
  ruleType: 'PACKAGE' | 'PATH';
  label: string;
  addedAt: string;
}

export interface DryRunAction {
  targetLabel: string;
  targetPathOrPackage: string;
  category: ScanCategory;
  estimatedBytes: number;
  method: CleaningMethod;
  exactCommand?: string;
  skipReason?: string;
}

export interface DryRunPlan {
  planId: string;
  createdAtIso: string;
  actions: DryRunAction[];
  skippedItems: DryRunAction[];
  totalEstimatedBytes: number;
  usesShizuku: boolean;
  dryRunReviewed: boolean;
}

export interface CleaningHistoryRecord {
  id: string;
  timestampIso: string;
  triggerSource: 'One-Click (Dry-Run)' | 'Selektive App-Bereinigung' | 'WorkManager Zeitplan';
  measuredFreedBytes: number;
  estimatedFreedBytes: number;
  itemsCleaned: number;
  shizukuUsed: boolean;
  dryRunVerified: boolean;
  summary: string;
  commandsExecuted: string[];
}

export interface ShellValidationResult {
  allowed: boolean;
  canonicalCommand?: string;
  reason: string;
}

export interface PathEvaluationResult {
  normalizedPath: string;
  isProtected: boolean;
  category: ScanCategory;
  autoCleanAllowed: boolean;
  reason: string;
}

const PACKAGE_NAME_REGEX = /^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+$/;
const FORBIDDEN_METACHARS = [';', '|', '&', '$', '`', '>', '<', '(', ')', '\n', '\r', '\\', '"', "'"];

export const PROTECTED_SYSTEM_PACKAGES = new Set([
  'android',
  'com.android.systemui',
  'com.android.settings',
  'com.android.providers.settings',
  'com.android.providers.media',
  'com.android.providers.contacts',
  'com.android.phone',
  'com.android.keychain',
  'com.google.android.gms',
  'com.google.android.gsf',
  'com.google.android.packageinstaller',
  'com.google.android.permissioncontroller',
  'moe.shizuku.privileged.api',
  'de.cleandroid.pro',
]);

const PROTECTED_SYSTEM_PREFIXES = [
  '/system',
  '/vendor',
  '/product',
  '/system_ext',
  '/apex',
  '/data',
  '/proc',
  '/sys',
  '/dev',
  '/oem',
  '/odm',
  '/mnt/vendor',
  '/efs',
  '/persist',
  '/cache',
];

const PROTECTED_PERSONAL_SUBDIRS = [
  '/dcim',
  '/pictures',
  '/movies',
  '/documents',
  '/music',
  '/recordings',
  '/podcasts',
  '/audiobooks',
  '/android/data',
  '/android/obb',
];

const PERSONAL_MEDIA_EXTS = new Set([
  'jpg', 'jpeg', 'png', 'webp', 'heic', 'heif', 'dng', 'raw', 'gif',
  'mp4', 'mkv', 'mov', 'avi', 'webm', '3gp',
  'mp3', 'flac', 'wav', 'ogg', 'm4a', 'opus',
  'pdf', 'doc', 'docx', 'xls', 'xlsx', 'ppt', 'pptx', 'odt', 'txt', 'md', 'csv', 'epub',
  'kdbx', 'key', 'pem', 'p12', 'vcf', 'ics', 'db', 'sqlite', 'sqlite3',
]);

const SAFE_TEMP_EXTS = new Set(['tmp', 'temp', 'bak', 'old', 'log', 'cache', 'dmp']);
const INCOMPLETE_EXTS = new Set(['crdownload', 'part', 'partial', 'download', '!ut', 'opdownload']);
const APK_EXTS = new Set(['apk', 'apkm', 'xapk', 'apks']);

export function validatePackageForCacheClear(
  packageName: string,
  excludedPackages: Set<string> = new Set(),
  managedPackages: Set<string> = new Set()
): ShellValidationResult {
  const trimmed = packageName.trim();
  if (!trimmed || !PACKAGE_NAME_REGEX.test(trimmed)) {
    return { allowed: false, reason: `Ungültiger Paketname: '${packageName}'` };
  }
  if (FORBIDDEN_METACHARS.some((ch) => trimmed.includes(ch))) {
    return { allowed: false, reason: 'Unzulässige Shell-Steuerzeichen im Paketnamen erkannt.' };
  }
  if (PROTECTED_SYSTEM_PACKAGES.has(trimmed)) {
    return { allowed: false, reason: `Geschütztes Systempaket '${trimmed}' darf nicht bereinigt werden.` };
  }
  if (managedPackages.has(trimmed)) {
    return { allowed: false, reason: `Arbeitsprofil- oder Unternehmens-App '${trimmed}' ist geschützt.` };
  }
  if (excludedPackages.has(trimmed)) {
    return { allowed: false, reason: `Paket '${trimmed}' steht auf der Ausschlussliste.` };
  }
  return {
    allowed: true,
    canonicalCommand: `pm clear --user 0 --cache-only ${trimmed}`,
    reason: 'Erlaubt: Bereinigt ausschließlich den App-Cache im privaten Hauptprofil (--user 0 --cache-only).',
  };
}

export function validateShellCommand(
  rawCommand: string,
  excludedPackages: Set<string> = new Set(),
  managedPackages: Set<string> = new Set()
): ShellValidationResult {
  const trimmed = rawCommand.trim();
  if (!trimmed) {
    return { allowed: false, reason: 'Leerer Befehl ist nicht zulässig.' };
  }
  if (FORBIDDEN_METACHARS.some((ch) => trimmed.includes(ch))) {
    return { allowed: false, reason: 'Shell-Steuerzeichen (;, |, &, $, `, >, <, usw.) sind strikt verboten.' };
  }

  const tokens = trimmed.split(/\s+/);
  const head = tokens[0];

  if (head === 'getprop') {
    if (
      tokens.length === 2 &&
      ['ro.build.version.release', 'ro.build.version.sdk', 'ro.product.model'].includes(tokens[1])
    ) {
      return {
        allowed: true,
        canonicalCommand: tokens.join(' '),
        reason: 'Erlaubt: Schreibgeschützte Systemeigenschaft für den Diagnosemodus.',
      };
    }
    return { allowed: false, reason: 'Nur freigegebene schreibgeschützte getprop-Abfragen sind erlaubt.' };
  }

  if (head !== 'pm') {
    return { allowed: false, reason: `Befehl '${head}' steht nicht auf der Sicherheits-Allowlist.` };
  }

  if (tokens[1] === 'trim-caches') {
    if (tokens.length !== 3 || !/^\d+$/.test(tokens[2])) {
      return { allowed: false, reason: 'Ungültige Zielgröße für pm trim-caches.' };
    }
    const bytes = Number(tokens[2]);
    if (bytes <= 0 || bytes > 512 * 1024 ** 3) {
      return { allowed: false, reason: 'Zielgröße außerhalb des gültigen Bereichs.' };
    }
    return {
      allowed: true,
      canonicalCommand: `pm trim-caches ${bytes}`,
      reason: 'Erlaubt: Natives Android Cache-Trimming ohne Datenverlust.',
    };
  }

  if (tokens[1] === 'clear') {
    if (!tokens.includes('--cache-only')) {
      return {
        allowed: false,
        reason:
          "SICHERHEITSVERSTOSS: 'pm clear' ohne '--cache-only' würde App-Benutzerdaten, Logins & Datenbanken löschen und ist strikt blockiert.",
      };
    }
    const userIdx = tokens.indexOf('--user');
    if (userIdx !== -1 && tokens[userIdx + 1] !== '0') {
      return {
        allowed: false,
        reason: 'Nur das private Hauptprofil (--user 0) ist zulässig; Arbeitsprofile sind geschützt.',
      };
    }
    const validShort = tokens.length === 4 && tokens[2] === '--cache-only';
    const validFull = tokens.length === 6 && tokens[2] === '--user' && tokens[3] === '0' && tokens[4] === '--cache-only';
    if (!validShort && !validFull) {
      return { allowed: false, reason: "Unerlaubte Argumentstruktur für 'pm clear --cache-only'." };
    }
    return validatePackageForCacheClear(tokens[tokens.length - 1], excludedPackages, managedPackages);
  }

  return { allowed: false, reason: `Unterbefehl 'pm ${tokens[1] ?? ''}' ist nicht auf der Allowlist.` };
}

export function evaluateFilePath(
  rawPath: string,
  fileSizeBytes: number,
  ageHours: number,
  excludedPaths: Set<string> = new Set(),
  largeFileThresholdBytes = 100 * 1024 * 1024
): PathEvaluationResult {
  const trimmed = rawPath.trim();
  if (!trimmed || trimmed.includes('..') || trimmed.includes('\0')) {
    return {
      normalizedPath: trimmed,
      isProtected: true,
      category: 'UNKNOWN_REVIEW',
      autoCleanAllowed: false,
      reason: 'Ungültiger Pfad oder Path-Traversal erkannt – strikt blockiert.',
    };
  }

  const normalized = trimmed.replace(/\/+/g, '/');
  const lower = normalized.toLowerCase();

  if (PROTECTED_SYSTEM_PREFIXES.some((p) => lower === p || lower.startsWith(`${p}/`))) {
    return {
      normalizedPath: normalized,
      isProtected: true,
      category: 'UNKNOWN_REVIEW',
      autoCleanAllowed: false,
      reason: 'Geschütztes Systemverzeichnis – Löschung ausgeschlossen.',
    };
  }

  for (const ex of excludedPaths) {
    const normEx = ex.trim().toLowerCase().replace(/\/+$/, '');
    if (normEx && (lower === normEx || lower.startsWith(`${normEx}/`))) {
      return {
        normalizedPath: normalized,
        isProtected: true,
        category: 'UNKNOWN_REVIEW',
        autoCleanAllowed: false,
        reason: 'Pfad befindet sich auf der konfigurierten Ausschlussliste.',
      };
    }
  }

  const prefixes = ['/storage/emulated/0', '/sdcard'];
  const matchedPrefix = prefixes.find((p) => lower === p || lower.startsWith(`${p}/`));
  if (matchedPrefix) {
    const rel = lower.slice(matchedPrefix.length);
    if (PROTECTED_PERSONAL_SUBDIRS.some((sub) => rel === sub || rel.startsWith(`${sub}/`))) {
      return {
        normalizedPath: normalized,
        isProtected: true,
        category: fileSizeBytes >= largeFileThresholdBytes ? 'LARGE_FILE' : 'UNKNOWN_REVIEW',
        autoCleanAllowed: false,
        reason: 'Persönliches Verzeichnis oder App-Daten (Android/data) – niemals automatisch löschbar.',
      };
    }
  }

  const fileName = normalized.split('/').pop() ?? '';
  const dotIdx = fileName.lastIndexOf('.');
  const ext = dotIdx > 0 ? fileName.slice(dotIdx + 1).toLowerCase() : '';

  if (PERSONAL_MEDIA_EXTS.has(ext)) {
    return {
      normalizedPath: normalized,
      isProtected: true,
      category: fileSizeBytes >= largeFileThresholdBytes ? 'LARGE_FILE' : 'UNKNOWN_REVIEW',
      autoCleanAllowed: false,
      reason: `Persönliche Medien-, Dokument- oder Datenbankdatei (.${ext}) – nur manuelle Prüfung.`,
    };
  }

  const inDownload = lower.includes('/download/') || lower.includes('/downloads/');
  if (inDownload && INCOMPLETE_EXTS.has(ext)) {
    const safe = ageHours >= 24;
    return {
      normalizedPath: normalized,
      isProtected: !safe,
      category: 'INCOMPLETE_DOWNLOAD',
      autoCleanAllowed: safe,
      reason: safe
        ? 'Abgebrochener Download (> 24 Std. alt) – sicher bereinigbar.'
        : 'Aktiver/kürzlicher Download (< 24 Std.) – vorerst geschützt.',
    };
  }

  if (APK_EXTS.has(ext)) {
    const isOld = ageHours >= 14 * 24;
    return {
      normalizedPath: normalized,
      isProtected: !isOld,
      category: 'OLD_APK',
      autoCleanAllowed: isOld,
      reason: isOld
        ? 'Alte APK-Installationsdatei (> 14 Tage) – sicher bereinigbar.'
        : 'Aktuelle APK-Datei (< 14 Tage) – nur zur manuellen Prüfung.',
    };
  }

  if (SAFE_TEMP_EXTS.has(ext) || fileName.toLowerCase() === 'thumbs.db') {
    return {
      normalizedPath: normalized,
      isProtected: false,
      category: 'SAFE_TEMP',
      autoCleanAllowed: true,
      reason: `Sichere temporäre Datei (.${ext || 'thumbs.db'}) – für One-Click-Cleaning freigegeben.`,
    };
  }

  if (fileSizeBytes >= largeFileThresholdBytes) {
    return {
      normalizedPath: normalized,
      isProtected: false,
      category: 'LARGE_FILE',
      autoCleanAllowed: false,
      reason: 'Große Datei – ausschließlich manuelle Prüfung.',
    };
  }

  return {
    normalizedPath: normalized,
    isProtected: false,
    category: 'UNKNOWN_REVIEW',
    autoCleanAllowed: false,
    reason: 'Unbekannter Dateityp – grundsätzlich nur zur manuellen Prüfung angezeigt.',
  };
}

export function buildDryRunPlan(params: {
  apps: AppEntry[];
  files: FileEntry[];
  excludedPackages: Set<string>;
  excludedPaths: Set<string>;
  shizukuState: ShizukuState;
  includeAppCaches?: boolean;
}): DryRunPlan {
  const {
    apps,
    files,
    excludedPackages,
    excludedPaths,
    shizukuState,
    includeAppCaches = true,
  } = params;

  const actions: DryRunAction[] = [];
  const skippedItems: DryRunAction[] = [];
  const shizukuReady = shizukuState === 'CONNECTED_READY';
  const managedPackages = new Set(apps.filter((a) => a.isWorkProfileOrManaged).map((a) => a.packageName));

  if (includeAppCaches) {
    for (const app of apps) {
      if (app.cacheBytes <= 0) continue;
      const check = validatePackageForCacheClear(app.packageName, excludedPackages, managedPackages);
      if (!check.allowed) {
        skippedItems.push({
          targetLabel: app.appName,
          targetPathOrPackage: app.packageName,
          category: 'APP_CACHE',
          estimatedBytes: app.cacheBytes,
          method: 'SKIPPED_PROTECTED',
          skipReason: check.reason,
        });
      } else if (shizukuReady) {
        actions.push({
          targetLabel: app.appName,
          targetPathOrPackage: app.packageName,
          category: 'APP_CACHE',
          estimatedBytes: app.cacheBytes,
          method: 'SHIZUKU_CACHE_ONLY',
          exactCommand: check.canonicalCommand,
        });
      } else {
        actions.push({
          targetLabel: app.appName,
          targetPathOrPackage: app.packageName,
          category: 'APP_CACHE',
          estimatedBytes: app.cacheBytes,
          method: 'NATIVE_ANDROID_FALLBACK',
          skipReason: 'Shizuku nicht aktiv – nativer Android-Bereinigungsdialog als Fallback.',
        });
      }
    }
  }

  for (const file of files) {
    const meta = CATEGORY_META[file.category];
    const pathExcluded = Array.from(excludedPaths).some((ex) => {
      const normEx = ex.trim().toLowerCase().replace(/\/+$/, '');
      return normEx.length > 0 && (file.path.toLowerCase() === normEx || file.path.toLowerCase().startsWith(`${normEx}/`));
    });

    const eligible = meta.autoCleanAllowed && !meta.manualReviewOnly && !file.isProtected && !pathExcluded && !file.isDirectory;
    if (!eligible) {
      skippedItems.push({
        targetLabel: file.name,
        targetPathOrPackage: file.path,
        category: file.category,
        estimatedBytes: file.sizeBytes,
        method: 'SKIPPED_PROTECTED',
        skipReason: pathExcluded
          ? 'Pfad auf Ausschlussliste'
          : file.isDirectory
            ? 'Keine automatische rekursive Ordnerlöschung'
            : file.isProtected
              ? 'Geschützte persönliche Datei'
              : `Nur manuelle Prüfung (${meta.label})`,
      });
    } else {
      actions.push({
        targetLabel: file.name,
        targetPathOrPackage: file.path,
        category: file.category,
        estimatedBytes: file.sizeBytes,
        method: 'DIRECT_SAFE_DELETE',
      });
    }
  }

  const totalEstimatedBytes = actions
    .filter((a) => a.method !== 'NATIVE_ANDROID_FALLBACK')
    .reduce((sum, a) => sum + a.estimatedBytes, 0);

  return {
    planId: `dryrun-${Date.now()}`,
    createdAtIso: new Date().toISOString(),
    actions,
    skippedItems,
    totalEstimatedBytes,
    usesShizuku: shizukuReady && actions.some((a) => a.method === 'SHIZUKU_CACHE_ONLY'),
    dryRunReviewed: false,
  };
}

export function executeDryRunPlan(params: {
  plan: DryRunPlan;
  apps: AppEntry[];
  files: FileEntry[];
  availableBeforeBytes: number;
}): {
  updatedApps: AppEntry[];
  updatedFiles: FileEntry[];
  availableAfterBytes: number;
  measuredFreedBytes: number;
  historyRecord: CleaningHistoryRecord;
} {
  const { plan, apps, files, availableBeforeBytes } = params;
  if (!plan.dryRunReviewed) {
    throw new Error('Sicherheitsabbruch: Dry-Run muss vor jeder Bereinigung explizit bestätigt werden.');
  }

  const cleanedPackages = new Set(
    plan.actions.filter((a) => a.method === 'SHIZUKU_CACHE_ONLY').map((a) => a.targetPathOrPackage)
  );
  const deletedPaths = new Set(
    plan.actions.filter((a) => a.method === 'DIRECT_SAFE_DELETE').map((a) => a.targetPathOrPackage)
  );

  let measuredFreed = 0;
  const updatedApps = apps.map((app) => {
    if (cleanedPackages.has(app.packageName)) {
      measuredFreed += app.cacheBytes;
      return { ...app, cacheBytes: 0 };
    }
    return app;
  });

  const updatedFiles = files.filter((file) => {
    if (deletedPaths.has(file.path)) {
      measuredFreed += file.sizeBytes;
      return false;
    }
    return true;
  });

  const availableAfterBytes = availableBeforeBytes + measuredFreed;
  const commandsExecuted = plan.actions
    .filter((a) => a.method === 'SHIZUKU_CACHE_ONLY' || a.method === 'DIRECT_SAFE_DELETE')
    .map((a) => a.exactCommand ?? `SAFE_DELETE ${a.targetPathOrPackage}`);

  const historyRecord: CleaningHistoryRecord = {
    id: `hist-${Date.now()}`,
    timestampIso: new Date().toISOString(),
    triggerSource: 'One-Click (Dry-Run)',
    measuredFreedBytes: measuredFreed,
    estimatedFreedBytes: plan.totalEstimatedBytes,
    itemsCleaned: cleanedPackages.size + deletedPaths.size,
    shizukuUsed: plan.usesShizuku,
    dryRunVerified: true,
    summary: `${cleanedPackages.size + deletedPaths.size} sichere Elemente bereinigt · Real gemessen: ${formatBytes(measuredFreed)}`,
    commandsExecuted,
  };

  return {
    updatedApps,
    updatedFiles,
    availableAfterBytes,
    measuredFreedBytes: measuredFreed,
    historyRecord,
  };
}

export function formatBytes(bytes: number): string {
  if (bytes >= 1024 ** 3) return `${(bytes / 1024 ** 3).toFixed(2).replace('.', ',')} GB`;
  if (bytes >= 1024 ** 2) return `${(bytes / 1024 ** 2).toFixed(1).replace('.', ',')} MB`;
  if (bytes >= 1024) return `${Math.round(bytes / 1024)} KB`;
  return `${bytes} B`;
}

export function formatGb(bytes: number): string {
  return `${(bytes / 1024 ** 3).toFixed(1).replace('.', ',')} GB`;
}

export const PIXEL_8_PRO_TOTAL_BYTES = 256 * 1024 ** 3;
export const PIXEL_8_PRO_INITIAL_USED_BYTES = Math.round(168.4 * 1024 ** 3);

export const INITIAL_PIXEL_APPS: AppEntry[] = [
  {
    packageName: 'com.google.android.youtube',
    appName: 'YouTube',
    appBytes: 248 * 1024 ** 2,
    dataBytes: 412 * 1024 ** 2,
    cacheBytes: 1_140 * 1024 ** 2,
    isSystemApp: false,
    isWorkProfileOrManaged: false,
  },
  {
    packageName: 'com.spotify.music',
    appName: 'Spotify',
    appBytes: 184 * 1024 ** 2,
    dataBytes: 2_380 * 1024 ** 2,
    cacheBytes: 892 * 1024 ** 2,
    isSystemApp: false,
    isWorkProfileOrManaged: false,
  },
  {
    packageName: 'com.android.chrome',
    appName: 'Google Chrome',
    appBytes: 310 * 1024 ** 2,
    dataBytes: 640 * 1024 ** 2,
    cacheBytes: 745 * 1024 ** 2,
    isSystemApp: false,
    isWorkProfileOrManaged: false,
  },
  {
    packageName: 'com.google.android.apps.maps',
    appName: 'Google Maps',
    appBytes: 274 * 1024 ** 2,
    dataBytes: 1_450 * 1024 ** 2,
    cacheBytes: 518 * 1024 ** 2,
    isSystemApp: false,
    isWorkProfileOrManaged: false,
  },
  {
    packageName: 'org.thoughtcrime.securesms',
    appName: 'Signal',
    appBytes: 142 * 1024 ** 2,
    dataBytes: 3_120 * 1024 ** 2,
    cacheBytes: 186 * 1024 ** 2,
    isSystemApp: false,
    isWorkProfileOrManaged: false,
  },
  {
    packageName: 'com.microsoft.teams',
    appName: 'Microsoft Teams (Arbeit)',
    appBytes: 265 * 1024 ** 2,
    dataBytes: 890 * 1024 ** 2,
    cacheBytes: 420 * 1024 ** 2,
    isSystemApp: false,
    isWorkProfileOrManaged: true,
  },
  {
    packageName: 'com.reddit.frontpage',
    appName: 'Reddit',
    appBytes: 158 * 1024 ** 2,
    dataBytes: 214 * 1024 ** 2,
    cacheBytes: 634 * 1024 ** 2,
    isSystemApp: false,
    isWorkProfileOrManaged: false,
  },
  {
    packageName: 'com.android.systemui',
    appName: 'System-UI',
    appBytes: 112 * 1024 ** 2,
    dataBytes: 64 * 1024 ** 2,
    cacheBytes: 42 * 1024 ** 2,
    isSystemApp: true,
    isWorkProfileOrManaged: false,
  },
];

export const INITIAL_PIXEL_FILES: FileEntry[] = [
  {
    id: 'f-1',
    path: '/storage/emulated/0/Download/pixel_ota_check.log',
    name: 'pixel_ota_check.log',
    sizeBytes: 38 * 1024 ** 2,
    ageDays: 19,
    category: 'SAFE_TEMP',
    reason: 'Sichere temporäre Log-Datei (.log).',
    isProtected: false,
  },
  {
    id: 'f-2',
    path: '/storage/emulated/0/Download/video_export_render.tmp',
    name: 'video_export_render.tmp',
    sizeBytes: 264 * 1024 ** 2,
    ageDays: 9,
    category: 'SAFE_TEMP',
    reason: 'Temporäre Auslagerungsdatei (.tmp).',
    isProtected: false,
  },
  {
    id: 'f-3',
    path: '/storage/emulated/0/Download/F-Droid-1.20.0.apk',
    name: 'F-Droid-1.20.0.apk',
    sizeBytes: 48 * 1024 ** 2,
    ageDays: 42,
    category: 'OLD_APK',
    reason: 'Alte APK-Installationsdatei (> 14 Tage, neuere Version installiert).',
    isProtected: false,
  },
  {
    id: 'f-4',
    path: '/storage/emulated/0/Download/Shizuku-v13.5.4.apk',
    name: 'Shizuku-v13.5.4.apk',
    sizeBytes: 14 * 1024 ** 2,
    ageDays: 28,
    category: 'OLD_APK',
    reason: 'Alte APK-Installationsdatei (> 14 Tage).',
    isProtected: false,
  },
  {
    id: 'f-5',
    path: '/storage/emulated/0/Download/linux_arm64_image.iso.crdownload',
    name: 'linux_arm64_image.iso.crdownload',
    sizeBytes: 612 * 1024 ** 2,
    ageDays: 6,
    category: 'INCOMPLETE_DOWNLOAD',
    reason: 'Abgebrochener Chrome-Download (> 24 Std. alt).',
    isProtected: false,
  },
  {
    id: 'f-6',
    path: '/storage/emulated/0/Android/media/com.old.podcast.player',
    name: 'com.old.podcast.player',
    sizeBytes: 194 * 1024 ** 2,
    ageDays: 84,
    category: 'ORPHANED_DIR',
    reason: 'Deinstalliertes Paket – verwaistes Verzeichnis (nur manuelle Prüfung).',
    isProtected: false,
    isDirectory: true,
  },
  {
    id: 'f-7',
    path: '/storage/emulated/0/Download/Raw_Camera_Archive_2026.tar',
    name: 'Raw_Camera_Archive_2026.tar',
    sizeBytes: 1_840 * 1024 ** 2,
    ageDays: 31,
    category: 'LARGE_FILE',
    reason: 'Große Datei (> 100 MB) – ausschließlich manuelle Prüfung.',
    isProtected: false,
  },
  {
    id: 'f-8',
    path: '/storage/emulated/0/Download/custom_telemetry_dump.xyzbin',
    name: 'custom_telemetry_dump.xyzbin',
    sizeBytes: 76 * 1024 ** 2,
    ageDays: 12,
    category: 'UNKNOWN_REVIEW',
    reason: 'Unbekannter Dateityp – grundsätzlich nur manuelle Prüfung.',
    isProtected: false,
  },
  {
    id: 'f-9',
    path: '/storage/emulated/0/DCIM/Camera/PXL_20261210_184210.jpg',
    name: 'PXL_20261210_184210.jpg',
    sizeBytes: 8 * 1024 ** 2,
    ageDays: 2,
    category: 'UNKNOWN_REVIEW',
    reason: 'Persönliches Foto in DCIM – strikt geschützt.',
    isProtected: true,
  },
];

export const INITIAL_DUPLICATE_GROUPS: DuplicateGroupEntry[] = [
  {
    id: 'dup-1',
    sha256: '8f4b2e19c0a37d6b5e914a8f2c7d6e3a91b04c5d7e8f1a2b3c4d5e6f7a8b9c0d',
    fileSizeBytes: 84 * 1024 ** 2,
    files: [
      { path: '/storage/emulated/0/Download/Handbuch_Pixel8Pro_DE.pdf', name: 'Handbuch_Pixel8Pro_DE.pdf', modifiedLabel: '04.11.2026' },
      { path: '/storage/emulated/0/Download/Handbuch_Pixel8Pro_DE (1).pdf', name: 'Handbuch_Pixel8Pro_DE (1).pdf', modifiedLabel: '18.11.2026' },
    ],
  },
  {
    id: 'dup-2',
    sha256: '3c9a7d5e1b8f4206a1d9e4c7b2f58013e6a9c4b7d2f0e5a8c1b4d7f2a5e8c3b1',
    fileSizeBytes: 142 * 1024 ** 2,
    files: [
      { path: '/storage/emulated/0/Download/OfflineKarte_Alpen.mbtiles', name: 'OfflineKarte_Alpen.mbtiles', modifiedLabel: '12.10.2026' },
      { path: '/storage/emulated/0/Download/Backup/OfflineKarte_Alpen.mbtiles', name: 'OfflineKarte_Alpen.mbtiles', modifiedLabel: '29.10.2026' },
      { path: '/storage/emulated/0/Download/Alpen_Kopie.mbtiles', name: 'Alpen_Kopie.mbtiles', modifiedLabel: '03.12.2026' },
    ],
  },
];

export const INITIAL_EXCLUSIONS: ExclusionRule[] = [
  {
    id: 'ex-1',
    targetValue: 'org.thoughtcrime.securesms',
    ruleType: 'PACKAGE',
    label: 'Signal (Messenger-Cache behalten)',
    addedAt: '01.12.2026',
  },
  {
    id: 'ex-2',
    targetValue: '/storage/emulated/0/Download/Steuer_2026',
    ruleType: 'PATH',
    label: 'Steuerunterlagen 2026',
    addedAt: '05.12.2026',
  },
];

export const INITIAL_HISTORY: CleaningHistoryRecord[] = [
  {
    id: 'hist-seed-1',
    timestampIso: '2026-12-08T08:15:00.000Z',
    triggerSource: 'One-Click (Dry-Run)',
    measuredFreedBytes: 2_380 * 1024 ** 2,
    estimatedFreedBytes: 2_410 * 1024 ** 2,
    itemsCleaned: 9,
    shizukuUsed: true,
    dryRunVerified: true,
    summary: '9 sichere Elemente bereinigt · Real gemessen: 2,32 GB',
    commandsExecuted: [
      'pm clear --user 0 --cache-only com.google.android.youtube',
      'pm clear --user 0 --cache-only com.android.chrome',
      'SAFE_DELETE /storage/emulated/0/Download/old_dump.tmp',
    ],
  },
  {
    id: 'hist-seed-2',
    timestampIso: '2026-12-01T03:00:00.000Z',
    triggerSource: 'WorkManager Zeitplan',
    measuredFreedBytes: 940 * 1024 ** 2,
    estimatedFreedBytes: 965 * 1024 ** 2,
    itemsCleaned: 6,
    shizukuUsed: true,
    dryRunVerified: true,
    summary: '6 sichere Elemente bereinigt · Real gemessen: 940,0 MB',
    commandsExecuted: [
      'pm clear --user 0 --cache-only com.spotify.music',
      'SAFE_DELETE /storage/emulated/0/Download/partial_update.crdownload',
    ],
  },
];
