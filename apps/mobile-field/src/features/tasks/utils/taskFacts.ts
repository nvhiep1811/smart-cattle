import { i18n, translate } from '@smartcattle/i18n';
import { withoutCowList } from './checkRun.ts';
import { barnName } from './month.ts';

// The task's facts one a line (design: App hiện trường · Nộp việc, màn việc). A plan task's text is written by the server
// in one order — the barns, the lot (its name holds a " · " of its own: "Brahman lai · 20/11"), "5 con", then what the
// work takes and how much ("Cám hỗn hợp tăng trọng · 1 bao/con") — so each part gets its own labelled line here rather
// than one run of dots. Any other text (an owner's own task) stays whole, as a note.

export interface Fact {
  label: string;
  value: string;
}

/** What the work takes, by task type: its line's label, and the label of how much of it. */
const ITEM: Record<string, { prefix: string; item: string; amount: string }> = {
  feed: {
    prefix: 'Thức ăn',
    get item() {
      return translate(/*i18n*/ { id: 'field.taskFacts.feed', message: 'Thức ăn' });
    },
    get amount() {
      return translate(/*i18n*/ { id: 'field.taskFacts.ration', message: 'Định mức' });
    },
  },
  vacc: {
    prefix: 'Vắc-xin',
    get item() {
      return translate(/*i18n*/ { id: 'field.taskFacts.vaccine', message: 'Vắc-xin' });
    },
    get amount() {
      return translate(/*i18n*/ { id: 'field.taskFacts.dose', message: 'Liều' });
    },
  },
  deworm: {
    prefix: 'Thuốc',
    get item() {
      return translate(/*i18n*/ { id: 'field.taskFacts.medication', message: 'Thuốc' });
    },
    get amount() {
      return translate(/*i18n*/ { id: 'field.taskFacts.dose', message: 'Liều' });
    },
  },
  treat: {
    prefix: 'Thuốc',
    get item() {
      return translate(/*i18n*/ { id: 'field.taskFacts.medication', message: 'Thuốc' });
    },
    get amount() {
      return translate(/*i18n*/ { id: 'field.taskFacts.dose', message: 'Liều' });
    },
  },
};
const OTHER = {
  prefix: 'Vật tư',
  get item() {
    return translate(/*i18n*/ { id: 'field.taskFacts.supplies', message: 'Vật tư' });
  },
  get amount() {
    return translate(/*i18n*/ { id: 'field.taskFacts.amount', message: 'Lượng' });
  },
};

const HEADS = /^(\d+)\s*con$/i;

/** "Vắc-xin LMLM" under the label "Vắc-xin" → "LMLM". */
const lessLabel = (value: string, label: string) =>
  value.toLowerCase().startsWith(`${label.toLowerCase()} `)
    ? value.slice(label.length + 1).trim()
    : value;

/**
 * The place, then the task's facts as lines: Lô, Số con, what the work takes and how much; text that is not a plan
 * task's comes back whole as Ghi chú. Cows listed by their tags are left out (the work lists them itself).
 */
export function taskFacts(
  description: string | null | undefined,
  title: string | null | undefined,
  taskType: string | null | undefined,
  cowCodes: readonly string[] = [],
): { place: string; facts: Fact[] } {
  const parts = withoutCowList(description ?? '', cowCodes)
    .split(' · ')
    .map((x) => x.trim())
    .filter(Boolean);
  // The barns lead a plan task's text ("Chuồng A, Chuồng B"); else the barn named anywhere, else the farm.
  const lead = parts[0] && barnName(parts[0]) ? parts[0] : null;
  const place =
    lead ??
    barnName(description) ??
    barnName(title) ??
    translate(/*i18n*/ { id: 'field.taskFacts.farm', message: 'Tại trại' });
  const rest = parts.filter((x, i) => !(lead && i === 0) && x !== place && barnName(x) !== place);

  const at = rest.findIndex((x) => HEADS.test(x));
  if (at < 0)
    return {
      place,
      facts: rest.length
        ? [
            {
              label: translate(/*i18n*/ { id: 'field.taskFacts.note', message: 'Ghi chú' }),
              value: rest.join(' · '),
            },
          ]
        : [],
    };

  const kind = ITEM[taskType ?? ''] ?? OTHER;
  const facts: Fact[] = [];
  const lot = rest.slice(0, at).join(' · ');
  if (lot)
    facts.push({
      label: translate(/*i18n*/ { id: 'field.taskFacts.lot', message: 'Lô' }),
      value: lot,
    });
  facts.push({
    label: translate(/*i18n*/ { id: 'field.taskFacts.heads', message: 'Số con' }),
    value:
      i18n.locale === 'en' ? `${HEADS.exec(rest[at])![1]} head` : `${HEADS.exec(rest[at])![1]} con`,
  });
  const [item, amount, ...more] = rest.slice(at + 1);
  if (item) facts.push({ label: kind.item, value: lessLabel(item, kind.prefix) });
  if (amount) facts.push({ label: kind.amount, value: amount });
  if (more.length)
    facts.push({
      label: translate(/*i18n*/ { id: 'field.taskFacts.note', message: 'Ghi chú' }),
      value: more.join(' · '),
    });
  return { place, facts };
}
