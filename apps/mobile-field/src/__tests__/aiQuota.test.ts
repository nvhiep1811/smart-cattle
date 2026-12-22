import { test } from 'node:test';
import assert from 'node:assert/strict';
import { quotaState } from '../utils/aiQuota.ts';
import { skinMissing, skinReady, emptySet } from '../features/health/utils/skinSet.ts';
import { ApiError } from '../api/errors.ts';
import { scanError } from '../features/scan/utils/labels.ts';

test('only Core short references can appear on failed assistant turns', () => {
  const failed = (value?: string) =>
    new ApiError(503, 'SERVICE_UNAVAILABLE', 'internal', null, value).agentReference;
  assert.equal(failed('2a6c71bf4497'), '2a6c71bf4497');
  for (const invalid of [undefined, '', 'secret-header', '1234567890abcdef', 'abcde1234567\n']) {
    assert.equal(failed(invalid), undefined);
  }
});

test('quota and cattle conflicts have distinct copy, even with a legacy server message', () => {
  const limit = new ApiError(409, 'AI_USAGE_LIMIT_EXCEEDED', 'Monthly AI usage limit exceeded');
  assert.match(scanError(limit), /hết lượt quét da AI/i);
  assert.match(scanError(new ApiError(409, 'CATTLE_DEPARTED')), /không còn trong trại/);
  assert.doesNotMatch(scanError(new ApiError(429, 'RATE_LIMITED')), /5 giờ/);
});

const now = Date.parse('2026-12-15T01:00:00Z');
const meter = {
  meter: 'VISION' as const,
  limit: 200,
  used: 198,
  reserved: 2,
  remaining: 0,
  windowHours: 5,
  windowResetsAt: '2026-12-15T02:10:12Z',
};

test('each meter has its own reset and reservations are not reported as used', () => {
  const meters = [
    meter,
    { ...meter, meter: 'AGENT' as const, windowResetsAt: '2026-12-15T01:22:01Z' },
  ];
  const scan = quotaState(meters, 'VISION', now);
  assert.equal(scan.minutes, 71);
  assert.equal(scan.used, 198);
  assert.equal(scan.reserved, 2);
  assert.equal(scan.limit, 200);
  assert.equal(quotaState(meters, 'AGENT', now).minutes, 23);
  assert.equal(quotaState([meter], 'AGENT', now).minutes, null);
});

test('last slot reserved is not a used turn and cannot be retried until Core releases it', () => {
  const last = { meter: 'AGENT' as const, limit: 20, used: 19, reserved: 1, remaining: 0 };
  const quota = quotaState([last], 'AGENT', now);
  assert.equal(quota.used, 19);
  assert.equal(quota.reserved, 1);
  assert.equal(quota.ready, false);
  assert.equal(quota.minutes, null);
  assert.equal(quotaState([{ ...last, reserved: undefined }], 'AGENT', now).reserved, 0);
});

test('no invented reset or restored allowance for stale, missing or legacy data', () => {
  for (const data of [
    undefined,
    [],
    [{ ...meter, windowResetsAt: 'bad' }],
    [{ ...meter, windowHours: null, windowResetsAt: null }],
    [{ ...meter, windowResetsAt: new Date(now).toISOString() }],
  ]) {
    const state = quotaState(data, 'VISION', now);
    assert.equal(state.minutes, null);
    assert.equal(state.ready, false);
  }
  assert.equal(
    quotaState([{ ...meter, remaining: 200, windowResetsAt: null }], 'VISION', now).ready,
    true,
  );
  assert.equal(quotaState([{ ...meter, addonBalance: 2 }], 'VISION', now).ready, true);
});

test('a blocked close-up stays available for retry without counting as a usable photo', () => {
  const set = emptySet();
  set.closeUps.push({
    key: 'quota',
    photo: { uri: 'file:///test.jpg', width: 900, height: 1200 },
    state: 'error',
    id: null,
    side: null,
    pin: null,
    out: null,
  });
  assert.ok(skinMissing(set).includes('2 ảnh cận da'));
  assert.equal(skinReady(set), false);
});
