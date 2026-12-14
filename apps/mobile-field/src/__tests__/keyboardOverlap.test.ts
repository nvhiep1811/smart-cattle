import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  computeAnimatedKeyboardPadding,
  computeKeyboardOverlap,
  computeScrollIntoViewDelta,
  modalKeyboardOverlap,
  computeSheetBounds,
} from '../utils/keyboardOverlap.ts';

test('computeKeyboardOverlap returns 0 when keyboard is closed or invalid', () => {
  assert.equal(computeKeyboardOverlap(0, 84, 0), 0);
  assert.equal(computeKeyboardOverlap(-10, 0, 0), 0);
  assert.equal(computeKeyboardOverlap(Number.NaN, 0, 0), 0);
});

test('computeKeyboardOverlap returns full height on Android edge-to-edge / Modal when OS does not shrink container', () => {
  assert.equal(computeKeyboardOverlap(320, 0, 0), 320);
});

test('computeKeyboardOverlap avoids double-padding when Android adjustResize already shrank container', () => {
  assert.equal(computeKeyboardOverlap(320, 0, 320), 0);
  assert.equal(computeKeyboardOverlap(320, 0, 280), 40);
});

test('computeKeyboardOverlap subtracts bottom tab bar height on iOS tabbed screens', () => {
  assert.equal(computeKeyboardOverlap(310, 84, 0), 226);
  assert.equal(computeKeyboardOverlap(60, 84, 0), 0);
});

test('computeSheetBounds keeps AssistantSheet strictly below Android status bar when keyboard opens', () => {
  // Xiaomi/MIUI Android edge-to-edge: 860dp screen, 32dp status bar, 320dp keyboard (not shrunk by OS)
  const edgeToEdge = computeSheetBounds({
    screenHeight: 860,
    containerHeight: 860,
    keyboardOverlap: 320,
    safeTop: 32,
  });
  assert.equal(edgeToEdge.full, 500);
  assert.ok(edgeToEdge.full + 320 + 32 <= 860);
  assert.ok(edgeToEdge.half <= edgeToEdge.full);

  // Android adjustResize where container already shrank to 540dp (overlap = 0)
  const resized = computeSheetBounds({
    screenHeight: 860,
    containerHeight: 540,
    keyboardOverlap: 0,
    safeTop: 32,
  });
  assert.equal(resized.full, 500);
  assert.ok(resized.full + 32 <= 540);
});

test('computeAnimatedKeyboardPadding handles Android adjustResize, edge-to-edge, TabBar unmount, and iOS tabs cleanly', () => {
  // Keyboard closed -> 0
  assert.equal(
    computeAnimatedKeyboardPadding({
      keyboardHeight: 0,
      containerBottom: 860,
      restViewportHeight: 860,
    }),
    0,
  );

  // Android adjustResize already shrank container from 860 to 550 (kb=310) -> 0 (no double-padding)
  assert.equal(
    computeAnimatedKeyboardPadding({
      keyboardHeight: 310,
      containerBottom: 550,
      restViewportHeight: 860,
    }),
    0,
  );

  // Android 15 edge-to-edge / Modal: container stayed at 860 (kb=310) -> 310
  assert.equal(
    computeAnimatedKeyboardPadding({
      keyboardHeight: 310,
      containerBottom: 860,
      restViewportHeight: 860,
    }),
    310,
  );

  // Android partial adjustResize (shrank 270 out of 310 due to translucent nav bar) -> 40
  assert.equal(
    computeAnimatedKeyboardPadding({
      keyboardHeight: 310,
      containerBottom: 590,
      restViewportHeight: 860,
    }),
    40,
  );

  // iOS Tabs: TabBar=84 stays beneath keyboard (containerBottom=760, viewport=844, kb=310) -> 226
  assert.equal(
    computeAnimatedKeyboardPadding({
      keyboardHeight: 310,
      containerBottom: 760,
      restViewportHeight: 844,
    }),
    226,
  );

  // Android Tabs after TabBar unmounts on edge-to-edge (containerBottom grew from 786 to 860, kb=310) -> 310
  assert.equal(
    computeAnimatedKeyboardPadding({
      keyboardHeight: 310,
      containerBottom: 860,
      restViewportHeight: 860,
      extraOffset: 8,
    }),
    318,
  );
});

test('computeScrollIntoViewDelta scrolls only when focused input sits behind the keyboard', () => {
  // Input bottom 420 is well above keyboard top (860 - 310 = 550) -> 0
  assert.equal(
    computeScrollIntoViewDelta({
      inputBottom: 420,
      viewportHeight: 860,
      keyboardHeight: 310,
      clearance: 28,
    }),
    0,
  );

  // Input bottom 590 sits 40dp behind keyboard top 550 -> needs 40 + 28 = 68dp scroll
  assert.equal(
    computeScrollIntoViewDelta({
      inputBottom: 590,
      viewportHeight: 860,
      keyboardHeight: 310,
      clearance: 28,
    }),
    68,
  );

  // Keyboard closed -> 0
  assert.equal(
    computeScrollIntoViewDelta({
      inputBottom: 700,
      viewportHeight: 860,
      keyboardHeight: 0,
    }),
    0,
  );
});

test('a full-screen Android modal clears the keyboard and its navigation inset only once', () => {
  assert.equal(modalKeyboardOverlap(312, 914, 577.9), 337);
  assert.equal(modalKeyboardOverlap(0, 578, 578), 0);
  assert.equal(modalKeyboardOverlap(320, 914, undefined), 320);
  assert.equal(modalKeyboardOverlap(0, 914, 0), 0);
});
