import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { AlertTriangle } from 'lucide-react';
import { errorMessage as apiErrorText } from '@smartcattle/i18n';
import { ApiError } from '@/api/http';
import { Button } from './Button';
import { EmptyState } from './EmptyState';

interface QueryStateProps {
  isLoading: boolean;
  error: unknown;
  isEmpty?: boolean;
  onRetry?: () => void;
  empty?: { title: string; description?: string; action?: React.ReactNode; icon?: React.ReactNode };
  /** Skeleton to show while loading; defaults to three grey bars. */
  skeleton?: React.ReactNode;
  children: React.ReactNode;
}

// A Core error reads by its code; anything else (network down, CORS) is a connection problem.
const errorMessage = (error: unknown) =>
  error instanceof ApiError ? apiErrorText(error.code, error.status) : apiErrorText(null, 0);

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
  const { t } = useLingui();
  if (isLoading) {
    return (
      skeleton ?? (
        <div aria-busy="true" aria-label={t`Đang tải`} className="flex flex-col gap-3">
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
              {t`Thử lại`}
            </Button>
          )}
        </div>
      </div>
    );
  }
  if (isEmpty && empty)
    return (
      <EmptyState
        icon={empty.icon}
        title={empty.title}
        description={empty.description}
        action={empty.action}
      />
    );
  return <>{children}</>;
};
