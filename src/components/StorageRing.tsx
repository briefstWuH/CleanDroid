import { formatBytes, formatGb } from '../engine/safetyEngine';

interface StorageRingProps {
  totalBytes: number;
  usedBytes: number;
  reclaimableBytes: number;
  reviewableBytes: number;
}

export function StorageRing({
  totalBytes,
  usedBytes,
  reclaimableBytes,
  reviewableBytes,
}: StorageRingProps) {
  const availableBytes = Math.max(0, totalBytes - usedBytes);
  const usedFraction = totalBytes > 0 ? Math.min(1, Math.max(0, usedBytes / totalBytes)) : 0;
  const reclaimFraction = totalBytes > 0 ? Math.min(usedFraction, reclaimableBytes / totalBytes) : 0;

  const radius = 84;
  const circumference = 2 * Math.PI * radius;
  const arcFraction = 0.75; // 270 deg open gauge
  const arcLength = circumference * arcFraction;

  const usedDash = arcLength * usedFraction;
  const reclaimDash = arcLength * reclaimFraction;

  return (
    <div className="flex flex-col items-center">
      <div className="relative h-56 w-56 flex items-center justify-center">
        <svg
          viewBox="0 0 210 210"
          className="h-full w-full -rotate-[225deg]"
          role="img"
          aria-label={`Speicherbelegung ${Math.round(usedFraction * 100)} Prozent`}
        >
          {/* Track */}
          <circle
            cx="105"
            cy="105"
            r={radius}
            fill="none"
            stroke="#1E293B"
            strokeWidth="14"
            strokeLinecap="round"
            strokeDasharray={`${arcLength} ${circumference}`}
          />
          {/* Used Storage Arc */}
          <circle
            cx="105"
            cy="105"
            r={radius}
            fill="none"
            stroke="#38BDF8"
            strokeWidth="14"
            strokeLinecap="round"
            strokeDasharray={`${usedDash} ${circumference}`}
            className="transition-all duration-700 ease-out"
          />
          {/* Safe Reclaimable Segment */}
          {reclaimDash > 2 && (
            <circle
              cx="105"
              cy="105"
              r={radius}
              fill="none"
              stroke="#22C55E"
              strokeWidth="14"
              strokeLinecap="round"
              strokeDasharray={`${reclaimDash} ${circumference}`}
              strokeDashoffset={-(usedDash - reclaimDash)}
              className="transition-all duration-700 ease-out"
            />
          )}
        </svg>

        <div className="absolute inset-0 flex flex-col items-center justify-center text-center">
          <span className="font-mono text-3xl font-semibold text-slate-100 tabular-nums">
            {Math.round(usedFraction * 100)} %
          </span>
          <span className="mt-1 font-mono text-xs text-slate-400 tabular-nums">
            {formatGb(usedBytes)} / {formatGb(totalBytes)}
          </span>
          <span className="mt-0.5 text-xs text-slate-500">Pixel 8 Pro · 256 GB</span>
        </div>
      </div>

      <div className="mt-2 grid w-full grid-cols-3 gap-4 border-t border-[#1E293B] pt-4 text-left">
        <div>
          <p className="text-xs text-slate-400">Frei</p>
          <p className="mt-0.5 font-mono text-sm font-medium text-slate-100 tabular-nums">
            {formatGb(availableBytes)}
          </p>
        </div>
        <div>
          <p className="text-xs text-slate-400">Sicher bereinigbar</p>
          <p className="mt-0.5 font-mono text-sm font-medium text-emerald-400 tabular-nums">
            {formatBytes(reclaimableBytes)}
          </p>
        </div>
        <div>
          <p className="text-xs text-slate-400">Manuelle Prüfung</p>
          <p className="mt-0.5 font-mono text-sm font-medium text-amber-400 tabular-nums">
            {formatBytes(reviewableBytes)}
          </p>
        </div>
      </div>
    </div>
  );
}
