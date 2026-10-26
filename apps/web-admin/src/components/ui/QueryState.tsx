import React from 'react';
import { AlertTriangle } from 'lucide-react';
import { ApiError } from '@/api/http';
import { Button } from './Button';
import { EmptyState } from './EmptyState';

interface QueryStateProps {
  isLoading: boolean;
  error: unknown;
  isEmpty?: boolean;
  onRetry?: () => void;
  empty?: { title: string; description?: string };
  /** Skeleton to show while loading; defaults to three grey bars. */
  skeleton?: React.ReactNode;
  children: React.ReactNode;
}

const errorMessage = (error: unknown) => {
  if (error instanceof ApiError) {
    if (error.status === 401) return 'Phiên đăng nhập đã hết hạn. Đăng nhập lại để tiếp tục.';
    if (error.status === 403) return 'Tài khoản không có quyền xem dữ liệu này.';
    if (error.status === 404) return 'Không tìm thấy dữ liệu.';
    if (error.status === 429) return 'Thao tác quá nhanh. Đợi một chút rồi thử lại.';
  }
  return 'Không tải được dữ liệu. Kiểm tra kết nối hoặc trạng thái Core API rồi thử lại.';
};

/** Every data block renders the same four states: loading, error, empty, data. */
export const QueryState: React.FC<QueryStateProps> = ({
  isLoading,
  error,
  isEmpty,
  onRetry,
  empty,
  skeleton,
  children,
}) => {
  if (isLoading) {
    return (
      skeleton ?? (
        <div aria-busy="true" aria-label="Đang tải" className="flex flex-col gap-3">
          {[0, 1, 2].map((i) => (
            <div key={i} className="h-12 rounded-2xl bg-surface-sunken animate-pulse" />
          ))}
        </div>
      )
    );
  }
  if (error) {
    return (
      <div
        role="alert"
        className="flex items-start gap-3 p-4 rounded-2xl border border-danger/30 bg-danger/5"
      >
        <AlertTriangle
          className="w-[18px] h-[18px] mt-px shrink-0 text-danger"
          aria-hidden="true"
        />
        <div className="flex flex-col gap-2">
          <span className="text-sm leading-5 text-ink">{errorMessage(error)}</span>
          {onRetry && (
            <Button variant="secondary" size="sm" onClick={onRetry} className="self-start">
              Thử lại
            </Button>
          )}
        </div>
      </div>
    );
  }
  if (isEmpty && empty) return <EmptyState title={empty.title} description={empty.description} />;
  return <>{children}</>;
};
