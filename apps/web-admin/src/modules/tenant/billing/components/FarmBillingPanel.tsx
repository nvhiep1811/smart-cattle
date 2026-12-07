import { useLingui } from '@lingui/react/macro';
import React from 'react';
import {
  CalendarClock,
  CalendarX2,
  ChevronLeft,
  ChevronRight,
  CircleCheck,
  Clock,
  Lock,
  QrCode,
} from 'lucide-react';
import type { Farm } from '@/api/tenant/farms';
import type { ServicePlan, SubscriptionOrder } from '@/api/tenant/subscription';
import { Button } from '@/components/ui/Button';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { glassGroupClass, glassGroupItemClass } from '@/components/ui/classes';
import type { FarmBilling } from '@/hooks/queries/tenant/useFarmsBilling';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { formatDate, formatTime, formatVnd } from '@/utils/format';
import {
  SOON_DAYS,
  canRenewNow,
  daysLeft,
  initialsOf,
  isPaid,
  METER_BAR,
  METER_TEXT,
  meterLevel,
  meterRatio,
  meterText,
  metersOf,
  priceText,
  type Meter,
} from '../billingModel';

// Design: "SmartCattle Gói theo trại" · A1 aside — the picked farm: where its plan stands, its limits this month,
// the plan itself, and the one next step (pay, renew, upgrade).

interface State {
  icon: React.ElementType;
  tone: string;
  title: string;
  sub: string;
  order?: SubscriptionOrder;
}

export const FarmBillingPanel: React.FC<{
  farm: Farm;
  place: string;
  billing: FarmBilling | undefined;
  plan: ServicePlan | undefined;
  hasOffers: boolean;
  position: string;
  now: number;
  onPrev?: () => void;
  onNext?: () => void;
  /** Opens the price list; absent while it is already on screen. */
  onPickPlan?: () => void;
  onRenew: () => void;
  renewing: boolean;
  /** Why the last renewal could not be prepared. */
  error?: string;
  onPay: (order: SubscriptionOrder) => void;
  onStopRenewal: () => void;
}> = ({
  farm,
  place,
  billing,
  plan,
  hasOffers,
  position,
  now,
  onPrev,
  onNext,
  onPickPlan,
  onRenew,
  renewing,
  error,
  onPay,
  onStopRenewal,
}) => {
  const { t } = useLingui();
  const access = billing?.entitlements.accessState;
  const active = billing?.active;
  const order = billing?.openOrders[0];
  const cancel = billing?.lifecycle?.cancellation;
  const stopping = cancel?.status === 'SCHEDULED';
  const change = billing?.lifecycle?.scheduledChanges[0];
  const days = daysLeft(active?.expiresAt, now);
  const paid = isPaid(plan);
  const planName = active?.planName ?? (access === 'PENDING_PAYMENT' ? t`Chưa có gói` : '—');
  const left = Math.max(days ?? 0, 0);
  const until = formatDate(active?.expiresAt);
  const stopDay = formatDate(cancel?.effectiveAt);
  const orderPlan = order?.offer.name ?? '';
  const orderEnds = formatTime(order?.expiresAt);
  const nextPlan = change?.planName ?? '';
  const nextDay = formatDate(change?.effectiveAt);

  const state: State =
    access === 'PENDING_PAYMENT'
      ? {
          icon: Clock,
          tone: 'bg-[#b45309]/12 text-[#b45309] dark:text-[#fbbf24]',
          title: t`Trại chờ kích hoạt`,
          sub: t`Chọn gói và thanh toán để bắt đầu dùng.`,
        }
      : order
        ? {
            icon: QrCode,
            tone: 'bg-[#b45309]/12 text-[#b45309] dark:text-[#fbbf24]',
            title: t`${orderPlan} chờ thanh toán`,
            sub: t`Mã hết hạn lúc ${orderEnds}`,
            order,
          }
        : access === 'READ_ONLY'
          ? {
              icon: Lock,
              tone: 'bg-danger/10 text-danger',
              title: t`Trại đang chỉ đọc`,
              sub: t`Gói đã hết; gia hạn để ghi tiếp.`,
            }
          : stopping
            ? {
                icon: CalendarX2,
                tone: 'bg-surface-sunken text-ink-muted',
                title: t`Dừng gia hạn từ ${stopDay}`,
                sub: t`Không hoàn tiền phần đã trả.`,
              }
            : days !== null && days <= SOON_DAYS
              ? {
                  icon: CalendarClock,
                  tone: 'bg-[#b45309]/12 text-[#b45309] dark:text-[#fbbf24]',
                  title: t`Còn ${left} ngày`,
                  sub: t`Hết hạn ${until}`,
                }
              : {
                  icon: CircleCheck,
                  tone: 'bg-brand-soft text-brand',
                  title: t`Đang hoạt động`,
                  sub: active?.expiresAt ? t`Đến ${until}` : t`Không thời hạn`,
                };

  const meters = metersOf(billing, plan);
  const period = billing?.entitlements.aiUsage?.period;
  const renewsOn = formatDate(period?.end);
  const currentPrice = active?.contractedPriceVnd ?? plan?.price ?? null;
  const currentMonths = active?.contractedBillingPeriodMonths ?? plan?.billingPeriodMonths ?? 1;
  const currentPriceVnd = currentPrice !== null ? formatVnd(currentPrice) : '';
  const catalogVnd = plan ? formatVnd(plan.price) : '';
  const catalogMonths = plan?.billingPeriodMonths ?? 1;
  const renewalPriceChanged = Boolean(
    paid &&
      plan &&
      currentPrice !== null &&
      (currentPrice !== plan.price || currentMonths !== catalogMonths),
  );
  const renewOpen = canRenewNow(active, now, Boolean(change));
  const renewOpensDay = formatDate(active?.renewalOpensAt);
  const pickPlan = hasOffers ? onPickPlan : undefined;
  const cta: { label: string; run: () => void } | null = order
    ? { label: t`Tiếp tục thanh toán`, run: () => onPay(order) }
    : access === 'PENDING_PAYMENT'
      ? pickPlan
        ? { label: t`Chọn gói kích hoạt`, run: pickPlan }
        : null
      : access === 'READ_ONLY'
        ? pickPlan
          ? { label: t`Chọn gói gia hạn`, run: pickPlan }
          : null
        : paid && plan?.purchasable && renewOpen
          ? {
              label: renewing
                ? t`Đang tạo đơn…`
                : stopping
                  ? t`Giữ gói · ${catalogVnd}`
                  : t`Gia hạn · ${catalogVnd}`,
              run: onRenew,
            }
          : !paid && pickPlan
            ? { label: t`Nâng cấp`, run: pickPlan }
            : null;
  // "Đổi gói" sits beside a step that does something else (pay, renew), or stands alone while renewal window is closed.
  const switchPlan =
    pickPlan && access !== 'PENDING_PAYMENT' && cta?.run !== pickPlan ? pickPlan : undefined;

  return (
    <>
      <CarePanelHeader
        tile={<span className="text-[15px]">{initialsOf(farm.name)}</span>}
        title={farm.name}
        sub={[place, planName].filter(Boolean).join(' · ')}
        actions={
          <span className={glassGroupClass}>
            <button
              type="button"
              aria-label={t`Trại trước`}
              disabled={!onPrev}
              onClick={onPrev}
              className={`${glassGroupItemClass} cursor-pointer border-0 bg-transparent disabled:cursor-default disabled:opacity-40`}
            >
              <ChevronLeft className="h-[18px] w-[18px]" aria-hidden />
            </button>
            <span className="px-1 text-[12.5px] font-bold tabular-nums">{position}</span>
            <button
              type="button"
              aria-label={t`Trại sau`}
              disabled={!onNext}
              onClick={onNext}
              className={`${glassGroupItemClass} cursor-pointer border-0 bg-transparent disabled:cursor-default disabled:opacity-40`}
            >
              <ChevronRight className="h-[18px] w-[18px]" aria-hidden />
            </button>
          </span>
        }
      />

      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto p-4">
        <div className="flex items-center gap-3 rounded-xl bg-surface px-4 py-3.5 shadow-[0_0_0_1px_var(--color-line)]">
          <span
            className={`flex h-10 w-10 shrink-0 items-center justify-center rounded-[11px] ${state.tone}`}
          >
            <state.icon className="h-5 w-5" aria-hidden />
          </span>
          <span className="flex min-w-0 flex-1 flex-col gap-0.5">
            <b className="truncate text-[15px] font-bold text-ink">{state.title}</b>
            <span className="truncate text-[13px] text-ink-muted">{state.sub}</span>
          </span>
          {state.order && (
            <Button variant="brand" size="compact" onClick={() => onPay(state.order!)}>
              {t`Mở QR`}
            </Button>
          )}
        </div>

        <IosSection
          title={t`Hạn mức`}
          aside={
            period && <span className="text-[12.5px] font-medium">{t`AI làm mới ${renewsOn}`}</span>
          }
        >
          <MeterRow label={t`Bò đang nuôi`} meter={meters.cattle} />
          <MeterRow label={t`Nhân viên`} meter={meters.workers} />
          <MeterRow
            label={t`Trợ lý AI`}
            meter={meters.agent}
            hint={t`Tính chung cả trại trong tháng`}
          />
          <MeterRow
            label={t`Quét bệnh`}
            meter={meters.vision}
            hint={t`Tính chung cả trại trong tháng, gồm lượt quét của nhân viên trên app hiện trường`}
          />
        </IosSection>

        <IosSection title={t`Gói`}>
          <IosRow label={t`Gói`}>{planName}</IosRow>
          {currentPrice !== null && (
            <IosRow label={paid ? t`Giá kỳ này` : t`Giá`}>
              {priceText(
                { price: currentPrice, billingPeriodMonths: currentMonths },
                currentPriceVnd,
              )}
            </IosRow>
          )}
          {active && (
            <IosRow label={t`Kỳ hiện tại`}>
              <span className="tabular-nums">
                {formatDate(active.startedAt)}
                {active.expiresAt ? ` – ${formatDate(active.expiresAt)}` : ''}
              </span>
            </IosRow>
          )}
          {renewalPriceChanged && plan && active?.expiresAt && !stopping && !change && (
            <IosRow label={t`Gia hạn từ ${until}`}>
              <span className="font-semibold tabular-nums">
                {priceText(plan, catalogVnd)}
              </span>
            </IosRow>
          )}
          {paid && !renewOpen && active?.renewalOpensAt && !stopping && !change && (
            <IosRow label={t`Mở gia hạn`}>
              <span className="tabular-nums text-ink-muted">{t`Từ ${renewOpensDay}`}</span>
            </IosRow>
          )}
          {change && <IosRow label={t`Hẹn đổi`}>{t`${nextPlan} từ ${nextDay}`}</IosRow>}
        </IosSection>

        {paid && !stopping && !change && access !== 'PENDING_PAYMENT' && active?.expiresAt && (
          <button
            type="button"
            onClick={onStopRenewal}
            className="mx-auto cursor-pointer border-0 bg-transparent px-2 py-1 text-[13px] font-semibold text-danger hover:underline"
          >
            {t`Hẹn ngừng gói cuối kỳ`}
          </button>
        )}
      </div>

      {error && (
        <p role="alert" className="m-0 shrink-0 px-4 pb-2 text-[13px] font-semibold text-danger">
          {error}
        </p>
      )}
      {(cta || switchPlan) && (
        <footer className="flex shrink-0 gap-3 border-t border-line p-4">
          {switchPlan && (
            <Button variant="secondary" size="compact" className="flex-1" onClick={switchPlan}>
              {t`Đổi gói`}
            </Button>
          )}
          {cta && (
            <Button
              variant="brand"
              size="compact"
              className="flex-[1.4]"
              disabled={renewing}
              onClick={cta.run}
            >
              {cta.label}
            </Button>
          )}
        </footer>
      )}
    </>
  );
};

/**
 * One limit: the label and used/limit over an energy bar (green, amber from 80 %, red from 90 %). Without a limit
 * to measure against (none set for the plan yet, or unlimited) the bar stays an empty grey track.
 */
const MeterRow: React.FC<{ label: string; meter: Meter | null; hint?: string }> = ({
  label,
  meter,
  hint,
}) => {
  const { t } = useLingui();
  const ratio = meterRatio(meter);
  const level = meterLevel(meter);
  const state = !meter
    ? undefined
    : !meter.known
      ? t`Chưa đặt hạn mức`
      : meter.limit === null
        ? t`Không giới hạn`
        : undefined;
  const why = [hint, state].filter(Boolean).join(' · ') || undefined;
  return (
    <div
      className="flex min-h-12 flex-col justify-center gap-1.5 px-4 py-2.5 text-[14.5px]"
      title={why}
    >
      <span className="flex items-center justify-between gap-4">
        <span className="text-ink-muted">{label}</span>
        <span className={`font-semibold tabular-nums ${level ? METER_TEXT[level] : 'text-ink'}`}>
          {meterText(meter)}
        </span>
      </span>
      {meter && (
        <span
          role={ratio === null ? undefined : 'meter'}
          aria-label={ratio === null ? undefined : label}
          aria-valuemin={ratio === null ? undefined : 0}
          aria-valuemax={ratio === null ? undefined : 100}
          aria-valuenow={ratio === null ? undefined : Math.round(Math.min(ratio, 1) * 100)}
          className="h-1.5 overflow-hidden rounded-full bg-surface-sunken"
        >
          {ratio !== null && level && (
            <span
              className={`block h-full rounded-full transition-[width] duration-500 ${METER_BAR[level]}`}
              style={{ width: `${Math.max(2, Math.min(ratio, 1) * 100)}%` }}
            />
          )}
        </span>
      )}
    </div>
  );
};
