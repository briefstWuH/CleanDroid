import { useMemo, useState } from 'react';
import { RefreshCw, Sparkles, ShieldCheck, Trash2, CheckCircle2 } from 'lucide-react';
import {
  AppEntry,
  CATEGORY_META,
  DuplicateGroupEntry,
  FileEntry,
  formatBytes,
  ScanCategory,
  ShizukuState,
} from '../engine/safetyEngine';
import { StorageRing } from './StorageRing';

interface OverviewViewProps {
  totalBytes: number;
  usedBytes: number;
  apps: AppEntry[];
  files: FileEntry[];
  duplicateGroups: DuplicateGroupEntry[];
  excludedPackages: Set<string>;
  excludedPaths: Set<string>;
  shizukuState: ShizukuState;
  isScanning: boolean;
  scanProgress: number;
  scanPhase: string;
  lastCleanMessage: string | null;
  onRunScan: () => void;
  onOpenDryRun: () => void;
  onDeleteDuplicateCopy: (groupId: string, path: string, sizeBytes: number) => void;
  onReviewDeleteFile: (fileId: string) => void;
}

type FilterKey = 'ALL' | 'SAFE' | 'DUPLICATES' | 'REVIEW';

export function OverviewView({
  totalBytes,
  usedBytes,
  apps,
  files,
  duplicateGroups,
  excludedPackages,
  excludedPaths,
  shizukuState,
  isScanning,
  scanProgress,
  scanPhase,
  lastCleanMessage,
  onRunScan,
  onOpenDryRun,
  onDeleteDuplicateCopy,
  onReviewDeleteFile,
}: OverviewViewProps) {
  const [filter, setFilter] = useState<FilterKey>('ALL');

  const safeCacheBytes = useMemo(() => {
    return apps
      .filter((a) => !a.isSystemApp && !a.isWorkProfileOrManaged && !excludedPackages.has(a.packageName))
      .reduce((sum, a) => sum + a.cacheBytes, 0);
  }, [apps, excludedPackages]);

  const safeFileBytes = useMemo(() => {
    return files
      .filter((f) => {
        const meta = CATEGORY_META[f.category];
        const excluded = Array.from(excludedPaths).some((ex) =>
          f.path.toLowerCase().startsWith(ex.toLowerCase())
        );
        return meta.autoCleanAllowed && !f.isProtected && !excluded && !f.isDirectory;
      })
      .reduce((sum, f) => sum + f.sizeBytes, 0);
  }, [files, excludedPaths]);

  const duplicateSavings = useMemo(
    () => duplicateGroups.reduce((sum, g) => sum + g.fileSizeBytes * Math.max(0, g.files.length - 1), 0),
    [duplicateGroups]
  );

  const reviewableFileBytes = useMemo(() => {
    return (
      files
        .filter((f) => !CATEGORY_META[f.category].autoCleanAllowed && !f.isProtected)
        .reduce((sum, f) => sum + f.sizeBytes, 0) + duplicateSavings
    );
  }, [files, duplicateSavings]);

  const totalSafeReclaimable =
    (shizukuState === 'CONNECTED_READY' ? safeCacheBytes : 0) + safeFileBytes;

  const categorySummary = useMemo(() => {
    const counts: Record<ScanCategory, { count: number; bytes: number }> = {
      APP_CACHE: {
        count: apps.filter(
          (a) =>
            !a.isSystemApp &&
            !a.isWorkProfileOrManaged &&
            !excludedPackages.has(a.packageName) &&
            a.cacheBytes > 0
        ).length,
        bytes: safeCacheBytes,
      },
      SAFE_TEMP: { count: 0, bytes: 0 },
      OLD_APK: { count: 0, bytes: 0 },
      INCOMPLETE_DOWNLOAD: { count: 0, bytes: 0 },
      ORPHANED_DIR: { count: 0, bytes: 0 },
      LARGE_FILE: { count: 0, bytes: 0 },
      DUPLICATE_FILE: { count: duplicateGroups.length, bytes: duplicateSavings },
      UNKNOWN_REVIEW: { count: 0, bytes: 0 },
    };

    for (const file of files) {
      counts[file.category].count += 1;
      counts[file.category].bytes += file.sizeBytes;
    }
    return counts;
  }, [apps, files, duplicateGroups, excludedPackages, safeCacheBytes, duplicateSavings]);

  const filteredFiles = useMemo(() => {
    if (filter === 'SAFE') {
      return files.filter((f) => CATEGORY_META[f.category].autoCleanAllowed && !f.isProtected);
    }
    if (filter === 'REVIEW') {
      return files.filter((f) => !CATEGORY_META[f.category].autoCleanAllowed || f.isProtected);
    }
    return files;
  }, [files, filter]);

  const shizukuLabel =
    shizukuState === 'CONNECTED_READY'
      ? 'Verbunden (UID 2000 · --cache-only aktiv)'
      : shizukuState === 'PERMISSION_REQUIRED'
        ? 'Berechtigung ausstehend (nativer Fallback)'
        : 'Nicht aktiv (nativer Android-Fallback)';

  return (
    <div className="space-y-8 min-w-0">
      {/* Section Heading */}
      <div className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
        <div className="min-w-0">
          <p className="text-xs font-medium text-slate-400">
            Google Pixel 8 Pro · Android 18 · 100 % Offline · Kein Root erforderlich
          </p>
          <h1 className="mt-1 text-2xl font-semibold tracking-tight text-slate-100 sm:text-3xl text-balance">
            Speicherübersicht & Sichere Bereinigung
          </h1>
        </div>
        <button
          type="button"
          onClick={onRunScan}
          disabled={isScanning}
          className="inline-flex items-center gap-2 self-start rounded-lg border border-[#293347] bg-[#131822] px-4 py-2 text-sm font-medium text-slate-200 hover:bg-[#1B2230] disabled:opacity-50 transition-colors whitespace-nowrap shrink-0"
        >
          <RefreshCw className={`h-4 w-4 ${isScanning ? 'animate-spin text-sky-400' : 'text-slate-400'}`} />
          <span>{isScanning ? 'Speicheranalyse läuft…' : 'Speicher neu analysieren'}</span>
        </button>
      </div>

      {/* Live Scan Progress Bar */}
      {isScanning && (
        <div
          className="rounded-xl border border-[#293347] bg-[#131822] p-4"
          role="status"
          aria-live="polite"
        >
          <div className="flex items-center justify-between text-xs">
            <span className="font-medium text-slate-200">{scanPhase}</span>
            <span className="font-mono text-sky-400 tabular-nums">{Math.round(scanProgress)}%</span>
          </div>
          <div className="mt-2.5 h-1.5 w-full overflow-hidden rounded-full bg-[#1E293B]">
            <div
              className="h-full bg-sky-400 transition-transform duration-300 origin-left"
              style={{ transform: `scaleX(${Math.max(0.04, scanProgress / 100)})` }}
            />
          </div>
        </div>
      )}

      {/* Confirmation Notice after Cleaning */}
      {lastCleanMessage && !isScanning && (
        <div
          className="flex items-center gap-3 rounded-xl border border-emerald-500/30 bg-emerald-500/10 px-4 py-3 text-sm text-emerald-200"
          role="status"
        >
          <CheckCircle2 className="h-4 w-4 shrink-0 text-emerald-400" />
          <span>{lastCleanMessage}</span>
        </div>
      )}

      {/* Main 2-Column Storage Hero */}
      <div className="grid grid-cols-1 gap-6 lg:grid-cols-12 items-stretch">
        {/* Left: Storage Gauge + Active Safeguards + One-Click Safe Clean */}
        <section className="flex min-w-0 flex-col justify-between rounded-xl border border-[#1E293B] bg-[#131822] p-6 lg:col-span-5">
          <div>
            <div className="flex items-center justify-between text-xs text-slate-400">
              <span>Gerätespeicher (StatFs)</span>
              <span className={shizukuState === 'CONNECTED_READY' ? 'text-emerald-400' : 'text-amber-400'}>
                Shizuku: {shizukuState === 'CONNECTED_READY' ? 'Aktiv' : 'Fallback'}
              </span>
            </div>

            <div className="mt-4">
              <StorageRing
                totalBytes={totalBytes}
                usedBytes={usedBytes}
                reclaimableBytes={totalSafeReclaimable}
                reviewableBytes={reviewableFileBytes}
              />
            </div>

            <div className="mt-5 border-t border-[#1E293B] pt-4">
              <p className="text-xs font-semibold text-slate-300">Aktive Schutzgarantien</p>
              <dl className="mt-2.5 divide-y divide-[#1E293B] text-xs">
                <div className="flex items-center justify-between py-2">
                  <dt className="text-slate-400">Dry-Run-Prüfung</dt>
                  <dd className="font-medium text-emerald-400">Verbindlich aktiv</dd>
                </div>
                <div className="flex items-center justify-between py-2">
                  <dt className="text-slate-400">Shell-Allowlist</dt>
                  <dd className="font-mono text-slate-200">--user 0 --cache-only</dd>
                </div>
                <div className="flex items-center justify-between py-2">
                  <dt className="text-slate-400">Arbeitsprofile & DCIM</dt>
                  <dd className="font-medium text-emerald-400">Strikt ausgeschlossen</dd>
                </div>
                <div className="flex items-center justify-between py-2">
                  <dt className="text-slate-400">Netzwerk & Telemetrie</dt>
                  <dd className="font-medium text-slate-200">Kein INTERNET-Recht</dd>
                </div>
              </dl>
            </div>
          </div>

          <div className="mt-5 space-y-3 border-t border-[#1E293B] pt-5">
            <button
              type="button"
              onClick={onOpenDryRun}
              disabled={isScanning || totalSafeReclaimable <= 0}
              className="flex w-full items-center justify-center gap-2 rounded-lg bg-emerald-500 px-4 py-3 text-sm font-semibold text-slate-950 hover:bg-emerald-400 disabled:opacity-40 disabled:cursor-not-allowed transition-colors"
            >
              <Sparkles className="h-4 w-4 shrink-0" />
              <span className="truncate">
                {totalSafeReclaimable > 0
                  ? `One-Click Bereinigung prüfen (${formatBytes(totalSafeReclaimable)})`
                  : 'Keine sicheren Bereinigungen offen'}
              </span>
            </button>
            <p className="text-xs text-slate-400">
              Shizuku-Status: {shizukuLabel}. Vor jeder Löschung öffnet sich verbindlich der Dry-Run-Prüfdialog.
            </p>
          </div>
        </section>

        {/* Right: Category Breakdown Grid */}
        <section className="flex min-w-0 flex-col justify-between rounded-xl border border-[#1E293B] bg-[#131822] p-6 lg:col-span-7">
          <div>
            <div className="flex flex-wrap items-center justify-between gap-2">
              <h2 className="text-base font-semibold text-slate-100">Erkannte Speicherkategorien</h2>
              <span className="text-xs text-slate-400">
                StorageStatsManager · Dateisystem · SHA-256
              </span>
            </div>

            <div className="mt-4 divide-y divide-[#1E293B]">
              {(Object.keys(CATEGORY_META) as ScanCategory[]).map((catKey) => {
                const meta = CATEGORY_META[catKey];
                const stat = categorySummary[catKey];
                return (
                  <div key={catKey} className="flex items-center justify-between gap-4 py-3">
                    <div className="min-w-0">
                      <p className="text-sm font-medium text-slate-100">{meta.label}</p>
                      <p className="text-xs text-slate-400">
                        {stat.count} {stat.count === 1 ? 'Eintrag' : 'Einträge'}
                        <span className="mx-1.5 text-slate-600">·</span>
                        <span className={meta.autoCleanAllowed ? 'text-emerald-400' : 'text-amber-400'}>
                          {meta.autoCleanAllowed ? 'Sicher für One-Click' : 'Nur manuelle Prüfung'}
                        </span>
                      </p>
                    </div>
                    <span className="shrink-0 font-mono text-sm font-medium text-slate-200 tabular-nums">
                      {formatBytes(stat.bytes)}
                    </span>
                  </div>
                );
              })}
            </div>
          </div>

          <div className="mt-4 flex items-center gap-2 border-t border-[#1E293B] pt-4 text-xs text-slate-400">
            <ShieldCheck className="h-4 w-4 shrink-0 text-sky-400" />
            <span>
              Arbeitsprofile, Systemverzeichnisse, DCIM/Fotos, Videos, Dokumente und App-Daten werden niemals automatisch gelöscht.
            </span>
          </div>
        </section>
      </div>

      {/* Detailed Scan Results & SHA-256 Duplicates */}
      <section className="min-w-0 overflow-hidden rounded-xl border border-[#1E293B] bg-[#131822] p-6">
        <div className="flex flex-col gap-4 border-b border-[#1E293B] pb-4 sm:flex-row sm:items-center sm:justify-between">
          <div>
            <h2 className="text-base font-semibold text-slate-100">Detaillierte Scan-Ergebnisse</h2>
            <p className="mt-0.5 text-xs text-slate-400">
              {files.length} Dateisystem-Einträge · {duplicateGroups.length} SHA-256 Duplikatgruppen
            </p>
          </div>

          <div className="flex max-w-full items-center gap-1 overflow-x-auto rounded-lg bg-[#0B0E14] p-1 border border-[#1E293B]" role="tablist" aria-label="Scan-Ergebnisse filtern">
            {(
              [
                ['ALL', 'Alle Dateien'],
                ['SAFE', 'Sicher bereinigbar'],
                ['DUPLICATES', 'Duplikate (SHA-256)'],
                ['REVIEW', 'Manuelle Prüfung'],
              ] as [FilterKey, string][]
            ).map(([key, label]) => (
              <button
                key={key}
                type="button"
                role="tab"
                aria-selected={filter === key}
                onClick={() => setFilter(key)}
                className={`rounded-md px-3 py-1.5 text-xs font-medium transition-colors whitespace-nowrap shrink-0 ${
                  filter === key
                    ? 'bg-[#1B2230] text-slate-100'
                    : 'text-slate-400 hover:text-slate-200'
                }`}
              >
                {label}
              </button>
            ))}
          </div>
        </div>

        {filter === 'DUPLICATES' ? (
          <div className="mt-4 space-y-5">
            {duplicateGroups.length === 0 ? (
              <p className="py-8 text-center text-sm text-slate-400">
                Keine identischen SHA-256 Duplikate gefunden.
              </p>
            ) : (
              duplicateGroups.map((group) => (
                <div key={group.id} className="border-b border-[#1E293B] pb-5 last:border-b-0 last:pb-0">
                  <div className="flex flex-wrap items-baseline justify-between gap-2">
                    <div>
                      <p className="text-sm font-semibold text-slate-100">
                        {group.files.length} identische Kopien · Einsparpotenzial{' '}
                        <span className="font-mono text-amber-400 tabular-nums">
                          {formatBytes(group.fileSizeBytes * (group.files.length - 1))}
                        </span>
                      </p>
                      <p className="mt-0.5 font-mono text-xs text-slate-400 break-all">
                        SHA-256: {group.sha256}
                      </p>
                    </div>
                    <span className="font-mono text-xs text-slate-400 tabular-nums">
                      Je {formatBytes(group.fileSizeBytes)}
                    </span>
                  </div>

                  <ul className="mt-3 divide-y divide-[#1E293B] border-t border-[#1E293B]">
                    {group.files.map((copy, idx) => (
                      <li key={copy.path} className="flex flex-wrap items-center justify-between gap-3 py-2.5 text-sm">
                        <div className="min-w-0">
                          <p className="font-medium text-slate-200">
                            {copy.name}{' '}
                            <span className="ml-1.5 text-xs font-normal text-slate-400">
                              {idx === 0 ? 'Original (älteste Version)' : `Kopie · ${copy.modifiedLabel}`}
                            </span>
                          </p>
                          <p className="truncate font-mono text-xs text-slate-500">{copy.path}</p>
                        </div>
                        {idx > 0 ? (
                          <button
                            type="button"
                            onClick={() => onDeleteDuplicateCopy(group.id, copy.path, group.fileSizeBytes)}
                            className="inline-flex items-center gap-1.5 rounded-md border border-[#293347] px-3 py-1.5 text-xs font-medium text-amber-300 hover:bg-[#1B2230] transition-colors whitespace-nowrap shrink-0"
                          >
                            <Trash2 className="h-3.5 w-3.5" />
                            <span>Kopie manuell entfernen</span>
                          </button>
                        ) : (
                          <span className="text-xs text-emerald-400">Original behalten</span>
                        )}
                      </li>
                    ))}
                  </ul>
                </div>
              ))
            )}
          </div>
        ) : (
          <div className="mt-2 overflow-x-auto">
            {filteredFiles.length === 0 ? (
              <p className="py-8 text-center text-sm text-slate-400">
                Alle Elemente in dieser Kategorie wurden bereits bereinigt.
              </p>
            ) : (
              <table className="w-full text-left text-sm">
                <thead>
                  <tr className="border-b border-[#1E293B] text-xs font-medium text-slate-400">
                    <th className="py-3 pr-4">Datei / Pfad</th>
                    <th className="py-3 pr-4">Kategorie & Sicherheitsstatus</th>
                    <th className="py-3 pr-4 text-right">Größe</th>
                    <th className="py-3 text-right">Aktion</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-[#1E293B]">
                  {filteredFiles.map((file) => {
                    const meta = CATEGORY_META[file.category];
                    const canManualDelete = !file.isProtected && !meta.autoCleanAllowed && !file.isDirectory;
                    return (
                      <tr key={file.id} className="hover:bg-[#171E2B] transition-colors">
                        <td className="py-3 pr-4">
                          <p className="font-medium text-slate-100">{file.name}</p>
                          <p className="max-w-[220px] sm:max-w-md truncate font-mono text-xs text-slate-500">{file.path}</p>
                        </td>
                        <td className="py-3 pr-4">
                          <p className="text-xs text-slate-200">
                            {meta.label}
                            <span className="mx-1.5 text-slate-600">·</span>
                            <span
                              className={
                                file.isProtected
                                  ? 'text-rose-400'
                                  : meta.autoCleanAllowed
                                    ? 'text-emerald-400'
                                    : 'text-amber-400'
                              }
                            >
                              {file.isProtected
                                ? 'Geschützt'
                                : meta.autoCleanAllowed
                                  ? 'Sicher (One-Click)'
                                  : 'Manuelle Prüfung'}
                            </span>
                          </p>
                          <p className="mt-0.5 text-xs text-slate-400">{file.reason}</p>
                        </td>
                        <td className="py-3 pr-4 text-right font-mono text-xs text-slate-200 tabular-nums whitespace-nowrap">
                          {formatBytes(file.sizeBytes)}
                        </td>
                        <td className="py-3 text-right whitespace-nowrap">
                          {file.isProtected ? (
                            <span className="text-xs text-slate-500">Gesperrt</span>
                          ) : canManualDelete ? (
                            <button
                              type="button"
                              onClick={() => onReviewDeleteFile(file.id)}
                              aria-label={`${file.name} manuell löschen`}
                              className="rounded-md border border-[#293347] px-2.5 py-1 text-xs font-medium text-amber-300 hover:bg-[#1B2230] transition-colors"
                            >
                              Manuell löschen
                            </button>
                          ) : meta.autoCleanAllowed ? (
                            <span className="text-xs text-emerald-400">Im Dry-Run enthalten</span>
                          ) : (
                            <span className="text-xs text-slate-400">Im Dateimanager prüfen</span>
                          )}
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            )}
          </div>
        )}
      </section>
    </div>
  );
}
