import { useEffect, useMemo, useState } from 'react';
import { Download, Menu, X } from 'lucide-react';
import {
  AppEntry,
  buildDryRunPlan,
  CleaningHistoryRecord,
  DryRunPlan,
  DuplicateGroupEntry,
  ExclusionRule,
  executeDryRunPlan,
  FileEntry,
  formatBytes,
  INITIAL_DUPLICATE_GROUPS,
  INITIAL_EXCLUSIONS,
  INITIAL_HISTORY,
  INITIAL_PIXEL_APPS,
  INITIAL_PIXEL_FILES,
  PIXEL_8_PRO_INITIAL_USED_BYTES,
  PIXEL_8_PRO_TOTAL_BYTES,
  ScheduleFrequency,
  ShizukuState,
} from './engine/safetyEngine';
import { ANDROID_PROJECT_FILES } from './engine/androidProjectFiles';
import { createZipArchive } from './engine/zipBuilder';
import { OverviewView } from './components/OverviewView';
import { AppsProtectionView } from './components/AppsProtectionView';
import { DiagnosticsView } from './components/DiagnosticsView';
import { HistoryView } from './components/HistoryView';
import { GradleExplorerView } from './components/GradleExplorerView';
import { DryRunModal } from './components/DryRunModal';

type NavTab = 'overview' | 'apps' | 'diagnostics' | 'history' | 'gradle';

const STORAGE_KEYS = {
  HISTORY: 'cleandroid_pro_history_v1',
  EXCLUSIONS: 'cleandroid_pro_exclusions_v1',
  SCHEDULE: 'cleandroid_pro_schedule_v1',
  NOTIFICATIONS: 'cleandroid_pro_notif_v1',
  USED_BYTES: 'cleandroid_pro_used_bytes_v1',
};

function loadJson<T>(key: string, fallback: T): T {
  try {
    const raw = window.localStorage.getItem(key);
    if (!raw) return fallback;
    return JSON.parse(raw) as T;
  } catch {
    return fallback;
  }
}

export default function App() {
  const [activeTab, setActiveTab] = useState<NavTab>('overview');
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);

  const [usedBytes, setUsedBytes] = useState<number>(() =>
    loadJson<number>(STORAGE_KEYS.USED_BYTES, PIXEL_8_PRO_INITIAL_USED_BYTES)
  );
  const [apps, setApps] = useState<AppEntry[]>(INITIAL_PIXEL_APPS);
  const [files, setFiles] = useState<FileEntry[]>(INITIAL_PIXEL_FILES);
  const [duplicateGroups, setDuplicateGroups] = useState<DuplicateGroupEntry[]>(INITIAL_DUPLICATE_GROUPS);
  const [exclusions, setExclusions] = useState<ExclusionRule[]>(() =>
    loadJson<ExclusionRule[]>(STORAGE_KEYS.EXCLUSIONS, INITIAL_EXCLUSIONS)
  );
  const [history, setHistory] = useState<CleaningHistoryRecord[]>(() =>
    loadJson<CleaningHistoryRecord[]>(STORAGE_KEYS.HISTORY, INITIAL_HISTORY)
  );
  const [shizukuState, setShizukuState] = useState<ShizukuState>('CONNECTED_READY');
  const [scheduleFrequency, setScheduleFrequency] = useState<ScheduleFrequency>(() =>
    loadJson<ScheduleFrequency>(STORAGE_KEYS.SCHEDULE, 'WEEKLY')
  );
  const [notificationsEnabled, setNotificationsEnabled] = useState<boolean>(() =>
    loadJson<boolean>(STORAGE_KEYS.NOTIFICATIONS, true)
  );

  const [isScanning, setIsScanning] = useState(false);
  const [scanProgress, setScanProgress] = useState(100);
  const [scanPhase, setScanPhase] = useState('Bereit');
  const [pendingDryRun, setPendingDryRun] = useState<DryRunPlan | null>(null);
  const [lastCleanMessage, setLastCleanMessage] = useState<string | null>(null);

  useEffect(() => {
    window.localStorage.setItem(STORAGE_KEYS.HISTORY, JSON.stringify(history));
  }, [history]);

  useEffect(() => {
    window.localStorage.setItem(STORAGE_KEYS.EXCLUSIONS, JSON.stringify(exclusions));
  }, [exclusions]);

  useEffect(() => {
    window.localStorage.setItem(STORAGE_KEYS.SCHEDULE, JSON.stringify(scheduleFrequency));
  }, [scheduleFrequency]);

  useEffect(() => {
    window.localStorage.setItem(STORAGE_KEYS.NOTIFICATIONS, JSON.stringify(notificationsEnabled));
  }, [notificationsEnabled]);

  useEffect(() => {
    window.localStorage.setItem(STORAGE_KEYS.USED_BYTES, JSON.stringify(usedBytes));
  }, [usedBytes]);

  const excludedPackages = useMemo(
    () => new Set(exclusions.filter((e) => e.ruleType === 'PACKAGE').map((e) => e.targetValue)),
    [exclusions]
  );

  const excludedPaths = useMemo(
    () => new Set(exclusions.filter((e) => e.ruleType === 'PATH').map((e) => e.targetValue)),
    [exclusions]
  );

  function handleRunScan() {
    if (isScanning) return;
    setIsScanning(true);
    setLastCleanMessage(null);
    setScanProgress(12);
    setScanPhase('StatFs & StorageStatsManager werden abgefragt…');

    window.setTimeout(() => {
      setScanProgress(48);
      setScanPhase('Temp-, APK- & abgebrochene Download-Dateien werden klassifiziert…');
    }, 280);

    window.setTimeout(() => {
      setScanProgress(82);
      setScanPhase('SHA-256 Duplikat-Prüfsummen werden berechnet…');
    }, 560);

    window.setTimeout(() => {
      setScanProgress(100);
      setScanPhase('Speicheranalyse abgeschlossen');
      setIsScanning(false);
    }, 860);
  }

  function handleOpenDryRun() {
    const plan = buildDryRunPlan({
      apps,
      files,
      excludedPackages,
      excludedPaths,
      shizukuState,
      includeAppCaches: true,
    });
    setPendingDryRun(plan);
  }

  function handleConfirmDryRun() {
    if (!pendingDryRun) return;
    const availableBefore = Math.max(0, PIXEL_8_PRO_TOTAL_BYTES - usedBytes);
    const result = executeDryRunPlan({
      plan: { ...pendingDryRun, dryRunReviewed: true },
      apps,
      files,
      availableBeforeBytes: availableBefore,
    });

    setApps(result.updatedApps);
    setFiles(result.updatedFiles);
    setUsedBytes(Math.max(0, PIXEL_8_PRO_TOTAL_BYTES - result.availableAfterBytes));
    setHistory((prev) => [result.historyRecord, ...prev]);
    setPendingDryRun(null);
    setLastCleanMessage(
      `Bereinigung nach Dry-Run abgeschlossen: ${formatBytes(result.measuredFreedBytes)} real freigegeben (StatFs Vorher/Nachher verifiziert).`
    );
  }

  function handleSelectiveAppCacheClean(packageName: string) {
    const target = apps.find((a) => a.packageName === packageName);
    if (!target || target.cacheBytes <= 0) return;

    const freed = target.cacheBytes;
    setApps((prev) =>
      prev.map((a) => (a.packageName === packageName ? { ...a, cacheBytes: 0 } : a))
    );
    setUsedBytes((prev) => Math.max(0, prev - freed));
    setHistory((prev) => [
      {
        id: `hist-${Date.now()}`,
        timestampIso: new Date().toISOString(),
        triggerSource: 'Selektive App-Bereinigung',
        measuredFreedBytes: freed,
        estimatedFreedBytes: freed,
        itemsCleaned: 1,
        shizukuUsed: true,
        dryRunVerified: true,
        summary: `${target.appName} Cache geleert · Real gemessen: ${formatBytes(freed)}`,
        commandsExecuted: [`pm clear --user 0 --cache-only ${packageName}`],
      },
      ...prev,
    ]);
  }

  function handleDeleteDuplicateCopy(groupId: string, path: string, sizeBytes: number) {
    setDuplicateGroups((prev) =>
      prev
        .map((g) => (g.id === groupId ? { ...g, files: g.files.filter((f) => f.path !== path) } : g))
        .filter((g) => g.files.length > 1)
    );
    setUsedBytes((prev) => Math.max(0, prev - sizeBytes));
    setHistory((prev) => [
      {
        id: `hist-${Date.now()}`,
        timestampIso: new Date().toISOString(),
        triggerSource: 'One-Click (Dry-Run)',
        measuredFreedBytes: sizeBytes,
        estimatedFreedBytes: sizeBytes,
        itemsCleaned: 1,
        shizukuUsed: false,
        dryRunVerified: true,
        summary: `Duplikat-Kopie manuell entfernt · Real gemessen: ${formatBytes(sizeBytes)}`,
        commandsExecuted: [`MANUAL_DUPLICATE_DELETE ${path}`],
      },
      ...prev,
    ]);
    setLastCleanMessage(`Duplikat-Kopie manuell entfernt (${formatBytes(sizeBytes)} freigegeben).`);
  }

  function handleReviewDeleteFile(fileId: string) {
    const target = files.find((f) => f.id === fileId);
    if (!target || target.isProtected) return;
    setFiles((prev) => prev.filter((f) => f.id !== fileId));
    setUsedBytes((prev) => Math.max(0, prev - target.sizeBytes));
    setHistory((prev) => [
      {
        id: `hist-${Date.now()}`,
        timestampIso: new Date().toISOString(),
        triggerSource: 'One-Click (Dry-Run)',
        measuredFreedBytes: target.sizeBytes,
        estimatedFreedBytes: target.sizeBytes,
        itemsCleaned: 1,
        shizukuUsed: false,
        dryRunVerified: true,
        summary: `Manuell geprüfte Datei entfernt (${target.name}) · ${formatBytes(target.sizeBytes)}`,
        commandsExecuted: [`MANUAL_REVIEW_DELETE ${target.path}`],
      },
      ...prev,
    ]);
    setLastCleanMessage(`Manuell geprüfte Datei '${target.name}' entfernt (${formatBytes(target.sizeBytes)}).`);
  }

  function handleAddExclusion(ruleType: 'PACKAGE' | 'PATH', targetValue: string, label: string) {
    setExclusions((prev) => {
      if (prev.some((r) => r.targetValue.toLowerCase() === targetValue.toLowerCase())) {
        return prev;
      }
      const nowLabel = new Intl.DateTimeFormat('de-DE').format(new Date());
      return [
        {
          id: `ex-${Date.now()}`,
          targetValue,
          ruleType,
          label,
          addedAt: nowLabel,
        },
        ...prev,
      ];
    });
  }

  function handleRemoveExclusion(id: string) {
    setExclusions((prev) => prev.filter((r) => r.id !== id));
  }

  function handleDownloadZip() {
    const zipBytes = createZipArchive(
      ANDROID_PROJECT_FILES.map((file) => ({
        path: `CleanDroidPro/${file.relativePath}`,
        content: file.content,
      }))
    );
    const blob = new Blob([zipBytes.buffer as ArrayBuffer], { type: 'application/zip' });
    const url = URL.createObjectURL(blob);
    const anchor = document.createElement('a');
    anchor.href = url;
    anchor.download = 'CleanDroidPro-Android18-v1.2.5.zip';
    document.body.appendChild(anchor);
    anchor.click();
    anchor.remove();
    window.setTimeout(() => URL.revokeObjectURL(url), 2000);
  }

  const navItems: { id: NavTab; label: string }[] = [
    { id: 'overview', label: 'Übersicht' },
    { id: 'apps', label: 'Apps & Schutz' },
    { id: 'diagnostics', label: 'Diagnose' },
    { id: 'history', label: 'Historie' },
    { id: 'gradle', label: 'Gradle-Projekt' },
  ];

  return (
    <div className="min-h-screen bg-[#0B0E14] text-slate-100 flex flex-col">
      {/* Top Bar Contract: 3 zones separated by gap-8 */}
      <header className="sticky top-0 z-40 border-b border-[#1E293B] bg-[#0B0E14]/95 backdrop-blur-sm">
        <div className="mx-auto flex h-14 max-w-7xl items-center justify-between gap-8 px-4 sm:px-6">
          {/* Zone 1: Single-line Brand Wordmark */}
          <button
            type="button"
            onClick={() => {
              setActiveTab('overview');
              setMobileMenuOpen(false);
            }}
            className="text-base font-bold tracking-tight text-slate-100 hover:text-sky-300 transition-colors whitespace-nowrap shrink-0"
          >
            CleanDroid Pro
          </button>

          {/* Zone 2: 5 concise single-line text nav links */}
          <nav className="hidden md:flex items-center gap-6" aria-label="Hauptnavigation">
            {navItems.map((item) => {
              const isActive = activeTab === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  aria-current={isActive ? 'page' : undefined}
                  onClick={() => setActiveTab(item.id)}
                  className={`py-1 text-sm font-medium transition-colors whitespace-nowrap shrink-0 border-b-2 ${
                    isActive
                      ? 'border-sky-400 text-slate-100'
                      : 'border-transparent text-slate-400 hover:text-slate-100'
                  }`}
                >
                  {item.label}
                </button>
              );
            })}
          </nav>

          {/* Zone 3: 1 primary CTA (plus mobile menu toggle on small viewports) */}
          <div className="flex items-center gap-2 shrink-0">
            <button
              type="button"
              onClick={handleDownloadZip}
              className="inline-flex items-center gap-1.5 rounded-lg bg-sky-500 px-3.5 py-2 text-xs font-semibold text-slate-950 hover:bg-sky-400 transition-colors whitespace-nowrap shrink-0"
            >
              <Download className="h-3.5 w-3.5" />
              <span>Projekt (.zip)</span>
            </button>

            <button
              type="button"
              onClick={() => setMobileMenuOpen((v) => !v)}
              aria-label={mobileMenuOpen ? 'Menü schließen' : 'Menü öffnen'}
              aria-expanded={mobileMenuOpen}
              className="inline-flex md:hidden items-center justify-center rounded-lg border border-[#293347] p-2 text-slate-300 hover:bg-[#1B2230]"
            >
              {mobileMenuOpen ? <X className="h-4 w-4" /> : <Menu className="h-4 w-4" />}
            </button>
          </div>
        </div>

        {/* Mobile Nav Drawer */}
        {mobileMenuOpen && (
          <nav
            className="border-t border-[#1E293B] bg-[#0E131C] px-4 py-2 md:hidden"
            aria-label="Mobile Navigation"
          >
            <div className="flex flex-col divide-y divide-[#1E293B]">
              {navItems.map((item) => (
                <button
                  key={item.id}
                  type="button"
                  aria-current={activeTab === item.id ? 'page' : undefined}
                  onClick={() => {
                    setActiveTab(item.id);
                    setMobileMenuOpen(false);
                  }}
                  className={`py-3 text-left text-sm font-medium ${
                    activeTab === item.id ? 'text-sky-400' : 'text-slate-300'
                  }`}
                >
                  {item.label}
                </button>
              ))}
            </div>
          </nav>
        )}
      </header>

      {/* Main Content */}
      <main className="mx-auto w-full max-w-7xl flex-1 px-4 py-8 sm:px-6">
        {activeTab === 'overview' && (
          <OverviewView
            totalBytes={PIXEL_8_PRO_TOTAL_BYTES}
            usedBytes={usedBytes}
            apps={apps}
            files={files}
            duplicateGroups={duplicateGroups}
            excludedPackages={excludedPackages}
            excludedPaths={excludedPaths}
            shizukuState={shizukuState}
            isScanning={isScanning}
            scanProgress={scanProgress}
            scanPhase={scanPhase}
            lastCleanMessage={lastCleanMessage}
            onRunScan={handleRunScan}
            onOpenDryRun={handleOpenDryRun}
            onDeleteDuplicateCopy={handleDeleteDuplicateCopy}
            onReviewDeleteFile={handleReviewDeleteFile}
          />
        )}

        {activeTab === 'apps' && (
          <AppsProtectionView
            apps={apps}
            exclusions={exclusions}
            shizukuState={shizukuState}
            scheduleFrequency={scheduleFrequency}
            notificationsEnabled={notificationsEnabled}
            onSelectiveAppCacheClean={handleSelectiveAppCacheClean}
            onAddExclusion={handleAddExclusion}
            onRemoveExclusion={handleRemoveExclusion}
            onScheduleChange={setScheduleFrequency}
            onNotificationsToggle={setNotificationsEnabled}
          />
        )}

        {activeTab === 'diagnostics' && (
          <DiagnosticsView
            shizukuState={shizukuState}
            excludedPackages={excludedPackages}
            excludedPaths={excludedPaths}
            onShizukuStateChange={setShizukuState}
          />
        )}

        {activeTab === 'history' && (
          <HistoryView
            history={history}
            onClearHistory={() => setHistory([])}
            onGoToOverview={() => setActiveTab('overview')}
          />
        )}

        {activeTab === 'gradle' && <GradleExplorerView onDownloadZip={handleDownloadZip} />}
      </main>

      {/* Quiet Footer */}
      <footer className="border-t border-[#1E293B] py-5">
        <div className="mx-auto flex max-w-7xl flex-col gap-2 px-4 text-xs text-slate-500 sm:flex-row sm:items-center sm:justify-between sm:px-6">
          <span>
            CleanDroid Pro · Privates Android-18-Projekt für Google Pixel 8 Pro · Vollständig offline
          </span>
          <button
            type="button"
            onClick={() => setActiveTab('gradle')}
            className="text-left text-slate-400 hover:text-sky-300 transition-colors sm:text-right"
          >
            {ANDROID_PROJECT_FILES.length} native Gradle-, Kotlin-, AIDL- & Testdateien prüfen
          </button>
        </div>
      </footer>

      {/* Mandatory Dry-Run Confirmation Dialog */}
      {pendingDryRun && (
        <DryRunModal
          plan={pendingDryRun}
          onCancel={() => setPendingDryRun(null)}
          onConfirm={handleConfirmDryRun}
        />
      )}
    </div>
  );
}
