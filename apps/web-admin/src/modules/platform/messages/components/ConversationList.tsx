import { useLingui, Trans } from '@lingui/react/macro';
import React, { useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { Search } from 'lucide-react';
import type { PlatformFarm } from '@/api/admin/farms';
import type { Conversation } from '@/api/admin/support';
import { Avatar } from '@/components/ui/Avatar';
import { Button } from '@/components/ui/Button';
import { QueryState } from '@/components/ui/QueryState';
import { formatInboxTime } from '@/utils/format';
import { Select } from '@/components/ui/Select';

// Case- and accent-insensitive match, so "dong xanh" finds "Đồng Xanh".
const fold = (text: string) =>
  text
    .normalize('NFD')
    .replace(/\p{Diacritic}/gu, '')
    .replace(/đ/gi, 'd')
    .toLowerCase();

interface ConversationListProps {
  farmOptions: PlatformFarm[];
  farmFilter?: string;
  onFarmFilterChange: (farmId: string | undefined) => void;
  /** Query string kept on conversation links so the filter survives opening one. */
  linkSearch: string;
  conversations: Conversation[];
  total: number;
  farms: Map<string, PlatformFarm>;
  selectedId?: string;
  isLoading: boolean;
  error: unknown;
  onRetry: () => void;
  hasNextPage: boolean;
  isFetchingNextPage: boolean;
  onLoadMore: () => void;
}

export const ConversationList: React.FC<ConversationListProps> = ({
  farmOptions,
  farmFilter,
  onFarmFilterChange,
  linkSearch,
  conversations,
  total,
  farms,
  selectedId,
  isLoading,
  error,
  onRetry,
  hasNextPage,
  isFetchingNextPage,
  onLoadMore,
}) => {
  const { t } = useLingui();
  const [search, setSearch] = useState('');
  const visible = useMemo(() => {
    const needle = fold(search.trim());
    if (!needle) return conversations;
    return conversations.filter((c) => fold(farms.get(c.farmId)?.name ?? '').includes(needle));
  }, [conversations, farms, search]);

  return (
    <div className="flex flex-col min-h-0 h-full">
      <div className="flex flex-col gap-3 px-4 pt-6 pb-3 sm:px-5">
        <div className="flex items-baseline justify-between gap-2">
          <h1 className="m-0 font-display text-2xl leading-8 font-bold text-ink">
            <Trans>Hộp thư</Trans>
          </h1>
          {total > 0 && (
            <span className="text-xs leading-4 font-semibold text-ink-muted tabular-nums">
              <Trans>{total} hội thoại</Trans>
            </span>
          )}
        </div>
        <label className="relative flex items-center">
          <span className="sr-only">
            <Trans>Tìm theo tên trang trại</Trans>
          </span>
          <Search
            className="absolute left-3.5 w-4 h-4 text-ink-muted pointer-events-none"
            aria-hidden="true"
          />
          <input
            type="search"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder={t`Tìm theo tên trang trại…`}
            className="w-full pl-10 pr-3.5 py-2.5 rounded-2xl bg-surface-sunken border border-transparent text-sm leading-5 text-ink placeholder:text-ink-muted focus-visible:outline-2 focus-visible:outline-focus focus-visible:bg-surface focus-visible:border-line-strong"
          />
        </label>
        <div className="flex items-center gap-2">
          <label htmlFor="inbox-farm" className="text-xs leading-4 font-bold text-ink-muted">
            <Trans>Trang trại</Trans>
          </label>
          <Select
            id="inbox-farm"
            value={farmFilter ?? ''}
            onChange={(v) => onFarmFilterChange(v || undefined)}
            options={[
              { value: '', label: t`Tất cả trang trại` },
              ...farmOptions.map((f) => ({ value: f.id, label: f.name })),
            ]}
            className="flex-1"
          />
        </div>
      </div>

      <div className="relative flex-1 min-h-0 overflow-y-auto px-2 pb-4 sm:px-3">
        <QueryState
          isLoading={isLoading}
          error={error}
          onRetry={onRetry}
          isEmpty={conversations.length === 0}
          empty={{
            title: farmFilter ? t`Trang trại này chưa có hội thoại` : t`Chưa có tin nhắn nào`,
            description: t`Khi chủ trại hoặc nhân viên gửi câu hỏi, góp ý hay khiếu nại, hội thoại sẽ hiện ở đây.`,
          }}
        >
          {visible.length === 0 ? (
            <p className="m-0 px-3 py-6 text-sm leading-5 text-ink-muted text-center">
              <Trans>Không có trang trại nào khớp “</Trans>
              {search.trim()}”.
            </p>
          ) : (
            <ul className="m-0 p-0 list-none flex flex-col gap-1">
              {visible.map((c) => {
                const farm = farms.get(c.farmId);
                const name = farm?.name ?? t`Đang tải trang trại…`;
                const active = c.id === selectedId;
                return (
                  <li key={c.id}>
                    <Link
                      to={`/messages/${c.id}${linkSearch}`}
                      aria-current={active ? 'page' : undefined}
                      className={`grid grid-cols-[44px_minmax(0,1fr)_auto] gap-x-3 items-start p-3 rounded-2xl no-underline transition-colors focus-visible:outline-2 focus-visible:outline-focus ${
                        active ? 'bg-brand-soft' : 'hover:bg-surface-sunken'
                      }`}
                    >
                      <Avatar name={farm?.name ?? '?'} size={44} />
                      <div className="flex flex-col gap-0.5 min-w-0">
                        <span className="text-sm leading-5 font-bold text-ink truncate">
                          {name}
                        </span>
                        <span className="text-xs leading-4 text-ink-muted truncate">
                          {farm?.address ?? t`Chưa có địa chỉ`}
                        </span>
                        <span className="text-xs leading-4 font-semibold text-ink-muted">
                          {c.messageCount} <Trans>tin nhắn</Trans>
                        </span>
                      </div>
                      <time
                        dateTime={c.updatedAt}
                        className="text-[11px] leading-4 font-medium text-ink-muted whitespace-nowrap"
                      >
                        {formatInboxTime(c.updatedAt)}
                      </time>
                    </Link>
                  </li>
                );
              })}
            </ul>
          )}
          {hasNextPage && (
            <div className="flex justify-center pt-3">
              <Button
                variant="secondary"
                size="sm"
                onClick={onLoadMore}
                disabled={isFetchingNextPage}
              >
                {isFetchingNextPage ? t`Đang tải…` : t`Tải thêm hội thoại`}
              </Button>
            </div>
          )}
        </QueryState>
      </div>
    </div>
  );
};
