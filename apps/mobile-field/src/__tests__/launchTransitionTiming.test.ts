import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import {
  COLD_LAUNCH_MAX_HOLD_MS,
  MAX_HOLD_MS,
  MIN_VISIBLE_MS,
  computeRemainingHoldMs,
  createNativeSplashHandoff,
  createTransitionController,
} from '../lib/launchTransitionTiming.ts';

describe('native splash handoff on Android cold start', () => {
  it('releases a direct Home launch only after navigation and session restoration', () => {
    const frames: (() => void)[] = [];
    let hidden = 0;
    const handoff = createNativeSplashHandoff(
      (callback) => frames.push(callback),
      () => hidden++,
    );

    handoff.afterNavigation('/home', false, true);
    handoff.afterNavigation('/home', true, false);
    assert.equal(frames.length, 0);

    handoff.afterNavigation('/home', true, true);
    assert.equal(hidden, 0);
    assert.equal(frames.length, 1);
    frames[0]();
    assert.equal(hidden, 1);
  });

  it('lets the launcher entry own its handoff and releases only once across redirects', () => {
    const frames: (() => void)[] = [];
    let hidden = 0;
    const handoff = createNativeSplashHandoff(
      (callback) => frames.push(callback),
      () => hidden++,
    );

    handoff.afterNavigation('/', true, true);
    assert.equal(frames.length, 0);
    handoff.afterEntry();
    handoff.afterNavigation('/home', true, true);
    frames[0]();
    handoff.afterNavigation('/login', true, true);
    assert.equal(frames.length, 1);
    assert.equal(hidden, 1);
  });
});

describe('launch transition timing and concurrency guard', () => {
  it('enforces minimum visible duration on fast networks and zero extra delay once past threshold', () => {
    assert.equal(MIN_VISIBLE_MS, 380);
    assert.equal(MAX_HOLD_MS, 2200);
    assert.equal(COLD_LAUNCH_MAX_HOLD_MS, 900);

    assert.equal(computeRemainingHoldMs(50, MIN_VISIBLE_MS), 330);
    assert.equal(computeRemainingHoldMs(380, MIN_VISIBLE_MS), 0);
    assert.equal(computeRemainingHoldMs(850, MIN_VISIBLE_MS), 0);
    assert.equal(computeRemainingHoldMs(-10, MIN_VISIBLE_MS), MIN_VISIBLE_MS);
  });

  it('holds at least minVisibleMs when work finishes immediately', async () => {
    const events: string[] = [];
    const controller = createTransitionController({
      onShow: () => events.push('show'),
      onExit: () => events.push('exit'),
      onAbort: () => events.push('abort'),
    });

    const start = Date.now();
    await controller.run(
      async () => {
        events.push('work');
      },
      { minVisibleMs: 40, maxHoldMs: 300 },
    );
    const elapsed = Date.now() - start;

    assert.ok(elapsed >= 35, `expected at least ~40ms hold, got ${elapsed}ms`);
    assert.deepEqual(events, ['show', 'work', 'exit']);
  });

  it('releases cleanly at maxHoldMs if background work stalls (offline or slow network)', async () => {
    const events: string[] = [];
    const controller = createTransitionController({
      onShow: () => events.push('show'),
      onExit: () => events.push('exit'),
      onAbort: () => events.push('abort'),
    });

    const start = Date.now();
    await controller.run(
      () => new Promise<void>(() => {}), // never resolves
      { minVisibleMs: 20, maxHoldMs: 60 },
    );
    const elapsed = Date.now() - start;

    assert.ok(
      elapsed >= 50 && elapsed < 250,
      `expected bounded release around 60ms, got ${elapsed}ms`,
    );
    assert.deepEqual(events, ['show', 'exit']);
  });

  it('aborts immediately without holding when critical work throws (e.g. biometric sign-in failure)', async () => {
    const events: string[] = [];
    const controller = createTransitionController({
      onShow: () => events.push('show'),
      onExit: () => events.push('exit'),
      onAbort: () => events.push('abort'),
    });

    const start = Date.now();
    await assert.rejects(
      () =>
        controller.run(
          async () => {
            throw new Error('INVALID_CREDENTIALS');
          },
          { minVisibleMs: 300, maxHoldMs: 1000, propagateError: true },
        ),
      /INVALID_CREDENTIALS/,
    );
    const elapsed = Date.now() - start;

    assert.ok(elapsed < 100, `expected immediate abort, got ${elapsed}ms`);
    assert.deepEqual(events, ['show', 'abort']);
  });

  it('ignores stale completion when a newer transition supersedes an older one', async () => {
    const events: string[] = [];
    const controller = createTransitionController({
      onShow: (opts) => events.push(`show:${opts?.immediate ? 'immediate' : 'animated'}`),
      onExit: () => events.push('exit'),
      onAbort: () => events.push('abort'),
    });

    let finishFirst!: () => void;
    const first = controller.run(
      () =>
        new Promise<void>((resolve) => {
          finishFirst = resolve;
        }),
      { minVisibleMs: 10, maxHoldMs: 200, immediate: true },
    );

    const second = controller.run(
      async () => {
        events.push('second-work');
      },
      { minVisibleMs: 30, maxHoldMs: 200 },
    );

    // Resolve the superseded first transition before the second completes.
    finishFirst();
    await first;
    await second;

    assert.deepEqual(events, ['show:immediate', 'show:animated', 'second-work', 'exit']);
  });
});
