import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  addCloseUp,
  canCloseUp,
  dropCloseUp,
  dropSide,
  emptySet,
  pinAt,
  pinCloseUp,
  putSide,
  skinMissing,
  skinReady,
  type CloseShot,
  type SkinSetDraft,
} from '../features/health/utils/skinSet.ts';

const photo = { uri: 'file:///a.jpg', width: 1600, height: 1200 };
const side = (d: SkinSetDraft, s: 'LEFT' | 'FRONT' | 'RIGHT' | 'REAR') =>
  putSide(d, { side: s, photo, state: 'done', id: `id-${s}` });
const whole = () =>
  (['LEFT', 'FRONT', 'RIGHT', 'REAR'] as const).reduce((d, s) => side(d, s), emptySet());
const read = (key: string, label: 'LSD' | 'HEALTHY', over: Partial<CloseShot> = {}): CloseShot => ({
  key,
  side: null,
  pin: null,
  photo,
  state: 'done',
  id: `p-${key}`,
  label,
  confidence: 70,
  ...over,
});

test('a set is missing each side not photographed, then its close-ups', () => {
  assert.deepEqual(skinMissing(emptySet()), [
    'Mặt trái',
    'Mặt trước',
    'Mặt phải',
    'Mặt sau',
    '2 ảnh cận da',
  ]);
  assert.deepEqual(skinMissing(side(emptySet(), 'FRONT')), [
    'Mặt trái',
    'Mặt phải',
    'Mặt sau',
    '2 ảnh cận da',
  ]);
  assert.deepEqual(skinMissing(addCloseUp(whole(), read('a', 'HEALTHY'))), ['1 ảnh cận da']);
});

test('a side is photographed once: taken again it replaces the one before', () => {
  const d = putSide(side(emptySet(), 'LEFT'), { side: 'LEFT', photo, state: 'wait', id: null });
  assert.equal(d.sides.length, 1);
  assert.equal(d.sides[0].state, 'wait');
});

test('close-ups come once the four sides are photographed (a suspect needs them to be placed), two at most', () => {
  assert.equal(canCloseUp(emptySet()), false);
  assert.equal(canCloseUp(side(emptySet(), 'LEFT')), false);
  assert.equal(canCloseUp(whole()), true);
  let d = addCloseUp(whole(), read('a', 'HEALTHY'));
  d = addCloseUp(d, read('b', 'HEALTHY'));
  assert.equal(canCloseUp(d), false);
  assert.equal(addCloseUp(d, read('c', 'HEALTHY')).closeUps.length, 2);
});

test('a close-up the AI suspects is placed on a photographed side; one it reads healthy is never placed', () => {
  let d = addCloseUp(side(emptySet(), 'LEFT'), read('a', 'LSD'));
  d = addCloseUp(d, read('b', 'HEALTHY'));
  assert.equal(pinCloseUp(d, 'a', 'RIGHT', { x: 0.5, y: 0.5 }), d);
  assert.equal(pinCloseUp(d, 'b', 'LEFT', { x: 0.5, y: 0.5 }), d);
  const placed = pinCloseUp(d, 'a', 'LEFT', { x: 0.4, y: 0.3 });
  assert.deepEqual(placed.closeUps[0].pin, { x: 0.4, y: 0.3 });
});

test('a side holding a placed close-up stays until the close-up goes', () => {
  let d = pinCloseUp(addCloseUp(side(emptySet(), 'LEFT'), read('a', 'LSD')), 'a', 'LEFT', {
    x: 0.5,
    y: 0.5,
  });
  assert.equal(dropSide(d, 'LEFT').sides.length, 1);
  d = dropCloseUp(d, 'a');
  assert.equal(dropSide(d, 'LEFT').sides.length, 0);
});

test('the set goes whole: every suspect placed, nothing still going up', () => {
  let d = addCloseUp(whole(), read('a', 'LSD'));
  d = addCloseUp(d, read('b', 'HEALTHY', { state: 'wait', id: null }));
  assert.deepEqual(skinMissing(d), ['Vị trí ảnh AI']);
  assert.equal(skinReady(d), false);
  d = pinCloseUp(d, 'a', 'REAR', { x: 0.3, y: 0.6 });
  assert.deepEqual(skinMissing(d), []);
  assert.equal(skinReady(d), false);
  d = {
    ...d,
    closeUps: d.closeUps.map((c) => ({ ...c, state: 'done' as const, id: c.id ?? 'p2' })),
  };
  assert.equal(skinReady(d), true);
  // Two read healthy: nothing to place.
  assert.equal(
    skinReady(addCloseUp(addCloseUp(whole(), read('x', 'HEALTHY')), read('y', 'HEALTHY'))),
    true,
  );
});

test('a close-up the AI could not read is taken again', () => {
  const d = addCloseUp(
    addCloseUp(whole(), read('a', 'HEALTHY')),
    read('b', 'HEALTHY', { out: 'Không phải da bò', label: null }),
  );
  assert.deepEqual(skinMissing(d), ['1 ảnh cận da']);
  assert.equal(skinReady(d), false);
});

test('a pin is a point on the photo, three decimals, inside it', () => {
  assert.deepEqual(pinAt(150, 60, 300, 200), { x: 0.5, y: 0.3 });
  assert.deepEqual(pinAt(-5, 260, 300, 200), { x: 0, y: 1 });
  assert.deepEqual(pinAt(100, 100, 300, 300), { x: 0.333, y: 0.333 });
  // A tap the platform could not place (no coordinates) is no pin, never a pin of nothing.
  assert.equal(pinAt(Number.NaN, 10, 300, 200), null);
  assert.equal(pinAt(10, 10, 0, 200), null);
});
