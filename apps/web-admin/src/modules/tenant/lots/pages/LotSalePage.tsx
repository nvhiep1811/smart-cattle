import { useLingui, Trans } from '@lingui/react/macro';
import React, { useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { ClipboardList, Truck } from 'lucide-react';
import type { Delivery, SalePlanHeader } from '@/api/tenant/sales';
import { Button } from '@/components/ui/Button';
import { EmptyState } from '@/components/ui/EmptyState';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import {
  useDelivery,
  useSaleActions,
  useSaleCandidates,
  useSalePlans,
} from '@/hooks/queries/tenant/useSales';
import { useQueries } from '@tanstack/react-query';
import { getSalePlan } from '@/api/tenant/sales';
import { useBarnHerd } from '@/hooks/queries/tenant/useBarns';
import { lotCode } from '../lotLabels';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { useLotKeepers } from '@/hooks/queries/tenant/useTaskPlan';
import { Select } from '@/components/ui/Select';
import { firstPickupDay, handOutProblem, pickupPast } from '../saleHandOut';
import { DeliveryView } from '@/modules/tenant/approvals/components/SaleReview';
import { CarePanelHeader } from '../components/CareDayPanel';
import { LotBoardFrame } from '../components/LotBoardFrame';
import { LotMenu } from '../components/LotMenu';
import { moneyOf } from '../lotProfit';

// Lô nuôi › Xuất bán: the farm's sale tickets, read as they stand. A ticket is made from Việc hôm nay (Giao việc ›
// Xuất bán) and confirmed in Duyệt kết quả; here the owner follows it (each cow with its full readings and tạm tính)
// and moves, hands out again, cancels or closes it.

const OPEN = ['PLANNED', 'PARTIALLY_SOLD'];
const dmy = (d: string | null | undefined) =>
  d ? `${d.slice(8, 10)}/${d.slice(5, 7)}/${d.slice(0, 4)}` : '—';
const hm = (d: string | null | undefined) => (d ? d.slice(11, 16) : '');
/** Today, yyyy-MM-dd, on this computer's clock. */
const localDay = () => {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
};
const INPUT =
  'h-9 rounded-[9px] border-0 bg-surface-sunken px-2 text-[14px] text-ink tabular-nums outline-none focus:shadow-[0_0_0_1.5px_var(--color-brand)]';

const LotSalePage: React.FC = () => {
  const { t } = useLingui();
  const { role } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const plans = useSalePlans(owner);
  const lots = useBarnHerd().data?.lots ?? [];
  const [params, setParams] = useSearchParams();
  // Open tickets first, then the latest buyer's day first.
  const all = [...(plans.data?.items ?? [])].sort(
    (a, b) =>
      Number(OPEN.includes(b.status)) - Number(OPEN.includes(a.status)) ||
      (b.pickupAt ?? b.expectedSaleDate).localeCompare(a.pickupAt ?? a.expectedSaleDate),
  );
  const lotName = (id: string | null | undefined) =>
    lots.find((l) => l.id === id)?.name ?? t`Không thuộc lô`;
  // The lot looked at: asked for (?lot=), else the lot of the ticket asked for, else every lot.
  const asked = params.get('plan');
  const lotId = params.get('lot') ?? all.find((p) => p.id === asked)?.productionBatchId ?? null;
  const shown = lotId ? all.filter((p) => p.productionBatchId === lotId) : all;
  const planId = shown.find((p) => p.id === asked)?.id ?? shown[0]?.id ?? null;
  const plan = shown.find((p) => p.id === planId) ?? null;
  const delivery = useDelivery(owner ? planId : null);
  const counts = useTicketCounts(shown.map((p) => p.id));
  const total = all.length;
  const withTickets = [...new Set(all.map((p) => p.productionBatchId).filter(Boolean))] as string[];

  const menu = (
    <LotMenu
      label={t`Lô của phiếu`}
      badge={lotId ? lotCode(lotName(lotId)) : 'XB'}
      current={lotId ? lotName(lotId) : t`Tất cả lô`}
      selectedId={lotId ?? 'all'}
      onPick={(id) => setParams(id === 'all' ? {} : { lot: id }, { replace: true })}
      groups={[
        {
          title: t`Phiếu xuất bán`,
          items: [{ id: 'all', name: t`Tất cả lô`, sub: t`${total} phiếu` }],
        },
        {
          title: t`Lô có phiếu`,
          items: withTickets.map((id) => {
            const n = all.filter((p) => p.productionBatchId === id).length;
            return { id, name: lotName(id), sub: t`${n} phiếu` };
          }),
        },
      ]}
    />
  );

  if (!owner || all.length === 0) {
    return (
      <LotBoardFrame
        title={t`Xuất bán`}
        toolbar={null}
        isLoading={owner && plans.isLoading}
        error={plans.error}
        onRetry={() => void plans.refetch()}
        mainLabel={t`Phiếu xuất bán`}
        main={
          <div className="flex flex-1 items-center justify-center p-8">
            <EmptyState
              icon={<ClipboardList className="h-6 w-6" />}
              title={owner ? t`Chưa có phiếu xuất bán` : t`Chỉ chủ trại xem phiếu xuất bán`}
              description={
                owner ? (
                  <Link to="/app/tasks" className="font-semibold text-brand-ink">
                    <Trans>Lập phiếu ở Việc hôm nay › Giao việc › Xuất bán</Trans>
                  </Link>
                ) : undefined
              }
            />
          </div>
        }
        asideLabel={t`Phiếu`}
        aside={null}
      />
    );
  }

  const openCount = shown.filter((p) => OPEN.includes(p.status)).length;
  const here = shown.length;
  return (
    <LotBoardFrame
      title={t`Xuất bán`}
      toolbar={menu}
      isLoading={plans.isLoading}
      error={plans.error ?? delivery.error}
      onRetry={() => void Promise.all([plans.refetch(), delivery.refetch()])}
      mainLabel={t`Phiếu xuất bán`}
      main={
        <>
          <CarePanelHeader
            tile={<Truck className="h-[22px] w-[22px]" aria-hidden />}
            title={lotId ? lotName(lotId) : t`Tất cả lô`}
            sub={t`${here} phiếu · ${openCount} đang mở`}
          />
          <ul className="m-0 flex min-h-0 flex-1 list-none flex-col overflow-y-auto p-0 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
            {shown.map((p) => (
              <TicketRow
                key={p.id}
                plan={p}
                lot={lotId ? null : lotName(p.productionBatchId)}
                count={counts.get(p.id) ?? null}
                selected={p.id === planId}
                onPick={() =>
                  setParams(lotId ? { lot: lotId, plan: p.id } : { plan: p.id }, { replace: true })
                }
              />
            ))}
          </ul>
        </>
      }
      asideLabel={t`Phiếu`}
      aside={
        plan && delivery.data ? <TicketSide plan={plan} d={delivery.data} key={plan.id} /> : null
      }
    />
  );
};

const STATUS_TONE: Record<string, string> = {
  PLANNED: 'text-brand-ink',
  PARTIALLY_SOLD: 'text-[#b45309] dark:text-[#fbbf24]',
  COMPLETED: 'text-ink-muted',
  CANCELLED: 'text-ink-placeholder',
};

/** One ticket of the list: who buys and when, how many sold of how many, the price, its state. */
const TicketRow: React.FC<{
  plan: SalePlanHeader;
  /** The ticket's lot, said when every lot is listed. */
  lot: string | null;
  count: { sold: number; total: number } | null;
  selected: boolean;
  onPick: () => void;
}> = ({ plan, lot, count, selected, onPick }) => {
  const { t } = useLingui();
  const status: Record<string, string> = {
    PLANNED: t`Đang mở`,
    PARTIALLY_SOLD: t`Đã giao một phần`,
    COMPLETED: t`Xong`,
    CANCELLED: t`Đã huỷ`,
  };
  const when = pickupLine(plan);
  return (
    <li className="border-b border-line">
      <button
        type="button"
        onClick={onPick}
        aria-current={selected ? 'true' : undefined}
        className={`grid w-full cursor-pointer grid-cols-[22px_minmax(0,1fr)_88px_92px_minmax(110px,auto)] items-center gap-4 border-0 px-5 py-3 text-left focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus ${selected ? 'bg-[color-mix(in_srgb,var(--color-brand)_8%,transparent)]' : 'bg-transparent hover:bg-surface-sunken'}`}
      >
        <Truck
          className={`h-[18px] w-[18px] ${STATUS_TONE[plan.status] ?? 'text-ink-muted'}`}
          aria-hidden
        />
        <span className="flex min-w-0 flex-col">
          <span className="truncate text-[15px] font-semibold text-ink">
            {plan.buyer || plan.name}
          </span>
          <span className="truncate text-[12.5px] text-ink-muted tabular-nums">
            {lot ? `${lot} · ${when}` : when}
          </span>
        </span>
        <span
          title={t`Đã bán / số con`}
          className="text-right text-[14px] font-semibold text-ink tabular-nums"
        >
          {count ? `${count.sold}/${count.total}` : '—'}
          <span className="font-normal text-ink-muted"> {t`con`}</span>
        </span>
        <span title={t`Giá/kg`} className="text-right text-[14px] text-ink tabular-nums">
          {plan.pricePerKg != null ? moneyOf(plan.pricePerKg) : '—'}
        </span>
        <span className={`text-right text-[13px] font-semibold ${STATUS_TONE[plan.status] ?? ''}`}>
          {status[plan.status] ?? plan.status}
        </span>
      </button>
    </li>
  );
};

/** How many cows each ticket sold, of the cows still on it (the plan lists no removed cow). */
const useTicketCounts = (ids: string[]) => {
  const farmId = useFarmSession().currentFarmId ?? '';
  const results = useQueries({
    queries: ids.map((id) => ({
      queryKey: ['tenant', 'sales', farmId, 'plan-count', id],
      queryFn: () => getSalePlan(farmId, id),
      enabled: !!farmId,
      staleTime: 30_000,
    })),
  });
  return new Map(
    ids.map((id, i) => {
      const items = results[i]?.data?.items ?? null;
      if (!items) return [id, null] as const;
      const kept = items;
      return [
        id,
        { sold: kept.filter((x) => x.preparationStatus === 'SOLD').length, total: kept.length },
      ] as const;
    }),
  );
};

/** "Tới lấy 25/11 06:00" or the expected day of an older ticket. */
const pickupLine = (p: SalePlanHeader) =>
  p.pickupAt ? `${dmy(p.pickupAt).slice(0, 5)} ${hm(p.pickupAt)}` : dmy(p.expectedSaleDate);

/** The ticket: its state and run, and what the owner may still do with it. */
const TicketSide: React.FC<{ plan: SalePlanHeader; d: Delivery }> = ({ plan, d }) => {
  const { t } = useLingui();
  const { move, end, give } = useSaleActions();
  const farmId = useFarmSession().currentFarmId ?? '';
  // Who weighs and loads: the lot's keeper on the buyer's day by default, anyone working on the farm instead.
  const workers = (useWorkers().data?.items ?? []).filter((w) => w.status === 'ACTIVE');
  const keepers = useLotKeepers(plan.productionBatchId ?? undefined).data ?? [];
  // A saved time already behind starts at the next buyer's morning (06:00), so nothing is red on opening.
  const stale = !plan.pickupAt || pickupPast(plan.pickupAt);
  const [day, setDay] = useState(() =>
    stale ? firstPickupDay(localDay()) : (plan.pickupAt ?? '').slice(0, 10),
  );
  const keeper = keepers.find(
    (k) => k.role === 'PRIMARY' && k.fromDate <= day && (!k.toDate || k.toDate >= day),
  )?.membershipId;
  const [picked, setPicked] = useState('');
  const who = picked || keeper || '';
  const nameOf = (id: string) => {
    const w = workers.find((x) => x.id === id);
    return w?.farmDisplayName || w?.displayName || w?.username || t`Người này`;
  };
  const [giveError, setGiveError] = useState<string | null>(null);
  const handOut = () =>
    give.mutate(
      { planId: plan.id, membershipId: who },
      { onError: (e) => void handOutProblem(farmId, e, nameOf(who)).then(setGiveError) },
    );
  const [time, setTime] = useState(stale ? '06:00' : hm(plan.pickupAt) || '06:00');
  // The buyer's time as shown: a change is saved by Dời, or by handing the weighing out at it.
  const edited = `${day}T${time}:00`;
  const changed = edited !== plan.pickupAt;
  const past = pickupPast(edited);
  const moveTo = (then?: () => void) =>
    move.mutate(
      {
        planId: plan.id,
        expectedVersion: plan.version,
        name: plan.name,
        expectedSaleDate: day,
        note: plan.note ?? null,
        pickupAt: edited,
      },
      { onSuccess: () => then?.() },
    );
  const [reason, setReason] = useState('');
  const [ending, setEnding] = useState(false);
  const isOpen = OPEN.includes(plan.status);
  const live = d.workStatus === 'PLANNED' || d.workStatus === 'IN_PROGRESS';
  // Kết thúc phiếu: the cows not delivered leave the ticket and stay in the lot.
  const rest = d.cows.filter((c) => c.outcome !== 'SOLD').length;
  const partly = plan.status === 'PARTIALLY_SOLD';
  // A run may be handed out: none live and none waiting for review. After a partial delivery it is the next run, opened
  // on purpose (Giao đợt sau); before any delivery it is the ticket's first.
  const canHandOut = isOpen && !live && d.reviewState !== 'SUBMITTED';
  const [nextRun, setNextRun] = useState(false);
  const handing = canHandOut && (!partly || nextRun);
  // Before handing a run out: the cows still to deliver must be clear of withdrawal at the time chosen.
  const clearance =
    useSaleCandidates(handing ? (plan.productionBatchId ?? null) : null, edited).data ?? [];
  const toDeliver = new Set(d.cows.filter((c) => c.outcome !== 'SOLD').map((c) => c.cattleId));
  const inWithdrawal = clearance.filter((c) => toDeliver.has(c.cattleId) && !c.clearance.safe);
  const withdrawalLine = inWithdrawal
    .map((c) =>
      c.clearance.clearAt ? `${c.code} (${dmy(c.clearance.clearAt).slice(0, 5)})` : c.code,
    )
    .join(', ');
  // The buyer's time is edited while a run can still follow it: not started yet, or about to be handed out.
  // Moving the buyer's time of a run handed out and not started; handing one out sets its time in the footer.
  const moving = !handing && isOpen && d.workStatus === 'PLANNED' && d.reviewState !== 'SUBMITTED';
  const onDay = (v: string) => {
    if (!v) return;
    setDay(v);
    setGiveError(null);
  };
  const onTime = (v: string) => {
    if (!v) return;
    setTime(v);
    setGiveError(null);
  };
  const when = (
    <>
      <input
        type="date"
        value={day}
        aria-label={t`Ngày tới lấy`}
        onChange={(e) => onDay(e.target.value)}
        className={`${INPUT} min-w-0 flex-1`}
      />
      <input
        type="time"
        value={time}
        aria-label={t`Giờ tới lấy`}
        onChange={(e) => onTime(e.target.value)}
        className={`${INPUT} w-[116px] shrink-0`}
      />
    </>
  );
  const pastLine = past ? (
    <p className="m-0 px-4 pb-2.5 text-[13px] font-semibold text-danger">
      {t`Giờ này đã qua: chọn giờ khách tới sắp tới.`}
    </p>
  ) : null;
  const atLabel = `${day.slice(8, 10)}/${day.slice(5, 7)} ${time}`;
  const how = plan.status === 'PARTIALLY_SOLD' ? 'close' : 'cancel';
  const run = !d.workTaskId
    ? t`Chưa giao cân`
    : d.buyerLate
      ? t`Khách chưa tới`
      : d.reviewState === 'SUBMITTED'
        ? t`Chờ duyệt giao`
        : d.workStatus === 'IN_PROGRESS'
          ? t`Đang cân & giao`
          : d.workStatus === 'PLANNED'
            ? t`Đã giao cân`
            : d.workStatus === 'COMPLETED'
              ? partly
                ? t`Còn ${rest} con chưa giao`
                : t`Đã giao`
              : t`Việc cân đã huỷ`;
  const status: Record<string, string> = {
    PLANNED: t`Đang mở`,
    PARTIALLY_SOLD: t`Đã giao một phần`,
    COMPLETED: t`Xong`,
    CANCELLED: t`Đã huỷ`,
  };
  const busy = move.isPending || end.isPending || give.isPending;
  const failed = move.isError || end.isError || !!giveError;
  return (
    <>
      <CarePanelHeader
        tile={<ClipboardList className="h-[22px] w-[22px]" aria-hidden />}
        title={status[plan.status] ?? plan.status}
        sub={run}
      />
      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto px-4 pb-5 pt-4 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
        {d.workTaskId && d.reviewState === 'SUBMITTED' && (
          <IosSection title={t`Duyệt`}>
            <IosRow label={t`Cân & giao đã nộp`}>
              <Link to={`/app/approvals?id=${d.workTaskId}`} className="text-brand-ink">
                <Trans>Duyệt kết quả</Trans>
              </Link>
            </IosRow>
          </IosSection>
        )}

        {/* A run handed out and not started yet follows the buyer's new time (Dời). */}
        {moving && (
          <IosSection title={t`Giờ tới lấy`}>
            <div className="flex items-center gap-2 px-3 py-2.5">
              {when}
              <Button
                variant="secondary"
                size="compact"
                className="shrink-0"
                disabled={busy || !changed || past}
                onClick={() => moveTo()}
              >
                <Trans>Dời</Trans>
              </Button>
            </div>
            {pastLine}
          </IosSection>
        )}

        <DeliveryView d={d} />

        {isOpen && ending && (
          <label className="flex flex-col gap-1.5">
            <span className="text-[13px] font-semibold text-ink-muted">
              {how === 'close' ? t`Vì sao kết thúc phiếu?` : t`Vì sao huỷ phiếu?`}
            </span>
            <textarea
              rows={2}
              autoFocus
              value={reason}
              placeholder={t`Nhập lý do`}
              maxLength={1000}
              onChange={(e) => setReason(e.target.value)}
              className="resize-none rounded-[10px] border-0 bg-surface-sunken px-3 py-2 text-[14.5px] text-ink outline-none focus:shadow-[0_0_0_1.5px_var(--color-brand)]"
            />
          </label>
        )}
        {failed && (
          <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
            {move.isError
              ? t`Chưa dời được: việc cân đang làm thì giữ giờ cũ.`
              : giveError
                ? giveError
                : t`Chưa lưu được. Tải lại rồi thử lại.`}
          </p>
        )}
      </div>
      {isOpen && (
        <div className="flex shrink-0 flex-col gap-2 border-t border-line bg-surface px-4 py-3">
          {canHandOut && !handing && (
            <Button
              variant="brand"
              size="compact"
              block
              disabled={busy}
              onClick={() => setNextRun(true)}
            >
              <Truck className="h-4 w-4" aria-hidden />
              {t`Giao đợt sau · ${rest} con`}
            </Button>
          )}
          {handing && (
            <>
              {/* When, who, and the one action, together. */}
              <div className="flex items-center gap-2">{when}</div>
              {past && (
                <p className="m-0 text-[13px] font-semibold text-danger">
                  {t`Giờ này đã qua: chọn giờ khách tới sắp tới.`}
                </p>
              )}
              {inWithdrawal.length > 0 && (
                <p className="m-0 text-[13px] font-semibold text-danger">
                  {t`Còn phân rã thuốc lúc đó: ${withdrawalLine}. Chọn ngày sau đó hoặc kết thúc phiếu.`}
                </p>
              )}
              <Select
                value={who}
                onChange={(v) => {
                  setPicked(v);
                  setGiveError(null);
                }}
                aria-label={t`Người cân`}
                placeholder={t`Chọn người cân`}
                options={workers.map((w) => ({
                  value: w.id,
                  label: w.id === keeper ? `${nameOf(w.id)} · ${t`trông lô`}` : nameOf(w.id),
                }))}
              />
              <Button
                variant="brand"
                size="compact"
                block
                disabled={busy || !who || past || inWithdrawal.length > 0}
                onClick={() => {
                  setGiveError(null);
                  // The time shown is the one given: a new one moves the ticket first.
                  if (changed) moveTo(handOut);
                  else handOut();
                }}
              >
                <Truck className="h-4 w-4" aria-hidden />
                {t`Giao cân & giao · ${atLabel}`}
              </Button>
            </>
          )}
          <Button
            variant={ending ? 'danger' : 'secondary'}
            size="compact"
            block
            disabled={busy || (ending && !reason.trim())}
            onClick={() =>
              ending
                ? end.mutate({
                    planId: plan.id,
                    how,
                    expectedVersion: plan.version,
                    reason: reason.trim(),
                  })
                : setEnding(true)
            }
          >
            {how === 'close' ? t`Kết thúc phiếu · ${rest} con ở lại lô` : t`Huỷ phiếu`}
          </Button>
        </div>
      )}
    </>
  );
};

export default LotSalePage;
