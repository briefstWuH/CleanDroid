import { FormEvent, useMemo, useState } from 'react';
import { Plus, Trash2, Shield, ExternalLink } from 'lucide-react';
import {
  AppEntry,
  ExclusionRule,
  formatBytes,
  ScheduleFrequency,
  ShizukuState,
} from '../engine/safetyEngine';

interface AppsProtectionViewProps {
  apps: AppEntry[];
  exclusions: ExclusionRule[];
  shizukuState: ShizukuState;
  scheduleFrequency: ScheduleFrequency;
  notificationsEnabled: boolean;
  onSelectiveAppCacheClean: (packageName: string) => void;
  onAddExclusion: (ruleType: 'PACKAGE' | 'PATH', targetValue: string, label: string) => void;
  onRemoveExclusion: (id: string) => void;
  onScheduleChange: (freq: ScheduleFrequency) => void;
  onNotificationsToggle: (enabled: boolean) => void;
}

type SortKey = 'TOTAL' | 'CACHE' | 'DATA';

export function AppsProtectionView({
  apps,
  exclusions,
  shizukuState,
  scheduleFrequency,
  notificationsEnabled,
  onSelectiveAppCacheClean,
  onAddExclusion,
  onRemoveExclusion,
  onScheduleChange,
  onNotificationsToggle,
}: AppsProtectionViewProps) {
  const [sortBy, setSortBy] = useState<SortKey>('TOTAL');
  const [ruleType, setRuleType] = useState<'PACKAGE' | 'PATH'>('PACKAGE');
  const [targetInput, setTargetInput] = useState('');
  const [labelInput, setLabelInput] = useState('');
  const [formError, setFormError] = useState<string | null>(null);
  const [fallbackNotice, setFallbackNotice] = useState<string | null>(null);

  const excludedPackages = useMemo(
    () => new Set(exclusions.filter((e) => e.ruleType === 'PACKAGE').map((e) => e.targetValue)),
    [exclusions]
  );

  const sortedApps = useMemo(() => {
    return [...apps].sort((a, b) => {
      if (sortBy === 'CACHE') return b.cacheBytes - a.cacheBytes;
      if (sortBy === 'DATA') return b.dataBytes - a.dataBytes;
      return b.appBytes + b.dataBytes + b.cacheBytes - (a.appBytes + a.dataBytes + a.cacheBytes);
    });
  }, [apps, sortBy]);

  function handleAddExclusion(e: FormEvent) {
    e.preventDefault();
    const cleaned = targetInput.trim();
    if (!cleaned) {
      setFormError('Bitte gib einen gültigen Paketnamen oder Verzeichnispfad ein.');
      return;
    }
    if (ruleType === 'PACKAGE' && !/^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+$/.test(cleaned)) {
      setFormError('Paketname muss dem Android-Format entsprechen (z. B. com.example.app).');
      return;
    }
    if (ruleType === 'PATH' && !cleaned.startsWith('/')) {
      setFormError('Verzeichnispfad muss mit / beginnen (z. B. /storage/emulated/0/Download/Privat).');
      return;
    }
    setFormError(null);
    onAddExclusion(ruleType, cleaned, labelInput.trim() || cleaned);
    setTargetInput('');
    setLabelInput('');
  }

  return (
    <div className="space-y-8">
      <div>
        <p className="text-xs font-medium text-slate-400">
          StorageStatsManager · Arbeitsprofil-Isolation · WorkManager
        </p>
        <h1 className="mt-1 text-2xl font-semibold tracking-tight text-slate-100 sm:text-3xl">
          Apps nach Speicherverbrauch, Ausschlussliste & Zeitplan
        </h1>
      </div>

      {fallbackNotice && (
        <div className="flex items-center justify-between gap-4 rounded-xl border border-sky-500/30 bg-sky-500/10 px-4 py-3 text-sm text-sky-200" role="status">
          <span>{fallbackNotice}</span>
          <button
            type="button"
            onClick={() => setFallbackNotice(null)}
            className="text-xs font-medium text-sky-300 hover:text-white whitespace-nowrap"
          >
            Schließen
          </button>
        </div>
      )}

      {/* App Storage Ranking Table */}
      <section className="rounded-xl border border-[#1E293B] bg-[#131822] p-6">
        <div className="flex flex-col gap-4 border-b border-[#1E293B] pb-4 sm:flex-row sm:items-center sm:justify-between">
          <div>
            <h2 className="text-base font-semibold text-slate-100">Installierte Apps (StorageStatsManager)</h2>
            <p className="mt-0.5 text-xs text-slate-400">
              Cache-Bereinigung erfolgt selektiv über <span className="font-mono text-slate-300">pm clear --user 0 --cache-only</span> oder nativen Android-Dialog.
            </p>
          </div>

          <div className="flex items-center gap-1 rounded-lg border border-[#1E293B] bg-[#0B0E14] p-1" role="group" aria-label="Apps sortieren">
            {(
              [
                ['TOTAL', 'Gesamt'],
                ['CACHE', 'Cache-Größe'],
                ['DATA', 'App-Daten'],
              ] as [SortKey, string][]
            ).map(([key, label]) => (
              <button
                key={key}
                type="button"
                onClick={() => setSortBy(key)}
                className={`rounded-md px-3 py-1.5 text-xs font-medium transition-colors whitespace-nowrap shrink-0 ${
                  sortBy === key ? 'bg-[#1B2230] text-slate-100' : 'text-slate-400 hover:text-slate-200'
                }`}
              >
                {label}
              </button>
            ))}
          </div>
        </div>

        <div className="mt-2 overflow-x-auto">
          <table className="w-full text-left text-sm">
            <thead>
              <tr className="border-b border-[#1E293B] text-xs font-medium text-slate-400">
                <th className="py-3 pr-4">App & Paketname</th>
                <th className="py-3 pr-4 text-right">App</th>
                <th className="py-3 pr-4 text-right">Benutzerdaten (geschützt)</th>
                <th className="py-3 pr-4 text-right">Cache</th>
                <th className="py-3 pr-4 text-right">Gesamt</th>
                <th className="py-3 text-right">Aktion</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#1E293B]">
              {sortedApps.map((app) => {
                const total = app.appBytes + app.dataBytes + app.cacheBytes;
                const isExcluded = excludedPackages.has(app.packageName);
                const protectedReason = app.isWorkProfileOrManaged
                  ? 'Arbeitsprofil geschützt'
                  : app.isSystemApp
                    ? 'Systempaket geschützt'
                    : isExcluded
                      ? 'Ausgeschlossen'
                      : null;

                return (
                  <tr key={app.packageName} className="hover:bg-[#171E2B] transition-colors">
                    <td className="py-3 pr-4">
                      <p className="font-medium text-slate-100">{app.appName}</p>
                      <p className="font-mono text-xs text-slate-400">
                        {app.packageName}
                        {protectedReason && (
                          <>
                            <span className="mx-1.5 text-slate-600">·</span>
                            <span className="font-sans text-amber-400">{protectedReason}</span>
                          </>
                        )}
                      </p>
                    </td>
                    <td className="py-3 pr-4 text-right font-mono text-xs text-slate-400 tabular-nums whitespace-nowrap">
                      {formatBytes(app.appBytes)}
                    </td>
                    <td className="py-3 pr-4 text-right font-mono text-xs text-slate-400 tabular-nums whitespace-nowrap">
                      {formatBytes(app.dataBytes)}
                    </td>
                    <td className="py-3 pr-4 text-right font-mono text-xs font-medium text-emerald-400 tabular-nums whitespace-nowrap">
                      {formatBytes(app.cacheBytes)}
                    </td>
                    <td className="py-3 pr-4 text-right font-mono text-xs text-slate-100 tabular-nums whitespace-nowrap">
                      {formatBytes(total)}
                    </td>
                    <td className="py-3 text-right whitespace-nowrap">
                      {protectedReason ? (
                        <span className="text-xs text-slate-500">Unantastbar</span>
                      ) : app.cacheBytes <= 0 ? (
                        <span className="text-xs text-slate-500">Cache leer</span>
                      ) : shizukuState === 'CONNECTED_READY' ? (
                        <button
                          type="button"
                          onClick={() => onSelectiveAppCacheClean(app.packageName)}
                          aria-label={`Cache von ${app.appName} via Shizuku leeren`}
                          className="rounded-md border border-emerald-500/40 bg-emerald-500/10 px-2.5 py-1 text-xs font-medium text-emerald-300 hover:bg-emerald-500/20 transition-colors"
                        >
                          Cache leeren (--cache-only)
                        </button>
                      ) : (
                        <button
                          type="button"
                          onClick={() =>
                            setFallbackNotice(
                              `Nativer Android-Fallback für ${app.appName}: Öffnet Settings.ACTION_APPLICATION_DETAILS_SETTINGS (package:${app.packageName}) zur sicheren Cache-Freigabe ohne Shizuku.`
                            )
                          }
                          className="inline-flex items-center gap-1 rounded-md border border-[#293347] px-2.5 py-1 text-xs font-medium text-sky-300 hover:bg-[#1B2230] transition-colors"
                        >
                          <ExternalLink className="h-3 w-3" />
                          <span>Android-Dialog</span>
                        </button>
                      )}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      </section>

      {/* Bottom 2-Column: Exclusion List & WorkManager Schedule */}
      <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
        {/* Exclusions */}
        <section className="rounded-xl border border-[#1E293B] bg-[#131822] p-6 lg:col-span-7">
          <div className="flex items-center justify-between">
            <div>
              <h2 className="text-base font-semibold text-slate-100">Konfigurierbare Ausschlussliste</h2>
              <p className="mt-0.5 text-xs text-slate-400">
                Gespeichert in lokaler Room-Datenbank (ExclusionRuleDao) — wirkt auf One-Click & WorkManager.
              </p>
            </div>
            <Shield className="h-5 w-5 text-sky-400 shrink-0" />
          </div>

          <form onSubmit={handleAddExclusion} className="mt-4 space-y-3 border-b border-[#1E293B] pb-5">
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-12">
              <div className="sm:col-span-3">
                <label htmlFor="excl-type" className="block text-xs text-slate-400 mb-1">
                  Regeltyp
                </label>
                <select
                  id="excl-type"
                  value={ruleType}
                  onChange={(e) => setRuleType(e.target.value as 'PACKAGE' | 'PATH')}
                  className="w-full rounded-lg border border-[#293347] bg-[#0B0E14] px-3 py-2 text-sm text-slate-100"
                >
                  <option value="PACKAGE">App-Paket</option>
                  <option value="PATH">Ordnerpfad</option>
                </select>
              </div>
              <div className="sm:col-span-5">
                <label htmlFor="excl-target" className="block text-xs text-slate-400 mb-1">
                  {ruleType === 'PACKAGE' ? 'Paketname' : 'Verzeichnispfad'}
                </label>
                <input
                  id="excl-target"
                  type="text"
                  value={targetInput}
                  onChange={(e) => setTargetInput(e.target.value)}
                  placeholder={ruleType === 'PACKAGE' ? 'com.spotify.music' : '/storage/emulated/0/Download/Wichtig'}
                  className="w-full rounded-lg border border-[#293347] bg-[#0B0E14] px-3 py-2 font-mono text-sm text-slate-100 placeholder:text-slate-600"
                />
              </div>
              <div className="sm:col-span-4">
                <label htmlFor="excl-label" className="block text-xs text-slate-400 mb-1">
                  Bezeichnung (optional)
                </label>
                <input
                  id="excl-label"
                  type="text"
                  value={labelInput}
                  onChange={(e) => setLabelInput(e.target.value)}
                  placeholder="z. B. Offline-Musik"
                  className="w-full rounded-lg border border-[#293347] bg-[#0B0E14] px-3 py-2 text-sm text-slate-100 placeholder:text-slate-600"
                />
              </div>
            </div>

            {formError && <p className="text-xs text-rose-400" role="alert">{formError}</p>}

            <button
              type="submit"
              className="inline-flex items-center gap-1.5 rounded-lg bg-sky-500 px-4 py-2 text-xs font-semibold text-slate-950 hover:bg-sky-400 transition-colors whitespace-nowrap"
            >
              <Plus className="h-4 w-4" />
              <span>Ausschluss hinzufügen</span>
            </button>
          </form>

          {exclusions.length === 0 ? (
            <p className="py-6 text-sm text-slate-400">
              Noch keine benutzerdefinierten Ausschlüsse hinterlegt. Systempakete und Arbeitsprofile sind dennoch standardmäßig geschützt.
            </p>
          ) : (
            <ul className="mt-2 divide-y divide-[#1E293B]">
              {exclusions.map((rule) => (
                <li key={rule.id} className="flex items-center justify-between gap-4 py-3">
                  <div className="min-w-0">
                    <p className="text-sm font-medium text-slate-100">
                      {rule.label}
                      <span className="mx-1.5 text-slate-600">·</span>
                      <span className="text-xs font-normal text-slate-400">
                        {rule.ruleType === 'PACKAGE' ? 'App-Paket' : 'Pfad'}
                      </span>
                    </p>
                    <p className="truncate font-mono text-xs text-slate-400">{rule.targetValue}</p>
                  </div>
                  <button
                    type="button"
                    onClick={() => onRemoveExclusion(rule.id)}
                    aria-label={`Ausschluss ${rule.label} entfernen`}
                    className="rounded-md p-1.5 text-slate-400 hover:bg-[#1B2230] hover:text-rose-400 transition-colors shrink-0"
                  >
                    <Trash2 className="h-4 w-4" />
                  </button>
                </li>
              ))}
            </ul>
          )}
        </section>

        {/* WorkManager Schedule */}
        <section className="rounded-xl border border-[#1E293B] bg-[#131822] p-6 lg:col-span-5 flex flex-col justify-between">
          <div className="space-y-5">
            <div>
              <h2 className="text-base font-semibold text-slate-100">Automatische Bereinigung (WorkManager)</h2>
              <p className="mt-0.5 text-xs text-slate-400">
                Läuft nur im Ruhezustand bei ausreichendem Akkustand und bereinigt ausschließlich sichere Kategorien.
              </p>
            </div>

            <div className="grid grid-cols-3 gap-2" role="radiogroup" aria-label="Bereinigungsintervall">
              {(
                [
                  ['OFF', 'Deaktiviert'],
                  ['DAILY', 'Täglich'],
                  ['WEEKLY', 'Wöchentlich'],
                ] as [ScheduleFrequency, string][]
              ).map(([freq, label]) => (
                <button
                  key={freq}
                  type="button"
                  role="radio"
                  aria-checked={scheduleFrequency === freq}
                  onClick={() => onScheduleChange(freq)}
                  className={`rounded-lg border px-3 py-2.5 text-xs font-medium transition-colors whitespace-nowrap ${
                    scheduleFrequency === freq
                      ? 'border-sky-400 bg-sky-500/15 text-sky-200'
                      : 'border-[#293347] bg-[#0B0E14] text-slate-400 hover:text-slate-200'
                  }`}
                >
                  {label}
                </button>
              ))}
            </div>

            <div className="flex items-center justify-between gap-4 border-t border-[#1E293B] pt-4">
              <div>
                <p className="text-sm font-medium text-slate-100">Benachrichtigung nach Abschluss</p>
                <p className="text-xs text-slate-400">
                  Zeigt real gemessenen freigegebenen Speicher als lokale Android-Benachrichtigung.
                </p>
              </div>
              <button
                type="button"
                role="switch"
                aria-checked={notificationsEnabled}
                aria-label="Benachrichtigung nach Bereinigung umschalten"
                onClick={() => onNotificationsToggle(!notificationsEnabled)}
                className={`relative inline-flex h-6 w-11 shrink-0 items-center rounded-full transition-colors ${
                  notificationsEnabled ? 'bg-emerald-500' : 'bg-[#293347]'
                }`}
              >
                <span
                  className={`inline-block h-4 w-4 rounded-full bg-white transition-transform ${
                    notificationsEnabled ? 'translate-x-6' : 'translate-x-1'
                  }`}
                />
              </button>
            </div>
          </div>

          <div className="mt-6 border-t border-[#1E293B] pt-4 text-xs text-slate-400">
            Aktive Policy: {scheduleFrequency === 'OFF' ? 'Manueller Betrieb' : `${scheduleFrequency === 'DAILY' ? 'Täglicher' : 'Wöchentlicher'} ScheduledCleanWorker`} · Arbeitsprofile ausgeschlossen · Kein Netzwerkzugriff.
          </div>
        </section>
      </div>
    </div>
  );
}
