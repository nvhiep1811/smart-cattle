import { ApiError } from '../../../api/errors.ts';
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
      tag: 'Không thấy dấu hiệu bệnh',
      title: 'Da bình thường',
      advice:
        'Vẫn theo dõi con này như thường ngày. Nếu thấy nốt sần hay sốt, quét lại hoặc báo chủ trại.',
    };
  }
  return {
    tone: 'alert' as const,
    tag: 'LSD · viêm da nổi cục',
    title: 'Nghi viêm da nổi cục',
    advice:
      'Cách ly con này, đo nhiệt độ và báo chủ trại hoặc thú y ngay. Đây là gợi ý của AI, chưa phải chẩn đoán.',
  };
}

export function scanError(err: unknown): string {
  if (err instanceof ApiError) {
    if (err.status === 400) return 'Ảnh không hợp lệ. Chụp lại ảnh JPEG hoặc PNG dưới 5 MB.';
    if (err.status === 403) return 'Tài khoản hoặc gói dịch vụ chưa được dùng quét da AI.';
    if (err.status === 409) return 'Con bò này không còn trong trại.';
    if (err.status === 422) {
      if (err.code === 'IMAGE_OUT_OF_SCOPE') {
        return 'Ảnh không phải là bò hoặc vùng da bò. Vui lòng chụp rõ vùng da của bò.';
      }
      if (err.code === 'IMAGE_SCOPE_UNCERTAIN') {
        return 'Không xác định rõ vùng da bò trong ảnh. Vui lòng chụp lại gần và rõ hơn.';
      }
      return 'Ảnh chụp không đúng phạm vi vùng da bò. Vui lòng chụp lại.';
    }
    if (err.status === 429) return 'Đã hết lượt quét trong lúc này. Đợi một chút rồi thử lại.';
    if (err.status === 503 || err.status === 502 || err.status === 504)
      return 'Máy chủ AI đang bận hoặc tạm dừng. Thử lại sau ít phút.';
    return err.message;
  }
  return 'Không gửi được ảnh. Kiểm tra mạng rồi thử lại.';
}
