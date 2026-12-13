import assert from 'node:assert/strict';
import { test } from 'node:test';
import { i18n } from '@lingui/core';
import { messages as en } from '../i18n/locales/en.ts';
import { messages as vi } from '../i18n/locales/vi.ts';
import {
  buildOtherWorkTitle,
  formatLocalNow,
  otherWorkCreation,
  otherWorkStageLabel,
  validateOtherWork,
} from '../features/act/utils/otherWork.ts';

test('validateOtherWork requires at least 1 photo and a meaningful note', () => {
  assert.deepEqual(validateOtherWork({ photoCount: 0, note: '' }), {
    valid: false,
    missingPhotos: true,
    missingNote: true,
  });
  assert.deepEqual(validateOtherWork({ photoCount: 1, note: 'ab' }), {
    valid: false,
    missingPhotos: false,
    missingNote: true,
  });
  assert.deepEqual(validateOtherWork({ photoCount: 0, note: 'Sửa van nước chuồng A' }), {
    valid: false,
    missingPhotos: true,
    missingNote: false,
  });
  assert.deepEqual(validateOtherWork({ photoCount: 2, note: 'Sửa van nước chuồng A' }), {
    valid: true,
    missingPhotos: false,
    missingNote: false,
  });
});

test('buildOtherWorkTitle prefers cow code, falls back to barn name, else plain title', () => {
  assert.equal(buildOtherWorkTitle({ code: 'BL-009', barnName: 'Chuồng A' }), 'Việc khác · BL-009');
  assert.equal(buildOtherWorkTitle({ barnName: 'Chuồng A' }), 'Việc khác · Chuồng A');
  assert.equal(buildOtherWorkTitle({}), 'Việc khác');
});

test('formatLocalNow formats local ISO timestamp with seconds', () => {
  const sample = new Date(2026, 11, 1, 8, 5, 9);
  assert.equal(formatLocalNow(sample), '2026-12-01T08:05:09');
});

test('other work retries reuse the creation key and original doneAt after a lost response', () => {
  const checkpoint = {};
  const first = otherWorkCreation(checkpoint, () => 'key-1', new Date(2026, 11, 1, 8, 5, 9));
  const retry = otherWorkCreation(checkpoint, () => 'key-2', new Date(2026, 11, 1, 8, 7, 0));
  assert.deepEqual(first, { key: 'key-1', doneAt: '2026-12-01T08:05:09' });
  assert.deepEqual(retry, first);
});

test('otherWorkStageLabel maps each submission stage to clear Vietnamese copy', () => {
  assert.equal(otherWorkStageLabel({ kind: 'idle' }), 'Gửi duyệt');
  assert.equal(otherWorkStageLabel({ kind: 'creating' }), 'Đang tạo phiếu…');
  assert.equal(otherWorkStageLabel({ kind: 'uploading', done: 1, total: 2 }), 'Đang gửi ảnh 1/2…');
  assert.equal(otherWorkStageLabel({ kind: 'handing-in' }), 'Đang gửi duyệt…');
});

test('other work progress follows the active locale while keeping the photo count', () => {
  i18n.load({ en, vi });
  const upload = { kind: 'uploading', done: 1, total: 3 } as const;
  i18n.activate('en');
  try {
    assert.equal(otherWorkStageLabel({ kind: 'creating' }), 'Creating task…');
    assert.equal(otherWorkStageLabel(upload), 'Uploading photo 1/3…');
    assert.equal(otherWorkStageLabel({ kind: 'handing-in' }), 'Submitting for review…');
    assert.equal(otherWorkStageLabel({ kind: 'idle' }), 'Submit for review');
  } finally {
    i18n.activate('vi');
  }
  assert.equal(otherWorkStageLabel(upload), 'Đang gửi ảnh 1/3…');
});
