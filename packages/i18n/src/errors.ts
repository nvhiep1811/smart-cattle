import type { MessageDescriptor } from '@lingui/core';
import { translate } from './translate.ts';

// What a person reads when a Core call fails, keyed by the stable ErrorCode (services/core-service
// common/exception/ErrorCode.java). The server's `message` is English developer text and is never shown.
const BY_CODE: Record<string, MessageDescriptor> = {
  INVALID_INPUT: /*i18n*/ {
    id: 'error.INVALID_INPUT',
    message: 'Thông tin chưa hợp lệ, bạn kiểm tra lại nhé.',
  },
  IMAGE_OUT_OF_SCOPE: /*i18n*/ {
    id: 'error.IMAGE_OUT_OF_SCOPE',
    message: 'Ảnh không phải bò hoặc da bò. Chụp gần vùng da cần kiểm tra.',
  },
  IMAGE_SCOPE_UNCERTAIN: /*i18n*/ {
    id: 'error.IMAGE_SCOPE_UNCERTAIN',
    message: 'Chưa nhận ra được ảnh. Chụp lại rõ hơn, đủ sáng.',
  },
  UNAUTHORIZED: /*i18n*/ {
    id: 'error.UNAUTHORIZED',
    message: 'Phiên đăng nhập đã hết hạn. Đăng nhập lại để tiếp tục.',
  },
  FORBIDDEN: /*i18n*/ {
    id: 'error.FORBIDDEN',
    message: 'Bạn không có quyền làm việc này ở trang trại này.',
  },
  RESOURCE_NOT_FOUND: /*i18n*/ {
    id: 'error.RESOURCE_NOT_FOUND',
    message: 'Không tìm thấy dữ liệu, có thể đã bị xoá.',
  },
  AGENT_CONVERSATION_NOT_FOUND: /*i18n*/ {
    id: 'error.AGENT_CONVERSATION_NOT_FOUND',
    message: 'Không tìm thấy cuộc trò chuyện với trợ lý.',
  },
  CONFLICT: /*i18n*/ {
    id: 'error.CONFLICT',
    message: 'Dữ liệu vừa được người khác thay đổi. Tải lại rồi thử lại.',
  },
  SUPPORT_TICKET_QUOTA_EXCEEDED: /*i18n*/ {
    id: 'error.SUPPORT_TICKET_QUOTA_EXCEEDED',
    message: 'Bạn đã đạt giới hạn yêu cầu hỗ trợ. Nhắn thêm vào yêu cầu cũ hoặc thử lại sau.',
  },
  FARM_OWNERSHIP_LIMIT_EXCEEDED: /*i18n*/ {
    id: 'error.FARM_OWNERSHIP_LIMIT_EXCEEDED',
    message: 'Bạn đã sở hữu số trang trại tối đa.',
  },
  KEEPER_TAKEN: /*i18n*/ {
    id: 'error.KEEPER_TAKEN',
    message: 'Người này đang phụ trách một lô khác.',
  },
  KEEPERS_CHANGED: /*i18n*/ {
    id: 'error.KEEPERS_CHANGED',
    message: 'Người phụ trách lô vừa được đổi ở nơi khác. Xem lại rồi lưu.',
  },
  KEEPER_HAS_LOT: /*i18n*/ {
    id: 'error.KEEPER_HAS_LOT',
    message: 'Người này đang phụ trách lô. Chọn người nhận việc để bàn giao lô.',
  },
  BARN_HELD_BY_OTHER_LOT: /*i18n*/ {
    id: 'error.BARN_HELD_BY_OTHER_LOT',
    message: 'Chuồng đang có lô khác. Chọn chuồng của lô này hoặc chuồng trống.',
  },
  TASK_REASSIGNED: /*i18n*/ {
    id: 'error.TASK_REASSIGNED',
    message: 'Việc này đã được bàn giao cho người khác.',
  },
  WORK_TASK_TIME_CONFLICT: /*i18n*/ {
    id: 'error.WORK_TASK_TIME_CONFLICT',
    message: 'Người này đã có việc khác trùng giờ.',
  },
  WORK_TASK_TIME_UNVERIFIED: /*i18n*/ {
    id: 'error.WORK_TASK_TIME_UNVERIFIED',
    message: 'Giờ làm việc cần được kiểm tra hoặc xếp lại.',
  },
  IDEMPOTENCY_REPLAY_EXPIRED: /*i18n*/ {
    id: 'error.IDEMPOTENCY_REPLAY_EXPIRED',
    message: 'Thao tác đã quá hạn và không được thực hiện lại. Thử lại từ đầu.',
  },
  SYNC_CURSOR_INVALID: /*i18n*/ {
    id: 'error.SYNC_CURSOR_INVALID',
    message: 'Đồng bộ bị lệch, đang tải lại dữ liệu.',
  },
  SYNC_SCOPE_CHANGED: /*i18n*/ {
    id: 'error.SYNC_SCOPE_CHANGED',
    message: 'Phạm vi dữ liệu đã đổi, đang tải lại từ đầu.',
  },
  SYNC_BOOTSTRAP_REQUIRED: /*i18n*/ {
    id: 'error.SYNC_BOOTSTRAP_REQUIRED',
    message: 'Dữ liệu ngoại tuyến đã cũ, đang tải lại từ đầu.',
  },
  SYNC_SNAPSHOT_TOO_LARGE: /*i18n*/ {
    id: 'error.SYNC_SNAPSHOT_TOO_LARGE',
    message: 'Dữ liệu quá lớn để lưu ngoại tuyến.',
  },
  NOTIFICATION_NOT_FOUND: /*i18n*/ {
    id: 'error.NOTIFICATION_NOT_FOUND',
    message: 'Không tìm thấy thông báo.',
  },
  SERVICE_PLAN_NOT_FOUND: /*i18n*/ {
    id: 'error.SERVICE_PLAN_NOT_FOUND',
    message: 'Không tìm thấy gói dịch vụ.',
  },
  SUBSCRIPTION_ORDER_NOT_FOUND: /*i18n*/ {
    id: 'error.SUBSCRIPTION_ORDER_NOT_FOUND',
    message: 'Không tìm thấy đơn mua gói.',
  },
  SUBSCRIPTION_ORDER_ALREADY_OPEN: /*i18n*/ {
    id: 'error.SUBSCRIPTION_ORDER_ALREADY_OPEN',
    message:
      'Trại đang có một đơn thanh toán chưa hoàn tất. Hãy mở lại để thanh toán hoặc huỷ đơn cũ trước khi chọn gói mới.',
  },
  SERVICE_PLAN_VERSION_MISMATCH: /*i18n*/ {
    id: 'error.SERVICE_PLAN_VERSION_MISMATCH',
    message:
      'Thông tin hoặc giá gói vừa được cập nhật. Bảng giá đã được tải lại, bạn kiểm tra rồi bấm lại nhé.',
  },
  SERVICE_PLAN_NOT_PURCHASABLE: /*i18n*/ {
    id: 'error.SERVICE_PLAN_NOT_PURCHASABLE',
    message: 'Gói này hiện chưa mở bán hoặc chưa cấu hình đủ hạn mức.',
  },
  SUBSCRIPTION_STATE_CHANGED: /*i18n*/ {
    id: 'error.SUBSCRIPTION_STATE_CHANGED',
    message:
      'Trạng thái gói hiện tại của trại vừa thay đổi. Dữ liệu đã được tải lại, bạn thử lại nhé.',
  },
  FEATURE_NOT_INCLUDED: /*i18n*/ {
    id: 'error.FEATURE_NOT_INCLUDED',
    message: 'Gói hiện tại chưa có tính năng này. Nâng gói để dùng.',
  },
  SUBSCRIPTION_LIMIT_EXCEEDED: /*i18n*/ {
    id: 'error.SUBSCRIPTION_LIMIT_EXCEEDED',
    message: 'Đã chạm giới hạn của gói hiện tại. Nâng gói để thêm.',
  },
  SUBSCRIPTION_POLICY_UNAVAILABLE: /*i18n*/ {
    id: 'error.SUBSCRIPTION_POLICY_UNAVAILABLE',
    message: 'Chưa kiểm tra được gói dịch vụ, thử lại sau ít phút.',
  },
  AI_USAGE_LIMIT_EXCEEDED: /*i18n*/ {
    id: 'error.AI_USAGE_LIMIT_EXCEEDED',
    message: 'Đã hết lượt AI trong khung hiện tại. Chờ khung mới hoặc nâng gói.',
  },
  AI_REQUEST_IN_PROGRESS: /*i18n*/ {
    id: 'error.AI_REQUEST_IN_PROGRESS',
    message: 'AI vẫn đang xử lý, đợi một chút.',
  },
  AI_REQUEST_EXPIRED: /*i18n*/ {
    id: 'error.AI_REQUEST_EXPIRED',
    message: 'Yêu cầu AI đã hết hạn, gửi lại nhé.',
  },
  SERVICE_UNAVAILABLE: /*i18n*/ {
    id: 'error.SERVICE_UNAVAILABLE',
    message: 'Dịch vụ đang tạm gián đoạn, thử lại sau ít phút.',
  },
  USER_NOT_FOUND: /*i18n*/ { id: 'error.USER_NOT_FOUND', message: 'Không tìm thấy tài khoản.' },
  USERNAME_ALREADY_EXISTS: /*i18n*/ {
    id: 'error.USERNAME_ALREADY_EXISTS',
    message: 'Tên đăng nhập đã được dùng.',
  },
  EMAIL_ALREADY_EXISTS: /*i18n*/ {
    id: 'error.EMAIL_ALREADY_EXISTS',
    message: 'Email này đã được đăng ký.',
  },
  INVALID_CREDENTIALS: /*i18n*/ {
    id: 'error.INVALID_CREDENTIALS',
    message: 'Sai tên đăng nhập hoặc mật khẩu.',
  },
  REFRESH_TOKEN_EXPIRED: /*i18n*/ {
    id: 'error.REFRESH_TOKEN_EXPIRED',
    message: 'Phiên đăng nhập đã hết hạn. Đăng nhập lại để tiếp tục.',
  },
  REFRESH_TOKEN_INVALID: /*i18n*/ {
    id: 'error.REFRESH_TOKEN_INVALID',
    message: 'Thiết bị này đã bị đăng xuất. Đăng nhập lại để tiếp tục.',
  },
  INVALID_OLD_PASSWORD: /*i18n*/ {
    id: 'error.INVALID_OLD_PASSWORD',
    message: 'Mật khẩu hiện tại không đúng.',
  },
  INVALID_RESET_TOKEN: /*i18n*/ {
    id: 'error.INVALID_RESET_TOKEN',
    message: 'Liên kết đặt lại mật khẩu không đúng hoặc đã hết hạn.',
  },
  TOO_MANY_REQUESTS: /*i18n*/ {
    id: 'error.TOO_MANY_REQUESTS',
    message: 'Bạn thao tác quá nhanh, đợi một phút rồi thử lại.',
  },
  REQUEST_TOO_LARGE: /*i18n*/ {
    id: 'error.REQUEST_TOO_LARGE',
    message: 'Nội dung hoặc tệp quá lớn.',
  },
  UNSUPPORTED_MEDIA_TYPE: /*i18n*/ {
    id: 'error.UNSUPPORTED_MEDIA_TYPE',
    message: 'Loại tệp này chưa được hỗ trợ.',
  },
  FARM_CHAT_CONVERSATION_NOT_FOUND: /*i18n*/ {
    id: 'error.FARM_CHAT_CONVERSATION_NOT_FOUND',
    message: 'Không tìm thấy cuộc trò chuyện.',
  },
  PASSKEY_REGISTRATION_FAILED: /*i18n*/ {
    id: 'error.PASSKEY_REGISTRATION_FAILED',
    message: 'Không đăng ký được khoá truy cập.',
  },
  PASSKEY_LOGIN_FAILED: /*i18n*/ {
    id: 'error.PASSKEY_LOGIN_FAILED',
    message: 'Không đăng nhập được bằng khoá truy cập.',
  },
  PASSKEY_NOT_FOUND: /*i18n*/ {
    id: 'error.PASSKEY_NOT_FOUND',
    message: 'Không tìm thấy khoá truy cập.',
  },
  INTERNAL_SERVER_ERROR: /*i18n*/ {
    id: 'error.INTERNAL_SERVER_ERROR',
    message: 'Máy chủ gặp lỗi, thử lại sau ít phút.',
  },
};

// When the code is unknown (proxy errors, older servers), the HTTP status still says what kind of failure it was.
const NETWORK = /*i18n*/ {
  id: 'error.NETWORK',
  message: 'Không kết nối được máy chủ. Kiểm tra mạng rồi thử lại.',
};
const BY_STATUS: Record<number, MessageDescriptor> = {
  400: BY_CODE.INVALID_INPUT,
  401: BY_CODE.UNAUTHORIZED,
  403: BY_CODE.FORBIDDEN,
  404: BY_CODE.RESOURCE_NOT_FOUND,
  409: BY_CODE.CONFLICT,
  413: BY_CODE.REQUEST_TOO_LARGE,
  415: BY_CODE.UNSUPPORTED_MEDIA_TYPE,
  429: BY_CODE.TOO_MANY_REQUESTS,
};

/** Text for a failed call in the current language: by ErrorCode, else by HTTP status (0 = no connection). */
export function errorMessage(code: string | null | undefined, status?: number): string {
  const byCode = code ? BY_CODE[code] : undefined;
  if (byCode) return translate(byCode);
  if (status === undefined || status === 0) return translate(NETWORK);
  return translate(
    BY_STATUS[status] ?? (status >= 500 ? BY_CODE.SERVICE_UNAVAILABLE : BY_CODE.INVALID_INPUT),
  );
}
