import { useMemo, useState } from 'react';
import { Copy, Check, Download, Search, FileCode2 } from 'lucide-react';
import {
  ANDROID_PROJECT_FILES,
  ANDROID_PROJECT_TOTAL_LINES,
  AndroidFileGroup,
} from '../engine/androidProjectFiles';

interface GradleExplorerViewProps {
  onDownloadZip: () => void;
}

const GROUP_ORDER: AndroidFileGroup[] = [
  'Gradle & Konfiguration',
  'Manifest, AIDL & Ressourcen',
  'Sicherheit & Shizuku',
  'Scanner, Cleaner & Worker',
  'Room DB & Einstellungen',
  'Jetpack Compose UI',
  'Unit-Tests (JUnit4)',
];

export function GradleExplorerView({ onDownloadZip }: GradleExplorerViewProps) {
  const [searchQuery, setSearchQuery] = useState('');
  const [selectedPath, setSelectedPath] = useState<string>(() => {
    const preferred = ANDROID_PROJECT_FILES.find((f) => f.fileName === 'ShellCommandValidator.kt');
    return preferred?.relativePath ?? ANDROID_PROJECT_FILES[0]?.relativePath ?? '';
  });
  const [copied, setCopied] = useState(false);

  const filteredFiles = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    if (!q) return ANDROID_PROJECT_FILES;
    return ANDROID_PROJECT_FILES.filter(
      (f) =>
        f.relativePath.toLowerCase().includes(q) ||
        f.group.toLowerCase().includes(q)
    );
  }, [searchQuery]);

  const groupedFiles = useMemo(() => {
    return GROUP_ORDER.map((group) => ({
      group,
      files: filteredFiles.filter((f) => f.group === group),
    })).filter((g) => g.files.length > 0);
  }, [filteredFiles]);

  const activeFile = useMemo(
    () =>
      ANDROID_PROJECT_FILES.find((f) => f.relativePath === selectedPath) ??
      filteredFiles[0] ??
      null,
    [selectedPath, filteredFiles]
  );

  async function handleCopy() {
    if (!activeFile) return;
    try {
      await navigator.clipboard.writeText(activeFile.content);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1800);
    } catch {
      setCopied(false);
    }
  }

  return (
    <div className="space-y-8">
      <div className="flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
        <div>
          <p className="text-xs font-medium text-slate-400">
            Kotlin 2.1 · Jetpack Compose · Material 3 · Shizuku 13.1.5 · Room 2.6 · WorkManager · {ANDROID_PROJECT_FILES.length} Dateien · {ANDROID_PROJECT_TOTAL_LINES.toLocaleString('de-DE')} Zeilen
          </p>
          <h1 className="mt-1 text-2xl font-semibold tracking-tight text-slate-100 sm:text-3xl">
            Vollständiges Android Gradle-Projekt
          </h1>
        </div>

        <button
          type="button"
          onClick={onDownloadZip}
          className="inline-flex items-center gap-2 self-start rounded-lg bg-emerald-500 px-4 py-2.5 text-sm font-semibold text-slate-950 hover:bg-emerald-400 transition-colors whitespace-nowrap shrink-0"
        >
          <Download className="h-4 w-4" />
          <span>Gradle-Projekt herunterladen (.zip)</span>
        </button>
      </div>

      {/* Build & Sideload Instructions for Pixel 8 Pro */}
      <section className="rounded-xl border border-[#1E293B] bg-[#131822] p-6">
        <h2 className="text-base font-semibold text-slate-100">
          APK kompilieren & auf dem Google Pixel 8 Pro installieren
        </h2>
        <div className="mt-4 grid grid-cols-1 gap-4 md:grid-cols-3">
          <div className="border-t border-[#1E293B] pt-3">
            <p className="text-xs font-semibold text-sky-400">01. Entpacken & Tests ausführen</p>
            <p className="mt-1 text-xs text-slate-300">
              Öffne den entpackten Ordner <span className="font-mono text-slate-200">CleanDroidPro/</span> in Android Studio (JDK 17) oder führe die 4 JUnit4-Testsuiten direkt aus:
            </p>
            <pre className="mt-2 overflow-x-auto rounded-md bg-[#0B0E14] px-3 py-2 font-mono text-xs text-slate-200">
              ./gradlew testDebugUnitTest
            </pre>
          </div>
          <div className="min-w-0 border-t border-[#1E293B] pt-3">
            <p className="text-xs font-semibold text-sky-400">02. APK bauen & per ADB installieren</p>
            <p className="mt-1 text-xs text-slate-300">
              Erzeugt eine signierte Debug- oder Release-APK ohne Play-Store-Anbindung und installiert sie direkt auf dem Pixel 8 Pro:
            </p>
            <pre className="mt-2 overflow-x-auto rounded-md bg-[#0B0E14] px-3 py-2 font-mono text-[11px] leading-5 text-slate-200">
              ./gradlew assembleDebug{'\n'}adb install -r app/build/outputs/apk/debug/app-debug.apk
            </pre>
          </div>
          <div className="min-w-0 border-t border-[#1E293B] pt-3">
            <p className="text-xs font-semibold text-sky-400">03. Shizuku & Berechtigungen</p>
            <p className="mt-1 text-xs text-slate-300">
              Starte Shizuku auf Android 18 über Wireless Debugging (kein Root nötig) und folge dem Einrichtungsassistenten in CleanDroid Pro. Ohne Shizuku greift der native Android-Fallback.
            </p>
          </div>
        </div>
      </section>

      {/* Split Source Explorer */}
      <section className="grid grid-cols-1 overflow-hidden rounded-xl border border-[#1E293B] bg-[#131822] lg:grid-cols-12">
        {/* Left Tree */}
        <aside className="min-w-0 border-b border-[#1E293B] lg:col-span-4 lg:border-r lg:border-b-0">
          <div className="border-b border-[#1E293B] p-3">
            <label htmlFor="android-file-search" className="sr-only">
              Quelldateien durchsuchen
            </label>
            <div className="relative">
              <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-500" />
              <input
                id="android-file-search"
                type="text"
                value={searchQuery}
                onChange={(e) => setSearchQuery(e.target.value)}
                placeholder="Kotlin-, Gradle- oder Testdatei suchen…"
                className="w-full rounded-lg border border-[#293347] bg-[#0B0E14] py-2 pl-9 pr-3 text-xs text-slate-100 placeholder:text-slate-500"
              />
            </div>
          </div>

          <div className="max-h-[560px] overflow-y-auto p-3 space-y-4">
            {groupedFiles.length === 0 ? (
              <p className="py-6 text-center text-xs text-slate-400">Keine passenden Dateien gefunden.</p>
            ) : (
              groupedFiles.map(({ group, files }) => (
                <div key={group}>
                  <p className="px-2 text-xs font-semibold text-slate-400">{group}</p>
                  <ul className="mt-1.5 space-y-0.5">
                    {files.map((file) => {
                      const isSelected = activeFile?.relativePath === file.relativePath;
                      const displayLabel =
                        file.relativePath === 'app/build.gradle.kts'
                          ? 'app/build.gradle.kts'
                          : file.fileName;
                      return (
                        <li key={file.relativePath}>
                          <button
                            type="button"
                            onClick={() => setSelectedPath(file.relativePath)}
                            className={`flex w-full items-center justify-between gap-2 rounded-md px-2.5 py-1.5 text-left text-xs transition-colors ${
                              isSelected
                                ? 'bg-sky-500/15 text-sky-200 font-medium'
                                : 'text-slate-300 hover:bg-[#1B2230]'
                            }`}
                          >
                            <span className="flex items-center gap-2 min-w-0">
                              <FileCode2 className="h-3.5 w-3.5 shrink-0 text-slate-500" />
                              <span className="truncate font-mono">{displayLabel}</span>
                            </span>
                            <span className="shrink-0 font-mono text-[11px] text-slate-500 tabular-nums">
                              {file.lineCount}
                            </span>
                          </button>
                        </li>
                      );
                    })}
                  </ul>
                </div>
              ))
            )}
          </div>
        </aside>

        {/* Right Code Viewer */}
        <div className="flex flex-col lg:col-span-8 min-w-0">
          {activeFile ? (
            <>
              <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[#1E293B] bg-[#0E131C] px-4 py-3">
                <div className="min-w-0">
                  <p className="truncate font-mono text-xs font-medium text-slate-200">
                    CleanDroidPro/{activeFile.relativePath}
                  </p>
                  <p className="mt-0.5 text-xs text-slate-400">
                    {activeFile.language} · {activeFile.lineCount} Zeilen · {activeFile.group}
                  </p>
                </div>
                <button
                  type="button"
                  onClick={handleCopy}
                  className="inline-flex items-center gap-1.5 rounded-md border border-[#293347] px-3 py-1.5 text-xs font-medium text-slate-200 hover:bg-[#1B2230] transition-colors whitespace-nowrap shrink-0"
                >
                  {copied ? (
                    <>
                      <Check className="h-3.5 w-3.5 text-emerald-400" />
                      <span>Kopiert</span>
                    </>
                  ) : (
                    <>
                      <Copy className="h-3.5 w-3.5" />
                      <span>Code kopieren</span>
                    </>
                  )}
                </button>
              </div>

              <div className="max-h-[560px] overflow-auto bg-[#0B0E14] p-4">
                <pre className="font-mono text-xs leading-6 text-slate-200">
                  <code>
                    {activeFile.content.split('\n').map((line, idx) => (
                      <div key={idx} className="flex gap-4">
                        <span className="w-8 shrink-0 select-none text-right text-slate-600 tabular-nums">
                          {idx + 1}
                        </span>
                        <span className="whitespace-pre">{line || ' '}</span>
                      </div>
                    ))}
                  </code>
                </pre>
              </div>
            </>
          ) : (
            <div className="p-8 text-center text-sm text-slate-400">
              Wähle links eine Datei aus dem Gradle-Projekt aus.
            </div>
          )}
        </div>
      </section>
    </div>
  );
}
