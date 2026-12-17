import { t } from '@lingui/core/macro';
import type { Evidence, ReviewItem } from '@/api/tenant/taskAcceptance';
import { troughLabel } from '@/modules/tenant/tasks/taskLabels';

const pad = (n: number) => String(n).padStart(2, '0');
const num = (v: number) => v.toLocaleString('vi-VN', { maximumFractionDigits: 2 });

/** "07:24" from a local "2026-11-03T07:24:00". */
export const clockOf = (local?: string | null) => (local ? local.slice(11, 16) : '—');

/** "07:24 · 03/11" when it is not today. */
export const whenOf = (local: string | null | undefined, today: string) =>
  !local
    ? '—'
    : local.slice(0, 10) === today
      ? clockOf(local)
      : `${clockOf(local)} · ${local.slice(8, 10)}/${local.slice(5, 7)}`;

/** Minutes between two local date-times. */
const minutesBetween = (from: string, to: string) =>
  Math.round((new Date(to).getTime() - new Date(from).getTime()) / 60_000);

/** "45 phút", "3 giờ", "2 ngày". */
export const span = (minutes: number) =>
  minutes < 60
    ? t`${{ minutes: Math.max(1, minutes) }} phút`
    : minutes < 1440
      ? t`${{ hours: Math.floor(minutes / 60) }} giờ`
      : t`${{ days: Math.floor(minutes / 1440) }} ngày`;

/** How long a hand-in has waited for the owner, and whether that is long. */
export const waited = (item: ReviewItem, nowLocal: string) => {
  const at = item.spec.review.handedInAt;
  if (!at) return { text: '—', tone: 'text-ink-muted' };
  const m = minutesBetween(at, nowLocal);
  return {
    text: span(m),
    tone:
      m >= 240
        ? 'text-danger font-bold'
        : m >= 120
          ? 'text-[#b45309] font-bold dark:text-[#fbbf24]'
          : 'text-ink',
  };
};

/** "Sớm 36 phút so với hạn 08:00", "Trễ 15 phút so với hạn 08:00" or "Không đặt hạn". */
/**
 * When the work was done: the worker's press of Nộp (the phone's time, corrected by the server), which differs from
 * handedInAt (when the server got it) when the phone had no signal. Older hand-ins have only handedInAt.
 */
export const doneOf = (review: ReviewItem['spec']['review']) =>
  review.doneAt ?? review.handedInAt ?? null;

/** "4 giờ 5" when the hand-in reached the server more than 15 minutes after it was done (no signal); else null. */
export const sentLater = (review: ReviewItem['spec']['review']) => {
  const done = review.doneAt;
  const received = review.handedInAt;
  if (!done || !received) return null;
  const m = minutesBetween(done, received);
  return m > 15 ? span(m) : null;
};

/** How the hand-in stood against the deadline, for the "Nộp" row: "Trễ 10 giờ" / "Sớm 59 phút"; null without one. */
export const punctuality = (item: ReviewItem) => {
  const at = doneOf(item.spec.review);
  if (!at || !item.dueAt) return null;
  const m = minutesBetween(item.dueAt, at);
  if (m <= 0) return { text: t`Sớm ${{ overdue: span(-m || 1) }}`, late: false };
  return { text: t`Trễ ${{ remaining: span(m) }}`, late: true };
};

/** A turned-in value as the owner reads it: "16,5 kg", "38,6 · 39,8 °C", "A-01, A-02", "Đã xác nhận". */
/** The server's checks at hand-in, as the owner reads them. */
export const CHECK_LABEL: Record<string, string> = {
  get RATION() {
    return t`Định mức`;
  },
  get PHOTO_REUSE() {
    return t`Ảnh`;
  },
  get RECEIPT() {
    return t`Số nhận`;
  },
  get RANDOM() {
    return t`Kiểm ngẫu nhiên`;
  },
  get TIMING() {
    return t`Giờ làm`;
  },
  get SICK() {
    return t`Dấu hiệu bệnh`;
  },
  get WATCH() {
    return t`Cần theo dõi`;
  },
  get MISSING() {
    return t`Không thấy`;
  },
};

export const valueText = (e: Evidence, value: unknown) => {
  const list = Array.isArray(value) ? value : [value];
  switch (e.kind) {
    case 'kg':
      return `${list.map((v) => num(Number(v))).join(' · ')} kg`;
    case 'temp':
      return `${list.map((v) => num(Number(v))).join(' · ')} °C`;
    case 'num':
      return list.map((v) => num(Number(v))).join(' · ');
    case 'tag':
      return list.join(', ');
    case 'ok':
      return t`Đã xác nhận`;
    case 'trough':
      return troughLabel(value);
    case 'cam':
      // A photo step's value is the ids of the photos bound to it.
      return t`${{ count: list.length }} ảnh`;
    default:
      return `“${String(value)}”`;
  }
};

/** Today and now as local strings, from a fetch time (so render stays pure). */
/** A UTC instant as the local business date-time string the other helpers read ("2026-11-10T14:05:00"). */
export const localOf = (iso: string | null | undefined) => {
  if (!iso) return null;
  const d = new Date(iso);
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:00`;
};

export const localNow = (ms: number) => {
  const d = new Date(ms || 0);
  const day = `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
  return { today: day, now: `${day}T${pad(d.getHours())}:${pad(d.getMinutes())}:00` };
};
