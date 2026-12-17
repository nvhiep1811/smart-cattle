import { useLingui } from '@lingui/react/macro';
import { Search, ShieldCheck } from 'lucide-react';
import React, { useDeferredValue } from 'react';
import { Link } from 'react-router-dom';
import { Avatar } from '@/components/ui/Avatar';
import { FilterMenu } from '@/components/ui/FilterMenu';
import { QueryState } from '@/components/ui/QueryState';
import { useAccounts } from '@/hooks/queries/admin/useAccounts';
import { accountState, farmsSummary, seenAgo } from '../labels';

/** Search box and the round filter menu above a list. */
const ListTools: React.FC<{
  query: string;
  onQuery: (q: string) => void;
  placeholder: string;
  children: React.ReactNode;
}> = ({ query, onQuery, placeholder, children }) => (
  <div className="flex h-14 shrink-0 items-center gap-2 border-b border-line px-4">
    <label className="flex h-9 min-w-0 flex-1 items-center gap-2 rounded-[10px] bg-surface-sunken px-3 text-ink-muted">
      <Search className="h-4 w-4 shrink-0" aria-hidden />
      <span className="sr-only">{placeholder}</span>
      <input
        type="search"
        value={query}
        onChange={(e) => onQuery(e.target.value)}
        placeholder={placeholder}
        className="min-w-0 flex-1 border-0 bg-transparent text-[13.5px] text-ink outline-none placeholder:text-ink-placeholder"
      />
    </label>
    {children}
  </div>
);

const Dot: React.FC<{ dot: string; text: string; label: string }> = ({ dot, text, label }) => (
  <span className={`inline-flex shrink-0 items-center gap-1.5 text-[11.5px] font-semibold ${text}`}>
    <span aria-hidden className={`h-1.5 w-1.5 rounded-full ${dot}`} />
    {label}
  </span>
);

export type AccountFilter = 'all' | 'active' | 'locked' | 'idle';

/** Accounts newest first: name, email, farms they own or work on, and whether they can sign in. */
export const AccountList: React.FC<{
  query: string;
  filter: AccountFilter;
  selectedId?: string;
  /** The page's query string, kept on every row link so the search and filter survive. */
  search: string;
  onQuery: (q: string) => void;
  onFilter: (f: AccountFilter) => void;
}> = ({ query, filter, selectedId, search, onQuery, onFilter }) => {
  const { t } = useLingui();
  // The list follows the typing a beat behind, so each keystroke does not cost a request.
  const typed = useDeferredValue(query.trim());
  const accounts = useAccounts(
    typed,
    filter === 'active' ? true : filter === 'locked' ? false : undefined,
    filter === 'idle' ? 30 : undefined,
  );
  const items = accounts.data?.items ?? [];
  return (
    <>
      <ListTools query={query} onQuery={onQuery} placeholder={t`Tìm tên, tên đăng nhập, email`}>
        <FilterMenu
          label={t`Lọc tài khoản`}
          value={filter}
          allKey="all"
          onChange={onFilter}
          align="right"
          options={[
            { key: 'all', label: t`Tất cả` },
            { key: 'active', label: t`Đang hoạt động` },
            { key: 'locked', label: t`Đã khoá` },
            { key: 'idle', label: t`30 ngày chưa vào` },
          ]}
        />
      </ListTools>
      <div className="min-h-0 flex-1 overflow-y-auto [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
        <QueryState
          isLoading={accounts.isLoading}
          error={accounts.error}
          onRetry={() => void accounts.refetch()}
          isEmpty={!items.length}
          empty={{ title: query ? t`Không có tài khoản khớp` : t`Chưa có tài khoản` }}
        >
          <ul className="m-0 list-none p-0">
            {items.map((a) => {
              const name = a.displayName || a.username;
              const state = accountState(a.enabled);
              const on = a.id === selectedId;
              return (
                <li key={a.id}>
                  <Link
                    to={{ pathname: `/users/${a.id}`, search }}
                    aria-current={on ? 'page' : undefined}
                    className={`flex items-center gap-3 border-b border-line px-4 py-3 no-underline hover:bg-surface-sunken ${on ? 'bg-surface-sunken' : ''}`}
                  >
                    <Avatar name={name} size={36} />
                    <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                      <span className="flex min-w-0 items-center gap-1.5">
                        <span className="truncate text-[14px] font-bold text-ink">{name}</span>
                        {a.platformRole === 'SUPER_ADMIN' && (
                          <ShieldCheck
                            className="h-3.5 w-3.5 shrink-0 text-brand-ink"
                            aria-label={t`Super Admin`}
                          />
                        )}
                      </span>
                      <span className="truncate text-[12px] text-ink-muted">
                        {a.email || `@${a.username}`}
                      </span>
                      <span className="flex min-w-0 items-center justify-between gap-2">
                        <span className="truncate text-[12px] text-ink-muted">
                          {farmsSummary(a.ownedFarms, a.workerFarms)} · {seenAgo(a.lastSeenAt)}
                        </span>
                        <Dot {...state} />
                      </span>
                    </span>
                  </Link>
                </li>
              );
            })}
          </ul>
          {accounts.data && accounts.data.page.totalElements > items.length && (
            <p className="m-0 px-4 py-3 text-center text-[12px] text-ink-muted">
              {t`Đang hiện ${{ itemCount: items.length }}/${{ accountCount: accounts.data.page.totalElements }}; tìm để thu hẹp.`}
            </p>
          )}
        </QueryState>
      </div>
    </>
  );
};
