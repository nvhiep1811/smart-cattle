import { test } from 'node:test';
import assert from 'node:assert/strict';
import { requiresNewScanPhoto, resultCopy, scanError } from '../features/scan/utils/labels.ts';
import { ApiError } from '../api/errors.ts';
import type { VisionResult } from '../api/scan.api.ts';
import { InvariantViolationError } from '../utils/invariants.ts';
import { i18n } from '@smartcattle/i18n';
import { messages as en } from '../i18n/locales/en.ts';
import { messages as vi } from '../i18n/locales/vi.ts';

test('resultCopy returns tone "ok", normal skin title and monitoring advice for healthy cattle', () => {
  const healthyResult: VisionResult = {
    predictedLabel: 'HEALTHY',
    confidence: 0.96,
    modelVersion: 'v1.0.0',
    diseaseName: 'Healthy Cattle Skin',
    description: 'No lesions detected',
    isHealthy: true,
    processingTimeMs: 120,
    disclaimer: 'AI inference preview',
  };

  const copy = resultCopy(healthyResult);
  assert.equal(copy.tone, 'ok');
  assert.equal(copy.tag, 'Không thấy dấu hiệu bệnh');
  assert.equal(copy.title, 'Da bình thường');
  assert.match(copy.advice, /Vẫn theo dõi con này/);
});

test('resultCopy returns tone "alert", LSD tag, warning title and quarantine advice for LSD cattle', () => {
  const lsdResult: VisionResult = {
    predictedLabel: 'LSD',
    confidence: 0.91,
    modelVersion: 'v1.0.0',
    diseaseName: 'Lumpy Skin Disease',
    description: 'Nodular lesions found',
    isHealthy: false,
    processingTimeMs: 140,
    disclaimer: 'AI inference preview',
  };

  const copy = resultCopy(lsdResult);
  assert.equal(copy.tone, 'alert');
  assert.equal(copy.tag, 'LSD · viêm da nổi cục');
  assert.equal(copy.title, 'Nghi viêm da nổi cục');
  assert.match(copy.advice, /Cách ly con này/);
});

test('resultCopy throws InvariantViolationError when passed invalid VisionResult', () => {
  assert.throws(() => resultCopy(null as unknown as VisionResult), InvariantViolationError);
  assert.throws(() => resultCopy({} as unknown as VisionResult), InvariantViolationError);
});

test('scanError maps HTTP 400 to invalid photo size/format message', () => {
  const err = new ApiError(400, 'BAD_REQUEST', 'Bad Request');
  assert.equal(scanError(err), 'Ảnh không hợp lệ. Chụp lại ảnh JPEG hoặc PNG dưới 5 MB.');
});

test('scanError maps HTTP 403 to plan and entitlement message', () => {
  const err = new ApiError(403, 'FORBIDDEN', 'Forbidden');
  assert.equal(scanError(err), 'Tài khoản hoặc gói dịch vụ chưa được dùng quét da AI.');
});

test('scanError maps HTTP 409 to cattle departed message', () => {
  const err = new ApiError(409, 'CONFLICT', 'Conflict');
  assert.equal(scanError(err), 'Con bò này không còn trong trại.');
});

test('scanError maps HTTP 422 IMAGE_OUT_OF_SCOPE and IMAGE_SCOPE_UNCERTAIN to friendly guidance', () => {
  assert.equal(
    scanError(new ApiError(422, 'IMAGE_OUT_OF_SCOPE', 'Out of scope')),
    'Ảnh không phải là bò hoặc vùng da bò. Vui lòng chụp rõ vùng da của bò.',
  );
  assert.equal(
    scanError(new ApiError(422, 'IMAGE_SCOPE_UNCERTAIN', 'Uncertain scope')),
    'Không xác định rõ vùng da bò trong ảnh. Vui lòng chụp lại gần và rõ hơn.',
  );
  assert.equal(
    scanError(new ApiError(422, 'OTHER_422', 'Validation error')),
    'Ảnh chụp không đúng phạm vi vùng da bò. Vui lòng chụp lại.',
  );
});

test('scanError maps HTTP 429 to rate limit message', () => {
  const err = new ApiError(429, 'RATE_LIMITED', 'Too Many Requests');
  assert.equal(scanError(err), 'Đã hết lượt quét trong lúc này. Đợi một chút rồi thử lại.');
});

test('scanError maps HTTP 502, 503, 504 to AI server maintenance message', () => {
  assert.equal(
    scanError(new ApiError(502, 'BAD_GATEWAY', 'Bad Gateway')),
    'Máy chủ AI đang bận hoặc tạm dừng. Thử lại sau ít phút.',
  );
  assert.equal(
    scanError(new ApiError(503, 'SERVICE_UNAVAILABLE', 'Service Unavailable')),
    'Máy chủ AI đang bận hoặc tạm dừng. Thử lại sau ít phút.',
  );
  assert.equal(
    scanError(new ApiError(504, 'GATEWAY_TIMEOUT', 'Gateway Timeout')),
    'Máy chủ AI đang bận hoặc tạm dừng. Thử lại sau ít phút.',
  );
});

test('scanError falls back to generic network error for non-ApiError instances', () => {
  assert.equal(
    scanError(new Error('Network request failed')),
    'Không gửi được ảnh. Kiểm tra mạng rồi thử lại.',
  );
  assert.equal(scanError('Random error'), 'Không gửi được ảnh. Kiểm tra mạng rồi thử lại.');
});

test('English Vision results and upload errors follow the active app language', () => {
  i18n.load({ en, vi });
  i18n.activate('en');
  try {
    const suspect = resultCopy({ isHealthy: false } as VisionResult);
    assert.equal(suspect.tone, 'alert');
    assert.equal(suspect.title, 'Possible lumpy skin disease');
    assert.match(suspect.advice, /not a diagnosis/);
    const normal = resultCopy({ isHealthy: true } as VisionResult);
    assert.equal(normal.title, 'No visible skin changes');
    assert.match(normal.advice, /keep monitoring/i);
    assert.equal(
      scanError(new ApiError(422, 'IMAGE_SCOPE_UNCERTAIN', 'Internal message')),
      'The image does not clearly show cattle skin. Try a closer, sharper photo.',
    );
  } finally {
    i18n.activate('vi');
  }
});
test('rejected input needs a different photo, but a temporary outage can reuse the current photo', () => {
  assert.equal(requiresNewScanPhoto(new ApiError(422, 'IMAGE_SCOPE_UNCERTAIN')), true);
  assert.equal(requiresNewScanPhoto(new ApiError(422, 'IMAGE_OUT_OF_SCOPE')), true);
  assert.equal(requiresNewScanPhoto(new ApiError(400, 'INVALID_INPUT')), true);
  assert.equal(requiresNewScanPhoto(new ApiError(503, 'SERVICE_UNAVAILABLE')), false);
  assert.equal(requiresNewScanPhoto(new TypeError('Network request failed')), false);
});
