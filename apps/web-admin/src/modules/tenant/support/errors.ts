import { ApiError } from '@/api/http';

/** Vietnamese text for a failed ticket command. Branches on status/code, never on the server message. */
export const ticketErrorText = (error: unknown) => {
  if (error instanceof ApiError) {
    if (error.code === 'SUPPORT_TICKET_QUOTA_EXCEEDED')
      return 'Bạn đã đạt giới hạn yêu cầu (3 đang mở hoặc 5 mỗi ngày). Nhắn thêm vào yêu cầu cũ hoặc thử lại sau.';
    if (error.status === 409)
      return 'Yêu cầu vừa được cập nhật (hoặc đã tự đóng). Đã tải lại, bạn xem lại nhé.';
    if (error.status === 429) return 'Bạn thao tác quá nhanh, vui lòng đợi một phút.';
    if (error.status === 400) return 'Nội dung chưa hợp lệ, bạn kiểm tra lại nhé.';
    if (error.status === 401) return 'Phiên đăng nhập đã hết hạn. Đăng nhập lại để tiếp tục.';
  }
  return 'Không kết nối được máy chủ, vui lòng thử lại.';
};
