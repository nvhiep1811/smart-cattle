import { translate } from '@smartcattle/i18n';
import { ApiError } from '../../../api/errors.ts';
import { NoFarmError } from '../hooks/profile.ts';

export function loginError(err: unknown): string {
  if (err instanceof NoFarmError) return err.message;
  if (err instanceof ApiError) {
    // A phone already signed in opens with no signal; signing in again needs the server.
    if (err.status === 0)
      return translate(
        /*i18n*/ {
          id: 'field.labels.offline',
          message: 'Không có mạng. Cần có mạng để đăng nhập.',
        },
      );
    if (err.status === 401 || err.status === 400)
      return translate(
        /*i18n*/ { id: 'field.labels.credentials', message: 'Tài khoản hoặc mật khẩu chưa đúng.' },
      );
    if (err.status === 403)
      return translate(
        /*i18n*/ {
          id: 'field.labels.locked',
          message: 'Tài khoản đang bị khoá. Liên hệ chủ trại.',
        },
      );
    // Five wrong passwords lock the account for up to 15 minutes (and an address for a minute).
    if (err.status === 429)
      return translate(
        /*i18n*/ {
          id: 'field.labels.limit',
          message: 'Thử quá nhiều lần. Đợi vài phút (tối đa 15 phút) rồi thử lại.',
        },
      );
    return err.message;
  }
  return translate(
    /*i18n*/ { id: 'field.labels.failed', message: 'Không đăng nhập được. Thử lại sau.' },
  );
}
