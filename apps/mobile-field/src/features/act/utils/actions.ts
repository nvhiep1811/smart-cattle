// What a worker can start from the + button. "now": recorded at once (the owner is told); "review": done on their own,
// then sent with proof for the owner to accept (it becomes their own task); "ask": a field request the owner approves
// before anything moves (moving, selling and medicating cattle stay the owner's call).

export type Target = 'cow' | 'barn';
export type Tier = 'now' | 'review' | 'ask';

export type ActionKey =
  | 'report'
  | 'measure'
  | 'skin'
  | 'exam'
  | 'groom'
  | 'tempAll'
  | 'weighAll'
  | 'clean'
  | 'water'
  | 'sanit'
  | 'repair'
  | 'headcount'
  | 'other'
  | 'move'
  | 'isolate'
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
  /** Done cow by cow over the whole barn. */
  herd?: boolean;
}

const ALL: (Action & { for: Target })[] = [
  { key: 'report', for: 'cow', tier: 'now', title: 'Báo bất thường', sub: 'Ốm, bỏ ăn, tách khỏi đàn', words: 'om benh sot bo an' },
  { key: 'measure', for: 'cow', tier: 'now', title: 'Đo nhiệt, cân', sub: 'Ghi số đo hôm nay', words: 'nhiet do can nang kg' },
  { key: 'skin', for: 'cow', tier: 'now', title: 'Quét da AI', sub: 'Chụp vùng da nghi bệnh', words: 'chup anh da lsd' },
  { key: 'broken', for: 'barn', tier: 'now', title: 'Báo hỏng chuồng', sub: 'Gửi vé hỗ trợ kèm ảnh', words: 'sua hu hong dien' },
  { key: 'exam', for: 'cow', tier: 'review', title: 'Đã khám', sub: 'Ghi triệu chứng, chụp ảnh', words: 'kham trieu chung', taskType: 'exam' },
  { key: 'groom', for: 'cow', tier: 'review', title: 'Đã tắm, chải, cắt móng', sub: 'Gửi ảnh để duyệt', words: 'tam chai mong', taskType: 'groom' },
  { key: 'tempAll', for: 'barn', tier: 'review', title: 'Đo nhiệt cả chuồng', sub: 'Từng con, sốt thì báo ngay', words: 'nhiet do', taskType: 'temp', herd: true },
  { key: 'weighAll', for: 'barn', tier: 'review', title: 'Cân cả chuồng', sub: 'Từng con, ghi vào sổ tăng trọng', words: 'can kg', taskType: 'weigh', herd: true },
  { key: 'clean', for: 'barn', tier: 'review', title: 'Đã dọn chuồng', sub: 'Ảnh nền chuồng', words: 'don phan ve sinh', taskType: 'clean' },
  { key: 'water', for: 'barn', tier: 'review', title: 'Đã thay nước máng', sub: 'Máng sạch, đủ nước', words: 'nuoc mang uong', taskType: 'water' },
  { key: 'sanit', for: 'barn', tier: 'review', title: 'Đã khử trùng', sub: 'Ảnh sau khi phun', words: 'khu trung sat trung phun', taskType: 'sanit' },
  { key: 'repair', for: 'barn', tier: 'review', title: 'Đã sửa chữa', sub: 'Ảnh trước, sau', words: 'sua hong', taskType: 'repair' },
  { key: 'headcount', for: 'barn', tier: 'review', title: 'Đã đếm đàn', sub: 'Số con đếm được', words: 'dem so con', taskType: 'headcount' },
  { key: 'other', for: 'barn', tier: 'review', title: 'Việc khác đã làm', sub: 'Ghi việc, kèm ảnh', words: 'khac', taskType: 'other' },
  { key: 'move', for: 'cow', tier: 'ask', title: 'Xin chuyển chuồng', sub: 'Chủ trại duyệt rồi giao việc', words: 'doi chuong' },
  { key: 'isolate', for: 'cow', tier: 'ask', title: 'Xin cách ly', sub: 'Đưa sang chuồng cách ly', words: 'tach rieng' },
  { key: 'supply', for: 'barn', tier: 'ask', title: 'Xin vật tư', sub: 'Cám, thuốc, dụng cụ', words: 'thuc an cam thuoc het' },
];

export function actionsFor(target: Target, cow: { isolated: boolean }): Action[] {
  return ALL.filter((a) => a.for === target && !(a.key === 'isolate' && cow.isolated)).map(
    ({ for: _target, ...a }) => a,
  );
}

const plain = (s: string) =>
  s
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .replace(/đ/g, 'd')
    .replace(/Đ/g, 'D')
    .toLowerCase();

export function findActions(list: Action[], query: string): Action[] {
  const q = plain(query.trim());
  if (!q) return list;
  return list.filter((a) => plain(`${a.title} ${a.sub} ${a.words}`).includes(q));
}
