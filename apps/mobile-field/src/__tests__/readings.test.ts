import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  looksSick,
  readingsBody,
  readingsSubmitError,
  signalWords,
  triageBody,
  weightChange,
} from '../features/health/utils/readings.ts';

const draft = {
  cattleId: 'c1',
  tempText: '',
  kgText: '',
  well: false,
  signs: [] as string[],
  extra: [] as string[],
  note: '',
  skin: {
    ready: false,
    sidePhotoIds: [] as string[],
    closeUps: [] as { previewId: string; side: 'LEFT'; pin: { x: number; y: number } }[],
  },
};

// The skin set as it goes: four side photos, two close-ups pinned on them.
const set = {
  ready: true,
  sidePhotoIds: ['s1', 's2', 's3', 's4'],
  closeUps: [
    { previewId: 'p1', side: 'LEFT' as const, pin: { x: 0.4, y: 0.3 } },
    { previewId: 'p2', side: 'LEFT' as const, pin: { x: 0.6, y: 0.5 } },
  ],
};
// A full check: temperature, weight, Khoẻ, the skin set.
const whole = { ...draft, tempText: '38,5', kgText: '300', well: true, skin: set };

describe('Cập nhật thông số: what is sent for review', () => {
  it('is a full check: temperature, weight, the skin set and the condition', () => {
    assert.deepEqual(readingsBody(draft), { missing: ['temp', 'kg', 'skin', 'condition'] });
    assert.deepEqual(readingsBody({ ...whole, tempText: '' }), { missing: ['temp'] });
    assert.deepEqual(readingsBody({ ...whole, kgText: '' }), { missing: ['kg'] });
    assert.deepEqual(readingsBody({ ...whole, skin: { ...set, ready: false } }), {
      missing: ['skin'],
    });
    assert.deepEqual(readingsBody({ ...whole, well: false }), { missing: ['condition'] });
    assert.deepEqual(readingsBody({ ...whole, note: 'Khoẻ', well: false }), {
      missing: ['condition'],
    });
  });

  it('sends Khoẻ as healthy true; signs send no healthy (the server tells not healthy from them)', () => {
    const well = readingsBody(whole);
    assert.ok('body' in well);
    assert.equal(well.body.healthy, true);
    const sick = readingsBody({ ...whole, well: false, signs: ['DULL'] });
    assert.ok('body' in sick);
    assert.equal(sick.body.healthy, null);
    assert.ok('body' in readingsBody({ ...whole, well: false, extra: ['Chảy nước mắt'] }));
  });

  it('sends what was typed, read the Vietnamese way', () => {
    const r = readingsBody({
      ...whole,
      tempText: '38,64',
      kgText: ' 452,5 ',
      note: '  Đứng riêng  ',
    });
    assert.ok('body' in r);
    assert.deepEqual(r.body, {
      cattleId: 'c1',
      temperature: 38.6,
      weightKg: 452.5,
      healthy: true,
      signs: [],
      otherSigns: [],
      note: 'Đứng riêng',
      closeUps: [
        { previewId: 'p1', side: 'LEFT', pinX: 0.4, pinY: 0.3 },
        { previewId: 'p2', side: 'LEFT', pinX: 0.6, pinY: 0.5 },
      ],
      sidePhotoIds: ['s1', 's2', 's3', 's4'],
      taskId: null,
      forTaskId: null,
    });
    // Opened from a herd check or a lot's readings: the cow's readings are of that work.
    const forWork = readingsBody({ ...whole, forTaskId: 'w1' });
    assert.ok('body' in forWork);
    assert.equal(forWork.body.forTaskId, 'w1');
  });

  it('with signs of illness the server saw, they are the condition and Khoẻ is never sent', () => {
    const flagged = readingsBody({ ...whole, well: false, flagged: true });
    assert.ok('body' in flagged);
    assert.equal(flagged.body.healthy, null);
    const late = readingsBody({ ...whole, well: true, flagged: true });
    assert.ok('body' in late);
    assert.equal(late.body.healthy, null);
  });

  it('refuses a temperature or weight a cow cannot have', () => {
    assert.deepEqual(readingsBody({ ...whole, tempText: '45' }), { error: 'temp' });
    assert.deepEqual(readingsBody({ ...whole, kgText: '0' }), { error: 'kg' });
    assert.deepEqual(readingsBody({ ...whole, kgText: 'abc' }), { error: 'kg' });
  });

  it('carries the returned work it is sent again for', () => {
    const r = readingsBody({ ...whole, taskId: 't1' });
    assert.ok('body' in r);
    assert.equal(r.body.taskId, 't1');
  });
});

describe('Cập nhật thông số: what the server judges while typing', () => {
  it('judges what makes sense so far: a number out of range is left out, the signs still count', () => {
    const body = triageBody({
      ...draft,
      tempText: '45',
      kgText: '200',
      signs: ['DULL', 'EAT_LESS'],
    });
    assert.equal(body?.temperature, null);
    assert.equal(body?.weightKg, 200);
    assert.deepEqual(body?.signs, ['DULL', 'EAT_LESS']);
  });

  it('asks nothing while there is nothing to judge', () => {
    assert.equal(triageBody({ ...draft, tempText: '45' }), null);
    assert.equal(triageBody(draft), null);
  });
});

describe('the weight against the last one', () => {
  it('is the change when both are known', () => {
    assert.equal(weightChange(452.5, 440), 12.5);
    assert.equal(weightChange(430, 440), -10);
    assert.equal(weightChange(null, 440), null);
    assert.equal(weightChange(452, null), null);
  });
});

describe('a cow that looks sick', () => {
  it('has a fever from 39.5 °C or a skin the AI suspects', () => {
    assert.equal(looksSick(39.4, null), false);
    assert.equal(looksSick(39.5, null), true);
    assert.equal(looksSick(null, 'LSD'), true);
    assert.equal(looksSick(38.6, 'HEALTHY'), false);
  });
});

describe('Cập nhật thông số: what the server saw, in words', () => {
  const label = (code: string) => ({ DULL: 'Ủ rũ', EAT_LESS: 'Ăn giảm' })[code] ?? code;

  it('says the temperature first, then what was seen, the AI and the weight', () => {
    assert.equal(
      signalWords(
        [
          { key: 'FEVER', strength: 'STRONG', value: '40.1' },
          { key: 'AI', strength: 'STRONG', value: '92' },
          { key: 'SIGN', strength: 'WEAK', value: 'DULL' },
          { key: 'WEIGHT_DROP', strength: 'WEAK', value: '12.5' },
        ],
        label,
        [],
      ),
      'Sốt cao 40,1 °C · Ủ rũ · AI nghi viêm da 92% · Sụt 12,5 kg',
    );
  });

  it('words a fever below 40 °C, an unsure AI and typed signs', () => {
    assert.equal(
      signalWords(
        [
          { key: 'FEVER', strength: 'STRONG', value: '39.6' },
          { key: 'AI', strength: 'WEAK', value: '62' },
          { key: 'OTHER_SIGN', strength: 'WEAK', value: '1' },
        ],
        label,
        ['Chảy nước mắt'],
      ),
      'Sốt 39,6 °C · Chảy nước mắt · AI hơi nghi 62%',
    );
  });
});

describe('readingsSubmitError: accurate Vietnamese messages instead of blanket network errors', () => {
  it('distinguishes expired AI preview 403, missing 404, conflict 409, validation 400, 5xx, and network errors', () => {
    assert.match(
      readingsSubmitError({ status: 403, message: 'Diagnosis preview is not accessible' }),
      /hết hạn.*15 phút/i,
    );
    assert.match(readingsSubmitError({ status: 400, message: 'Invalid' }), /chưa hợp lệ/i);
    assert.match(readingsSubmitError({ status: 404, message: 'Not found' }), /quá hạn/i);
    assert.match(readingsSubmitError({ status: 409, message: 'Conflict' }), /trước đó|cách ly/i);
    assert.match(readingsSubmitError({ status: 503, message: 'Unavailable' }), /bận/i);
    assert.match(readingsSubmitError({ status: 0, message: 'fetch failed' }), /Kiểm tra mạng/i);
  });
});
