import { useState } from 'react';
import { ChevronDown, ChevronRight, RotateCcw } from 'lucide-react';
import { CleaningHistoryRecord, formatBytes } from '../engine/safetyEngine';

interface HistoryViewProps {
  history: CleaningHistoryRecord[];
  onClearHistory: () => void;
  onGoToOverview: () => void;
}

export function HistoryView({ history, onClearHistory, onGoToOverview }: HistoryViewProps) {
  const [expandedId, setExpandedId] = useState<string | null>(history[0]?.id ?? null);

  const totalFreed = history.reduce((sum, h) => sum + h.measuredFreedBytes, 0);
  const totalItems = history.reduce((sum, h) => sum + h.itemsCleaned, 0);
  const avgFreed = history.length > 0 ? Math.round(totalFreed / history.length) : 0;
  const dryRunCount = history.filter((h) => h.dryRunVerified).length;

  function formatDate(iso: string): string {
    try {
      return new Intl.DateTimeFormat('de-DE', {
        day: '2-digit',
        month: '2-digit',
        year: 'numeric',
        hour: '2-digit',
        minute: '2-digit',
      }).format(new Date(iso));
    } catch {
      return iso;
    }
  }

  return (
    <div className="space-y-8">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
        <div>
          <p className="text-xs font-medium text-slate-400">
            Lokale Room-Historie (CleaningHistoryDao) · Gemessene StatFs-Differenzen
          </p>
          <h1 className="mt-1 text-2xl font-semibold tracking-tight text-slate-100 sm:text-3xl">
            Statistiken & Bereinigungshistorie
          </h1>
        </div>
        {history.length > 0 && (
          <button
            type="button"
            onClick={onClearHistory}
            className="inline-flex items-center gap-1.5 self-start rounded-lg border border-[#293347] bg-[#131822] px-3.5 py-2 text-xs font-medium text-slate-300 hover:bg-[#1B2230] transition-colors whitespace-nowrap shrink-0"
          >
            <RotateCcw className="h-3.5 w-3.5" />
            <span>Historie leeren</span>
          </button>
        )}
      </div>

      {/* 4-Column KPI Strip */}
      <div className="grid grid-cols-2 gap-4 lg:grid-cols-4">
        <div className="rounded-xl border border-[#1E293B] bg-[#131822] p-5">
          <p className="text-xs text-slate-400">Real freigegeben (Gesamt)</p>
          <p className="mt-1.5 font-mono text-2xl font-semibold text-emerald-400 tabular-nums">
            {formatBytes(totalFreed)}
          </p>
        </div>
        <div className="rounded-xl border border-[#1E293B] bg-[#131822] p-5">
          <p className="text-xs text-slate-400">Bereinigungsläufe</p>
          <p className="mt-1.5 font-mono text-2xl font-semibold text-slate-100 tabular-nums">
            {history.length}
          </p>
        </div>
        <div className="rounded-xl border border-[#1E293B] bg-[#131822] p-5">
          <p className="text-xs text-slate-400">Durchschnitt pro Lauf</p>
          <p className="mt-1.5 font-mono text-2xl font-semibold text-slate-100 tabular-nums">
            {formatBytes(avgFreed)}
          </p>
        </div>
        <div className="rounded-xl border border-[#1E293B] bg-[#131822] p-5">
          <p className="text-xs text-slate-400">Dry-Run verifiziert</p>
          <p className="mt-1.5 font-mono text-2xl font-semibold text-sky-400 tabular-nums">
            {dryRunCount}/{history.length} ({totalItems} Elemente)
          </p>
        </div>
      </div>

      {/* History Log */}
      <section className="rounded-xl border border-[#1E293B] bg-[#131822] p-6">
        <h2 className="text-base font-semibold text-slate-100">Protokollierte Durchläufe</h2>

        {history.length === 0 ? (
          <div className="py-12 text-center">
            <p className="text-sm text-slate-300">Noch keine Bereinigungen protokolliert.</p>
            <p className="mt-1 text-xs text-slate-500">
              Führe auf der Übersicht einen Dry-Run aus, um den real freigegebenen Speicher hier festzuhalten.
            </p>
            <button
              type="button"
              onClick={onGoToOverview}
              className="mt-4 rounded-lg bg-emerald-500 px-4 py-2 text-xs font-semibold text-slate-950 hover:bg-emerald-400 transition-colors"
            >
              Zur Speicherübersicht
            </button>
          </div>
        ) : (
          <ul className="mt-4 divide-y divide-[#1E293B] border-t border-[#1E293B]">
            {history.map((entry) => {
              const isOpen = expandedId === entry.id;
              return (
                <li key={entry.id} className="py-3.5">
                  <button
                    type="button"
                    aria-expanded={isOpen}
                    onClick={() => setExpandedId(isOpen ? null : entry.id)}
                    className="flex w-full items-center justify-between gap-4 text-left"
                  >
                    <div className="flex items-start gap-2.5 min-w-0">
                      {isOpen ? (
                        <ChevronDown className="mt-0.5 h-4 w-4 shrink-0 text-slate-400" />
                      ) : (
                        <ChevronRight className="mt-0.5 h-4 w-4 shrink-0 text-slate-400" />
                      )}
                      <div className="min-w-0">
                        <p className="text-sm font-medium text-slate-100">
                          {entry.triggerSource}
                          <span className="mx-1.5 text-slate-600">·</span>
                          <span className="font-mono text-xs text-slate-400 tabular-nums">
                            {formatDate(entry.timestampIso)}
                          </span>
                        </p>
                        <p className="mt-0.5 text-xs text-slate-400">
                          {entry.summary}
                          <span className="mx-1.5 text-slate-600">·</span>
                          <span>{entry.shizukuUsed ? 'Shizuku --cache-only' : 'Dateischutz / Fallback'}</span>
                        </p>
                      </div>
                    </div>
                    <span className="shrink-0 font-mono text-sm font-semibold text-emerald-400 tabular-nums">
                      +{formatBytes(entry.measuredFreedBytes)}
                    </span>
                  </button>

                  {isOpen && (
                    <div className="mt-3 ml-6.5 rounded-lg border border-[#1E293B] bg-[#0B0E14] p-4">
                      <p className="text-xs font-medium text-slate-300">
                        Ausgeführte Allowlist-Befehle & Einzelfiles ({entry.commandsExecuted.length})
                      </p>
                      <ul className="mt-2 space-y-1 font-mono text-xs text-slate-400">
                        {entry.commandsExecuted.map((cmd, idx) => (
                          <li key={`${entry.id}-${idx}`} className="break-all">
                            {cmd}
                          </li>
                        ))}
                      </ul>
                    </div>
                  )}
                </li>
              );
            })}
          </ul>
        )}
      </section>
    </div>
  );
}
