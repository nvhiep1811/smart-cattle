import type { EvidenceKind, EvidenceValue } from '../../../api/acceptance.api';

// What a task's steps hold, one line each (design: App hiện trường · Nộp việc — Xem lại, Đã nộp, Chờ mạng): a value, or
// the step's photos as one pile. The same lines on every screen that shows them, so they always read the same.

export interface SummaryLine {
  /** The step's index in the task's evidence (where Xem lại takes the worker back to). */
  index: number;
  label: string;
  /** A value line… */
  value?: string;
  tone?: 'ink' | 'muted' | 'warning';
  /** …or a photo line: the photos on this phone (newest last), and how many there are in all. */
  uris?: string[];
  /** Download paths of photos stored on the server for this step (oldest first, newest last). */
  serverPaths?: string[];
  count?: number;
  /** Photos still to be sent. */
  pending?: number;
}

interface SpecLike {
  taskType: string;
  evidence: readonly { kind: EvidenceKind; label: string; optional: boolean }[];
  submitted: readonly { index: number; value: EvidenceValue }[];
  rationBags?: number | null;
}

type LocalPhoto = { uri: string; state: 'sending' | 'sent' | 'failed' };
export type ServerPhotoRef = { id: string; downloadPath: string };

const comma = (n: number) => String(n).replace('.', ',');

/** A feeding's lines by their kind and order: the trough first (its state, then its photo), the bags, their photos. */
const FEED_LABEL = (kind: EvidenceKind, nth: number) =>
  kind === 'trough' ? 'Máng' : kind === 'num' ? 'Số bao lấy' : nth === 0 ? 'Ảnh máng' : 'Ảnh bao';

const valueOf = (
  kind: EvidenceKind,
  label: string,
  value: EvidenceValue | undefined,
): string | undefined => {
  if (value == null) return undefined;
  if (kind === 'trough') {
    // Máng nước says water; a feeding's trough says food.
    const what = /nước/i.test(label) ? 'nước' : 'thức ăn';
    return `${value === 'LEFT' ? 'Còn' : 'Hết'} ${what}`;
  }
  if (kind === 'ok') return value ? 'Đã làm' : 'Chưa';
  if (kind === 'num' && /bao/i.test(label)) return `${comma(Number(value))} bao`;
  if (kind === 'kg') return `${comma(Number(value))} kg`;
  if (kind === 'temp') return `${comma(Number(value))} °C`;
  if (kind === 'tag') return Array.isArray(value) ? `${value.length} thẻ` : String(value);
  if (Array.isArray(value)) return value.join(', ');
  return String(value);
};

/** One line a step, in the order they read best; steps not done say "—". */
export function stepSummary(
  spec: SpecLike,
  photos: Readonly<Record<number, readonly LocalPhoto[]>> = {},
  serverFiles?: ReadonlyMap<number, readonly ServerPhotoRef[]>,
): SummaryLine[] {
  const sent = new Map(spec.submitted.map((s) => [s.index, s.value] as const));
  const pathById = new Map<string, string>();
  if (serverFiles) {
    for (const files of serverFiles.values()) {
      for (const f of files) pathById.set(f.id, f.downloadPath);
    }
  }
  const feed = spec.taskType === 'feed';
  let cams = 0;
  const lines = spec.evidence.map((e, index): SummaryLine => {
    const nth = e.kind === 'cam' ? cams++ : 0;
    const label = feed ? FEED_LABEL(e.kind, nth) : e.label;
    if (e.kind === 'cam' || e.kind === 'vid') {
      const here = photos[index] ?? [];
      const raw = sent.get(index);
      const onServer = Array.isArray(raw) ? raw.length : 0;
      let serverPaths: string[] = [];
      if (Array.isArray(raw) && raw.length > 0 && serverFiles) {
        const matched = raw
          .map((item) => (typeof item === 'string' ? pathById.get(item) : undefined))
          .filter((p): p is string => !!p);
        serverPaths =
          matched.length > 0
            ? matched
            : (serverFiles.get(index) ?? []).map((f) => f.downloadPath);
      }
      return {
        index,
        label,
        uris: here.map((p) => p.uri),
        serverPaths,
        count: Math.max(onServer, here.length, serverPaths.length),
        pending: here.filter((p) => p.state !== 'sent').length,
      };
    }
    const value = valueOf(e.kind, e.label, sent.get(index));
    const off =
      feed &&
      e.kind === 'num' &&
      spec.rationBags != null &&
      value != null &&
      Number(sent.get(index)) !== spec.rationBags;
    return {
      index,
      label,
      value: value ?? '—',
      tone: value == null ? 'muted' : off ? 'warning' : 'ink',
    };
  });
  if (!feed) return lines;
  // A feeding reads trough, its photo, bags, their photos (the trough's photo is taken first, but reads second).
  const by = (kind: EvidenceKind, nth = 0) =>
    lines.filter((l) => spec.evidence[l.index].kind === kind)[nth];
  return [by('trough'), by('cam', 0), by('num'), by('cam', 1)].filter((l): l is SummaryLine => !!l);
}
