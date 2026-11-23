// What a worker can start from the + button. "now": recorded at once (the owner is told); "review": done on their own,
// then sent with proof for the owner to accept (it becomes their own task); "ask": a field request the owner approves
// first (supplies). Moving, selling and medicating cattle stay the owner's call.

export type Target = 'cow' | 'barn';
export type Tier = 'now' | 'review' | 'ask';

export type ActionKey =
  | 'readings'
  | 'bath'
  | 'hoof'
  | 'clean'
  | 'water'
  | 'sanit'
  | 'repair'
  | 'other'
  | 'supply'
  | 'broken';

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
    title: 'Cập nhật thông số',
    sub: 'Nhiệt, cân, quét da AI',
    words: 'nhiet do can nang kg quet chup anh da lsd',
  },
  {
    key: 'broken',
    for: 'barn',
    tier: 'now',
    title: 'Báo hỏng chuồng',
    sub: 'Gửi vé hỗ trợ kèm ảnh',
    words: 'sua hu hong dien',
  },
  {
    key: 'bath',
    for: 'cow',
    tier: 'review',
    title: 'Đã tắm bò',
    sub: 'Gửi ảnh để duyệt',
    words: 'tam chai',
    taskType: 'bath',
  },
  {
    key: 'hoof',
    for: 'cow',
    tier: 'review',
    title: 'Đã cắt móng',
    sub: 'Gửi ảnh để duyệt',
    words: 'cat mong',
    taskType: 'hoof',
  },
  // Looking over or measuring a whole lot (Kiểm tra đàn, Cập nhật thông số) is work the owner's plan hands out, never started here.
  {
    key: 'clean',
    for: 'barn',
    tier: 'review',
    title: 'Đã dọn chuồng',
    sub: 'Ảnh nền chuồng',
    words: 'don phan ve sinh',
    taskType: 'clean',
  },
  {
    key: 'water',
    for: 'barn',
    tier: 'review',
    title: 'Đã thay nước máng',
    sub: 'Máng sạch, đủ nước',
    words: 'nuoc mang uong',
    taskType: 'water',
  },
  {
    key: 'sanit',
    for: 'barn',
    tier: 'review',
    title: 'Đã khử trùng',
    sub: 'Ảnh sau khi phun',
    words: 'khu trung sat trung phun',
    taskType: 'sanit',
  },
  {
    key: 'repair',
    for: 'barn',
    tier: 'review',
    title: 'Đã sửa chữa',
    sub: 'Ảnh trước, sau',
    words: 'sua hong',
    taskType: 'repair',
  },
  {
    key: 'other',
    for: 'barn',
    tier: 'review',
    title: 'Việc khác đã làm',
    sub: 'Ghi việc, kèm ảnh',
    words: 'khac',
    taskType: 'other',
  },
  {
    key: 'supply',
    for: 'barn',
    tier: 'ask',
    title: 'Xin vật tư',
    sub: 'Cám, thuốc, dụng cụ',
    words: 'thuc an cam thuoc het',
  },
];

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
