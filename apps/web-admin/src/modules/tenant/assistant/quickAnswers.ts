/**
 * Pure clarification classification and quick-answer formatting helpers for the farm assistant.
 * Kept free of UI/i18n macro imports so Node's built-in test runner can verify every rule directly.
 */

const pad = (n: number) => String(n).padStart(2, '0');

/** What a clarification asks for, so quick answers can be offered under it. */
export type Missing = 'busyUntil' | 'datetime' | 'date' | 'time' | 'minutes' | null;

export const missingOf = (text: string): Missing => {
  const t = text.toLowerCase();
  // Asking to re-check or fill several fields at once: no single quick answer fits.
  if (
    /mã bò|cattle code|chưa đủ thông tin|not enough details|vui lòng xác nhận|please confirm/.test(
      t,
    ) ||
    (/phút|thời lượng|duration|minutes/.test(t) && /ngày|date/.test(t))
  ) {
    return null;
  }
  if (/kết thúc dự kiến|planned end|busy\s*until/.test(t)) return 'busyUntil';
  if (/phút|thời lượng|duration|minutes/.test(t)) return 'minutes';
  if (/ngày|date/.test(t) && /giờ|time/.test(t)) return 'datetime';
  if (/ngày|date/.test(t)) return 'date';
  if (/giờ|time/.test(t)) return 'time';
  return null;
};

/** "ngày 12/10/2026" from an <input type=date> value. */
export const dateAnswer = (iso: string) =>
  // eslint-disable-next-line lingui/no-unlocalized-strings -- request text the server parses
  `ngày ${iso.slice(8, 10)}/${iso.slice(5, 7)}/${iso.slice(0, 4)}`;

/** "ngày 12/10/2026 lúc 08:30" from an <input type=datetime-local> value ("YYYY-MM-DDTHH:mm"). */
export const datetimeAnswer = (isoLocal: string) => {
  const [datePart, timePart] = isoLocal.split('T');
  if (!datePart || !timePart) return '';
  // eslint-disable-next-line lingui/no-unlocalized-strings -- request text the server parses
  return `${dateAnswer(datePart)} lúc ${timePart.slice(0, 5)}`;
};

/** "bận đến 2026-11-24 12:30" from an <input type=datetime-local> value ("YYYY-MM-DDTHH:mm"). */
export const busyUntilAnswer = (isoLocal: string) => {
  const [datePart, timePart] = isoLocal.split('T');
  if (!datePart || !timePart) return '';
  // eslint-disable-next-line lingui/no-unlocalized-strings -- request text the server parses
  return `bận đến ${datePart} ${timePart.slice(0, 5)}`;
};

/** Formats a local Date for <input type=datetime-local> ("YYYY-MM-DDTHH:mm"). */
export const toDateTimeLocal = (d: Date) =>
  `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;

/**
 * Extracts the earliest stated start date+time from the user's previous request so planned-finish quick
 * answers can offer grounded "+30 phút / +1 giờ / +2 giờ" chips anchored to the user's own start time.
 */
export const parseStartDateTime = (request: string | undefined): Date | null => {
  if (!request) return null;
  const isoDate = request.match(/(?<![0-9])(\d{4})-(\d{2})-(\d{2})(?![0-9])/);
  const vnDate = request.match(/(?<![0-9/])(\d{2})\/(\d{2})\/(\d{4})(?![0-9/])/);
  const dateMatch =
    isoDate && (!vnDate || (isoDate.index ?? 0) <= (vnDate.index ?? 0))
      ? { y: Number(isoDate[1]), m: Number(isoDate[2]), d: Number(isoDate[3]) }
      : vnDate
        ? { y: Number(vnDate[3]), m: Number(vnDate[2]), d: Number(vnDate[1]) }
        : null;
  if (!dateMatch) return null;
  const timeMatch = request.match(/(?<![0-9:-])([01]?\d|2[0-3]):([0-5]\d)(?![0-9:])/);
  if (!timeMatch) return null;
  const dt = new Date(
    dateMatch.y,
    dateMatch.m - 1,
    dateMatch.d,
    Number(timeMatch[1]),
    Number(timeMatch[2]),
  );
  return Number.isNaN(dt.getTime()) ? null : dt;
};

/**
 * The request completed by a quick answer, in the order the assistant reads it: "… cho SC-01 ngày 12/10/2026
 * lúc 08:30 trong 30 phút" (a date goes before "lúc", a clock before "trong"). Replaces any prior quick answer
 * of the same kind so clicking another option never stacks conflicting dates or times.
 */
export const withAnswer = (request: string, addition: string) => {
  /* eslint-disable lingui/no-unlocalized-strings -- the server's request phrasing, not display text */
  let base = request.trim();
  if (addition.startsWith('bận đến ')) {
    base = base.replace(/(?:,\s*)?\bbận đến\s+\d{4}-\d{2}-\d{2}[ T]\d{2}:\d{2}\b/giu, '').trim();
    return `${base}, ${addition}`;
  }
  if (/^ngày \d{2}\/\d{2}\/\d{4} lúc \d{2}:\d{2}$/.test(addition)) {
    base = base.replace(/\s*\bngày \d{2}\/\d{2}\/\d{4}(?:\s+lúc \d{2}:\d{2})?\b/giu, '').trim();
    const at = base.indexOf(' trong ');
    return at >= 0 ? `${base.slice(0, at)} ${addition}${base.slice(at)}` : `${base} ${addition}`;
  }
  if (addition.startsWith('ngày ')) {
    base = base.replace(/\s*\bngày \d{2}\/\d{2}\/\d{4}\b(?!\s+lúc\b)/giu, '').trim();
  } else if (addition.startsWith('lúc ')) {
    base = base.replace(/\s*\blúc \d{2}:\d{2}\b/giu, '').trim();
  } else if (addition.startsWith('trong ')) {
    base = base.replace(/\s*\btrong \d+\s*phút\b/giu, '').trim();
  }
  const before = addition.startsWith('ngày ')
    ? ' lúc '
    : addition.startsWith('lúc ')
      ? ' trong '
      : null;
  /* eslint-enable lingui/no-unlocalized-strings */
  const at = before ? base.indexOf(before) : -1;
  return at >= 0 ? `${base.slice(0, at)} ${addition}${base.slice(at)}` : `${base} ${addition}`;
};
