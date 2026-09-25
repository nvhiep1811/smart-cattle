import { ApiError } from '@/api/http';

/** Message for a failed ticket command; 409 means the ticket changed since it was loaded. */
export const actionErrorText = (error: unknown) => {
  if (error instanceof ApiError && error.status === 409)
    return 'Ticket vừa được cập nhật ở nơi khác. Đã tải lại, bạn thử lại nhé.';
  if (error instanceof ApiError && error.status < 500) return error.message;
  return 'Không kết nối được máy chủ.';
};
