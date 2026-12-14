/* eslint-disable lingui/no-unlocalized-strings */
import assert from 'node:assert/strict';
import test from 'node:test';
import { guideDoneKey, labelScore, placeCard, sameBox, unionBox } from '../guideLayout.ts';

const view = { width: 1728, height: 996 };
const card = { width: 340, height: 190 };

test('labelScore prefers the same words, accepts a name that starts with them, ignores case and spacing', () => {
  assert.equal(labelScore('Thêm chuồng', 'Thêm chuồng'), 2);
  assert.equal(labelScore('  thêm   CHUỒNG ', 'Thêm chuồng'), 2);
  assert.equal(labelScore('Mọi việc12', 'Mọi việc'), 1);
  assert.equal(labelScore('Nhập bò vào Chuồng D - Bò sinh sản', 'Nhập bò vào'), 1);
  assert.equal(labelScore('Hỏi', 'Nhờ làm'), 0);
  assert.equal(labelScore('', 'Hỏi'), 0);
});

test('placeCard centres the card when there is nothing to light', () => {
  assert.deepEqual(placeCard(null, view, card), { top: 403, left: 694 });
});

test('placeCard opens to the right of a navigation item', () => {
  const nav = { top: 480, left: 12, width: 232, height: 40 };
  const at = placeCard(nav, view, card);
  assert.equal(at.left, 12 + 232 + 14);
  assert.equal(at.top, 480 + 20 - 95);
});

test('placeCard goes under a control when it fits, above it near the bottom, and stays inside the window', () => {
  const top = { top: 100, left: 1500, width: 120, height: 40 };
  assert.deepEqual(placeCard(top, view, card), { top: 154, left: 1728 - 340 - 16 });
  const low = { top: 900, left: 800, width: 120, height: 40 };
  assert.deepEqual(placeCard(low, view, card), { top: 900 - 14 - 190, left: 860 - 170 });
});

test('guideDoneKey is kept per account', () => {
  assert.notEqual(guideDoneKey('a'), guideDoneKey('b'));
});

test('unionBox lights a menu trigger and its open item as one window', () => {
  const trigger = { top: 70, left: 1660, width: 44, height: 44 };
  const item = { top: 120, left: 1484, width: 220, height: 40 };
  assert.deepEqual(unionBox(trigger, item), { top: 70, left: 1484, width: 220, height: 90 });
});

test('sameBox ignores sub-pixel jitter but sees a real move', () => {
  const a = { top: 10, left: 10, width: 100, height: 40 };
  assert.equal(sameBox(a, { ...a, top: 10.3 }), true);
  assert.equal(sameBox(a, { ...a, top: 14 }), false);
  assert.equal(sameBox(null, null), true);
  assert.equal(sameBox(a, null), false);
});
