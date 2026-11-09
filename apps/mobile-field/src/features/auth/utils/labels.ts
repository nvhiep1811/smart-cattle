import { ApiError } from '../../../api/errors.ts';
import { NoFarmError } from '../hooks/profile.ts';

export function loginError(err: unknown): string {
  if (err instanceof NoFarmError) return err.message;
  if (err instanceof ApiError) {
    if (err.status === 401 || err.status === 400) return 'Tài khoản hoặc mật khẩu chưa đúng.';
    if (err.status === 403) return 'Tài khoản đang bị khoá. Liên hệ chủ trại.';
    if (err.status === 429) return 'Thử quá nhiều lần. Đợi một phút rồi thử lại.';
    return err.message;
  }
  return 'Không đăng nhập được. Thử lại sau.';
}

