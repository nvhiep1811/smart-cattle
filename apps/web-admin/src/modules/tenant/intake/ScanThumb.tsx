import React, { useState } from 'react';
import type { IntakeScan } from '@/api/tenant/intake';
import { useScanImage } from '@/hooks/queries/tenant/useCattleTwin';
import { useIntakeScanImage } from '@/hooks/queries/tenant/useIntake';
import { VERDICT_TONE, scanVerdict } from './skin';

/**
 * A skin scan's photo (read with the person's token): one taken at an intake, or a diagnosis (source DIAGNOSIS), with
 * the AI's verdict as a dot in its corner (none on a plain photo).
 */
export const ScanThumb: React.FC<{
  scan: Pick<IntakeScan, 'id' | 'label' | 'reasons'> | null;
  size: number;
  radius?: number;
  dot?: boolean;
  className?: string;
  source?: 'INTAKE' | 'DIAGNOSIS';
}> = ({ scan, size, radius = 8, dot = true, className = '', source = 'INTAKE' }) => {
  // A thumbnail of the size shown (160 for the small squares of lists, 480 above).
  const edge = size > 96 ? 480 : 160;
  const fromIntake = useIntakeScanImage(source === 'INTAKE' ? (scan?.id ?? null) : null, edge);
  const fromDiagnosis = useScanImage(source === 'DIAGNOSIS' ? (scan?.id ?? null) : null, edge);
  const image = source === 'INTAKE' ? fromIntake : fromDiagnosis;
  const [shown, setShown] = useState<string | null>(null);
  return (
    <span
      className={`relative inline-block shrink-0 bg-surface-sunken ${image.loading ? 'motion-safe:animate-pulse' : ''} ${className}`}
      style={{ width: size, height: size, borderRadius: radius }}
    >
      {image.url && (
        <img
          src={image.url}
          alt=""
          decoding="async"
          onLoad={() => setShown(image.url)}
          className={`h-full w-full object-cover transition-opacity duration-200 motion-reduce:transition-none ${shown === image.url ? 'opacity-100' : 'opacity-0'}`}
          style={{ borderRadius: radius }}
        />
      )}
      {scan && dot && scan.label != null && (
        <span
          aria-hidden
          className={`absolute -right-[3px] -bottom-[3px] h-[11px] w-[11px] rounded-full border-2 border-surface ${VERDICT_TONE[scanVerdict(scan)].bg}`}
        />
      )}
    </span>
  );
};
