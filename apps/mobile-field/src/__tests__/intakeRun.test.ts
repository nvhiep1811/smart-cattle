import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  cowVerdict,
  findTags,
  inRange,
  matchTag,
  needsLook,
  nextOpen,
  progress,
  readNumber,
  readTagCode,
  retakeReason,
  searchFarmTags,
  intakeHealthy,
  intakeSet,
  intakeMissing,
  writeNumber,
  type RunScan,
} from '../features/tasks/utils/intakeRun.ts';

const scan = (
  label: 'LSD' | 'HEALTHY',
  reasons: string[] = [],
  side: RunScan['side'] = 'LEFT',
): RunScan => ({
  kind: 'AI',
  label,
  needsReview: reasons.length > 0,
  reasons,
  // One the AI suspects is placed on a side (here at 0.5, 0.4); one read healthy never is.
  side: label === 'LSD' ? side : null,
  pinX: label === 'LSD' ? 0.5 : null,
  pinY: label === 'LSD' ? 0.4 : null,
});
const photo = (angle: RunScan['angle'] = 'LEFT'): RunScan => ({
  kind: 'PHOTO',
  label: null,
  needsReview: null,
  reasons: [],
  angle,
});
// A whole skin set: a photo of each side, two close-ups (read healthy, so not placed).
const whole = [
  photo('LEFT'),
  photo('FRONT'),
  photo('RIGHT'),
  photo('REAR'),
  scan('HEALTHY'),
  scan('HEALTHY', [], 'REAR'),
];
const line = (position: number, over: Partial<Parameters<typeof needsLook>[0]> = {}) => ({
  position,
  earTagCode: `VN-000${position}` as string | null,
  recordedAt: null,
  healthy: null,
  isolation: false,
  scans: [] as RunScan[],
  ...over,
});

describe('an intake, cow by cow', () => {
  it('counts a cow done once it is recorded and its skin set whole', () => {
    const lines = [
      line(0, { recordedAt: '2026-11-11T15:00:00', healthy: true, scans: whole }),
      line(1, { recordedAt: '2026-11-11T15:04:00', healthy: true }),
      line(2),
    ];
    assert.deepEqual(progress(lines), { done: 1, total: 3, look: 0, full: false });
  });

  it('moves on to the next open cow, wrapping round to one left behind', () => {
    const lines = [line(0), line(1, { recordedAt: 'x', scans: whole }), line(2)];
    assert.equal(nextOpen(lines), 0);
    assert.equal(nextOpen(lines, 0), 2);
    assert.equal(nextOpen(lines, 2), 0);
    assert.equal(nextOpen([line(0, { recordedAt: 'x', scans: whole })]), null);
  });

  it('judges a cow by its worst photo: one lump is enough', () => {
    assert.equal(cowVerdict([]), null);
    assert.equal(cowVerdict([scan('HEALTHY'), scan('LSD', ['SUSPECTED_LSD'])]), 'lsd');
    assert.equal(cowVerdict([scan('HEALTHY'), scan('HEALTHY', ['BLUR_SUSPECTED'])]), 'retake');
    assert.equal(cowVerdict([scan('HEALTHY', ['LOW_CONFIDENCE'])]), 'unsure');
    assert.equal(cowVerdict([scan('HEALTHY', ['OTHER_DISEASES_NOT_EXCLUDED'])]), 'clear');
    assert.equal(
      retakeReason(scan('HEALTHY', ['LOW_RESOLUTION', 'UNDEREXPOSURE_SUSPECTED'])),
      'dark',
    );
  });

  it('flags for the owner a cow not well, in isolation, or with a skin to look at', () => {
    assert.equal(
      needsLook(line(0, { recordedAt: 'x', healthy: true, scans: [scan('HEALTHY')] })),
      false,
    );
    assert.equal(needsLook(line(0, { recordedAt: 'x', healthy: false })), true);
    assert.equal(needsLook(line(0, { recordedAt: 'x', healthy: true, isolation: true })), true);
    assert.equal(
      needsLook(line(0, { recordedAt: 'x', healthy: true, scans: [scan('LSD')] })),
      true,
    );
    assert.equal(needsLook(line(0)), false);
  });

  it("reads the numbers the Vietnamese way, and takes a cow's plausible ones (as Cập nhật thông số does)", () => {
    assert.equal(readNumber('38,'), null);
    assert.equal(readNumber('38,5'), 38.5);
    assert.equal(writeNumber(252.5), '252,5');
    assert.equal(inRange('temp', 39.8), true);
    assert.equal(inRange('temp', 43), false);
    assert.equal(inRange('kg', 12), false);
  });

  it('a cow is saved with its temperature, weight and condition; signs of illness are a condition', () => {
    const cow = {
      temp: '38,6',
      kg: '250',
      well: true,
      signs: [] as string[],
      others: [] as string[],
      flagged: false,
    };
    assert.deepEqual(intakeMissing({ ...cow, temp: '', kg: '', well: false }), [
      'temp',
      'kg',
      'condition',
    ]);
    assert.deepEqual(intakeMissing(cow), []);
    assert.deepEqual(intakeMissing({ ...cow, temp: '43' }), ['temp']);
    assert.deepEqual(intakeMissing({ ...cow, well: false, flagged: true }), []);
    assert.equal(intakeHealthy(cow), true);
    assert.equal(intakeHealthy({ ...cow, well: false, signs: ['DULL'] }), false);
    assert.equal(intakeHealthy({ ...cow, well: false, flagged: true }), false);
    // Khoẻ ticked before the server saw a sign of illness is never sent.
    assert.equal(intakeHealthy({ ...cow, flagged: true }), false);
    assert.equal(intakeHealthy({ ...cow, well: false }), null);
  });

  it("finds the intake tag a scanned code names, and none that is not the intake's", () => {
    const codes = ['SC-28001', 'SC-28002', 'SC-28010'];
    assert.equal(matchTag('sc 28002', codes), 'SC-28002');
    assert.equal(matchTag('https://tag.example.test/SC-28010?farm=1', codes), 'SC-28010');
    assert.equal(matchTag('28001', codes), 'SC-28001');
    assert.equal(matchTag('SC-29999', codes), null);
    assert.equal(matchTag('', codes), null);
  });

  it('finds the tags a typed number names, for a tag too dirty to scan', () => {
    const codes = ['SC-28123', 'SC-28010', 'SC-29123', 'SC-28001', 'SC-12345'];
    assert.deepEqual(findTags('123', codes), ['SC-28123', 'SC-29123']);
    assert.deepEqual(findTags('sc-28010', codes), ['SC-28010']);
    assert.deepEqual(findTags('234', codes), ['SC-12345']);
    assert.deepEqual(findTags('0', codes), ['SC-28010']);
    assert.deepEqual(findTags('28', codes, 2), ['SC-28001', 'SC-28010']);
    assert.deepEqual(findTags(' - ', codes), []);
    assert.deepEqual(findTags('777', codes), []);
  });

  it('ranks near-matching farm ear tags across exact, tail, prefix, contains, and zero-trimmed shorthand', () => {
    const codes = ['BL-001', 'BL-010', 'BL-011', 'BL-012', 'SC-28003', 'VN-1001'];
    // Exact -> tail -> contains (so typing "01" still shows BL-010, BL-011, BL-012 after tail matches).
    assert.deepEqual(searchFarmTags('01', codes), [
      'BL-001',
      'VN-1001',
      'BL-010',
      'BL-011',
      'BL-012',
    ]);
    // Exact match comes first.
    assert.deepEqual(searchFarmTags('bl-010', codes), ['BL-010']);
    // Shorthand skipping leading zeros ("BL1" -> BL-001 first, then subsequence matches).
    assert.deepEqual(searchFarmTags('BL1', codes), ['BL-001', 'BL-010', 'BL-011', 'BL-012']);
    // Shorthand across prefix + trailing digits ("SC3" -> SC-28003).
    assert.deepEqual(searchFarmTags('SC3', codes), ['SC-28003']);
    // Respects limit and returns [] for blank / unrelated input.
    assert.deepEqual(searchFarmTags('BL', codes, 2), ['BL-001', 'BL-010']);
    assert.deepEqual(searchFarmTags(' - ', codes), []);
    assert.deepEqual(searchFarmTags('ZZ999', codes), []);
  });
});

describe("a cow's skin photos and tag", () => {
  it('needs the whole set: a close-up short, or one the AI suspects not placed, leaves the cow open', () => {
    const unplaced: RunScan = { ...scan('LSD'), side: null, pinX: null, pinY: null };
    const lines = [
      line(0, { recordedAt: 'x', healthy: true, scans: whole.slice(0, 5) }),
      line(1, { recordedAt: 'x', healthy: true, scans: whole }),
      line(2, { recordedAt: 'x', healthy: false, scans: [...whole.slice(0, 5), unplaced] }),
      line(3, {
        recordedAt: 'x',
        healthy: false,
        scans: [...whole.slice(0, 5), scan('LSD', [], 'REAR')],
      }),
    ];
    assert.equal(progress(lines).done, 2);
    assert.equal(nextOpen(lines), 0);
    assert.equal(nextOpen(lines, 1), 2);
  });

  it('judges the skin by the AI scans only', () => {
    assert.equal(cowVerdict([photo()]), null);
    assert.equal(cowVerdict([photo(), scan('HEALTHY')]), 'clear');
    assert.equal(cowVerdict([scan('HEALTHY'), photo(), scan('LSD')]), 'lsd');
  });

  it('keeps a cow open until its tag number is set', () => {
    const open = line(0, { earTagCode: null, recordedAt: 'x', healthy: true, scans: whole });
    assert.equal(progress([open]).done, 0);
    assert.equal(nextOpen([open]), 0);
  });

  it("reads the server's photos into the skin set: sides by angle, close-ups by their pins", () => {
    const set = intakeSet(
      [
        ...whole.map((x, i) => ({ ...x, id: `s${i}`, confidence: 80 })),
        { ...photo(), angle: null, id: 'old', confidence: null },
      ],
      (id) => `file:///${id}.jpg`,
    );
    assert.deepEqual(
      set.sides.map((x) => [x.side, x.id, x.photo.uri]),
      [
        ['LEFT', 's0', 'file:///s0.jpg'],
        ['FRONT', 's1', 'file:///s1.jpg'],
        ['RIGHT', 's2', 'file:///s2.jpg'],
        ['REAR', 's3', 'file:///s3.jpg'],
      ],
    );
    assert.deepEqual(
      set.closeUps.map((c) => [c.side, c.pin, c.id, c.label]),
      [
        [null, null, 's4', 'HEALTHY'],
        [null, null, 's5', 'HEALTHY'],
      ],
    );
  });

  it('reads a typed tag number the way the server keeps it', () => {
    assert.equal(readTagCode(' mua-01 '), 'MUA-01');
    assert.equal(readTagCode('SC28011'), 'SC28011');
    assert.equal(readTagCode('-01'), null);
    assert.equal(readTagCode('A 1'), null);
    assert.equal(readTagCode('Á1'), null);
    assert.equal(readTagCode(''), null);
    assert.equal(readTagCode('X'.repeat(81)), null);
  });
});
