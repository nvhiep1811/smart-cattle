import { useLingui } from '@lingui/react/macro';
import { useQueryClient } from '@tanstack/react-query';
import React, { useCallback, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { QueryState } from '@/components/ui/QueryState';
import { glassBackdropClass } from '@/components/ui/classes';
import { accountKeys, useAccountOverview } from '@/hooks/queries/tenant/useAccount';
import { useServicePlans } from '@/hooks/queries/tenant/useFarmsBilling';
import { useAuth } from '@/hooks/useAuth';
import { useFarmSession } from '@/hooks/useFarmSession';
import { ChangePasswordDialog } from '@/components/domain/ChangePasswordDialog';
import { PasskeyDialog } from '@/components/domain/PasskeyDialog';
import { SessionsDialog } from '@/components/domain/SessionsDialog';
import {
  canChangeToPlan,
  clampCows,
  minCows as minCowsFor,
  type BillingPeriodMonths,
} from '../accountModel';
import { AddFarmDialog } from '../components/AddFarmDialog';
import { ChangePlanDrawer } from '../components/ChangePlanDrawer';
import { HistoryTab } from '../components/HistoryTab';
import { OverviewTab } from '../components/OverviewTab';
import { PlansTab } from '../components/PlansTab';
import { ResumeCheckout } from '../components/ResumeCheckout';

// Design: canvas "Tài khoản" (Tổng quan · Các gói · Lịch sử thanh toán + the Đổi gói drawer). One account, one plan,
// shared by every farm the owner has; the usage meters add the farms up and keep scan and assistant apart.

type Tab = 'overview' | 'plans' | 'history';
const TABS: Tab[] = ['overview', 'plans', 'history'];

export const AccountPage: React.FC = () => {
  const { t } = useLingui();
  const { logout, reloadUser, apiUser, completePasswordChange } = useAuth();
  const client = useQueryClient();
  const navigate = useNavigate();
  const { currentFarmId } = useFarmSession();
  const [params, setParams] = useSearchParams();
  const overview = useAccountOverview(currentFarmId);
  const catalog = useServicePlans();
  const [passkeys, setPasskeys] = useState(false);
  const [sessionsOpen, setSessionsOpen] = useState(false);
  const [changingPassword, setChangingPassword] = useState(false);

  const asked = params.get('tab');
  const tab: Tab = TABS.find((x) => x === asked) ?? 'overview';
  const setTab = (next: Tab) =>
    setParams(next === 'overview' ? {} : { tab: next }, { replace: true });
  // ?add=1 (Thêm trại in the farm switcher) and ?farm=…&resume=… (an order waiting for payment) open a dialog once;
  // closing it drops them and keeps the tab.
  const adding = params.get('add') === '1';
  const resumeFarm = params.get('farm');
  const resumeOrder = params.get('resume');
  const clearIntent = useCallback(
    () =>
      setParams(
        (prev) => {
          const next = new URLSearchParams(prev);
          ['add', 'farm', 'resume'].forEach((k) => next.delete(k));
          return next;
        },
        { replace: true },
      ),
    [setParams],
  );

  const data = overview.data;
  const keptCows = data?.meters.find((m) => m.key === 'cows')?.used ?? 0;
  const minCows = minCowsFor(keptCows);
  const [herd, setHerd] = useState<number | null>(null);
  const cows = herd ?? clampCows(data?.plan.cows ?? minCows, keptCows);
  const [change, setChange] = useState<{
    planId: string;
    cows: number;
    periodMonths?: BillingPeriodMonths;
  } | null>(null);
  const plans = catalog.data ?? [];

  const openChange = (planId?: string, forCows?: number, periodMonths?: BillingPeriodMonths) => {
    if (!data) return;
    if (!plans.some(canChangeToPlan)) {
      setTab('plans');
      return;
    }
    setChange({ planId: planId ?? data.plan.id, cows: forCows ?? cows, periodMonths });
  };
  const label: Record<Tab, string> = {
    overview: t`Tổng quan`,
    plans: t`Các gói`,
    history: t`Lịch sử thanh toán`,
  };

  return (
    <section
      aria-label={t`Tài khoản`}
      className="relative isolate flex h-full min-h-0 flex-col bg-ground"
    >
      <h1 className="sr-only">{t`Tài khoản`}</h1>
      <div
        aria-hidden
        className={`${glassBackdropClass} pointer-events-none absolute inset-x-0 top-0 -z-10 h-[420px]`}
      />
      <div
        role="tablist"
        aria-label={t`Tài khoản`}
        className="flex h-[52px] shrink-0 items-stretch gap-7 border-b border-line bg-surface px-6 md:pl-[calc(1.5rem+var(--platform-pill-inset,0px))]"
      >
        {TABS.map((key) => (
          <button
            key={key}
            type="button"
            role="tab"
            aria-selected={tab === key}
            onClick={() => setTab(key)}
            className={`-mb-px flex cursor-pointer items-center border-0 border-b-2 bg-transparent text-sm focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus ${
              tab === key
                ? 'border-brand font-bold text-ink'
                : 'border-transparent font-medium text-ink-muted hover:text-ink'
            }`}
          >
            {label[key]}
          </button>
        ))}
      </div>
      <div className="h-4 shrink-0" />

      {tab === 'history' ? (
        <HistoryTab farmId={currentFarmId} />
      ) : (
        <QueryState
          isLoading={overview.isLoading || catalog.isLoading}
          error={overview.error ?? catalog.error}
          onRetry={() => {
            void overview.refetch();
            void catalog.refetch();
          }}
        >
          {data &&
            (tab === 'plans' ? (
              <PlansTab
                farmId={currentFarmId}
                data={data}
                plans={plans}
                keptCows={keptCows}
                minCows={minCows}
                cows={cows}
                onCows={setHerd}
                onSeeCurrent={() => setTab('overview')}
                onChoose={openChange}
              />
            ) : (
              <OverviewTab
                farmId={currentFarmId}
                data={data}
                plans={plans}
                onChange={() => openChange()}
                onSeePlans={() => setTab('plans')}
                onPasskeys={() => setPasskeys(true)}
                onSessions={() => setSessionsOpen(true)}
                onPassword={() => setChangingPassword(true)}
                onLogout={async () => {
                  await logout();
                  navigate('/login', { replace: true });
                }}
              />
            ))}
        </QueryState>
      )}

      {data && change && (
        <ChangePlanDrawer
          farmId={currentFarmId}
          data={data}
          plans={plans}
          keptCows={keptCows}
          minCows={minCows}
          initialPlanId={change.planId}
          initialCows={change.cows}
          initialPeriodMonths={change.periodMonths}
          onClose={() => setChange(null)}
        />
      )}
      {adding && (
        <AddFarmDialog
          farms={data?.meters.find((m) => m.key === 'farms') ?? null}
          planName={data?.plan.name ?? ''}
          onClose={clearIntent}
          onSeePlans={() => setParams({ tab: 'plans' }, { replace: true })}
          onCreated={async () => {
            await reloadUser();
            await client.invalidateQueries({ queryKey: accountKeys.all });
            clearIntent();
          }}
        />
      )}
      {resumeFarm && resumeOrder && (
        <ResumeCheckout farmId={resumeFarm} orderId={resumeOrder} onDone={clearIntent} />
      )}
      {passkeys && <PasskeyDialog onClose={() => setPasskeys(false)} onChanged={reloadUser} />}
      {changingPassword && (
        <ChangePasswordDialog
          account={apiUser}
          onChanged={completePasswordChange}
          onClose={() => setChangingPassword(false)}
        />
      )}
      {sessionsOpen && <SessionsDialog onClose={() => setSessionsOpen(false)} />}
    </section>
  );
};
