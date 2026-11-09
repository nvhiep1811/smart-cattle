import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { isCheck, triage } from '../features/health/utils/triage.ts';

// The signs as GET /health-signs lists them (points, contagious, urgent).
const SIGNS = [
  { code: 'DULL', label: 'Ủ rũ, đứng một chỗ', points: 1, contagious: false, urgent: false },
  { code: 'EAT_LESS', label: 'Ăn giảm', points: 1, contagious: false, urgent: false },
  { code: 'NOT_EATING', label: 'Bỏ ăn', points: 2, contagious: false, urgent: false },
  { code: 'COUGH', label: 'Ho, chảy nước mũi', points: 1, contagious: false, urgent: false },
  { code: 'DOWN', label: 'Nằm không dậy', points: 3, contagious: false, urgent: true },
  { code: 'SKIN_NODULES', label: 'Nốt, cục trên da', points: 3, contagious: true, urgent: true },
];

describe('triage of a report, as the server does it', () => {
  it('pulls a cow out at once for a contagious sign, lying down, 40 °C or 3 points', () => {
    assert.deepEqual(triage(SIGNS, ['SKIN_NODULES'], null), {
      level: 'PULL',
      contagious: true,
      points: 3,
    });
    assert.equal(triage(SIGNS, ['DOWN'], null).level, 'PULL');
    assert.equal(triage(SIGNS, ['COUGH'], 40).level, 'PULL');
    assert.equal(triage(SIGNS, ['NOT_EATING', 'COUGH'], null).level, 'PULL');
  });

  it('watches 2 points or 39.5–39.9 °C and notes the rest', () => {
    assert.equal(triage(SIGNS, ['COUGH', 'EAT_LESS'], null).level, 'WATCH');
    assert.equal(triage(SIGNS, ['COUGH'], 39.6).level, 'WATCH');
    assert.equal(triage(SIGNS, [], 39.5).level, 'WATCH');
    assert.equal(triage(SIGNS, ['COUGH'], 38.9).level, 'NOTE');
    assert.equal(triage(SIGNS, [], null).level, 'NOTE');
  });
});

describe("a cow card's health line", async () => {
  const { stateLabel, statesByCow } = await import('../features/health/utils/states.ts');
  const base = {
    cattleId: 'c',
    caseId: 'k',
    severity: null,
    contagious: false,
    isolated: false,
    separatedInPlace: false,
    withdrawalUntil: null,
    homeBarnName: null,
    outcome: null,
  } as const;
  it('names the open case and where the cow is kept', () => {
    assert.equal(stateLabel(undefined, '2026-11-06'), null);
    assert.deepEqual(stateLabel({ ...base, status: 'SUSPECTED', isolated: true }, '2026-11-06'), {
      text: 'Nghi bệnh · cách ly',
      tone: 'red',
    });
    assert.equal(
      stateLabel({ ...base, status: 'MONITORING', separatedInPlace: true }, '2026-11-06')?.text,
      'Đang xử lý · tách tại chỗ',
    );
  });
  it('says a recovered cow still in isolation waits to go back to its barn', () => {
    const back = {
      ...base,
      status: 'CLOSED' as const,
      isolated: true,
      homeBarnName: 'Chuồng A',
      outcome: 'RECOVERED' as const,
    };
    assert.deepEqual(stateLabel(back, '2026-11-06'), {
      text: 'Khỏi · chờ về Chuồng A',
      tone: 'blue',
    });
    assert.equal(
      stateLabel({ ...back, withdrawalUntil: '2026-11-12' }, '2026-11-06')?.text,
      'Khỏi · chờ về Chuồng A · ngưng thuốc đến 12/11',
    );
    assert.equal(
      stateLabel({ ...back, outcome: 'NOT_SICK' }, '2026-11-06')?.text,
      'Không bệnh · chờ về Chuồng A',
    );
    // A case closed before the book, a cow without a lot's barn.
    assert.equal(
      stateLabel({ ...back, outcome: null, homeBarnName: null }, '2026-11-06')?.text,
      'Đã đóng ca · chờ về chuồng',
    );
  });
  it('shows the open case of a cow before an old one still keeping it from sale', () => {
    const rows = [
      { ...base, cattleId: 'c', caseId: 'open', status: 'TREATING' as const },
      {
        ...base,
        cattleId: 'c',
        caseId: 'old',
        status: 'CLOSED' as const,
        withdrawalUntil: '2026-11-12',
      },
    ];
    assert.equal(statesByCow(rows).get('c')?.caseId, 'open');
  });
  it('keeps a recovered cow from sale until its withdrawal ends', () => {
    const closed = { ...base, status: 'CLOSED' as const, withdrawalUntil: '2026-11-12' };
    assert.equal(stateLabel(closed, '2026-11-06')?.text, 'Ngưng thuốc đến 12/11');
    assert.equal(stateLabel(closed, '2026-11-13'), null);
  });
});

describe('a temperature check', () => {
  it('is only a normal temperature with nothing picked and nothing noted', () => {
    assert.equal(isCheck(SIGNS, [], '', 38.6), true);
    assert.equal(isCheck(SIGNS, [], '', 39.6), false);
    assert.equal(isCheck(SIGNS, ['COUGH'], '', 38.6), false);
    assert.equal(isCheck(SIGNS, [], 'đứng riêng', 38.6), false);
    assert.equal(isCheck(SIGNS, [], '', null), false);
  });
});
