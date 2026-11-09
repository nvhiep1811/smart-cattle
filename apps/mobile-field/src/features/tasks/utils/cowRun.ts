// Going through a task's cows one by one: which evidence item is recorded per cow, where the worker is, and how a
// typed value is read (the server's ranges: temperature 30–45 °C, weight above 0).

import type { EvidenceKind, TaskTarget } from '../../../api/acceptance.api';

export type RunKind = 'temp' | 'kg' | 'num';

export interface RunStep {
  index: number;
  kind: RunKind;
  label: string;
  unit: string;
}

const UNIT: Record<RunKind, string> = { temp: '°C', kg: 'kg', num: '' };

/** The first evidence item taken one value per cow, or null when the task has none. */
export function runStep(evidence: { kind: EvidenceKind; label: string }[]): RunStep | null {
  const i = evidence.findIndex((e) => e.kind === 'temp' || e.kind === 'kg' || e.kind === 'num');
  if (i < 0) return null;
  const kind = evidence[i].kind as RunKind;
  return { index: i, kind, label: evidence[i].label, unit: UNIT[kind] };
}

/** null when empty, undefined when it cannot be taken. */
export function readValue(kind: RunKind, text: string): number | null | undefined {
  if (text.trim() === '') return null;
  const n = Number(text.replace(',', '.'));
  if (!Number.isFinite(n)) return undefined;
  if (kind === 'temp') return n >= 30 && n <= 45 ? n : undefined;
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

/** Where the worker is: the current and next cow, counts, and the flagged ones (fever for a temperature). */
export function runState(targets: TaskTarget[], step: RunStep | null) {
  const left = targets.filter((t) => !isDone(t));
  const done = targets.filter(isDone);
  const flag = targets.filter((t) => {
    if (t.skipped) return true;
    const v = step ? valueOf(t, step.index) : null;
    return step?.kind === 'temp' && v != null && v >= 39.5;
  });
  return { current: left[0] ?? null, next: left[1] ?? null, left, done, flag, total: targets.length };
}
