import type { EvidenceKind, EvidenceValue } from '../../../api/acceptance.api';

// A task done as steps (design: luồng làm việc được giao). Steps are the task's evidence list in order. Tasks that
// count or hand out something run one step at a time (the next opens when the one before is done); other work can be
// done in any order. A step is done once the server has it: a typed value, or for a photo step the scanned photos bound
// to it. Videos are listed but do not hold the work back until they can be recorded.

/** Work whose order matters: the next step opens only after the one before. */
const IN_ORDER: ReadonlySet<string> = new Set(['feed', 'vacc', 'deworm', 'intake', 'sell']);
/** Counts made without seeing the system's number. */
const BLIND: ReadonlySet<string> = new Set(['stockcount', 'stockin']);

export type StepInput =
  'bags' | 'number' | 'text' | 'tags' | 'check' | 'trough' | 'photo' | 'video';
export type StepState = 'done' | 'active' | 'todo' | 'locked';

export interface StepView {
  index: number;
  kind: EvidenceKind;
  label: string;
  optional: boolean;
  state: StepState;
  input: StepInput;
  /** What the server has for this step. */
  sent: EvidenceValue | null;
  /** A count made without the system's number. */
  blind: boolean;
  /** The bags poured of a planned feeding: its ration in bags. */
  ration?: number;
}

interface SpecLike {
  taskType: string;
  evidence: readonly { kind: EvidenceKind; label: string; optional: boolean }[];
  submitted: readonly { index: number; value: EvidenceValue }[];
  /** A planned feeding's ration in bags. */
  rationBags?: number | null;
}

/** Where a feeding's bags poured are: its count (after the trough's photo and Còn / Hết). */
export const pouredIndex = (spec: SpecLike) =>
  spec.taskType === 'feed' ? spec.evidence.findIndex((e) => e.kind === 'num') : undefined;

const inputOf = (kind: EvidenceKind, label: string): StepInput => {
  if (kind === 'num' && /bao/i.test(label)) return 'bags';
  if (kind === 'num' || kind === 'kg' || kind === 'temp') return 'number';
  if (kind === 'doc') return 'text';
  if (kind === 'tag') return 'tags';
  if (kind === 'ok') return 'check';
  if (kind === 'trough') return 'trough';
  return kind === 'vid' ? 'video' : 'photo';
};

/** The steps of a task with what is done, which one is next, and whether it can be handed in. */
export function taskSteps(spec: SpecLike) {
  const ordered = IN_ORDER.has(spec.taskType);
  const sentAt = new Map(spec.submitted.map((s) => [s.index, s.value] as const));
  const done = spec.evidence.map((e, i) => inputOf(e.kind, e.label) !== 'video' && sentAt.has(i));
  // A step that holds the next ones back: required, not a video.
  const holds = spec.evidence.map((e, i) => !e.optional && inputOf(e.kind, e.label) !== 'video');

  const poured = pouredIndex(spec);
  let current: number | null = null;
  const steps: StepView[] = spec.evidence.map((e, i) => {
    const input = inputOf(e.kind, e.label);
    const blocked = ordered && spec.evidence.some((_, j) => j < i && holds[j] && !done[j]);
    let state: StepState = done[i] ? 'done' : blocked ? 'locked' : 'todo';
    if (state === 'todo' && current === null && input !== 'video') {
      state = 'active';
      current = i;
    }
    return {
      index: i,
      kind: e.kind,
      label: e.label,
      optional: e.optional,
      state,
      input,
      sent: sentAt.get(i) ?? null,
      blind: BLIND.has(spec.taskType) && e.kind === 'num',
      ...(i === poured && spec.rationBags != null ? { ration: spec.rationBags } : {}),
    };
  });

  const required = steps.filter((s) => holds[s.index]);
  const doneRequired = required.filter((s) => s.state === 'done').length;
  return {
    steps,
    current,
    doneRequired,
    totalRequired: required.length,
    missing: required.length - doneRequired,
    ready: doneRequired === required.length,
  };
}

/**
 * The screens of a step-by-step run: a "còn hay hết" choice right after a photo step is answered on that photo's screen
 * (the trough is photographed, then said left or empty), so it is not a screen — or a mark on the bar — of its own.
 */
export function runPages<S extends { index: number; input: StepInput }>(steps: readonly S[]) {
  const pages: S[] = [];
  const choiceOf = new Map<number, S>();
  for (const s of steps) {
    const before = pages.at(-1);
    if (s.input === 'trough' && before?.input === 'photo' && !choiceOf.has(before.index))
      choiceOf.set(before.index, s);
    else pages.push(s);
  }
  return { pages, choiceOf };
}

/** The task screen's "Các bước n/N": the run's screens that are required, a screen done once its choice is too. */
export function pageCount(steps: readonly StepView[]) {
  const { pages, choiceOf } = runPages(steps.filter((s) => !s.optional && s.input !== 'video'));
  const done = pages.filter(
    (p) => p.state === 'done' && (choiceOf.get(p.index)?.state ?? 'done') === 'done',
  ).length;
  return { done, total: pages.length };
}
