import { translate } from '@smartcattle/i18n';
import type {
  EvidenceKind,
  EvidenceValue,
  ReviewLevel,
  TaskCatalog,
  TaskSpec,
} from '@/api/acceptance.api';
import type { EvidenceAction, TaskGroupKey } from '../types';

// The taxonomy itself comes from GET /task-types (the same list the owner portal uses); this file only maps a
// task onto it and reads what a worker types in.

export const EVIDENCE_LABELS: Record<EvidenceKind, string> = {
  get cam() {
    return translate(/*i18n*/ { id: 'field.taxonomy.photo', message: 'Ảnh' });
  },
  vid: 'Video',
  get doc() {
    return translate(/*i18n*/ { id: 'field.taxonomy.document', message: 'Giấy tờ' });
  },
  get num() {
    return translate(/*i18n*/ { id: 'field.taxonomy.count', message: 'Số đếm' });
  },
  get kg() {
    return translate(/*i18n*/ { id: 'field.taxonomy.weight', message: 'Cân kg' });
  },
  get temp() {
    return translate(/*i18n*/ { id: 'field.taxonomy.temperature', message: 'Nhiệt độ' });
  },
  get tag() {
    return translate(/*i18n*/ { id: 'field.taxonomy.tags', message: 'Thẻ tai' });
  },
  get ok() {
    return translate(/*i18n*/ { id: 'field.taxonomy.confirm', message: 'Xác nhận' });
  },
  get trough() {
    return translate(/*i18n*/ { id: 'field.taxonomy.trough', message: 'Máng' });
  },
};

/** Review levels worded for the person doing the work. */
export const REVIEW_TEXT: Record<ReviewLevel, string> = {
  get auto() {
    return translate(/*i18n*/ { id: 'field.taxonomy.auto', message: 'Tự hoàn tất khi nộp đủ' });
  },
  get light() {
    return translate(/*i18n*/ { id: 'field.taxonomy.light', message: 'Chủ trại xem nhanh' });
  },
  get verify() {
    return translate(/*i18n*/ { id: 'field.taxonomy.verify', message: 'Chủ trại đối soát' });
  },
  get strict() {
    return translate(/*i18n*/ { id: 'field.taxonomy.strict', message: 'Chủ trại duyệt bắt buộc' });
  },
};

const ICON: Record<EvidenceKind, string> = {
  cam: 'Camera',
  vid: 'Video',
  doc: 'FileText',
  num: 'Hash',
  kg: 'Scale',
  temp: 'Thermometer',
  tag: 'Tag',
  ok: 'Check',
  trough: 'Soup',
};

/** Photos and videos arrive with file upload; these kinds are typed in. */
export const TYPED: ReadonlySet<EvidenceKind> = new Set([
  'doc',
  'num',
  'kg',
  'temp',
  'tag',
  'ok',
  'trough',
]);

// Tasks made from schedules carry no spec yet: their source names the type.
const BY_SOURCE: Record<string, string> = {
  FEEDING: 'feed',
  CARE: 'other',
  VACCINATION: 'vacc',
  STANDALONE: 'other',
};

const GROUPS: readonly TaskGroupKey[] = ['life', 'vet', 'stock', 'care', 'measure', 'site'];

export interface TaskLook {
  taskTypeKey: string;
  typeName: string;
  groupKey: TaskGroupKey;
  reviewLevel: ReviewLevel | null;
  evidenceActions: EvidenceAction[];
}

/** A task's type, group and evidence: from its spec, else its source, read against the catalog. */
export function describeTask(
  sourceType: string,
  spec: TaskSpec | undefined,
  catalog: TaskCatalog | undefined,
): TaskLook {
  const key = spec?.taskType ?? BY_SOURCE[sourceType] ?? 'other';
  const type = catalog?.types.find((t) => t.key === key);
  const group =
    type && (GROUPS as readonly string[]).includes(type.group)
      ? (type.group as TaskGroupKey)
      : 'site';
  const evidence = spec?.evidence ?? type?.evidence ?? [];
  return {
    taskTypeKey: key,
    typeName: type?.name ?? '',
    groupKey: group,
    reviewLevel: spec?.reviewLevel ?? type?.reviewLevel ?? null,
    evidenceActions: evidence.map((e) => ({
      kind: e.kind,
      label: e.label,
      iconName: ICON[e.kind],
      optional: e.optional || undefined,
    })),
  };
}

const RANGE: Partial<Record<EvidenceKind, [number, number]>> = {
  kg: [0, 20000],
  temp: [30, 45],
  num: [0, 100000],
};

/** What the worker typed as the value the server takes for that kind, or null when it does not fit. */
export function parseEvidence(kind: EvidenceKind, input: string | boolean): EvidenceValue | null {
  if (kind === 'ok') return input === true ? true : null;
  if (kind === 'trough') return input === 'LEFT' || input === 'EMPTY' ? input : null;
  const text = String(input).trim();
  if (!text) return null;
  if (kind === 'tag') {
    const tags = text.split(/[\s,;]+/).filter(Boolean);
    return tags.length ? tags : null;
  }
  if (kind === 'doc') return text.slice(0, 500);
  const range = RANGE[kind];
  if (!range) return null;
  const n = Number(text.replace(',', '.'));
  return Number.isFinite(n) && n >= range[0] && n <= range[1] ? n : null;
}

/**
 * How far the evidence is: required items in (turned in before or typed now) of all required, and whether the
 * typed ones are all there (photos and videos do not hold the work back until upload exists).
 */
export function evidenceProgress(
  spec: TaskSpec,
  typed: Record<number, EvidenceValue | null | undefined>,
) {
  let done = 0;
  let total = 0;
  let typedMissing = 0;
  spec.evidence.forEach((e, i) => {
    if (e.optional) return;
    total += 1;
    const has = typed[i] != null || spec.submitted.some((s) => s.index === i);
    if (has) done += 1;
    else if (TYPED.has(e.kind)) typedMissing += 1;
  });
  return { done, total, ready: typedMissing === 0, typedMissing };
}
