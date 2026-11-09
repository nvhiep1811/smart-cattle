import { useLingui } from '@lingui/react/macro';
import React from 'react';
import worldMap from '@/assets/maps/world-dots.png';
import vnMap from '@/assets/maps/vn-dots.png';
import { VN_POSITIONS, WORLD_POSITIONS } from './regions';

export interface MapPoint {
  code: string;
  name: string;
  value: number;
}

interface DotRegionMapProps {
  scope: 'world' | 'vn';
  points: MapPoint[];
  /** Label under each bubble's tooltip, e.g. "trang trại". */
  unit: string;
  height?: number;
}

// Dot-matrix map with one bubble per region sized by value (area ∝ value).
// Interim visual from the approved design; swap for a GeoJSON choropleth later.
export const DotRegionMap: React.FC<DotRegionMapProps> = ({
  scope,
  points,
  unit,
  height = 320,
}) => {
  const { t } = useLingui();
  const positions = scope === 'world' ? WORLD_POSITIONS : VN_POSITIONS;
  const aspect = scope === 'world' ? 1100 / 520 : 520 / 1029;
  const max = Math.max(1, ...points.map((p) => p.value));

  return (
    <div className="relative rounded-2xl bg-surface-sunken overflow-hidden" style={{ height }}>
      <div
        className="absolute left-1/2 top-1/2 -translate-x-1/2 -translate-y-1/2 max-w-full"
        style={{
          height: scope === 'world' ? undefined : height - 20,
          width: scope === 'world' ? '100%' : undefined,
          aspectRatio: aspect,
        }}
      >
        <img
          src={scope === 'world' ? worldMap : vnMap}
          alt={scope === 'world' ? t`Bản đồ thế giới` : t`Bản đồ Việt Nam`}
          className="absolute inset-0 w-full h-full"
        />
        {/* Largest first so smaller neighbours stay visible on top. */}
        {[...points]
          .sort((a, b) => b.value - a.value)
          .map((p) => {
            const pos = positions[p.code];
            if (!pos) return null;
            // Provinces sit close together, so VN bubbles are smaller and unlabeled.
            const size =
              scope === 'world'
                ? 12 + Math.round(26 * Math.sqrt(p.value / max))
                : 8 + Math.round(16 * Math.sqrt(p.value / max));
            return (
              <span
                key={p.code}
                title={`${p.name}: ${p.value} ${unit}`}
                className="absolute -translate-x-1/2 -translate-y-1/2 flex items-center justify-center rounded-full border-2 border-brand bg-brand/25 text-[11px] font-bold text-brand-ink tabular-nums"
                style={{ left: `${pos.x}%`, top: `${pos.y}%`, width: size, height: size }}
              >
                {scope === 'world' && size >= 22 ? p.value : ''}
              </span>
            );
          })}
      </div>
    </div>
  );
};
