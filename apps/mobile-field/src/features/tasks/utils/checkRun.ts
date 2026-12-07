// Going through a lot's cows for work done cow by cow with their own readings (Kiểm tra đàn, Cập nhật thông số of
// some cows or a lot): what became of each cow, which one is on the card, and which a scanned tag names.

import type { TaskTarget } from '../../../api/acceptance.api';
import { formatClock } from '../../../utils/formatClock.ts';

/**
 * Kiểm tra đàn looks each cow over; Cập nhật thông số takes each cow's full set; Tắm and Cắt móng take one photo of
 * each cow, taken now; Cân & giao bò (sell) takes each cow's full set before it goes on the truck.
 */
export type CheckKind = 'herdcheck' | 'readings' | 'bath' | 'hoof' | 'sell';

export const CHECK_KINDS: readonly string[] = ['herdcheck', 'readings', 'bath', 'hoof', 'sell'];

/** Work each cow is photographed for. */
export const PHOTO_KINDS: readonly string[] = ['bath', 'hoof'];

/**
 * Tiêm phòng as the catalogue gives it (the server's TaskTargetService.photoByCow): the vial's label, the batch, then
 * each cow's photos — two photo steps. A vaccination with evidence of its own stays step by step.
 */
export const vaccByCow = (spec: { taskType: string; evidence: readonly { kind: string }[] }) =>
  spec.taskType === 'vacc' && spec.evidence.filter((e) => e.kind === 'cam').length >= 2;

/**
 * ok: looked over and fine; sent: its readings went (Có dấu hiệu, or its full set); skipped: not found or not done;
 * boarded: a sale's cow whose readings showed nothing, on the truck.
 */
export type Outcome = 'ok' | 'sent' | 'skipped' | 'boarded';

export function outcomeOf(t: TaskTarget): Outcome | null {
  if (t.boardedAt) return 'boarded';
  if (t.ok) return 'ok';
  if (t.readingsTaskId) return 'sent';
  if (t.skipped) return 'skipped';
  return null;
}

export type CheckTab = 'left' | 'done' | 'skipped';

/**
 * Where the worker is. The card holds the cow picked out of order (tapped in the list, or its tag scanned) while it is
 * still left, else the next in order; the rest left are the list under it.
 */
export function checkState(targets: TaskTarget[], pick: string | null) {
  const left = targets.filter((t) => !t.doneAt);
  const done = targets.filter((t) => t.doneAt);
  const skipped = done.filter((t) => t.skipped);
  const next = left[0] ?? null;
  const current = (pick ? left.find((t) => t.cattleId === pick) : undefined) ?? next;
  return {
    left,
    done,
    skipped,
    next,
    current,
    /** The current cow is not the next in order: the worker picked it. */
    picked: !!current && current.cattleId !== next?.cattleId,
    rest: left.filter((t) => t.cattleId !== current?.cattleId),
    total: targets.length,
  };
}

/**
 * Cân & giao bò: of the cows done, those on the truck and those held back (showing signs, kept back or not found).
 */
export function saleSplit(done: TaskTarget[]) {
  return {
    boarded: done.filter((t) => !!t.boardedAt),
    held: done.filter((t) => !t.boardedAt),
  };
}

/** "06:42" of a local business time or UTC instant. */
export const clock = (at: string) => formatClock(at);

/** The cow of the work a scanned tag names (any case, spaces around), and whether it is still left. */
export function byTag(
  targets: TaskTarget[],
  code: string,
): { cow: TaskTarget; left: boolean } | null {
  const want = code.trim().toUpperCase();
  const cow = targets.find((t) => t.code.toUpperCase() === want);
  return cow ? { cow, left: !cow.doneAt } : null;
}

/** "38,5 °C · 301 kg" from what was measured; empty when nothing was. */
export function measured(temperature: number | null, weightKg: number | null): string {
  const one = (n: number) => `${Math.round(n * 10) / 10}`.replace('.', ',');
  return [
    temperature != null ? `${one(temperature)} °C` : null,
    weightKg != null ? `${one(weightKg)} kg` : null,
  ]
    .filter(Boolean)
    .join(' · ');
}

/** The note a skip goes with: the reason picked, then what the worker wrote (the server keeps 300 characters). */
export function skipNote(reason: string, text: string): string {
  const more = text.trim();
  return (more ? `${reason} · ${more}` : reason).slice(0, 300);
}

/**
 * A task's text without the list of its cows' tags when those cows are shown on their own (work done cow by cow):
 * "Xuất bán Lô A · SC-1, SC-2" → "Xuất bán Lô A". Any other part stays.
 */
export function withoutCowList(details: string, codes: readonly string[]): string {
  if (codes.length === 0) return details;
  const known = new Set(codes.map((c) => c.toUpperCase()));
  return details
    .split(' · ')
    .filter((part) => {
      const items = part
        .split(',')
        .map((x) => x.trim().toUpperCase())
        .filter(Boolean);
      return !(items.length > 0 && items.every((x) => known.has(x)));
    })
    .join(' · ');
}

/** A tag never broken across lines ("SC-27001" keeps its hyphen whole). */
export const unbroken = (code: string) => code.replace(/-/g, '\u2011');
