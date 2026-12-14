import { translate } from '@smartcattle/i18n';
import { ApiError } from '../../../api/errors.ts';
import { isQuotaError } from '../../../utils/aiQuota.ts';
import { invariant } from '../../../utils/invariants.ts';
import type { VisionResult } from '../../../api/scan.api.ts';

/** The model's two labels in the words a farm worker uses. */
export function resultCopy(result: VisionResult) {
  invariant(
    result && typeof result.isHealthy === 'boolean',
    'resultCopy requires a valid VisionResult with boolean isHealthy',
  );
  if (result.isHealthy) {
    return {
      tone: 'ok' as const,
      tag: translate(/*i18n*/ { id: 'scan.healthy.tag', message: 'Không thấy dấu hiệu bệnh' }),
      title: translate(/*i18n*/ { id: 'scan.healthy.title', message: 'Da bình thường' }),
      advice: translate(
        /*i18n*/ {
          id: 'scan.healthy.advice',
          message:
            'Vẫn theo dõi con này như thường ngày. Nếu thấy nốt sần hay sốt, quét lại hoặc báo chủ trại.',
        },
      ),
    };
  }
  return {
    tone: 'alert' as const,
    tag: translate(/*i18n*/ { id: 'scan.lsd.tag', message: 'LSD · viêm da nổi cục' }),
    title: translate(/*i18n*/ { id: 'scan.lsd.title', message: 'Nghi viêm da nổi cục' }),
    advice: translate(
      /*i18n*/ {
        id: 'scan.lsd.advice',
        message:
          'Cách ly con này, đo nhiệt độ và báo chủ trại hoặc thú y ngay. Đây là gợi ý của AI, chưa phải chẩn đoán.',
      },
    ),
  };
}

/** A new photo can fix rejected input; sending the very same image cannot. */
export function requiresNewScanPhoto(err: unknown): boolean {
  return err instanceof ApiError && (err.status === 400 || err.status === 422);
}

export function scanError(err: unknown): string {
  if (err instanceof ApiError) {
    if (isQuotaError(err))
      return translate(/*i18n*/ { id: 'scan.error.quota', message: 'Đã hết lượt quét da AI.' });
    if (err.status === 400)
      return translate(
        /*i18n*/ {
          id: 'scan.error.invalid',
          message: 'Ảnh không hợp lệ. Chụp lại ảnh JPEG hoặc PNG dưới 5 MB.',
        },
      );
    if (err.status === 403)
      return translate(
        /*i18n*/ {
          id: 'scan.error.forbidden',
          message: 'Tài khoản hoặc gói dịch vụ chưa được dùng quét da AI.',
        },
      );
    if (err.status === 409)
      return translate(
        /*i18n*/ { id: 'scan.error.departed', message: 'Con bò này không còn trong trại.' },
      );
    if (err.status === 422) {
      if (err.code === 'IMAGE_OUT_OF_SCOPE') {
        return translate(
          /*i18n*/ {
            id: 'scan.error.notCattle',
            message: 'Ảnh không phải là bò hoặc vùng da bò. Vui lòng chụp rõ vùng da của bò.',
          },
        );
      }
      if (err.code === 'IMAGE_SCOPE_UNCERTAIN') {
        return translate(
          /*i18n*/ {
            id: 'scan.error.uncertain',
            message: 'Không xác định rõ vùng da bò trong ảnh. Vui lòng chụp lại gần và rõ hơn.',
          },
        );
      }
      return translate(
        /*i18n*/ {
          id: 'scan.error.scope',
          message: 'Ảnh chụp không đúng phạm vi vùng da bò. Vui lòng chụp lại.',
        },
      );
    }
    if (err.status === 429)
      return translate(
        /*i18n*/ {
          id: 'scan.error.limit',
          message: 'Đã hết lượt quét trong lúc này. Đợi một chút rồi thử lại.',
        },
      );
    if (err.status === 503 || err.status === 502 || err.status === 504)
      return translate(
        /*i18n*/ {
          id: 'scan.error.unavailable',
          message: 'Máy chủ AI đang bận hoặc tạm dừng. Thử lại sau ít phút.',
        },
      );
    return err.message;
  }
  return translate(
    /*i18n*/ {
      id: 'scan.error.network',
      message: 'Không gửi được ảnh. Kiểm tra mạng rồi thử lại.',
    },
  );
}
