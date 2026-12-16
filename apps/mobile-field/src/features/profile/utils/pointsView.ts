import { shortDate } from '../../../i18n/fieldDate.ts';

/**
 * Pure presentation helpers for worker monthly points (mobile Profile + Points Detail screen).
 * Supports both Vietnamese ('vi') and English ('en') cleanly with zero Expo/RN dependencies.
 */

export type PointFilter = 'all' | 'minus' | 'plus';
export type PointsLocale = 'vi' | 'en';

export interface RawPointLine {
  id: string;
  kind: string;
  points: number;
  reason: string;
  workTaskId: string;
  taskTitle: string;
  cattleCode: string | null;
  day: string;
  at: string;
  reversesId?: string | null;
  dueAt?: string | null;
  handedInAt?: string | null;
  taskStatus?: string | null;
  taskDescription?: string | null;
}

export interface PointsSummary {
  total: number;
  earned: number;
  deducted: number;
  /** Number of overdue charges (`LATE_NORMAL` / `LATE_URGENT`) not reversed by an excuse. */
  overdueCount: number;
  /** IDs of point lines that have been undone by a subsequent reversal line. */
  reversedIds: Set<string>;
}

export interface DescribedPointLine {
  id: string;
  workTaskId: string;
  kind: string;
  points: number;
  dayLabel: string;
  /** Clean task name without trailing barn suffix (e.g. "Cho ăn sáng"). */
  title: string;
  /** Barn or ear tag context (e.g. "Chuồng A" or "Bò BL-009"), or null if none. */
  context: string | null;
  /** User-friendly explanation of why points were deducted or awarded. */
  explanation: string;
  /** True when a later `LATE_EXCUSED` / `HELD_REVERSED` line reversed this charge. */
  reversed: boolean;
  isLate: boolean;
  isReversal: boolean;
}

export function monthPointsView(
  data: { total: number } | null | undefined,
  failed: boolean,
  fetchStatus: 'fetching' | 'paused' | 'idle',
) {
  if (data != null) {
    return { status: failed || fetchStatus === 'paused' ? 'cached' : 'ready', total: data.total } as const;
  }
  if (fetchStatus === 'paused') return { status: 'offline', total: null } as const;
  if (fetchStatus === 'fetching') return { status: 'loading', total: null } as const;
  return { status: 'unavailable', total: null } as const;
}

const LATE_KINDS = new Set(['LATE_NORMAL', 'LATE_URGENT']);
const REVERSAL_KINDS = new Set(['LATE_EXCUSED', 'HELD_REVERSED']);

const EN_MONTHS = [
  'January',
  'February',
  'March',
  'April',
  'May',
  'June',
  'July',
  'August',
  'September',
  'October',
  'November',
  'December',
];

function parseLocalIsoMs(iso?: string | null): number | null {
  if (!iso) return null;
  const m = /^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})(?::(\d{2}))?/.exec(iso);
  if (!m) return null;
  return Date.UTC(
    Number(m[1]),
    Number(m[2]) - 1,
    Number(m[3]),
    Number(m[4]),
    Number(m[5]),
    Number(m[6] ?? 0),
  );
}

function hhmmOf(iso?: string | null): string | null {
  if (!iso) return null;
  const m = /[T ](\d{2}:\d{2})/.exec(iso);
  return m ? m[1] : null;
}

export function formatDayShort(day: string, locale: PointsLocale = 'vi'): string {
  if (day.length < 10) return day;
  return shortDate(day.slice(8, 10), day.slice(5, 7), locale);
}

/** Human-readable lateness duration in VI or EN (e.g. "trễ 42 phút" / "42 min late"). */
export function formatDelayMinutes(
  totalMinutes: number,
  locale: PointsLocale = 'vi',
): string | null {
  const mins = Math.floor(totalMinutes);
  if (mins <= 0) return null;
  const days = Math.floor(mins / (24 * 60));
  const hours = Math.floor((mins % (24 * 60)) / 60);
  const rem = mins % 60;
  if (locale === 'en') {
    if (days > 0) return hours > 0 ? `${days}d ${hours}h late` : `${days}d late`;
    if (hours > 0) return rem > 0 ? `${hours}h ${rem}m late` : `${hours}h late`;
    return `${rem} min late`;
  }
  if (days > 0) {
    return hours > 0 ? `trễ ${days} ngày ${hours} giờ` : `trễ ${days} ngày`;
  }
  if (hours > 0) {
    return rem > 0 ? `trễ ${hours} giờ ${rem} phút` : `trễ ${hours} giờ`;
  }
  return `trễ ${rem} phút`;
}

function splitTitleAndContext(
  line: RawPointLine,
  locale: PointsLocale,
): { title: string; context: string | null } {
  const raw = (line.taskTitle || line.reason || (locale === 'en' ? 'Task' : 'Công việc')).trim();
  const parts = raw
    .split(' · ')
    .map((s) => s.trim())
    .filter(Boolean);
  const title = parts[0] || raw;
  const titleRest = parts.length > 1 ? parts.slice(1).join(' · ') : null;
  const cowPrefix = locale === 'en' ? 'Cow' : 'Bò';

  if (line.cattleCode) {
    return {
      title,
      context:
        titleRest && !titleRest.includes(line.cattleCode)
          ? `${cowPrefix} ${line.cattleCode} · ${titleRest}`
          : `${cowPrefix} ${line.cattleCode}`,
    };
  }
  if (titleRest) return { title, context: titleRest };

  const barnMatch = line.taskDescription
    ? /Chuồng\s+[A-Za-z0-9-]+/i.exec(line.taskDescription)
    : null;
  if (barnMatch) return { title, context: barnMatch[0] };
  return { title, context: null };
}

export function summarizePoints(lines: readonly RawPointLine[]): PointsSummary {
  const reversedIds = new Set<string>();
  for (const line of lines) {
    if (line.reversesId) reversedIds.add(line.reversesId);
  }
  let total = 0;
  let earned = 0;
  let deducted = 0;
  let overdueCount = 0;
  for (const line of lines) {
    total += line.points;
    if (line.points > 0) earned += line.points;
    else if (line.points < 0) deducted += line.points;
    if (LATE_KINDS.has(line.kind) && !reversedIds.has(line.id)) {
      overdueCount += 1;
    }
  }
  return { total, earned, deducted, overdueCount, reversedIds };
}

export function describePointLine(
  line: RawPointLine,
  reversedIds: ReadonlySet<string>,
  locale: PointsLocale = 'vi',
): DescribedPointLine {
  const { title, context } = splitTitleAndContext(line, locale);
  const dayLabel = formatDayShort(line.day, locale);
  const reversed = reversedIds.has(line.id);
  const isLate = LATE_KINDS.has(line.kind);
  const isReversal = REVERSAL_KINDS.has(line.kind);
  const en = locale === 'en';

  let explanation = line.reason;
  if (isLate) {
    const dueClock = hhmmOf(line.dueAt);
    const handedClock = hhmmOf(line.handedInAt);
    const dueMs = parseLocalIsoMs(line.dueAt);
    const handedMs = parseLocalIsoMs(line.handedInAt);
    const delay =
      dueMs != null && handedMs != null && handedMs > dueMs
        ? formatDelayMinutes((handedMs - dueMs) / 60_000, locale)
        : null;
    const isUrgent = line.kind === 'LATE_URGENT';

    if (handedClock) {
      if (en) {
        const prefix = isUrgent ? 'Urgent task submitted late' : 'Submitted late';
        const detail = dueClock
          ? `Due ${dueClock}, submitted at ${handedClock}${delay ? ` (${delay})` : ''}`
          : `Submitted at ${handedClock}`;
        explanation = `${prefix} · ${detail}`;
      } else {
        const prefix = isUrgent ? 'Việc khẩn nộp sau hạn' : 'Nộp sau hạn';
        const detail = dueClock
          ? `Hạn ${dueClock}, nộp lúc ${handedClock}${delay ? ` (${delay})` : ''}`
          : `Nộp lúc ${handedClock}`;
        explanation = `${prefix} · ${detail}`;
      }
    } else if (en) {
      const prefix = isUrgent ? 'Overdue urgent task' : 'Overdue task';
      explanation = dueClock
        ? `${prefix} · Due ${dueClock} on ${dayLabel} · Not submitted`
        : `${prefix} · Not submitted on time`;
    } else {
      const prefix = isUrgent ? 'Việc khẩn quá hạn' : 'Việc quá hạn';
      explanation = dueClock
        ? `${prefix} · Hạn ${dueClock} ngày ${dayLabel} · Chưa nộp`
        : `${prefix} · Chưa nộp đúng hạn`;
    }
  } else if (line.kind === 'LATE_EXCUSED') {
    const cleanReason = line.reason.replace(/^Miễn tính trễ:\s*/i, '').trim();
    explanation = en
      ? cleanReason
        ? `Late penalty refunded · ${cleanReason}`
        : 'Late penalty refunded'
      : cleanReason
        ? `Hoàn điểm trễ hạn · ${cleanReason}`
        : 'Hoàn điểm trễ hạn';
  } else if (line.kind === 'HELD_WRONG') {
    explanation = en
      ? 'Did not send an urgent alert for abnormal signs — owner disagreed'
      : 'Không gửi báo khẩn khi bò có dấu hiệu bất thường — chủ trại không đồng ý';
  } else if (line.kind === 'HELD_REVERSED') {
    explanation = en
      ? 'Points refunded · Re-check confirmed the cow is healthy'
      : 'Hoàn điểm · Kết quả kiểm tra lại xác nhận bò khoẻ';
  } else if (line.kind === 'READINGS_OK') {
    explanation = en
      ? 'Owner approved readings update'
      : 'Chủ trại đã duyệt cập nhật thông số';
  } else if (line.kind === 'URGENT_CONFIRMED') {
    explanation = en
      ? 'Accurate urgent alert — confirmed by owner'
      : 'Báo khẩn chính xác — chủ trại đã xác nhận';
  } else if (line.kind === 'RECHECK_CONFIRMED') {
    explanation = en
      ? 'Re-check confirmed accurately'
      : 'Kiểm tra lại xác nhận chính xác';
  } else if (line.kind === 'OTHER_WORK_OK') {
    explanation = en
      ? 'Owner approved extra field work'
      : 'Chủ trại đã duyệt việc khác';
  }

  return {
    id: line.id,
    workTaskId: line.workTaskId,
    kind: line.kind,
    points: line.points,
    dayLabel,
    title,
    context,
    explanation,
    reversed,
    isLate,
    isReversal,
  };
}

export function filterPointLines<T extends { points: number }>(
  lines: readonly T[],
  filter: PointFilter,
): T[] {
  if (filter === 'minus') return lines.filter((l) => l.points < 0);
  if (filter === 'plus') return lines.filter((l) => l.points > 0);
  return [...lines];
}

/** Shifts a "YYYY-MM" string by `delta` months safely across year boundaries. */
export function shiftMonth(month: string, delta: number): string {
  const [yStr, mStr] = month.split('-');
  const d = new Date(Number(yStr), Number(mStr) - 1 + delta, 1);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
}

/** Formats "2026-12" -> "Tháng 12" (VI) or "December" (EN), adding year when outside current year. */
export function formatMonthLabel(
  month: string,
  locale: PointsLocale = 'vi',
  now = new Date(),
): string {
  const [yStr, mStr] = month.split('-');
  const y = Number(yStr);
  const m = Number(mStr);
  if (locale === 'en') {
    const name = EN_MONTHS[m - 1] ?? `Month ${m}`;
    return y === now.getFullYear() ? name : `${name} ${y}`;
  }
  return y === now.getFullYear() ? `Tháng ${m}` : `Tháng ${m}/${y}`;
}
