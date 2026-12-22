/**
 * Pure clarification classification and quick-answer formatting helpers for the farm assistant.
 * Kept free of UI/i18n macro imports so Node's built-in test runner can verify every rule directly.
 */

const pad = (n: number) => String(n).padStart(2, '0');

/** What a clarification asks for, so quick answers can be offered under it. */
export type Missing = 'busyUntil' | 'datetime' | 'date' | 'time' | 'minutes' | null;
export type ShortAnswerField =
  | 'time'
  | 'datetime'
  | 'minutes'
  | 'feedingFrequency'
  | 'workDate'
  | 'workEdit'
  | 'deadline'
  | 'assignee'
  | 'reschedule'
  | 'finish';

/** Recognize the Core prompts that allow a constrained reply from the Ask composer. */
export const shortAnswerFieldOf = (text: string): ShortAnswerField | null => {
  const prompt = text
    .trim()
    .normalize('NFC')
    .split(/ (?:Vẫn chưa đúng ý\?|Still not right\?)/u)[0];
  if (/^(?:Bạn muốn sửa thông tin nào|Which details should I change)\?/u.test(prompt))
    return 'workEdit';
  if (
    /^(?:Bạn muốn đặt hạn hoàn thành|What deadline do you want|Bạn muốn tính từ lúc bắt đầu|Should I count from the start|Hạn hoàn thành không thể|The deadline cannot be|Bạn cho biết cả ngày và giờ của hạn|Please give the full date and time for the deadline)/u.test(
      prompt,
    )
  )
    return 'deadline';
  if (
    /^(?:Bạn muốn giao việc này cho ai|Có nhiều người trùng tên|Who should do this task|More than one person matches)/u.test(
      prompt,
    )
  )
    return 'assignee';
  if (
    /^(?:Mình chưa xác định được giờ bắt đầu|Các mốc giờ chưa khớp|Giờ bắt đầu đã qua|I couldn[’']t determine the start time|The times conflict|The start time has passed)/u.test(
      prompt,
    )
  )
    return 'reschedule';
  switch (prompt) {
    case 'Bạn muốn bắt đầu công việc lúc mấy giờ?':
    case 'What time should this task start?':
      return 'time';
    case 'Bạn dự kiến làm xong lúc nào? Bạn cũng có thể cho biết công việc mất bao nhiêu phút.':
    case 'When should the work finish? You can also give a duration in minutes.':
      return 'finish';
    case 'Bạn muốn lên lịch chăm sóc vào ngày nào?':
    case 'On which date should this care task take place?':
    case 'Bạn muốn giao việc này vào ngày nào?':
    case 'On which date should this task take place?':
      return 'workDate';
    case 'Vui lòng cho biết thời lượng thực hiện, từ 1 đến 1440 phút.':
    case 'Please provide a duration between 1 and 1440 minutes.':
      return 'minutes';
    case 'Vui lòng cho biết giờ bắt đầu tiêm phòng cụ thể.':
    case 'Please provide the exact vaccination start time.':
      return 'time';
    case 'Vui lòng cho biết ngày, năm và giờ cụ thể.':
    case 'Please provide the exact date, year and time.':
      return 'datetime';
    case 'Bạn muốn cho ăn một lần hay hằng ngày? Nếu hằng ngày, vui lòng cho biết ngày kết thúc.':
    case 'Is this feeding one time or every day? If every day, please include the end date.':
      return 'feedingFrequency';
    default:
      return null;
  }
};

// Canonical request phrases understood by Core, independent of UI locale.
// eslint-disable-next-line lingui/no-unlocalized-strings -- request text parsed by Core
export const FEED_ONCE = 'một lần';
// eslint-disable-next-line lingui/no-unlocalized-strings -- request text parsed by Core
const FEED_DAILY = 'hằng ngày';

const isCalendarDate = (iso: string): boolean => {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(iso)) return false;
  const date = new Date(`${iso}T00:00:00Z`);
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === iso;
};

export const feedingDailyAnswer = (iso: string): string | null => {
  if (!isCalendarDate(iso)) return null;
  // eslint-disable-next-line lingui/no-unlocalized-strings -- request text parsed by Core
  return `${FEED_DAILY} đến ngày ${iso}`;
};

const EXACT_DATE = String.raw`(?:(?<iso>\d{4}-\d{2}-\d{2})|(?<day>\d{1,2})/(?<month>\d{1,2})(?:/(?<year>\d{4}))?)`;
const EXACT_CLOCK = String.raw`(?:[01]?\d|2[0-3])(?::[0-5]\d(?::[0-5]\d)?|h[0-5]\d)(?:\s*(?:[ap]\.?m\.?|sáng|trưa|chiều|tối|đêm))?`;
const REPLY_END = String.raw`(?:\s+nhé)?\s*[.!]?$`;
const DATE_THEN_TIME = new RegExp(
  String.raw`^(?:(?:ngày|on)\s+)?${EXACT_DATE}(?:(?<=\d{4}-\d{2}-\d{2})T|(?:\s*,\s*|\s+)(?:(?:lúc|at)\s+)?)${EXACT_CLOCK}${REPLY_END}`,
  'iu',
);
const TIME_THEN_DATE = new RegExp(
  String.raw`^(?:(?:lúc|at)\s+)?${EXACT_CLOCK}\s+(?:ngày|on)\s+${EXACT_DATE}${REPLY_END}`,
  'iu',
);

const CALENDAR_REPLY = new RegExp(String.raw`^(?:(?:ngày|on)\s+)?${EXACT_DATE}[.!]?$`, 'iu');

const validCalendarGroups = (groups?: Record<string, string>): boolean => {
  if (!groups) return false;
  const { iso, day, month, year } = groups;
  // Only validate day/month here. Core owns the year and the business clock.
  return isCalendarDate(
    iso ?? `${year ?? '2000'}-${month.padStart(2, '0')}-${day.padStart(2, '0')}`,
  );
};

export const isShortCalendarReply = (input: string): boolean =>
  validCalendarGroups(CALENDAR_REPLY.exec(input)?.groups);

/** Recognize a bounded calendar answer without rewriting the user's chat history. */
export const shortDateTimeAnswer = (input: string): string | null => {
  const groups = (DATE_THEN_TIME.exec(input) ?? TIME_THEN_DATE.exec(input))?.groups;
  return validCalendarGroups(groups) ? input : null;
};

export const feedingFrequencyAnswer = (input: string): string | null => {
  if (
    /^(?:(?:chỉ|just)\s+)?(?:một\s+lần|1\s+lần|once|one\s+time)(?:\s+(?:thôi|nhé))*\s*[.!]?$/iu.test(
      input,
    )
  ) {
    return FEED_ONCE;
  }
  const daily =
    /^(?:h[ằà]ng\s+ngày|mỗi\s+ngày|daily|every\s+day)(?:\s*,?\s*(?:đến(?:\s+hết)?(?:\s+ngày)?|until)\s+(?:(\d{4}-\d{2}-\d{2})|(\d{1,2})\/(\d{1,2})\/(\d{4})))?(?:\s+nhé)?\s*[.!]?$/iu.exec(
      input,
    );
  if (!daily) return null;
  const [, iso, day, month, year] = daily;
  if (iso) return feedingDailyAnswer(iso);
  return year
    ? feedingDailyAnswer(`${year}-${month.padStart(2, '0')}-${day.padStart(2, '0')}`)
    : FEED_DAILY;
};

export const missingOf = (text: string): Missing => {
  const field = shortAnswerFieldOf(text);
  if (field === 'workDate') return 'date';
  if (field === 'finish') return 'minutes';
  if (
    field === 'workEdit' ||
    field === 'deadline' ||
    field === 'assignee' ||
    field === 'reschedule'
  )
    return null;
  const t = text.toLowerCase();
  // Asking to re-check or fill several fields at once: no single quick answer fits.
  if (
    /mã bò|cattle code|chưa đủ thông tin|not enough details|vui lòng xác nhận|please confirm|việc cần làm, giao cho ai/.test(
      t,
    ) ||
    (/(?:một lần|one[- ]time)/.test(t) && /(?:h[ằà]ng ngày|every day)/.test(t)) ||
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

/** UTC is a carrier for the explicit farm wall-clock time, not a conversion from the device's zone. */
export const parseStartDateTime = (request: string | undefined): Date | null => {
  if (!request) return null;
  const text = request.normalize('NFC');
  const starts = [
    ...text.matchAll(
      /(?<![\p{L}\p{N}_])(?:bắt\s+đầu|starts?(?:\s+at)?|starting)(?![\p{L}\p{N}_])/giu,
    ),
  ];
  if (starts.length !== 1) return null;
  const [start] = starts;
  if (
    /(?<![\p{L}\p{N}_])(?:không(?:\s+phải)?|đừng|not|never)\s+$/iu.test(text.slice(0, start.index))
  )
    return null;
  const rest = text.slice(start.index + start[0].length);
  const stamp = rest.match(
    /^\s*[:=]?\s*(?:(?:ngày|on)\s+)?(?:(\d{4})-(\d{2})-(\d{2})|(\d{1,2})\/(\d{1,2})\/(\d{4}))(?:T|\s+(?:(?:lúc|at)\s+)?)([01]?\d|2[0-3])[:h]([0-5]\d)(?=$|[\s,;.!])/iu,
  );
  if (
    !stamp ||
    /^\s*,?\s*(?:[+-]\s*\d|(?:z|utc|gmt|hoặc|hay|or)(?![\p{L}\p{N}_]))/iu.test(
      rest.slice(stamp[0].length),
    )
  )
    return null;
  const [, isoYear, isoMonth, isoDay, vnDay, vnMonth, vnYear, hour, minute] = stamp;
  const local = `${isoYear ?? vnYear}-${(isoMonth ?? vnMonth).padStart(2, '0')}-${(isoDay ?? vnDay).padStart(2, '0')}T${hour.padStart(2, '0')}:${minute}`;
  const date = new Date(`${local}:00Z`);
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 16) === local ? date : null;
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
