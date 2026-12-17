import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  bubblePlacement,
  defaultMascotDock,
  mascotBounds,
  mascotVisibleForPath,
  parseMascotDock,
  resolveMascotPosition,
  serializeMascotDock,
  snapMascotDock,
} from '../features/tasks/utils/mascotDock.ts';

test('mascotBounds computes safe drag limits and guards tiny viewports', () => {
  assert.deepEqual(
    mascotBounds({
      width: 390,
      height: 700,
      size: 60,
      marginX: 16,
      marginTop: 12,
      marginBottom: 12,
    }),
    { minX: 16, maxX: 314, minY: 12, maxY: 628, width: 390, height: 700, size: 60 },
  );

  // Narrow or unmeasured container never produces inverted bounds.
  const tiny = mascotBounds({
    width: 40,
    height: 30,
    size: 60,
    marginX: 16,
    marginTop: 12,
    marginBottom: 12,
  });
  assert.equal(tiny.maxX, tiny.minX);
  assert.equal(tiny.maxY, tiny.minY);
});

test('resolveMascotPosition places default dock at bottom-right and clamps bad yRatio', () => {
  const bounds = mascotBounds({
    width: 390,
    height: 700,
    size: 60,
    marginX: 16,
    marginTop: 12,
    marginBottom: 12,
  });

  assert.deepEqual(resolveMascotPosition(defaultMascotDock(), bounds), { x: 314, y: 628 });
  assert.deepEqual(resolveMascotPosition({ side: 'left', yRatio: 0 }, bounds), { x: 16, y: 12 });
  assert.deepEqual(resolveMascotPosition({ side: 'left', yRatio: 0.5 }, bounds), {
    x: 16,
    y: 320,
  });
  assert.deepEqual(resolveMascotPosition({ side: 'right', yRatio: -3 }, bounds), { x: 314, y: 12 });
  assert.deepEqual(resolveMascotPosition({ side: 'right', yRatio: 9 }, bounds), { x: 314, y: 628 });
  assert.deepEqual(resolveMascotPosition({ side: 'left', yRatio: Number.NaN }, bounds), {
    x: 16,
    y: 628,
  });
});

test('snapMascotDock snaps magnetically to nearest horizontal edge with flick projection', () => {
  const bounds = mascotBounds({
    width: 390,
    height: 700,
    size: 60,
    marginX: 16,
    marginTop: 12,
    marginBottom: 12,
  });

  // Left of horizontal center (center = 195, mascot center = 120 + 30 = 150) -> snaps left.
  const leftSnap = snapMascotDock(120, 320, 0, 0, bounds);
  assert.equal(leftSnap.side, 'left');
  assert.equal(leftSnap.x, 16);
  assert.equal(leftSnap.y, 320);
  assert.equal(leftSnap.yRatio, 0.5);

  // Still slightly on the right half (center = 180 + 30 = 210), but flicked left -> snaps left.
  const flickLeft = snapMascotDock(180, 320, -1000, 0, bounds);
  assert.equal(flickLeft.side, 'left');
  assert.equal(flickLeft.x, 16);

  // On left half, flicked right -> snaps right.
  const flickRight = snapMascotDock(140, 320, 1200, 0, bounds);
  assert.equal(flickRight.side, 'right');
  assert.equal(flickRight.x, 314);

  // Out-of-bounds vertical release clamps safely inside top/bottom margins.
  const topClamp = snapMascotDock(300, -50, 0, -600, bounds);
  assert.equal(topClamp.y, 12);
  assert.equal(topClamp.yRatio, 0);

  const bottomClamp = snapMascotDock(20, 900, 0, 600, bounds);
  assert.equal(bottomClamp.y, 628);
  assert.equal(bottomClamp.yRatio, 1);
});

test('bubblePlacement flips speech bubble inward and never overflows container width', () => {
  assert.deepEqual(
    bubblePlacement({ side: 'right', width: 390, size: 60, marginX: 16, gap: 10, maxWidth: 220 }),
    { bubbleSide: 'left', maxWidth: 220 },
  );

  assert.deepEqual(
    bubblePlacement({ side: 'left', width: 390, size: 60, marginX: 16, gap: 10, maxWidth: 220 }),
    { bubbleSide: 'right', maxWidth: 220 },
  );

  // Very narrow phone: available = 280 - 32 - 60 - 10 = 178 < 220.
  assert.deepEqual(
    bubblePlacement({ side: 'left', width: 280, size: 60, marginX: 16, gap: 10, maxWidth: 220 }),
    { bubbleSide: 'right', maxWidth: 178 },
  );
});

test('parseMascotDock and serializeMascotDock round-trip and reject corrupt values', () => {
  const raw = serializeMascotDock({ side: 'left', yRatio: 0.35 });
  assert.deepEqual(parseMascotDock(raw), { side: 'left', yRatio: 0.35 });

  assert.deepEqual(parseMascotDock(JSON.stringify({ side: 'right', yRatio: 1.5 })), {
    side: 'right',
    yRatio: 1,
  });
  assert.deepEqual(parseMascotDock(JSON.stringify({ side: 'left', yRatio: -0.2 })), {
    side: 'left',
    yRatio: 0,
  });

  assert.equal(parseMascotDock(null), null);
  assert.equal(parseMascotDock(''), null);
  assert.equal(parseMascotDock('{bad json'), null);
  assert.equal(parseMascotDock(JSON.stringify({ side: 'top', yRatio: 0.5 })), null);
  assert.equal(parseMascotDock(JSON.stringify({ side: 'left', yRatio: 'nope' })), null);
});

test('mascotVisibleForPath shows floating mascot only on lookup/coordination routes', () => {
  // Shown on main operational lookup & coordination screens
  for (const path of ['/herd', '/month', '/history', '/bell']) {
    assert.equal(mascotVisibleForPath(path), true, `expected visible on ${path}`);
  }

  // Trailing slashes and query strings normalize cleanly
  assert.equal(mascotVisibleForPath('/month?d=2026-11-30'), true);

  // Hidden on camera, step-run tasks, forms, support chats, and profile settings
  for (const path of [
    '/scan',
    '/task/t-1',
    '/run/t-1',
    '/intake/t-1',
    '/report/c-1',
    '/readings',
    '/readings/r-1',
    '/self',
    '/act',
    '/support',
    '/support/new',
    '/support/history',
    '/support/tk-1',
    '/me',
    '',
  ]) {
    assert.equal(mascotVisibleForPath(path), false, `expected hidden on ${path}`);
  }
});

test('mascotVisibleForPath keeps assigned work rows free of a floating launcher', () => {
  for (const path of ['/', '/home', '/home/', '/home?tab=1']) {
    assert.equal(
      mascotVisibleForPath(path),
      false,
      `no floating launcher over task rows on ${path}`,
    );
  }
});

test('mascotVisibleForPath keeps the pinned submit button on request forms unobstructed', () => {
  for (const path of [
    '/ask',
    '/ask?type=SUPPLY',
    '/ask/?type=CATTLE_MOVE',
    '/ask?type=ISOLATION',
  ]) {
    assert.equal(mascotVisibleForPath(path), false, `expected hidden on ${path}`);
  }
});

test('mascotVisibleForPath does not float over the cow detail footer', () => {
  for (const path of ['/cow/abc-123', '/cow/abc-123/', '/cow/abc-123?tab=1']) {
    assert.equal(mascotVisibleForPath(path), false, path);
  }
});
