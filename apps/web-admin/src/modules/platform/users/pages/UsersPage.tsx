import { useLingui } from '@lingui/react/macro';
import { Activity, Building2, ScrollText, Users } from 'lucide-react';
import React from 'react';
import { Link, useLocation, useParams, useSearchParams } from 'react-router-dom';
import { EmptyState } from '@/components/ui/EmptyState';
import { glassCardClass, panelClass } from '@/components/ui/classes';
import { useAccounts } from '@/hooks/queries/admin/useAccounts';
import { useNetworkSummary } from '@/hooks/queries/admin/useActivity';
import { PlatformCanvas } from '@/layouts/platform/PlatformCanvas';
import { formatNumber } from '@/utils/format';
import { AccountDetail } from '../components/Details';
import { AccountList, type AccountFilter } from '../components/Lists';
import { LogBoard } from '../components/LogBoard';
import { TrafficBoard } from '../components/TrafficBoard';
import { FarmsBoard } from '../components/network/FarmsBoard';

const ACCOUNT_FILTERS: AccountFilter[] = ['all', 'active', 'locked', 'idle'];

/**
 * Người dùng: every account, who works on which farm, how the platform is used, and what happened. Four tabs on one
 * bar — Người dùng (list beside the chosen account), Trang trại (the farm map or cards beside a panel), Lưu lượng
 * (use over 7/30/90 days) and Nhật ký (account, farm and payment events). Choices live in the path and query string,
 * so links and the back button keep them.
 */
export const UsersPage: React.FC = () => {
  const { t } = useLingui();
  const { pathname } = useLocation();
  const { accountId, farmId } = useParams();
  const [params, setParams] = useSearchParams();
  const tab = pathname.startsWith('/users/farms')
    ? 'farms'
    : pathname.startsWith('/users/traffic')
      ? 'traffic'
      : pathname.startsWith('/users/log')
        ? 'log'
        : 'accounts';
  const query = params.get('q') ?? '';
  const filterParam = params.get('f') ?? 'all';
  const accountFilter = (ACCOUNT_FILTERS as string[]).includes(filterParam)
    ? (filterParam as AccountFilter)
    : 'all';
  const search = params.toString() ? `?${params.toString()}` : '';
  const set = (key: 'q' | 'f', value: string) => {
    const next = new URLSearchParams(params);
    if (value && value !== 'all') next.set(key, value);
    else next.delete(key);
    setParams(next, { replace: true });
  };

  // Totals for the tab bar; the same queries the tabs use, so they share the cache.
  const accounts = useAccounts('', undefined);
  const network = useNetworkSummary();
  const tabs = [
    {
      key: 'accounts',
      to: '/users',
      icon: Users,
      label: t`Người dùng`,
      count: accounts.data?.page.totalElements,
    },
    {
      key: 'farms',
      to: '/users/farms',
      icon: Building2,
      label: t`Trang trại`,
      count: network.data?.farms,
    },
    { key: 'traffic', to: '/users/traffic', icon: Activity, label: t`Lưu lượng` },
    { key: 'log', to: '/users/log', icon: ScrollText, label: t`Nhật ký` },
  ];

  return (
    <PlatformCanvas label={t`Người dùng và trang trại`}>
      <div className="flex shrink-0 items-center">
        <nav
          aria-label={t`Người dùng và trang trại`}
          className={`${glassCardClass} inline-flex max-w-full items-center gap-1 overflow-x-auto rounded-full p-1 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden`}
        >
          {tabs.map((item) => {
            const on = item.key === tab;
            return (
              <Link
                key={item.key}
                to={item.to}
                aria-current={on ? 'page' : undefined}
                className={`inline-flex h-9 shrink-0 items-center gap-2 whitespace-nowrap rounded-full px-4 text-[13.5px] no-underline transition-colors focus-visible:outline-2 focus-visible:outline-focus ${
                  on
                    ? 'bg-brand font-bold text-on-brand shadow-xs'
                    : 'font-semibold text-ink-muted hover:bg-surface-sunken hover:text-ink'
                }`}
              >
                <item.icon className="h-4 w-4" aria-hidden />
                {item.label}
                {item.count != null && (
                  <span
                    className={`rounded-full px-1.5 py-0.5 text-[11.5px] font-bold leading-none tabular-nums ${
                      on ? 'bg-white/20 text-white' : 'bg-surface-sunken text-ink-muted'
                    }`}
                  >
                    {formatNumber(item.count)}
                  </span>
                )}
              </Link>
            );
          })}
        </nav>
      </div>
      {tab === 'farms' ? (
        <FarmsBoard farmId={farmId} />
      ) : tab === 'traffic' ? (
        <TrafficBoard />
      ) : tab === 'log' ? (
        <LogBoard />
      ) : (
        <div className="flex min-h-0 flex-1 gap-4">
          <aside
            className={`${accountId ? 'hidden lg:flex' : 'flex'} ${panelClass} w-full shrink-0 flex-col bg-surface lg:w-[380px]`}
          >
            <AccountList
              query={query}
              filter={accountFilter}
              selectedId={accountId}
              search={search}
              onQuery={(q) => set('q', q)}
              onFilter={(f) => set('f', f)}
            />
          </aside>
          {accountId ? (
            <div className={`${panelClass} flex min-h-0 min-w-0 flex-1 bg-surface`}>
              <AccountDetail key={accountId} id={accountId} search={search} />
            </div>
          ) : (
            <div
              className={`${panelClass} hidden flex-1 items-center justify-center bg-surface p-8 lg:flex`}
            >
              <EmptyState
                icon={<Users className="h-6 w-6" aria-hidden />}
                title={t`Chọn một người dùng`}
                description={t`Thông tin tài khoản, các trại họ sở hữu hoặc đang làm, và nhịp hoạt động sẽ mở ở đây.`}
              />
            </div>
          )}
        </div>
      )}
    </PlatformCanvas>
  );
};

export default UsersPage;
