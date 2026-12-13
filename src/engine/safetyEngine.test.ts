import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildDryRunPlan,
  evaluateFilePath,
  executeDryRunPlan,
  INITIAL_PIXEL_APPS,
  INITIAL_PIXEL_FILES,
  validateShellCommand,
} from './safetyEngine';
import { createZipArchive } from './zipBuilder';

test('ShellCommandValidator permits pm clear --cache-only and rejects unsafe pm clear', () => {
  const safe = validateShellCommand('pm clear --cache-only com.spotify.music');
  assert.equal(safe.allowed, true);
  assert.equal(safe.canonicalCommand, 'pm clear --user 0 --cache-only com.spotify.music');

  const unsafe = validateShellCommand('pm clear com.whatsapp');
  assert.equal(unsafe.allowed, false);
  assert.match(unsafe.reason, /--cache-only/);

  const injection = validateShellCommand('pm clear --cache-only com.spotify.music; rm -rf /sdcard');
  assert.equal(injection.allowed, false);

  const systemPkg = validateShellCommand('pm clear --cache-only com.android.systemui');
  assert.equal(systemPkg.allowed, false);

  const workProfile = validateShellCommand('pm clear --user 10 --cache-only com.microsoft.teams');
  assert.equal(workProfile.allowed, false);
});

test('FileSafetyGuard protects system dirs, personal media, and unknown extensions', () => {
  const dcim = evaluateFilePath('/storage/emulated/0/DCIM/Camera/PXL_20261212.jpg', 5_000_000, 900);
  assert.equal(dcim.isProtected, true);
  assert.equal(dcim.autoCleanAllowed, false);

  const sys = evaluateFilePath('/system/bin/test.tmp', 1024, 900);
  assert.equal(sys.isProtected, true);
  assert.equal(sys.autoCleanAllowed, false);

  const traversal = evaluateFilePath('/storage/emulated/0/Download/../../data/secret.tmp', 1024, 900);
  assert.equal(traversal.isProtected, true);
  assert.equal(traversal.autoCleanAllowed, false);

  const safeTmp = evaluateFilePath('/storage/emulated/0/Download/cache_dump.tmp', 2048, 48);
  assert.equal(safeTmp.category, 'SAFE_TEMP');
  assert.equal(safeTmp.autoCleanAllowed, true);

  const freshDownload = evaluateFilePath('/storage/emulated/0/Download/movie.crdownload', 20_000_000, 4);
  assert.equal(freshDownload.autoCleanAllowed, false);

  const agedDownload = evaluateFilePath('/storage/emulated/0/Download/movie.crdownload', 20_000_000, 72);
  assert.equal(agedDownload.autoCleanAllowed, true);

  const unknown = evaluateFilePath('/storage/emulated/0/Download/backup.customext', 4096, 500);
  assert.equal(unknown.category, 'UNKNOWN_REVIEW');
  assert.equal(unknown.autoCleanAllowed, false);
});

test('CleaningOrchestrator requires Dry-Run confirmation, honors exclusions & work profile, and measures bytes', () => {
  const excludedPkgs = new Set(['org.thoughtcrime.securesms']);
  const plan = buildDryRunPlan({
    apps: INITIAL_PIXEL_APPS,
    files: INITIAL_PIXEL_FILES,
    excludedPackages: excludedPkgs,
    excludedPaths: new Set(),
    shizukuState: 'CONNECTED_READY',
  });

  // Unreviewed plan MUST throw
  assert.throws(() => {
    executeDryRunPlan({
      plan,
      apps: INITIAL_PIXEL_APPS,
      files: INITIAL_PIXEL_FILES,
      availableBeforeBytes: 80_000_000_000,
    });
  }, /Dry-Run/);

  // Work profile (Teams), systemui, and excluded Signal must NOT be in actions
  const actionTargets = new Set(plan.actions.map((a) => a.targetPathOrPackage));
  assert.equal(actionTargets.has('com.microsoft.teams'), false);
  assert.equal(actionTargets.has('com.android.systemui'), false);
  assert.equal(actionTargets.has('org.thoughtcrime.securesms'), false);
  assert.equal(actionTargets.has('/storage/emulated/0/DCIM/Camera/PXL_20261210_184210.jpg'), false);
  assert.equal(actionTargets.has('/storage/emulated/0/Download/custom_telemetry_dump.xyzbin'), false);

  // Safe items MUST be in actions
  assert.equal(actionTargets.has('com.google.android.youtube'), true);
  assert.equal(actionTargets.has('/storage/emulated/0/Download/video_export_render.tmp'), true);

  const res = executeDryRunPlan({
    plan: { ...plan, dryRunReviewed: true },
    apps: INITIAL_PIXEL_APPS,
    files: INITIAL_PIXEL_FILES,
    availableBeforeBytes: 80_000_000_000,
  });

  assert.equal(res.measuredFreedBytes, plan.totalEstimatedBytes);
  assert.equal(res.availableAfterBytes, 80_000_000_000 + res.measuredFreedBytes);
  assert.equal(res.historyRecord.dryRunVerified, true);
});

test('createZipArchive generates valid PKZIP header and EOCD structure', () => {
  const zip = createZipArchive([
    { path: 'CleanDroidPro/settings.gradle.kts', content: 'rootProject.name = "CleanDroidPro"\n' },
    { path: 'CleanDroidPro/app/Test.kt', content: 'package de.cleandroid.pro\n' },
  ]);

  // Local file header magic: PK\x03\x04
  assert.equal(zip[0], 0x50);
  assert.equal(zip[1], 0x4b);
  assert.equal(zip[2], 0x03);
  assert.equal(zip[3], 0x04);

  // EOCD magic at end - 22 bytes: PK\x05\x06
  const eocdOffset = zip.length - 22;
  assert.equal(zip[eocdOffset], 0x50);
  assert.equal(zip[eocdOffset + 1], 0x4b);
  assert.equal(zip[eocdOffset + 2], 0x05);
  assert.equal(zip[eocdOffset + 3], 0x06);
});
