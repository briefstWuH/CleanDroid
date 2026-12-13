import { ShieldCheck, AlertTriangle, X } from 'lucide-react';
import { DryRunPlan, formatBytes } from '../engine/safetyEngine';

interface DryRunModalProps {
  plan: DryRunPlan;
  onCancel: () => void;
  onConfirm: () => void;
}

export function DryRunModal({ plan, onCancel, onConfirm }: DryRunModalProps) {
  const shizukuActions = plan.actions.filter((a) => a.method === 'SHIZUKU_CACHE_ONLY');
  const fileActions = plan.actions.filter((a) => a.method === 'DIRECT_SAFE_DELETE');
  const fallbackActions = plan.actions.filter((a) => a.method === 'NATIVE_ANDROID_FALLBACK');

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 p-4"
      role="dialog"
      aria-modal="true"
      aria-labelledby="dry-run-title"
    >
      <div className="flex max-h-[88vh] w-full max-w-2xl flex-col rounded-xl border border-[#293347] bg-[#131822]">
        <div className="flex items-start justify-between gap-4 border-b border-[#1E293B] px-6 py-4">
          <div>
            <h2 id="dry-run-title" className="text-lg font-semibold text-slate-100">
              Dry-Run-Vorschau vor Bereinigung
            </h2>
            <p className="mt-0.5 text-xs text-slate-400">
              Pflichtprüfung aktiv · {plan.actions.length} geplante Aktionen · {plan.skippedItems.length} geschützte Elemente übersprungen
            </p>
          </div>
          <button
            type="button"
            onClick={onCancel}
            aria-label="Dry-Run schließen"
            className="rounded-lg p-1.5 text-slate-400 hover:bg-[#1B2230] hover:text-slate-100 transition-colors"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        <div className="flex-1 overflow-y-auto px-6 py-5 space-y-6">
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-3 border-b border-[#1E293B] pb-4">
            <div>
              <p className="text-xs text-slate-400">Geschätzte Freigabe</p>
              <p className="mt-1 font-mono text-xl font-semibold text-emerald-400 tabular-nums">
                {formatBytes(plan.totalEstimatedBytes)}
              </p>
            </div>
            <div>
              <p className="text-xs text-slate-400">Ausführungsweg</p>
              <p className="mt-1 text-sm font-medium text-slate-100">
                {plan.usesShizuku ? 'Shizuku --cache-only + Dateischutz' : 'Sichere Dateien + Android-Fallback'}
              </p>
            </div>
            <div>
              <p className="text-xs text-slate-400">Speichermessung</p>
              <p className="mt-1 text-sm font-medium text-slate-100">
                StatFs Vorher/Nachher
              </p>
            </div>
          </div>

          {shizukuActions.length > 0 && (
            <section>
              <h3 className="text-sm font-semibold text-slate-200">
                Shizuku App-Cache-Befehle ({shizukuActions.length})
              </h3>
              <p className="mt-0.5 text-xs text-slate-400">
                Ausschließlich erlaubte Allowlist-Befehle mit --user 0 --cache-only. Benutzerdaten bleiben unberührt.
              </p>
              <ul className="mt-3 divide-y divide-[#1E293B] border-t border-b border-[#1E293B]">
                {shizukuActions.map((act) => (
                  <li key={act.targetPathOrPackage} className="flex items-center justify-between gap-4 py-2.5">
                    <div className="min-w-0">
                      <p className="text-sm font-medium text-slate-100">{act.targetLabel}</p>
                      <p className="truncate font-mono text-xs text-sky-400">{act.exactCommand}</p>
                    </div>
                    <span className="shrink-0 font-mono text-xs text-emerald-400 tabular-nums">
                      {formatBytes(act.estimatedBytes)}
                    </span>
                  </li>
                ))}
              </ul>
            </section>
          )}

          {fallbackActions.length > 0 && (
            <section className="rounded-lg border border-amber-500/30 bg-amber-500/5 p-4">
              <div className="flex items-center gap-2 text-amber-400">
                <AlertTriangle className="h-4 w-4 shrink-0" />
                <h3 className="text-sm font-semibold">
                  Nativer Android-Fallback erforderlich ({fallbackActions.length} Apps)
                </h3>
              </div>
              <p className="mt-1 text-xs text-slate-300">
                Shizuku ist derzeit nicht verbunden. App-Caches werden nicht still übersprungen, sondern über die nativen Android App-Info-Dialoge zur manuellen Freigabe angeboten.
              </p>
            </section>
          )}

          {fileActions.length > 0 && (
            <section>
              <h3 className="text-sm font-semibold text-slate-200">
                Sichere Einzelfiles zur Entfernung ({fileActions.length})
              </h3>
              <ul className="mt-3 divide-y divide-[#1E293B] border-t border-b border-[#1E293B]">
                {fileActions.map((act) => (
                  <li key={act.targetPathOrPackage} className="flex items-center justify-between gap-4 py-2.5">
                    <div className="min-w-0">
                      <p className="text-sm font-medium text-slate-100">{act.targetLabel}</p>
                      <p className="truncate font-mono text-xs text-slate-400">{act.targetPathOrPackage}</p>
                    </div>
                    <span className="shrink-0 font-mono text-xs text-emerald-400 tabular-nums">
                      {formatBytes(act.estimatedBytes)}
                    </span>
                  </li>
                ))}
              </ul>
            </section>
          )}

          {plan.skippedItems.length > 0 && (
            <section>
              <h3 className="text-sm font-semibold text-slate-200">
                Automatisch geschützt & übersprungen ({plan.skippedItems.length})
              </h3>
              <ul className="mt-2 divide-y divide-[#1E293B] border-t border-[#1E293B]">
                {plan.skippedItems.map((item) => (
                  <li key={`${item.targetPathOrPackage}-${item.category}`} className="flex items-start justify-between gap-4 py-2 text-xs">
                    <div className="min-w-0">
                      <span className="font-medium text-slate-200">{item.targetLabel}</span>
                      <span className="mx-1.5 text-slate-600">·</span>
                      <span className="text-slate-400">{item.skipReason}</span>
                    </div>
                    <span className="shrink-0 font-mono text-slate-500 tabular-nums">
                      {formatBytes(item.estimatedBytes)}
                    </span>
                  </li>
                ))}
              </ul>
            </section>
          )}
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3 border-t border-[#1E293B] px-6 py-4">
          <div className="flex items-center gap-2 text-xs text-slate-400">
            <ShieldCheck className="h-4 w-4 text-emerald-400 shrink-0" />
            <span>Keine Benutzerdaten, Fotos oder Dokumente betroffen</span>
          </div>
          <div className="flex items-center gap-3">
            <button
              type="button"
              onClick={onCancel}
              className="rounded-lg border border-[#293347] px-4 py-2 text-sm font-medium text-slate-300 hover:bg-[#1B2230] transition-colors whitespace-nowrap shrink-0"
            >
              Abbrechen
            </button>
            <button
              type="button"
              onClick={onConfirm}
              disabled={plan.totalEstimatedBytes <= 0}
              className="rounded-lg bg-emerald-500 px-4 py-2 text-sm font-semibold text-slate-950 hover:bg-emerald-400 disabled:opacity-40 disabled:cursor-not-allowed transition-colors whitespace-nowrap shrink-0"
            >
              Bereinigung jetzt ausführen
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
