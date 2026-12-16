import { translate } from '@smartcattle/i18n';
// What a worker can start from the + button. "now": recorded at once (the owner is told); "review": done on their own,
// then sent with proof for the owner to accept (it becomes their own task); "ask": a field request the owner approves
// first (supplies). Moving, selling and medicating cattle stay the owner's call.

export type Target = 'cow' | 'barn';
export type Tier = 'now' | 'review' | 'ask';

export type ActionKey =
  'readings' | 'bath' | 'hoof' | 'clean' | 'water' | 'sanit' | 'other' | 'supply' | 'broken';

export interface Action {
  key: ActionKey;
  tier: Tier;
  title: string;
  sub: string;
  /** Extra words to find it by. */
  words: string;
  /** The task type a "review" action reports (shared taxonomy, GET /task-types). */
  taskType?: string;
}

const ALL: (Action & { for: Target })[] = [
  // A cow's health has one way in: temperature, weight, the skin scan and signs in one form, sent to the owner.
  // It also takes what was seen without measuring (the signs), so there is no separate report or exam here; moving or
  // isolating a cow is the owner's call, or follows from readings that are not right.
  {
    key: 'readings',
    for: 'cow',
    tier: 'review',
    get title() {
      return translate(/*i18n*/ { id: 'field.actions.readings', message: 'Cập nhật thông số' });
    },
    get sub() {
      return translate(
        /*i18n*/ { id: 'field.actions.measurements', message: 'Nhiệt, cân, quét da AI' },
      );
    },
    words: 'nhiet do can nang kg quet chup anh da lsd',
  },
  {
    key: 'broken',
    for: 'barn',
    tier: 'now',
    get title() {
      return translate(/*i18n*/ { id: 'field.actions.broken', message: 'Báo hỏng chuồng' });
    },
    get sub() {
      return translate(/*i18n*/ { id: 'field.actions.ticket', message: 'Gửi vé hỗ trợ kèm ảnh' });
    },
    words: 'sua hu hong dien',
  },
  {
    key: 'bath',
    for: 'cow',
    tier: 'review',
    get title() {
      return translate(/*i18n*/ { id: 'field.actions.bath', message: 'Đã tắm bò' });
    },
    get sub() {
      return translate(/*i18n*/ { id: 'field.actions.proof', message: 'Gửi ảnh để duyệt' });
    },
    words: 'tam chai',
    taskType: 'bath',
  },
  {
    key: 'hoof',
    for: 'cow',
    tier: 'review',
    get title() {
      return translate(/*i18n*/ { id: 'field.actions.hoof', message: 'Đã cắt móng' });
    },
    get sub() {
      return translate(/*i18n*/ { id: 'field.actions.proof', message: 'Gửi ảnh để duyệt' });
    },
    words: 'cat mong',
    taskType: 'hoof',
  },
  // Looking over or measuring a whole lot (Kiểm tra đàn, Cập nhật thông số) is work the owner's plan hands out, never started here.
  {
    key: 'clean',
    for: 'barn',
    tier: 'review',
    get title() {
      return translate(/*i18n*/ { id: 'field.actions.clean', message: 'Đã dọn chuồng' });
    },
    get sub() {
      return translate(
        /*i18n*/ { id: 'field.actions.floor', message: 'Ảnh nền chuồng trước, sau' },
      );
    },
    words: 'don phan ve sinh',
    taskType: 'clean',
  },
  {
    key: 'water',
    for: 'barn',
    tier: 'review',
    get title() {
      return translate(/*i18n*/ { id: 'field.actions.water', message: 'Đã thay nước máng' });
    },
    get sub() {
      return translate(
        /*i18n*/ { id: 'field.actions.trough', message: 'Ảnh máng trước, sau khi châm' },
      );
    },
    words: 'nuoc mang uong',
    taskType: 'water',
  },
  {
    key: 'sanit',
    for: 'barn',
    tier: 'review',
    get title() {
      return translate(/*i18n*/ { id: 'field.actions.disinfect', message: 'Đã khử trùng' });
    },
    get sub() {
      return translate(/*i18n*/ { id: 'field.actions.spray', message: 'Ảnh trước, sau khi phun' });
    },
    words: 'khu trung sat trung phun',
    taskType: 'sanit',
  },
  {
    key: 'other',
    for: 'barn',
    tier: 'review',
    get title() {
      return translate(/*i18n*/ { id: 'field.actions.other', message: 'Việc khác đã làm' });
    },
    get sub() {
      return translate(/*i18n*/ { id: 'field.actions.log', message: 'Ghi việc, kèm ảnh' });
    },
    words: 'khac',
    taskType: 'other',
  },
  {
    key: 'supply',
    for: 'barn',
    tier: 'ask',
    get title() {
      return translate(/*i18n*/ { id: 'field.actions.supply', message: 'Xin vật tư' });
    },
    get sub() {
      return translate(/*i18n*/ { id: 'field.actions.materials', message: 'Cám, thuốc, dụng cụ' });
    },
    words: 'thuc an cam thuoc het',
  },
];

// These task titles become shared farm records, not localized picker labels.
const REPORT_TITLES = new Map([
  ['bath', 'Tắm bò'],
  ['hoof', 'Cắt móng'],
  ['clean', 'Dọn chuồng'],
  ['water', 'Thay nước máng'],
  ['sanit', 'Khử trùng'],
]);

export function reportTitle(taskType: string) {
  return REPORT_TITLES.get(taskType);
}

export function actionsFor(target: Target): Action[] {
  return ALL.filter((a) => a.for === target).map(({ for: _target, ...a }) => a);
}

const plain = (s: string) =>
  s.normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/đ/g, 'd').replace(/Đ/g, 'D').toLowerCase();

export function findActions(list: Action[], query: string): Action[] {
  const q = plain(query.trim());
  if (!q) return list;
  return list.filter((a) => plain(`${a.title} ${a.sub} ${a.words}`).includes(q));
}
