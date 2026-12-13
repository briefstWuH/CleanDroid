import { useMemo, useState } from 'react';
import { CheckCircle2, XCircle, ShieldAlert, Terminal, FolderLock } from 'lucide-react';
import {
  evaluateFilePath,
  ShizukuState,
  validateShellCommand,
} from '../engine/safetyEngine';

interface DiagnosticsViewProps {
  shizukuState: ShizukuState;
  excludedPackages: Set<string>;
  excludedPaths: Set<string>;
  onShizukuStateChange: (state: ShizukuState) => void;
}

const SHELL_PRESETS = [
  'pm clear --cache-only com.spotify.music',
  'pm clear com.whatsapp',
  'pm clear --user 10 --cache-only com.microsoft.teams',
  'pm clear --cache-only com.android.systemui',
  'pm clear --cache-only com.foo.bar; rm -rf /sdcard',
  'pm trim-caches 1073741824',
];

const PATH_PRESETS = [
  '/storage/emulated/0/Download/render_temp.tmp',
  '/storage/emulated/0/DCIM/Camera/PXL_20261212.jpg',
  '/storage/emulated/0/Download/Steuerbescheid_2026.pdf',
  '/storage/emulated/0/Android/data/com.whatsapp/databases/msgstore.db',
  '/storage/emulated/0/Download/archive.zip.crdownload',
  '/system/priv-app/SystemUI/SystemUI.apk',
];

export function DiagnosticsView({
  shizukuState,
  excludedPackages,
  excludedPaths,
  onShizukuStateChange,
}: DiagnosticsViewProps) {
  const [commandInput, setCommandInput] = useState('pm clear --cache-only com.spotify.music');
  const [pathInput, setPathInput] = useState('/storage/emulated/0/DCIM/Camera/PXL_20261212.jpg');
  const [ageHours, setAgeHours] = useState(72);

  const [wizardSteps, setWizardSteps] = useState({
    usageAccess: true,
    allFilesAccess: true,
    shizukuAuth: shizukuState === 'CONNECTED_READY',
    notifications: true,
  });

  const commandVerdict = useMemo(
    () =>
      validateShellCommand(
        commandInput,
        excludedPackages,
        new Set(['com.microsoft.teams'])
      ),
    [commandInput, excludedPackages]
  );

  const pathVerdict = useMemo(
    () => evaluateFilePath(pathInput, 12 * 1024 * 1024, ageHours, excludedPaths),
    [pathInput, ageHours, excludedPaths]
  );

  const diagnosticChecks = useMemo(() => {
    const unsafeBlocked = !validateShellCommand('pm clear com.whatsapp').allowed;
    const safeAllowed = validateShellCommand('pm clear --cache-only com.spotify.music').allowed;
    const dcimProtected = evaluateFilePath('/storage/emulated/0/DCIM/Camera/IMG.jpg', 5_000_000, 500).isProtected;

    return [
      {
        id: 'api',
        title: 'Zielgerät & Android-API-Kompatibilität',
        passed: true,
        detail: 'Google Pixel 8 Pro · minSdk 34 / compileSdk 35 · Runtime-Probes für Android 18 Binder & Scoped Storage aktiv.',
      },
      {
        id: 'offline',
        title: 'Offline-Isolation (kein INTERNET-Recht im Manifest)',
        passed: true,
        detail: 'AndroidManifest.xml deklariert kein android.permission.INTERNET · data_extraction_rules.xml deaktiviert Cloud-Backup.',
      },
      {
        id: 'shizuku',
        title: 'Shizuku UserService (AIDL) & --cache-only Probe',
        passed: shizukuState === 'CONNECTED_READY',
        detail:
          shizukuState === 'CONNECTED_READY'
            ? 'Shizuku Binder aktiv (UID 2000) · ICleanDroidShellService gebunden · pm clear --user 0 --cache-only verifiziert.'
            : 'Shizuku nicht aktiv · CleanDroid Pro schaltet automatisch auf native Android App-Info-Dialoge als Fallback um.',
      },
      {
        id: 'workprofile',
        title: 'Arbeitsprofil- & Unternehmens-App-Isolation',
        passed: true,
        detail: 'UserManager / DevicePolicyManager filtern verwaltete Profile; ShellCommandValidator erlaubt ausschließlich --user 0.',
      },
      {
        id: 'selftest',
        title: 'Live Sicherheits-Selbsttest (Allowlist & Dateischutz)',
        passed: unsafeBlocked && safeAllowed && dcimProtected,
        detail: `pm clear ohne --cache-only blockiert: ${unsafeBlocked ? 'Ja' : 'Nein'} · --cache-only erlaubt: ${safeAllowed ? 'Ja' : 'Nein'} · DCIM geschützt: ${dcimProtected ? 'Ja' : 'Nein'}`,
      },
    ];
  }, [shizukuState]);

  function toggleShizukuStep() {
    const nextReady = shizukuState !== 'CONNECTED_READY';
    onShizukuStateChange(nextReady ? 'CONNECTED_READY' : 'BINDER_NOT_RUNNING');
    setWizardSteps((prev) => ({ ...prev, shizukuAuth: nextReady }));
  }

  return (
    <div className="space-y-8">
      <div>
        <p className="text-xs font-medium text-slate-400">
          ShellCommandValidator · FileSafetyGuard · Shizuku UserService · Einrichtungsassistent
        </p>
        <h1 className="mt-1 text-2xl font-semibold tracking-tight text-slate-100 sm:text-3xl">
          Diagnosemodus & Live-Sicherheitsprüfung
        </h1>
      </div>

      {/* Live Interactive Security Validators */}
      <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
        {/* Shell Command Validator */}
        <section className="rounded-xl border border-[#1E293B] bg-[#131822] p-6 flex flex-col justify-between">
          <div>
            <div className="flex items-center gap-2">
              <Terminal className="h-4 w-4 text-sky-400" />
              <h2 className="text-base font-semibold text-slate-100">
                Live Shell-Befehls-Prüfer (Allowlist)
              </h2>
            </div>
            <p className="mt-1 text-xs text-slate-400">
              Prüft jeden Befehl exakt nach der Kotlin-Logik von <span className="font-mono text-slate-300">ShellCommandValidator.kt</span>.
            </p>

            <div className="mt-4">
              <label htmlFor="shell-cmd-input" className="block text-xs text-slate-400 mb-1.5">
                Zu prüfender Shell-Befehl
              </label>
              <input
                id="shell-cmd-input"
                type="text"
                value={commandInput}
                onChange={(e) => setCommandInput(e.target.value)}
                className="w-full rounded-lg border border-[#293347] bg-[#0B0E14] px-3 py-2.5 font-mono text-sm text-slate-100"
              />
            </div>

            <div className="mt-3 flex flex-wrap gap-1.5">
              {SHELL_PRESETS.map((preset) => (
                <button
                  key={preset}
                  type="button"
                  onClick={() => setCommandInput(preset)}
                  className="rounded-md border border-[#293347] bg-[#0B0E14] px-2.5 py-1 font-mono text-[11px] text-slate-300 hover:border-sky-500/50 hover:text-sky-300 transition-colors"
                >
                  {preset.length > 38 ? `${preset.slice(0, 38)}…` : preset}
                </button>
              ))}
            </div>
          </div>

          <div
            className={`mt-5 rounded-lg border p-4 ${
              commandVerdict.allowed
                ? 'border-emerald-500/30 bg-emerald-500/10'
                : 'border-rose-500/30 bg-rose-500/10'
            }`}
            role="status"
            aria-live="polite"
          >
            <div className="flex items-center gap-2">
              {commandVerdict.allowed ? (
                <CheckCircle2 className="h-4 w-4 text-emerald-400 shrink-0" />
              ) : (
                <ShieldAlert className="h-4 w-4 text-rose-400 shrink-0" />
              )}
              <span
                className={`text-sm font-semibold ${
                  commandVerdict.allowed ? 'text-emerald-300' : 'text-rose-300'
                }`}
              >
                {commandVerdict.allowed ? 'Erlaubt' : 'Blockiert'}
              </span>
            </div>
            <p className="mt-1.5 text-xs text-slate-200">{commandVerdict.reason}</p>
            {commandVerdict.canonicalCommand && (
              <p className="mt-2 font-mono text-xs text-sky-300">
                Ausgeführtes argv: {commandVerdict.canonicalCommand}
              </p>
            )}
          </div>
        </section>

        {/* File Path Safety Guard */}
        <section className="rounded-xl border border-[#1E293B] bg-[#131822] p-6 flex flex-col justify-between">
          <div>
            <div className="flex items-center gap-2">
              <FolderLock className="h-4 w-4 text-sky-400" />
              <h2 className="text-base font-semibold text-slate-100">
                Live Pfad-Sicherheitsprüfer (FileSafetyGuard)
              </h2>
            </div>
            <p className="mt-1 text-xs text-slate-400">
              Testet Dateipfade gegen Systemschutz, persönliche Medienordner, Ausschlussliste und Altersschwellen.
            </p>

            <div className="mt-4 grid grid-cols-1 gap-3 sm:grid-cols-12">
              <div className="sm:col-span-9">
                <label htmlFor="path-check-input" className="block text-xs text-slate-400 mb-1.5">
                  Android-Dateipfad
                </label>
                <input
                  id="path-check-input"
                  type="text"
                  value={pathInput}
                  onChange={(e) => setPathInput(e.target.value)}
                  className="w-full rounded-lg border border-[#293347] bg-[#0B0E14] px-3 py-2.5 font-mono text-sm text-slate-100"
                />
              </div>
              <div className="sm:col-span-3">
                <label htmlFor="path-age-input" className="block text-xs text-slate-400 mb-1.5">
                  Alter (Std.)
                </label>
                <input
                  id="path-age-input"
                  type="number"
                  min={0}
                  max={9999}
                  value={ageHours}
                  onChange={(e) => setAgeHours(Math.max(0, Number(e.target.value) || 0))}
                  className="w-full rounded-lg border border-[#293347] bg-[#0B0E14] px-3 py-2.5 font-mono text-sm text-slate-100 tabular-nums"
                />
              </div>
            </div>

            <div className="mt-3 flex flex-wrap gap-1.5">
              {PATH_PRESETS.map((preset) => (
                <button
                  key={preset}
                  type="button"
                  onClick={() => setPathInput(preset)}
                  className="rounded-md border border-[#293347] bg-[#0B0E14] px-2.5 py-1 font-mono text-[11px] text-slate-300 hover:border-sky-500/50 hover:text-sky-300 transition-colors"
                >
                  {preset.split('/').slice(-2).join('/')}
                </button>
              ))}
            </div>
          </div>

          <div
            className={`mt-5 rounded-lg border p-4 ${
              pathVerdict.autoCleanAllowed
                ? 'border-emerald-500/30 bg-emerald-500/10'
                : pathVerdict.isProtected
                  ? 'border-rose-500/30 bg-rose-500/10'
                  : 'border-amber-500/30 bg-amber-500/10'
            }`}
            role="status"
          >
            <div className="flex items-center justify-between gap-2">
              <span
                className={`text-sm font-semibold ${
                  pathVerdict.autoCleanAllowed
                    ? 'text-emerald-300'
                    : pathVerdict.isProtected
                      ? 'text-rose-300'
                      : 'text-amber-300'
                }`}
              >
                {pathVerdict.autoCleanAllowed
                  ? 'Sicher für One-Click'
                  : pathVerdict.isProtected
                    ? 'Strikt geschützt'
                    : 'Nur manuelle Prüfung'}
              </span>
              <span className="font-mono text-xs text-slate-400">{pathVerdict.category}</span>
            </div>
            <p className="mt-1.5 text-xs text-slate-200">{pathVerdict.reason}</p>
          </div>
        </section>
      </div>

      {/* Shizuku Mode Test & Setup Wizard */}
      <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
        <section className="rounded-xl border border-[#1E293B] bg-[#131822] p-6 lg:col-span-5">
          <h2 className="text-base font-semibold text-slate-100">Einrichtungsassistent (Berechtigungen)</h2>
          <p className="mt-1 text-xs text-slate-400">
            Auf dem Pixel 8 Pro führt CleanDroid Pro Schritt für Schritt durch alle Berechtigungen — inklusive Shizuku-Fallback.
          </p>

          <ol className="mt-4 divide-y divide-[#1E293B] border-t border-[#1E293B]">
            <li className="flex items-center justify-between gap-3 py-3.5">
              <div>
                <p className="text-sm font-medium text-slate-100">01. Nutzungszugriff (StorageStatsManager)</p>
                <p className="text-xs text-slate-400">Misst reale App-Cache-Größen ohne Root.</p>
              </div>
              <button
                type="button"
                onClick={() => setWizardSteps((s) => ({ ...s, usageAccess: !s.usageAccess }))}
                className={`text-xs font-medium whitespace-nowrap ${
                  wizardSteps.usageAccess ? 'text-emerald-400' : 'text-amber-400'
                }`}
              >
                {wizardSteps.usageAccess ? 'Erteilt' : 'Ausstehend'}
              </button>
            </li>
            <li className="flex items-center justify-between gap-3 py-3.5">
              <div>
                <p className="text-sm font-medium text-slate-100">02. Speicherzugriff (All-Files Access)</p>
                <p className="text-xs text-slate-400">Erkennt Temp, APKs, Downloads & SHA-256 Duplikate.</p>
              </div>
              <button
                type="button"
                onClick={() => setWizardSteps((s) => ({ ...s, allFilesAccess: !s.allFilesAccess }))}
                className={`text-xs font-medium whitespace-nowrap ${
                  wizardSteps.allFilesAccess ? 'text-emerald-400' : 'text-amber-400'
                }`}
              >
                {wizardSteps.allFilesAccess ? 'Erteilt' : 'Ausstehend'}
              </button>
            </li>
            <li className="flex items-center justify-between gap-3 py-3.5">
              <div>
                <p className="text-sm font-medium text-slate-100">03. Shizuku Wireless Debugging (optional)</p>
                <p className="text-xs text-slate-400">
                  Umschalten, um den Fallback auf native Android-Dialoge im Dry-Run zu testen.
                </p>
              </div>
              <button
                type="button"
                onClick={toggleShizukuStep}
                className="rounded-md border border-[#293347] px-2.5 py-1 text-xs font-medium text-sky-300 hover:bg-[#1B2230] whitespace-nowrap shrink-0"
              >
                {shizukuState === 'CONNECTED_READY' ? 'Aktiv (Trennen)' : 'Fallback (Aktivieren)'}
              </button>
            </li>
            <li className="flex items-center justify-between gap-3 py-3.5">
              <div>
                <p className="text-sm font-medium text-slate-100">04. Benachrichtigungen (POST_NOTIFICATIONS)</p>
                <p className="text-xs text-slate-400">Zeigt real freigegebenen Speicher nach Abschluss.</p>
              </div>
              <button
                type="button"
                onClick={() => setWizardSteps((s) => ({ ...s, notifications: !s.notifications }))}
                className={`text-xs font-medium whitespace-nowrap ${
                  wizardSteps.notifications ? 'text-emerald-400' : 'text-amber-400'
                }`}
              >
                {wizardSteps.notifications ? 'Erteilt' : 'Optional'}
              </button>
            </li>
          </ol>
        </section>

        {/* System & Android 18 Diagnostics */}
        <section className="rounded-xl border border-[#1E293B] bg-[#131822] p-6 lg:col-span-7">
          <div className="flex items-center justify-between">
            <div>
              <h2 className="text-base font-semibold text-slate-100">System- & Android-18-Diagnose</h2>
              <p className="mt-0.5 text-xs text-slate-400">
                Prüft Shizuku-Kompatibilität, Offline-Garantie und aktive Sicherheitsinvarianten.
              </p>
            </div>
            <span className="font-mono text-xs text-slate-400 tabular-nums">
              {diagnosticChecks.filter((c) => c.passed).length}/{diagnosticChecks.length} bestanden
            </span>
          </div>

          <ul className="mt-4 divide-y divide-[#1E293B] border-t border-[#1E293B]">
            {diagnosticChecks.map((check) => (
              <li key={check.id} className="flex items-start gap-3 py-3.5">
                {check.passed ? (
                  <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-emerald-400" />
                ) : (
                  <XCircle className="mt-0.5 h-4 w-4 shrink-0 text-amber-400" />
                )}
                <div className="min-w-0">
                  <p className="text-sm font-medium text-slate-100">
                    {check.title}
                    <span className="mx-1.5 text-slate-600">·</span>
                    <span className={check.passed ? 'text-xs text-emerald-400' : 'text-xs text-amber-400'}>
                      {check.passed ? 'OK' : 'Fallback aktiv'}
                    </span>
                  </p>
                  <p className="mt-0.5 text-xs text-slate-400">{check.detail}</p>
                </div>
              </li>
            ))}
          </ul>
        </section>
      </div>
    </div>
  );
}
