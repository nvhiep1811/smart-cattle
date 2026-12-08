import { useLingui } from '@lingui/react/macro';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import React, { useRef, useState } from 'react';
import { Layers, Minus, Plus } from 'lucide-react';
import { errorMessage } from '@smartcattle/i18n';
import { ApiError, newIdempotencyKey } from '@/api/http';
import type { AccountOverview } from '@/api/tenant/account';
import {
  prepareSubscriptionOrder,
  type ServicePlan,
  type SubscriptionOrder,
} from '@/api/tenant/subscription';
import { Button } from '@/components/ui/Button';
import { IosSection } from '@/components/ui/IosPanel';
import { PanelDrawer } from '@/components/ui/PanelDrawer';
import {
  accountKeys,
  useCancelScheduledChange,
  usePlanQuotes,
  useScheduleChange,
} from '@/hooks/queries/tenant/useAccount';
import { useRefreshBilling } from '@/hooks/queries/tenant/useFarmsBilling';
import { useFarmSession } from '@/hooks/useFarmSession';
import { CheckoutDialog } from '@/modules/tenant/billing/components/CheckoutDialog';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { formatDate, formatNumber, formatVnd } from '@/utils/format';
import { COW_STEP, MAX_SELF_BUY_COWS } from '../accountModel';

const stepBtn =
  'flex h-10 w-10 cursor-pointer items-center justify-center rounded-[10px] border border-line-strong bg-surface text-ink hover:enabled:bg-surface-sunken disabled:cursor-default disabled:opacity-40 focus-visible:outline-2 focus-visible:outline-focus';

/** Server error code of a failed query or mutation, if the server sent one. */
const codeOf = (err: unknown) => (err instanceof ApiError ? err.code : null);

/**
 * Đổi gói: pick the plan and the herd size, read what it costs and what is payable today. A dearer choice is paid now
 * (first purchase or upgrade); a cheaper one is saved for the next manual renewal; a free choice needs nothing, the
 * account falls back to Free when the paid year ends unrenewed.
 */
export const ChangePlanDrawer: React.FC<{
  farmId: string | null;
  data: AccountOverview;
  plans: ServicePlan[];
  keptCows: number;
  minCows: number;
  initialPlanId: string;
  initialCows: number;
  onClose: () => void;
}> = ({ farmId, data, plans, keptCows, minCows, initialPlanId, initialCows, onClose }) => {
  const { t } = useLingui();
  const ordered = [...plans].sort((a, z) => a.price - z.price);
  const [planId, setPlanId] = useState(initialPlanId);
  const [cows, setCows] = useState(Math.max(minCows, initialCows));
  const quotes = usePlanQuotes(
    farmId,
    ordered.map((p) => p.id),
    cows >= minCows ? cows : null,
  );
  const { currentFarm } = useFarmSession();
  const client = useQueryClient();
  const refresh = useRefreshBilling();
  const [order, setOrder] = useState<SubscriptionOrder | null>(null);
  // One key per intent, so a retry after a network error cannot prepare a second order.
  const keys = useRef(new Map<string, string>());
  const idx = ordered.findIndex((p) => p.id === planId);
  const picked = quotes[idx];
  const q = picked?.data;
  const same = planId === data.plan.id && cows === data.plan.cows;
  const kept = formatNumber(keptCows);
  const min = formatNumber(minCows);
  const countErr = cows < minCows ? t`Đang nuôi ${kept} con, cần ít nhất ${min} con` : '';
  const scheduled = data.scheduledChange ?? null;
  const nextTerm = data.nextTerm ?? null;
  // While a cheaper plan is booked for the renewal, the server refuses any upgrade until that booking is dropped.
  const waitsOnBooking = (err: unknown) => !!scheduled && codeOf(err) === 'SUBSCRIPTION_STATE_CHANGED';
  const planErr = !picked?.isError
    ? ''
    : waitsOnBooking(picked.error)
      ? t`Đang hẹn hạ gói, huỷ lịch hạ trước khi nâng`
      : t`Gói này chưa đủ chỗ cho nhân viên hoặc số trại đang có`;
  const blocked = !!(countErr || planErr || !q || same);
  const up = q?.operation === 'UPGRADE' || q?.operation === 'NEW';
  const toFree = !!q?.returnsToFreeOnExpiry;
  const isBooked = !!scheduled && scheduled.planId === planId && scheduled.cows === cows;
  const mode: 'pay' | 'book' | 'free' | 'none' = blocked
    ? 'none'
    : up
      ? 'pay'
      : q?.operation === 'DOWNGRADE'
        ? toFree
          ? 'free'
          : 'book'
        : 'none';
  const target = ordered[idx];
  const book = useScheduleChange(farmId);
  const unbook = useCancelScheduledChange(farmId);
  const prepare = useMutation({
    mutationFn: () => {
      const operation = q?.operation === 'UPGRADE' ? 'CHANGE' : 'PURCHASE';
      const intent = `${operation}:${planId}:${target!.version}:${cows}`;
      if (!keys.current.has(intent)) keys.current.set(intent, newIdempotencyKey());
      return prepareSubscriptionOrder(
        farmId!,
        { planId, expectedPlanVersion: target!.version, operation, herdSize: cows },
        keys.current.get(intent)!,
      );
    },
    onSuccess: setOrder,
    onError: (err) => {
      if (err instanceof ApiError && err.status === 409) keys.current.clear();
    },
  });
  const failed = prepare.error ?? book.error ?? unbook.error;
  const prepareError = failed
    ? errorMessage(codeOf(failed), failed instanceof ApiError ? failed.status : 0)
    : '';
  const pay = formatVnd(q?.payableVnd ?? 0);
  const price = formatVnd(q?.quote.priceVnd ?? 0);
  const staff = q?.quote.staffSeats ?? 0;
  const farms = q?.quote.farms ?? 0;
  const scan = q?.quote.aiVisionMonthly;
  const bot = q?.quote.aiAgentMonthly;
  const count = formatNumber(cows);
  const step = COW_STEP;
  const planName = q?.plan.name ?? '';
  const endsAt = formatDate(q?.endsAt);
  const appliesAt = formatDate(q?.appliesAt ?? q?.endsAt);
  const days = q?.daysLeft ?? 0;
  const scanCount = formatNumber(scan ?? 0);
  const botCount = formatNumber(bot ?? 0);
  const scanText = scan == null ? t`Không có` : t`${scanCount} ảnh`;
  const botText = bot == null ? t`Không có` : t`${botCount} câu`;
  const endsLine = same
    ? data.isFree
      ? t`Không hạn`
      : t`${endsAt} (còn ${days} ngày)`
    : data.isFree
    ? t`12 tháng kể từ hôm nay`
    : up
      ? t`Giữ ${endsAt} (còn ${days} ngày)`
      : t`Năm sau tính giá mới`;
  const appliesLine = up
    ? t`Ngay hôm nay`
    : toFree
      ? t`Hết kỳ ${endsAt} không gia hạn sẽ về Miễn phí`
      : t`Khi gia hạn ${appliesAt}`;
  const nextName = nextTerm?.planName ?? '';
  const nextCows = formatNumber(nextTerm?.cows ?? 0);
  const bookedName = scheduled?.planName ?? '';
  const bookedCows = formatNumber(scheduled?.cows ?? 0);
  const bookedAt = formatDate(scheduled?.appliesAt);
  // With a booking, a quote for the current plan answers for the booked renewal instead.
  const forRenewal = !!q && q.plan.id !== planId;

  const rows: [string, string][] = q
    ? [
        [t`Gói`, planName],
        [t`Số bò`, t`${count} con`],
        [t`Giá mỗi năm`, same && data.isFree ? t`Miễn phí` : t`${price} / năm`],
        [t`Nhân viên · trại`, t`${staff} người · ${farms} trại`],
        [t`Quét da AI / tháng`, scanText],
        [t`Trợ lý AI / tháng`, botText],
        ...(same ? [] : [[t`Áp dụng`, appliesLine] as [string, string]]),
        ...(toFree ? [] : [[t`Hạn`, endsLine] as [string, string]]),
        ...(nextTerm && up ? [[t`Năm sau`, t`${nextName} · ${nextCows} con (đã trả)`] as [string, string]] : []),
      ]
    : [];

  return (
    <PanelDrawer label={t`Đổi gói`} onClose={onClose}>
      <CarePanelHeader
        tile={<Layers className="h-[22px] w-[22px]" aria-hidden />}
        title={t`Đổi gói`}
        sub={t`Chọn gói và số bò, xem số phải trả`}
        onClose={onClose}
      />
      <div className="flex min-h-0 flex-1 flex-col gap-3 overflow-auto p-4 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
        {scheduled && (
          <IosSection title={t`Đã hẹn cho lần gia hạn`}>
            <div className="flex min-h-12 items-center justify-between gap-3 px-4 text-sm">
              <span className="font-semibold text-ink">{t`${bookedName} · ${bookedCows} con`}</span>
              <span className="tabular-nums text-ink-muted">{t`từ ${bookedAt}`}</span>
            </div>
            <button
              type="button"
              disabled={unbook.isPending}
              onClick={() => unbook.mutate()}
              className="flex min-h-12 w-full cursor-pointer items-center border-0 bg-surface px-4 text-left text-sm font-semibold text-danger hover:bg-surface-sunken disabled:cursor-default disabled:opacity-50 focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus"
            >
              {unbook.isPending ? t`Đang huỷ…` : t`Huỷ lịch hạ`}
            </button>
          </IosSection>
        )}
        <IosSection title={t`Loại gói`}>
          {ordered.map((p, i) => {
            const pq = quotes[i]?.data?.quote;
            const on = p.id === planId;
            const seats = pq?.staffSeats ?? 0;
            const farmCap = pq?.farms ?? 0;
            const scans = formatNumber(pq?.aiVisionMonthly ?? 0);
            const limits = pq
              ? t`${seats} người · ${farmCap} trại · ${scans} ảnh quét da`
              : quotes[i]?.isError
                ? waitsOnBooking(quotes[i]?.error)
                  ? t`Huỷ lịch hạ để nâng lên gói này`
                  : t`Chưa đủ chỗ cho trại hoặc nhân viên đang có`
                : '';
            const pName = p.name;
            const name = p.id === data.plan.id ? t`${pName} · đang dùng` : pName;
            return (
              <button
                key={p.id}
                type="button"
                aria-pressed={on}
                onClick={() => setPlanId(p.id)}
                className={`grid min-h-[60px] w-full cursor-pointer grid-cols-[22px_minmax(0,1fr)_auto] items-center gap-3 border-0 px-4 py-2.5 text-left text-sm text-ink focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus ${on ? 'bg-brand-soft' : 'bg-surface hover:bg-surface-sunken'}`}
              >
                <span
                  aria-hidden
                  className={`flex h-5 w-5 items-center justify-center rounded-full border-2 ${on ? 'border-brand' : 'border-line-strong'}`}
                >
                  <span className={`h-2.5 w-2.5 rounded-full ${on ? 'bg-brand' : 'bg-transparent'}`} />
                </span>
                <span className="flex min-w-0 flex-col gap-0.5">
                  <b>{name}</b>
                  <span className="truncate text-[12.5px] text-ink-muted">{limits}</span>
                </span>
                <b className="tabular-nums">{pq ? formatVnd(pq.priceVnd) : '—'}</b>
              </button>
            );
          })}
        </IosSection>
        {planErr && (
          <p role="alert" className="m-0 px-1 text-[12.5px] font-semibold text-danger">
            {planErr}
          </p>
        )}

        <IosSection title={t`Số bò`}>
          <div className="flex h-16 items-center gap-3 pl-4 pr-3">
            <span className="flex-1 text-[13px] text-ink-muted">{t`Đang nuôi ${kept} con`}</span>
            <button
              type="button"
              aria-label={t`Bớt ${step} con`}
              disabled={cows <= COW_STEP}
              onClick={() => setCows((c) => Math.max(COW_STEP, c - COW_STEP))}
              className={stepBtn}
            >
              <Minus className="h-[18px] w-[18px]" aria-hidden />
            </button>
            <span className="min-w-24 text-center text-[22px] font-extrabold tabular-nums text-ink">
              {count} <span className="text-sm font-medium text-ink-muted">{t`con`}</span>
            </span>
            <button
              type="button"
              aria-label={t`Thêm ${step} con`}
              disabled={cows >= MAX_SELF_BUY_COWS}
              onClick={() => setCows((c) => Math.min(MAX_SELF_BUY_COWS, c + COW_STEP))}
              className={stepBtn}
            >
              <Plus className="h-[18px] w-[18px]" aria-hidden />
            </button>
          </div>
        </IosSection>
        {countErr && (
          <p role="alert" className="m-0 px-1 text-[12.5px] font-semibold text-danger">
            {countErr}
          </p>
        )}

        {q && !planErr && (
          <IosSection title={forRenewal ? t`Lần gia hạn tới` : same ? t`Gói đang dùng` : t`Sau khi đổi`}>
            {rows.map(([k, v]) => (
              <div key={k} className="flex min-h-12 items-center justify-between gap-3 px-4 text-sm">
                <span className="text-ink-muted">{k}</span>
                <span className="text-right font-semibold tabular-nums text-ink">{v}</span>
              </div>
            ))}
            {!same && !toFree && q.operation !== 'RENEW' && (
              <div className="flex h-14 items-center justify-between px-4">
                <b className="text-sm">{up ? t`Trả thêm hôm nay` : t`Trả hôm nay`}</b>
                <b className="text-xl tabular-nums text-brand">{pay}</b>
              </div>
            )}
          </IosSection>
        )}
      </div>
      {prepareError && (
        <p role="alert" className="m-0 border-t border-line bg-surface px-4 pt-3 text-[12.5px] font-semibold text-danger">
          {prepareError}
        </p>
      )}
      <footer className="grid shrink-0 grid-cols-[120px_minmax(0,1fr)] gap-3 border-t border-line bg-surface p-4">
        <Button variant="secondary" onClick={onClose}>
          {t`Huỷ`}
        </Button>
        {mode === 'pay' ? (
          <Button variant="brand" block disabled={prepare.isPending} onClick={() => prepare.mutate()}>
            {prepare.isPending ? t`Đang tạo đơn…` : t`Thanh toán ${pay}`}
          </Button>
        ) : mode === 'book' && !isBooked ? (
          <Button
            variant="brand"
            block
            disabled={book.isPending}
            onClick={() => book.mutate({ planId, cows }, { onSuccess: onClose })}
          >
            {book.isPending ? t`Đang lưu…` : t`Lưu, áp dụng khi gia hạn`}
          </Button>
        ) : (
          <Button variant="brand" block disabled>
            {isBooked
              ? t`Đã hẹn cho lần gia hạn`
              : mode === 'free'
                ? t`Tự về Miễn phí khi hết kỳ`
                : same
                  ? t`Chọn gói khác để đổi`
                  : t`Chưa đổi được`}
          </Button>
        )}
      </footer>
      {order && (
        <CheckoutDialog
          farmName={currentFarm?.name ?? ''}
          order={order}
          onClose={() => setOrder(null)}
          onCancelled={() => {
            setOrder(null);
            void refresh(farmId ?? undefined);
          }}
          onPaid={() => {
            void refresh(farmId ?? undefined);
            void client.invalidateQueries({ queryKey: accountKeys.all });
            setOrder(null);
            onClose();
          }}
        />
      )}
    </PanelDrawer>
  );
};
