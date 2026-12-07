import { t } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { useMutation } from '@tanstack/react-query';
import React, { useEffect, useMemo, useRef, useState } from 'react';
import { CreditCard, Plus } from 'lucide-react';
import { useSearchParams } from 'react-router-dom';
import { ApiError, newIdempotencyKey } from '@/api/http';
import type { Farm, NewFarm } from '@/api/tenant/farms';
import {
  prepareSubscriptionOrder,
  scheduleCancellation,
  type ServicePlan,
  type SubscriptionOrder,
} from '@/api/tenant/subscription';
import { BoardLayout } from '@/components/ui/BoardLayout';
import { EmptyState } from '@/components/ui/EmptyState';
import { GlassToolbar } from '@/components/ui/GlassToolbar';
import { GroupedListbox, type ListGroup } from '@/components/ui/GroupedListbox';
import { SegmentedTabs } from '@/components/ui/SegmentedTabs';
import { glassIconButtonClass } from '@/components/ui/classes';
import { useConfirm } from '@/components/ui/useConfirm';
import {
  useAccountOnboarding,
  useFarmsBilling,
  useRefreshBilling,
  useServicePlans,
  type FarmBilling,
} from '@/hooks/queries/tenant/useFarmsBilling';
import { useProvinceNames } from '@/hooks/queries/tenant/useMyFarms';
import { useAuth } from '@/hooks/useAuth';
import { useFarmSession } from '@/hooks/useFarmSession';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { formatDate, formatVnd } from '@/utils/format';
import {
  TONE_CLASS,
  dueOf,
  initialsOf,
  meterText,
  metersOf,
  monthlyTotal,
  METER_BAR,
  METER_TEXT,
  meterLevel,
  meterRatio,
  needsAttention,
  type Meter,
} from '../billingModel';
import { AddFarmDialog } from '../components/AddFarmDialog';
import { CheckoutDialog } from '../components/CheckoutDialog';
import { FarmBillingPanel } from '../components/FarmBillingPanel';
import { PriceListPanel } from '../components/PriceListPanel';

// Design: "SmartCattle Gói theo trại" · A (Mọi trại trên một bảng) — every farm the account owns on one board, each
// with its own plan: the farms that need the owner first, the picked farm's plan and next step on the right. Paying
// for a farm never switches the portal to it: every billing route names its farm.

type Tab = 'FARMS' | 'PLANS';

interface Row {
  farm: Farm;
  place: string;
  billing: FarmBilling | undefined;
  plan: ServicePlan | undefined;
}

type Open = { kind: 'checkout'; farmId: string; order: SubscriptionOrder } | { kind: 'add' } | null;

const FARM_GRID =
  'md:grid-cols-[minmax(0,1.7fr)_minmax(0,1fr)_minmax(0,1fr)_repeat(4,minmax(0,.8fr))]';
const TILE_COLOURS = ['#00875a', '#0e7490', '#a16207', '#7c3aed', '#be123c'];

const groupsOf = () => [
  { key: 'ATTENTION', name: t`Cần chú ý` },
  { key: 'RUNNING', name: t`Đang chạy` },
];

export const SubscriptionPage: React.FC = () => {
  const { t } = useLingui();
  const { apiUser, reloadUser } = useAuth();
  const { farms } = useFarmSession();
  const { data: provinces } = useProvinceNames();
  const [params, setParams] = useSearchParams();
  const [tab, setTab] = useState<Tab>('FARMS');
  const [query, setQuery] = useState('');
  const [open, setOpen] = useState<Open>(() => (params.get('add') ? { kind: 'add' } : null));
  // "Thêm trại" from the farm switcher while already here: the new ?add=1 opens the dialog too.
  const adding = params.get('add');
  const [seenAdd, setSeenAdd] = useState(adding);
  if (adding !== seenAdd) {
    setSeenAdd(adding);
    if (adding) setOpen({ kind: 'add' });
  }
  const [now, setNow] = useState(() => Date.now());
  const [orderResetSeq, setOrderResetSeq] = useState(0);
  const [confirmElement, ask] = useConfirm();
  const refresh = useRefreshBilling();

  useEffect(() => {
    const id = window.setInterval(() => setNow(Date.now()), 60_000);
    return () => window.clearInterval(id);
  }, []);

  // Returning from PayOS returnUrl/cancelUrl: re-read server billing state instead of trusting redirect query params.
  const hasProviderReturn = Boolean(
    params.get('orderCode') || params.get('status') || params.get('cancel'),
  );
  useEffect(() => {
    if (!hasProviderReturn) return;
    void refresh();
    const farm = params.get('farm');
    setParams(farm ? { farm } : {}, { replace: true });
  }, [hasProviderReturn, params, refresh, setParams]);

  const ownedIds = useMemo(
    () =>
      (apiUser?.memberships ?? [])
        .filter((m) => m.status === 'ACTIVE' && m.role === 'FARM_OWNER')
        .map((m) => m.farmId),
    [apiUser],
  );
  const billing = useFarmsBilling(ownedIds);
  const plans = useServicePlans();
  const account = useAccountOnboarding();
  const catalog = useMemo(() => plans.data ?? [], [plans.data]);
  const hasOffers = catalog.some((p) => p.purchasable && p.price > 0);

  const rows: Row[] = useMemo(
    () =>
      farms
        .filter((f) => ownedIds.includes(f.id))
        .map((farm) => {
          const b = billing.byFarm.get(farm.id);
          return {
            farm,
            place: (farm.provinceCode && provinces?.get(farm.provinceCode)) || farm.address || '',
            billing: b,
            plan: catalog.find((p) => p.id === b?.active?.planId),
          };
        }),
    [farms, ownedIds, billing.byFarm, provinces, catalog],
  );
  const shown = useMemo(() => {
    const q = query.trim().toLocaleLowerCase('vi');
    return q
      ? rows.filter((r) => `${r.farm.name} ${r.place}`.toLocaleLowerCase('vi').includes(q))
      : rows;
  }, [rows, query]);
  const groups: ListGroup<Row>[] = groupsOf().map((g) => ({
    ...g,
    items: shown.filter((r) => needsAttention(r.billing, now) === (g.key === 'ATTENTION')),
  }));
  const ordered = groups.flatMap((g) => g.items);
  const picked = ordered.find((r) => r.farm.id === params.get('farm')) ?? ordered[0];
  const at = picked ? ordered.indexOf(picked) : -1;
  const pick = (r: Row | undefined) => {
    renew.reset();
    setParams(r ? { farm: r.farm.id } : {}, { replace: true });
  };
  const rowOf = (farmId: string) => rows.find((r) => r.farm.id === farmId);

  // Returning from PayOsCallbackPage via `?farm=...&resume=<orderId>`: reopen the pending checkout modal once.
  const resumeOrderId = params.get('resume');
  const farmParam = params.get('farm');
  let resumedMatch: { farmId: string; order: SubscriptionOrder } | null = null;
  if (resumeOrderId && !billing.isLoading) {
    const searchRows = farmParam ? rows.filter((r) => r.farm.id === farmParam) : rows;
    for (const row of searchRows) {
      const match = row.billing?.openOrders.find((o) => o.id === resumeOrderId);
      if (match) {
        resumedMatch = { farmId: row.farm.id, order: match };
        break;
      }
    }
  }
  const [seenResume, setSeenResume] = useState<string | null>(null);
  if (resumedMatch && seenResume !== resumedMatch.order.id) {
    setSeenResume(resumedMatch.order.id);
    setOpen({ kind: 'checkout', farmId: resumedMatch.farmId, order: resumedMatch.order });
  }
  useEffect(() => {
    if (!resumeOrderId || billing.isLoading) return;
    if (resumedMatch || rows.length > 0) {
      setParams(farmParam ? { farm: farmParam } : {}, { replace: true });
    }
  }, [billing.isLoading, farmParam, resumeOrderId, resumedMatch, rows.length, setParams]);

  // One key per renewal intent, so a retried click cannot prepare two orders.
  const renewKeys = useRef(new Map<string, string>());
  const renew = useMutation({
    mutationFn: (r: Row) => {
      const plan = r.plan!;
      const intent = `${r.farm.id}:${plan.id}:${plan.version}`;
      if (!renewKeys.current.has(intent)) renewKeys.current.set(intent, newIdempotencyKey());
      return prepareSubscriptionOrder(
        r.farm.id,
        { planId: plan.id, expectedPlanVersion: plan.version, operation: 'RENEW' },
        renewKeys.current.get(intent)!,
      );
    },
    onSuccess: (order) => setOpen({ kind: 'checkout', farmId: order.farmId, order }),
    onError: (err, r) => {
      if (err instanceof ApiError && err.status === 409) {
        renewKeys.current.clear();
        void refresh(r.farm.id);
      }
    },
  });

  const stopRenewal = async (r: Row) => {
    const active = r.billing?.active;
    if (!active?.expiresAt) return;
    const day = formatDate(active.expiresAt);
    const farmName = r.farm.name;
    const planName = active.planName;
    const ok = await ask({
      title: t`Hẹn ngừng gói ${farmName}?`,
      body: t`Gói ${planName} vẫn dùng đến ${day} rồi ngừng. Không hoàn tiền phần đã trả.`,
      confirm: t`Hẹn ngừng cuối kỳ`,
      danger: true,
    });
    if (!ok) return;
    await scheduleCancellation(r.farm.id, active, newIdempotencyKey());
    await refresh(r.farm.id);
  };

  const onCreated = async (farm: NewFarm) => {
    await reloadUser();
    await refresh();
    setParams({ farm: farm.farmId }, { replace: true });
    if (farm.accessState === 'PENDING_PAYMENT') setTab('PLANS');
    setOpen(null);
  };

  if (apiUser && ownedIds.length === 0) {
    return (
      <div className="flex h-full items-center justify-center bg-ground p-8">
        <EmptyState
          icon={<CreditCard className="h-6 w-6" />}
          title={t`Gói cước dành cho chủ trại`}
          description={t`Chủ trại chọn gói và thanh toán cho từng trại ở đây.`}
        />
      </div>
    );
  }

  const total = monthlyTotal(rows);
  const cap = account.data?.maxOwnedFarms;
  const owned = rows.length;
  const perMonth = formatVnd(total);
  const count = cap ? t`${owned}/${cap} trại` : t`${owned} trại`;
  const sub = total > 0 ? t`${count} · mỗi tháng ${perMonth}` : count;
  const canAdd = account.data ? account.data.canCreateFarm : true;
  const attention = groups[0].items.length;

  const checkoutRow = open?.kind === 'checkout' ? rowOf(open.farmId) : undefined;

  return (
    <>
      <BoardLayout
        title={t`Gói cước & hạn mức`}
        toolbar={
          <GlassToolbar
            label={t`Công cụ gói cước`}
            query={query}
            onQuery={setQuery}
            searchLabel={t`Tìm trại theo tên, tỉnh`}
            hidden={false}
            stuck={false}
            onReveal={() => undefined}
            actions={
              <SegmentedTabs
                label={t`Gói cước`}
                value={tab}
                onChange={setTab}
                tabs={[
                  { key: 'FARMS', label: t`Các trại`, count: attention, alert: true },
                  { key: 'PLANS', label: t`Bảng giá` },
                ]}
              />
            }
          />
        }
        isLoading={billing.isLoading || plans.isLoading}
        error={billing.error ?? plans.error}
        onRetry={() => void Promise.all([billing.refetch(), plans.refetch()])}
        listLabel={tab === 'FARMS' ? t`Danh sách trại` : t`Bảng giá`}
        list={
          tab === 'FARMS' ? (
            <>
              <CarePanelHeader
                tile={<span className="text-[17px] tabular-nums">{rows.length}</span>}
                title={t`Gói các trại`}
                sub={sub}
                actions={
                  <button
                    type="button"
                    disabled={!canAdd}
                    title={
                      canAdd
                        ? undefined
                        : account.data && account.data.ownedFarmCount >= account.data.maxOwnedFarms
                          ? t`Đã đủ số trại tối đa`
                          : t`Hệ thống chưa cho tài khoản này tạo thêm trại`
                    }
                    onClick={() => setOpen({ kind: 'add' })}
                    className={`${glassIconButtonClass} w-auto! gap-1.5 px-3.5 text-[13px] font-bold disabled:cursor-not-allowed disabled:opacity-50`}
                  >
                    <Plus className="h-4 w-4" aria-hidden />
                    {t`Thêm trại`}
                  </button>
                }
              />
              <GroupedListbox
                groups={groups}
                columns={[t`Trại`, t`Gói`, t`Hạn`, t`Bò`, t`Nhân viên`, t`Trợ lý AI`, t`Quét bệnh`]}
                grid={FARM_GRID}
                getKey={(r) => r.farm.id}
                selectedKey={picked?.farm.id}
                onPick={pick}
                empty={
                  <EmptyState
                    icon={<CreditCard className="h-6 w-6" />}
                    title={t`Không có trại nào`}
                    description={t`Không trại nào khớp với ô tìm.`}
                  />
                }
                renderRow={(r) => (
                  <FarmRow
                    row={r}
                    now={now}
                    tile={TILE_COLOURS[rows.indexOf(r) % TILE_COLOURS.length]}
                  />
                )}
              />
            </>
          ) : picked ? (
            <PriceListPanel
              key={`${picked.farm.id}:${orderResetSeq}`}
              farmId={picked.farm.id}
              farmName={picked.farm.name}
              billing={picked.billing}
              plans={catalog}
              now={now}
              onOrder={(order) => setOpen({ kind: 'checkout', farmId: order.farmId, order })}
              onEndOfTerm={() => void stopRenewal(picked)}
            />
          ) : (
            <div className="flex flex-1 items-center justify-center p-8">
              <EmptyState
                icon={<CreditCard className="h-6 w-6" />}
                title={t`Chọn một trại`}
                description={t`Bảng giá hiện theo trại đang chọn.`}
              />
            </div>
          )
        }
        asideLabel={t`Gói của trại`}
        aside={
          picked ? (
            <FarmBillingPanel
              key={picked.farm.id}
              farm={picked.farm}
              place={picked.place}
              billing={picked.billing}
              plan={picked.plan}
              hasOffers={hasOffers}
              position={`${at + 1}/${ordered.length}`}
              now={now}
              onPrev={at > 0 ? () => pick(ordered[at - 1]) : undefined}
              onNext={at < ordered.length - 1 ? () => pick(ordered[at + 1]) : undefined}
              onPickPlan={tab === 'PLANS' ? undefined : () => setTab('PLANS')}
              onRenew={() => renew.mutate(picked)}
              renewing={renew.isPending}
              error={renew.error?.message}
              onPay={(order) => setOpen({ kind: 'checkout', farmId: picked.farm.id, order })}
              onStopRenewal={() => void stopRenewal(picked)}
            />
          ) : (
            <div className="flex flex-1 items-center justify-center p-8">
              <EmptyState
                icon={<CreditCard className="h-6 w-6" />}
                title={t`Chọn một trại`}
                description={t`Gói, hạn mức và bước tiếp theo của trại hiện ở đây.`}
              />
            </div>
          )
        }
      />

      {open?.kind === 'checkout' && (
        <CheckoutDialog
          farmName={checkoutRow?.farm.name ?? ''}
          order={open.order}
          onClose={() => {
            setOpen(null);
            renewKeys.current.clear();
            setOrderResetSeq((s) => s + 1);
            void refresh(open.farmId);
          }}
          onPaid={() => {
            renewKeys.current.clear();
            setOrderResetSeq((s) => s + 1);
            void refresh(open.farmId);
          }}
          onCancelled={() => {
            setOpen(null);
            renewKeys.current.clear();
            setOrderResetSeq((s) => s + 1);
            void refresh(open.farmId);
          }}
        />
      )}
      {open?.kind === 'add' && (
        <AddFarmDialog
          account={account.data ?? null}
          onClose={() => {
            setOpen(null);
            if (params.get('add')) setParams({}, { replace: true });
          }}
          onCreated={(farm) => void onCreated(farm)}
        />
      )}
      {confirmElement}
    </>
  );
};

/** One farm: its name and province, plan, what is next, and its four limits. */
const FarmRow: React.FC<{ row: Row; now: number; tile: string }> = ({ row, now, tile }) => {
  const { t } = useLingui();
  const due = dueOf(row.billing, now);
  const m = metersOf(row.billing, row.plan);
  const planName =
    row.billing?.active?.planName ??
    (row.billing?.entitlements.accessState === 'PENDING_PAYMENT' ? t`Chưa có gói` : '—');
  return (
    <>
      <span className="flex min-w-0 items-center gap-3">
        <span
          aria-hidden
          className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px] text-[12px] font-extrabold"
          style={{
            color: tile,
            background: `color-mix(in srgb, ${tile} 13%, var(--color-surface))`,
          }}
        >
          {initialsOf(row.farm.name)}
        </span>
        <span className="flex min-w-0 flex-col">
          <span className="truncate text-[15px] font-bold text-ink">{row.farm.name}</span>
          <span className="truncate text-[12.5px] text-ink-muted">{row.place || '—'}</span>
        </span>
      </span>
      <span className="hidden truncate text-[14px] text-ink md:block">{planName}</span>
      <span className={`hidden truncate text-[14px] md:block ${TONE_CLASS[due.tone]}`}>
        {due.text}
      </span>
      <MeterCell meter={m.cattle} />
      <MeterCell meter={m.workers} />
      <MeterCell meter={m.agent} />
      <MeterCell meter={m.vision} last />
    </>
  );
};

const MeterCell: React.FC<{ meter: Meter | null; last?: boolean }> = ({ meter, last }) => {
  const ratio = meterRatio(meter);
  const level = meterLevel(meter);
  return (
    <span className={`flex-col gap-1 ${last ? 'flex' : 'hidden md:flex'}`}>
      <span className={`text-[14px] tabular-nums ${level ? METER_TEXT[level] : 'text-ink'}`}>
        {meterText(meter)}
      </span>
      {ratio !== null && level && (
        <span
          aria-hidden
          className="h-1 w-full max-w-[72px] overflow-hidden rounded-full bg-surface-sunken"
        >
          <span
            className={`block h-full rounded-full ${METER_BAR[level]}`}
            style={{ width: `${Math.max(3, Math.min(ratio, 1) * 100)}%` }}
          />
        </span>
      )}
    </span>
  );
};
