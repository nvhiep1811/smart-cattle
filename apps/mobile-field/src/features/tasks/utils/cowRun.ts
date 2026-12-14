// Going through a task's cows one by one, a value a cow (a sale's weigh slips): which evidence item is recorded per
// cow, where the worker is, and how a typed value is read (the server's ranges: weight above 0). Checking cows with their
// own readings (Kiểm tra đàn, Cập nhật thông số) is checkRun.ts.

import type { EvidenceKind, TaskTarget } from '../../../api/acceptance.api';

export type RunKind = 'kg' | 'num';

export interface RunStep {
  index: number;
  kind: RunKind;
  label: string;
  unit: string;
}

const UNIT: Record<RunKind, string> = { kg: 'kg', num: '' };

/** The first evidence item taken one value per cow, or null when the task has none. A number item names its unit in
 *  the label ("Liều đã tiêm (ml)"). */
export function runStep(evidence: { kind: EvidenceKind; label: string }[]): RunStep | null {
  const i = evidence.findIndex((e) => e.kind === 'kg' || e.kind === 'num');
  if (i < 0) return null;
  const kind = evidence[i].kind as RunKind;
  const named = kind === 'num' ? /^(.*?)\s*\(([^()]+)\)\s*$/.exec(evidence[i].label) : null;
  if (named) return { index: i, kind, label: named[1], unit: named[2].trim() };
  return { index: i, kind, label: evidence[i].label, unit: UNIT[kind] };
}

const DOSE = /^\d+(?:[.,]\d+)?\s*(?:ml|liều|g|mg|viên)(?:\s|$)/i;

/** The dose a treatment or vaccine task asks for, the part of its description that starts with an amount
 *  ("30 ml Oxytetracycline 20% LA"), or null when there is none. */
export function planDose(description: string | null | undefined): string | null {
  if (!description) return null;
  const parts = description.split(' · ').map((p) => p.trim());
  for (let k = parts.length - 1; k >= 0; k--) if (DOSE.test(parts[k])) return parts[k];
  return null;
}

/** null when empty, undefined when it cannot be taken. */
export function readValue(kind: RunKind, text: string): number | null | undefined {
  if (text.trim() === '') return null;
  const n = Number(text.replace(',', '.'));
  if (!Number.isFinite(n)) return undefined;
  if (kind === 'kg') return n > 0 && n <= 20000 ? n : undefined;
  return n >= 0 && n <= 100000 ? n : undefined;
}

export const isDone = (t: TaskTarget) => t.doneAt != null;

/** A cow's recorded value for the step, if any. */
export function valueOf(t: TaskTarget, index: number): number | null {
  const r = t.results.find((x) => x.index === index);
  return typeof r?.value === 'number' ? r.value : null;
}

export type RunTab = 'left' | 'done' | 'flag';

/** Where the worker is: the current and next cow, counts, and the ones skipped. */
export function runState(targets: TaskTarget[]) {
  const left = targets.filter((t) => !isDone(t));
  const done = targets.filter(isDone);
  const flag = targets.filter((t) => t.skipped);
  return {
    current: left[0] ?? null,
    next: left[1] ?? null,
    left,
    done,
    flag,
    total: targets.length,
  };
}
