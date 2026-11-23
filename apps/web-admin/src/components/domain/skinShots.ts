import { fetchScanImage } from '@/api/tenant/cattleTwin';
import { fetchIntakeScanImage } from '@/api/tenant/intake';
import { fetchSidePhoto, fetchStepPhoto, type Readings } from '@/api/tenant/taskAcceptance';
import type { IntakeLine } from '@/api/tenant/intake';
import { useFarmSession } from '@/hooks/useFarmSession';
import { usePhoto } from '@/hooks/usePhoto';

/** A side of the cow in its skin set (V200). */
export type Side = 'LEFT' | 'FRONT' | 'RIGHT' | 'REAR';

/**
 * One photo of what a worker sent at once: a skin photo the AI read (its verdict and score), the photo of the cow
 * where it was taken before sending (Ảnh tách bò), or a photo that only goes along (đính kèm). A photo taken at the
 * cow's intake is read from the intake's scans (intake); a side photo of readings from its own store (sidePhotoId).
 * A photo of a skin set names its side (angle); an AI close-up the AI suspects, where it was taken.
 */
export type PileShot =
  | {
      key: string;
      kind: 'ai';
      scanId: string;
      label: 'LSD' | 'HEALTHY';
      confidence: number;
      intake?: boolean;
      /** Where a close-up the AI suspects was taken, on the photo of that side (0..1); none for one read healthy. */
      side?: Side | null;
      pinX?: number | null;
      pinY?: number | null;
    }
  | { key: string; kind: 'proof' | 'plain'; downloadPath: string; angle?: Side | null }
  | { key: string; kind: 'plain'; intakeScanId: string; angle?: Side | null }
  | { key: string; kind: 'plain'; sidePhotoId: string; angle: Side };

export type Edge = 160 | 480 | undefined;

/** How a photo of a pile is read: whole, or as a thumbnail of a long edge (step photos come whole). */
export const readShot = (farmId: string, shot: PileShot, edge: Edge) =>
  shot.kind === 'ai'
    ? shot.intake
      ? fetchIntakeScanImage(farmId, shot.scanId, edge)
      : fetchScanImage(farmId, shot.scanId, edge)
    : 'intakeScanId' in shot
      ? fetchIntakeScanImage(farmId, shot.intakeScanId, edge)
      : 'sidePhotoId' in shot
        ? fetchSidePhoto(farmId, shot.sidePhotoId, edge)
        : fetchStepPhoto(farmId, shot.downloadPath);

/** The session's key of a photo at a size (api/imageLine), the same as the hooks of the same photo use. */
export const shotKey = (farmId: string, shot: PileShot, edge: Edge) =>
  shot.kind === 'ai'
    ? `${farmId}|${shot.intake ? 'intake' : 'diagnosis'}|${shot.scanId}|${edge ?? 'full'}`
    : 'intakeScanId' in shot
      ? `${farmId}|intake|${shot.intakeScanId}|${edge ?? 'full'}`
      : 'sidePhotoId' in shot
        ? `${farmId}|side|${shot.sidePhotoId}|${edge ?? 'full'}`
        : `${farmId}|step|${shot.downloadPath}`;

export const useShotUrl = (shot: PileShot, edge: Edge, on = true) => {
  const farmId = useFarmSession().currentFarmId ?? '';
  return usePhoto(on && farmId ? shotKey(farmId, shot, edge) : null, () =>
    readShot(farmId, shot, edge),
  );
};

const SIDE_ORDER: Side[] = ['LEFT', 'FRONT', 'RIGHT', 'REAR'];
const bySide = (a: Side | null | undefined, b: Side | null | undefined) =>
  (a ? SIDE_ORDER.indexOf(a) : 9) - (b ? SIDE_ORDER.indexOf(b) : 9);

/** The photos of a cow's intake as a pile: its sides in order, then its AI close-ups (photos before sets as taken). */
export const intakeShots = (scans: IntakeLine['scans']): PileShot[] => [
  ...scans
    .filter((s) => !(s.kind === 'AI' && s.label))
    .sort((a, b) => bySide(a.angle, b.angle))
    .map((s): PileShot => ({
      key: s.id,
      kind: 'plain',
      intakeScanId: s.id,
      angle: s.angle ?? null,
    })),
  ...scans
    .filter((s) => s.kind === 'AI' && s.label)
    .map((s): PileShot => ({
      key: s.id,
      kind: 'ai',
      scanId: s.id,
      label: s.label!,
      confidence: s.confidence ?? 0,
      intake: true,
      side: s.side ?? null,
      pinX: s.pinX ?? null,
      pinY: s.pinY ?? null,
    })),
];

/**
 * The photos of a "Cập nhật thông số" as a pile: its side photos in order, its AI close-ups, then the plain photos of
 * its first photo step (readings sent before skin sets).
 */
export const readingsShots = (
  r: Readings | undefined,
  plain: { id: string; downloadPath: string }[],
): PileShot[] => {
  const scans = r?.scans?.length ? r.scans : r?.scan ? [r.scan] : [];
  return [
    ...(r?.sides ?? []).map((p): PileShot => ({
      key: p.id,
      kind: 'plain',
      sidePhotoId: p.id,
      angle: p.angle,
    })),
    ...scans.map((s): PileShot => ({
      key: s.id,
      kind: 'ai',
      scanId: s.id,
      label: s.label,
      confidence: s.confidence,
      side: s.side ?? null,
      pinX: s.pinX ?? null,
      pinY: s.pinY ?? null,
    })),
    ...plain.map((f): PileShot => ({ key: f.id, kind: 'plain', downloadPath: f.downloadPath })),
  ];
};

/** The side a photo of a skin set shows (none for an AI close-up, or a photo outside the set). */
export const angleOf = (s: PileShot): Side | null =>
  s.kind !== 'ai' && 'angle' in s ? (s.angle ?? null) : null;

/** A pile is a skin set when its photos name their sides. */
export const isSkinSet = (shots: PileShot[]) => shots.some((s) => angleOf(s) != null);
