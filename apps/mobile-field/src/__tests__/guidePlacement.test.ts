import { test } from 'node:test';
import assert from 'node:assert/strict';
import { placeGuideCard, sameGuideBox, visibleGuideBox } from '../utils/guidePlacement.ts';

const view = { width: 390, height: 844 };
const card = { width: 358, height: 180 };

test('no control: the card sits in the middle of the screen', () => {
  assert.deepEqual(placeGuideCard(null, view, card), { top: 332, left: 16 });
});

test('a control high on the screen gets the card just below it', () => {
  const bell = { top: 60, left: 300, width: 40, height: 40 };
  assert.deepEqual(placeGuideCard(bell, view, card), { top: 114, left: 16 });
});

test('a tab at the bottom gets the card just above it', () => {
  const tab = { top: 770, left: 80, width: 78, height: 60 };
  assert.deepEqual(placeGuideCard(tab, view, card), { top: 576, left: 16 });
});

test('a control too tall for either side keeps the card on screen', () => {
  const list = { top: 120, left: 0, width: 390, height: 640 };
  const at = placeGuideCard(list, view, card);
  assert.ok(at.top >= 16 && at.top + card.height <= view.height - 16);
});

test('visibleGuideBox clips a half-scrolled control and drops one that is off screen', () => {
  assert.deepEqual(visibleGuideBox({ top: 700, left: 0, width: 390, height: 300 }, view), {
    top: 700,
    left: 0,
    width: 390,
    height: 144,
  });
  assert.equal(visibleGuideBox({ top: 900, left: 0, width: 390, height: 80 }, view), null);
  assert.equal(visibleGuideBox({ top: 830, left: 0, width: 390, height: 80 }, view), null);
  assert.equal(visibleGuideBox({ top: 10, left: 10, width: 0, height: 0 }, view), null);
});

test('sameGuideBox ignores sub-pixel jitter', () => {
  const a = { top: 10, left: 10, width: 100, height: 40 };
  assert.equal(sameGuideBox(a, { ...a, left: 10.4 }), true);
  assert.equal(sameGuideBox(a, { ...a, left: 13 }), false);
  assert.equal(sameGuideBox(null, null), true);
});
