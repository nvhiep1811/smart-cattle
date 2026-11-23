import { useLingui } from '@lingui/react/macro';
import { Building2, Users } from 'lucide-react';
import React from 'react';
import { Link, useLocation, useParams, useSearchParams } from 'react-router-dom';
import { EmptyState } from '@/components/ui/EmptyState';
import { useAccounts, useFarmDirectory } from '@/hooks/queries/admin/useAccounts';
import { formatNumber } from '@/utils/format';
import { AccountDetail, FarmDetail } from '../components/Details';
import { AccountList, FarmList, type AccountFilter, type FarmFilter } from '../components/Lists';

const ACCOUNT_FILTERS: AccountFilter[] = ['all', 'active', 'locked'];
const FARM_FILTERS: FarmFilter[] = ['all', 'ACTIVE', 'SUSPENDED', 'CLOSED'];

/**
 * Người dùng: every account on the platform and every farm, with who owns or works on what. Two tabs on one bar;
 * each is a list beside the selected item (an account with its farms, or a farm with its owner and status history),
 * stacked on narrow screens. Search and filter live in the query string, so links keep them.
 */
export const UsersPage: React.FC = () => {
  const { t } = useLingui();
  const { pathname } = useLocation();
  const { accountId, farmId } = useParams();
  const [params, setParams] = useSearchParams();
  const farmsTab = pathname.startsWith('/users/farms');
  const query = params.get('q') ?? '';
  const filterParam = params.get('f') ?? 'all';
  const accountFilter = (ACCOUNT_FILTERS as string[]).includes(filterParam)
    ? (filterParam as AccountFilter)
    : 'all';
  const farmFilter = (FARM_FILTERS as string[]).includes(filterParam)
    ? (filterParam as FarmFilter)
    : 'all';
  const search = params.toString() ? `?${params.toString()}` : '';
  const set = (key: 'q' | 'f', value: string) => {
    const next = new URLSearchParams(params);
    if (value && value !== 'all') next.set(key, value);
    else next.delete(key);
    setParams(next, { replace: true });
  };
  const selected = farmsTab ? farmId : accountId;

  // Totals for the tab bar: the unfiltered lists (also what each tab shows first, so they share the cache).
  const accounts = useAccounts('', undefined);
  const farms = useFarmDirectory('', undefined);
  const tabs = [
    {
      to: '/users',
      on: !farmsTab,
      icon: Users,
      label: t`Người dùng`,
      count: accounts.data?.page.totalElements,
    },
    {
      to: '/users/farms',
      on: farmsTab,
      icon: Building2,
      label: t`Trang trại`,
      count: farms.data?.page.totalElements,
    },
  ];

  return (
    <div className="flex h-full min-h-0 flex-col bg-surface">
      <nav
        aria-label={t`Người dùng và trang trại`}
        className="flex h-[52px] shrink-0 items-stretch gap-6 border-b border-line px-5"
      >
        {tabs.map((tab) => (
          <Link
            key={tab.to}
            to={tab.to}
            aria-current={tab.on ? 'page' : undefined}
            className={`relative flex items-center gap-2 text-[14px] no-underline ${
              tab.on
                ? 'font-bold text-ink after:absolute after:inset-x-0 after:-bottom-px after:h-0.5 after:rounded-full after:bg-ink'
                : 'font-semibold text-ink-muted hover:text-ink'
            }`}
          >
            <tab.icon className="h-4 w-4" aria-hidden />
            {tab.label}
            {tab.count != null && (
              <span className="text-[12.5px] font-semibold tabular-nums text-ink-muted">
                {formatNumber(tab.count)}
              </span>
            )}
          </Link>
        ))}
      </nav>
      <div className="flex min-h-0 flex-1">
        <aside
          className={`${selected ? 'hidden lg:flex' : 'flex'} w-full shrink-0 flex-col border-r border-line lg:w-[380px]`}
        >
          {farmsTab ? (
            <FarmList
              query={query}
              filter={farmFilter}
              selectedId={farmId}
              search={search}
              onQuery={(q) => set('q', q)}
              onFilter={(f) => set('f', f)}
            />
          ) : (
            <AccountList
              query={query}
              filter={accountFilter}
              selectedId={accountId}
              search={search}
              onQuery={(q) => set('q', q)}
              onFilter={(f) => set('f', f)}
            />
          )}
        </aside>
        {farmsTab && farmId ? (
          <FarmDetail key={farmId} id={farmId} search={search} />
        ) : !farmsTab && accountId ? (
          <AccountDetail key={accountId} id={accountId} search={search} />
        ) : (
          <div className="hidden flex-1 items-center justify-center bg-ground p-8 lg:flex">
            <EmptyState
              icon={
                farmsTab ? (
                  <Building2 className="h-6 w-6" aria-hidden />
                ) : (
                  <Users className="h-6 w-6" aria-hidden />
                )
              }
              title={farmsTab ? t`Chọn một trang trại` : t`Chọn một người dùng`}
              description={
                farmsTab
                  ? t`Chủ trại, thành viên, gói và lịch sử tạm ngưng sẽ mở ở đây.`
                  : t`Thông tin tài khoản và các trại họ sở hữu hoặc đang làm sẽ mở ở đây.`
              }
            />
          </div>
        )}
      </div>
    </div>
  );
};

export default UsersPage;
