import { useLingui } from '@lingui/react/macro';
import React, { useMemo, useState } from 'react';
import { CreditCard, FilePen, Plus, Settings, Shield, Store } from 'lucide-react';
import { useSearchParams } from 'react-router-dom';
import type { AdminPlan, SharedCaps } from '@/api/admin/servicePlans';
import { ActionMenu } from '@/components/ui/ActionMenu';
import { BoardLayout } from '@/components/ui/BoardLayout';
import { EmptyState } from '@/components/ui/EmptyState';
import { FilterMenu } from '@/components/ui/FilterMenu';
import { GlassToolbar, glassRoundClass } from '@/components/ui/GlassToolbar';
import {
  useAdminPlans,
  useRefreshAdminPlans,
  useSharedCaps,
} from '@/hooks/queries/admin/useAdminPlans';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { BillingPeriodToggle } from '@/components/domain/BillingPeriodToggle';
import { PriceShelf } from '@/components/domain/PriceShelf';
import { byPrice, itemOf, previewAction, shelfOf, type Shelf } from '../planModel';
import { CreatePlanDialog } from '../components/CreatePlanDialog';
import { FixedPlanPanel } from '../components/FixedPlanPanel';
import { SharedCapsDialog } from '../components/SharedCapsDialog';

const cardOf = (p: AdminPlan, months: 1 | 12, caps?: SharedCaps) => {
  const cfg = p.fixedConfig;
  const policy = cfg?.fixedPolicy;
  const period = months === 1 ? cfg?.monthly : cfg?.yearly;
  if (!policy || cfg?.pricingModel !== 'FIXED_PERIOD') return itemOf(p);
  return {
    ...itemOf(p, p.plan.name, period?.priceVnd ?? 0, months),
    muted: p.status !== 'ACTIVE' || period?.status !== 'ACTIVE',
    limits: caps
      ? {
          activeCattle: caps.activeCattleCap,
          workerSeats: caps.workerSeatsCap,
          aiAgentMonthly: policy.aiAgentWindowLimit,
          aiVisionMonthly: policy.aiVisionWindowLimit,
          aiWindowHours: policy.aiWindowHours,
        }
      : null,
  };
};

type Open = { kind: 'create' } | { kind: 'sharedCaps' } | null;

export const PlansPage: React.FC = () => {
  const { t } = useLingui();
  const plans = useAdminPlans();
  const refresh = useRefreshAdminPlans();
  const [params, setParams] = useSearchParams();
  const [query, setQuery] = useState('');
  const [open, setOpen] = useState<Open>(null);
  const caps = useSharedCaps();
  const [months, setMonths] = useState<1 | 12>(1);
  const shelf: Shelf = params.get('shelf') === 'off' ? 'OFF_SALE' : 'ON_SALE';

  const all = useMemo(() => [...(plans.data ?? [])].sort(byPrice), [plans.data]);
  const onSale = useMemo(() => all.filter((p) => shelfOf(p) === 'ON_SALE'), [all]);
  const shown = useMemo(() => {
    const q = query.trim().toLocaleLowerCase('vi');
    return all.filter(
      (p) =>
        shelfOf(p) === shelf &&
        (!q || `${p.plan.name} ${p.plan.code}`.toLocaleLowerCase('vi').includes(q)),
    );
  }, [all, shelf, query]);
  const picked = shown.find((p) => p.plan.id === params.get('plan')) ?? shown[0];
  const at = picked ? shown.indexOf(picked) : -1;

  const pick = (p: AdminPlan | undefined, nextShelf: Shelf = shelf) => {
    const next: Record<string, string> = {};
    if (nextShelf === 'OFF_SALE') next.shelf = 'off';
    if (p) next.plan = p.plan.id;
    setParams(next, { replace: true });
  };

  const offCount = all.length - onSale.length;
  const count = shown.length;

  return (
    <>
      <BoardLayout
        title={t`Gói dịch vụ`}
        toolbar={
          <GlassToolbar
            label={t`Công cụ gói dịch vụ`}
            query={query}
            onQuery={setQuery}
            searchLabel={t`Tìm gói theo tên, mã`}
            hidden={false}
            stuck={false}
            onReveal={() => undefined}
            filter={
              <FilterMenu<Shelf>
                variant="glass"
                align="left"
                label={t`Lọc theo trạng thái`}
                value={shelf}
                allKey="ON_SALE"
                onChange={(s) => pick(undefined, s)}
                options={[
                  { key: 'ON_SALE', label: t`Đang bán`, icon: Store, count: onSale.length },
                  {
                    key: 'OFF_SALE',
                    label: t`Nháp & đã ngừng`,
                    icon: FilePen,
                    count: offCount,
                  },
                ]}
              />
            }
            actions={
              <ActionMenu
                label={t`Thiết lập gói dịch vụ`}
                icon={Settings}
                triggerClassName={glassRoundClass}
                items={[
                  {
                    key: 'create',
                    label: t`Tạo gói`,
                    icon: Plus,
                    onSelect: () => setOpen({ kind: 'create' }),
                    primary: true,
                  },
                  {
                    key: 'sharedCaps',
                    label: t`Giới hạn chung hệ thống`,
                    icon: Shield,
                    onSelect: () => setOpen({ kind: 'sharedCaps' }),
                  },
                ]}
              />
            }
          />
        }
        isLoading={plans.isLoading}
        error={plans.error}
        onRetry={() => void plans.refetch()}
        listLabel={shelf === 'ON_SALE' ? t`Bảng giá đang bán` : t`Gói chưa bán`}
        list={
          <>
            <CarePanelHeader
              tile={<span className="text-[19px] tabular-nums">{count}</span>}
              title={shelf === 'ON_SALE' ? t`Bảng giá công khai` : t`Nháp & đã ngừng`}
              sub={shelf === 'ON_SALE' ? t`Chủ trại thấy đúng thứ tự này` : t`Chưa trại nào thấy`}
              actions={
                shown.length > 0 ? (
                  <BillingPeriodToggle months={months} onChange={setMonths} />
                ) : undefined
              }
            />
            {shown.length ? (
              <PriceShelf
                items={shown.map((p) => cardOf(p, months, caps.data))}
                selectedId={picked?.plan.id}
                onPick={(item) => pick(shown.find((p) => p.plan.id === item.id))}
                actionOf={previewAction}
                label={shelf === 'ON_SALE' ? t`Gói đang bán` : t`Gói chưa bán`}
              />
            ) : (
              <div className="flex flex-1 items-center justify-center p-8">
                <EmptyState
                  icon={<CreditCard className="h-6 w-6" />}
                  title={query ? t`Không có gói nào khớp` : t`Chưa có gói nào ở đây`}
                  description={
                    query
                      ? t`Thử tên hoặc mã khác.`
                      : shelf === 'ON_SALE'
                        ? t`Phát hành một gói để chủ trại thấy.`
                        : t`Gói mới tạo và gói đã ngừng bán hiện ở đây.`
                  }
                />
              </div>
            )}
          </>
        }
        asideLabel={t`Gói đang chọn`}
        aside={
          picked ? (
            <FixedPlanPanel
              key={`${picked.plan.id}-${picked.fixedConfig?.fixedPolicyRevision ?? 0}`}
              plan={picked}
              position={`${at + 1}/${shown.length}`}
              onPrev={at > 0 ? () => pick(shown[at - 1]) : undefined}
              onNext={at < shown.length - 1 ? () => pick(shown[at + 1]) : undefined}
              onChanged={refresh}
            />
          ) : (
            <div className="flex flex-1 items-center justify-center p-8">
              <EmptyState
                icon={<CreditCard className="h-6 w-6" />}
                title={t`Chọn một gói`}
                description={t`Giá, hạn mức và bước tiếp theo của gói hiện ở đây.`}
              />
            </div>
          )
        }
      />

      {open?.kind === 'sharedCaps' && <SharedCapsDialog onClose={() => setOpen(null)} />}
      {open?.kind === 'create' && (
        <CreatePlanDialog
          plans={all}
          onClose={() => setOpen(null)}
          onCreated={(plan) => {
            setOpen(null);
            void refresh();
            pick(plan, 'OFF_SALE');
          }}
        />
      )}
    </>
  );
};

export default PlansPage;
