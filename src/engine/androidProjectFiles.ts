export type AndroidFileGroup =
  | 'Gradle & Konfiguration'
  | 'Manifest, AIDL & Ressourcen'
  | 'Sicherheit & Shizuku'
  | 'Scanner, Cleaner & Worker'
  | 'Room DB & Einstellungen'
  | 'Jetpack Compose UI'
  | 'Unit-Tests (JUnit4)';

export interface AndroidSourceFile {
  relativePath: string;
  fileName: string;
  group: AndroidFileGroup;
  language: string;
  lineCount: number;
  content: string;
}

const rawModules = import.meta.glob('/android/**/*', {
  query: '?raw',
  import: 'default',
  eager: true,
}) as Record<string, string>;

function classifyGroup(relPath: string): AndroidFileGroup {
  if (relPath.includes('/src/test/')) return 'Unit-Tests (JUnit4)';
  if (relPath.includes('/shizuku/') || relPath.includes('/safety/')) return 'Sicherheit & Shizuku';
  if (relPath.includes('/scanner/') || relPath.includes('/cleaner/') || relPath.includes('/diagnostics/') || relPath.includes('/worker/') || relPath.includes('/util/')) {
    return 'Scanner, Cleaner & Worker';
  }
  if (relPath.includes('/data/')) return 'Room DB & Einstellungen';
  if (relPath.includes('/ui/') || relPath.endsWith('MainActivity.kt') || relPath.endsWith('CleanDroidApplication.kt') || relPath.includes('/domain/model/')) {
    return 'Jetpack Compose UI';
  }
  if (relPath.endsWith('.aidl') || relPath.endsWith('.xml')) return 'Manifest, AIDL & Ressourcen';
  return 'Gradle & Konfiguration';
}

function detectLanguage(path: string): string {
  if (path.endsWith('.kts')) return 'Kotlin DSL';
  if (path.endsWith('.kt')) return 'Kotlin';
  if (path.endsWith('.aidl')) return 'AIDL';
  if (path.endsWith('.xml')) return 'XML';
  if (path.endsWith('.toml')) return 'TOML';
  if (path.endsWith('.pro')) return 'ProGuard';
  if (path.endsWith('.md')) return 'Markdown';
  return 'Properties';
}

export const ANDROID_PROJECT_FILES: AndroidSourceFile[] = Object.entries(rawModules)
  .map(([fullPath, content]) => {
    const relativePath = fullPath.replace(/^\/android\//, '');
    const fileName = relativePath.split('/').pop() ?? relativePath;
    return {
      relativePath,
      fileName,
      group: classifyGroup(relativePath),
      language: detectLanguage(relativePath),
      lineCount: content.split('\n').length,
      content,
    };
  })
  .sort((a, b) => a.relativePath.localeCompare(b.relativePath));

export const ANDROID_PROJECT_TOTAL_LINES = ANDROID_PROJECT_FILES.reduce((sum, f) => sum + f.lineCount, 0);
