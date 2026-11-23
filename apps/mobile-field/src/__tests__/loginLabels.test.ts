import assert from 'node:assert/strict';
import test from 'node:test';
import { ApiError } from '../api/errors.ts';
import { loginError } from '../features/auth/utils/labels.ts';
import { NoFarmError } from '../features/auth/hooks/profile.ts';

test('loginError maps HTTP 400 and 401 to account or password incorrect', () => {
  assert.equal(
    loginError(new ApiError(400, 'BAD_REQUEST', 'Bad Request')),
    'Tài khoản hoặc mật khẩu chưa đúng.',
  );
  assert.equal(
    loginError(new ApiError(401, 'UNAUTHORIZED', 'Unauthorized')),
    'Tài khoản hoặc mật khẩu chưa đúng.',
  );
});

test('loginError maps HTTP 403 to account locked message', () => {
  assert.equal(
    loginError(new ApiError(403, 'FORBIDDEN', 'Forbidden')),
    'Tài khoản đang bị khoá. Liên hệ chủ trại.',
  );
});

test('loginError maps HTTP 429 to rate limit message', () => {
  assert.equal(
    loginError(new ApiError(429, 'TOO_MANY_REQUESTS', 'Rate limited')),
    'Thử quá nhiều lần. Đợi vài phút (tối đa 15 phút) rồi thử lại.',
  );
});

test('loginError preserves NoFarmError message', () => {
  assert.equal(
    loginError(new NoFarmError('Tài khoản chưa thuộc trang trại nào đang hoạt động.')),
    'Tài khoản chưa thuộc trang trại nào đang hoạt động.',
  );
});

test('loginError falls back to generic failure message for unknown errors', () => {
  assert.equal(
    loginError(new Error('Unknown server failure')),
    'Không đăng nhập được. Thử lại sau.',
  );
});
