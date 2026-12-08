import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { moveTargets } from '../features/requests/utils/requests.ts';

// Đồng Xanh after #22: Bò tơ fills B and spills into C; Vỗ béo holds A; D is empty; F waits for an intake.
const BARNS = [
  { id: 'A', occupancy: 23, lotId: 'voBeo' },
  { id: 'B', occupancy: 24, lotId: 'boTo' },
  { id: 'C', occupancy: 1, lotId: 'boTo' },
  { id: 'D', occupancy: 0, lotId: null, intakePending: false },
  { id: 'F', occupancy: 0, lotId: null, intakePending: true },
  { id: 'iso', occupancy: 2, lotId: null, layout: { purpose: 'ISOLATION' } },
  { id: 'borrowed', occupancy: 1, lotId: null },
];
const ids = (rows: { id: string }[]) => rows.map((b) => b.id);

describe('moveTargets (1 chuồng = 1 lô)', () => {
  it('offers the lot’s other barns and empty barns only', () => {
    assert.deepEqual(ids(moveTargets(BARNS, 'B')), ['C', 'D']);
  });
  it('never offers another lot’s barn, the isolation barn, a borrowed barn or one awaiting an intake', () => {
    const got = ids(moveTargets(BARNS, 'A'));
    assert.deepEqual(got, ['D']);
  });
  it('falls back to every ordinary barn while the server sends no lotId', () => {
    const old = BARNS.map(({ id, occupancy, layout }) => ({ id, occupancy, layout }));
    assert.deepEqual(ids(moveTargets(old, 'B')), ['A', 'C', 'D', 'F', 'borrowed']);
  });
});
