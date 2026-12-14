import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { ArrowRight } from 'lucide-react';
import cowHead from '@/assets/linocut-cow-head.svg';
import { formatNumber } from '@/utils/format';

// Design: "SmartCattle Super Admin" · PlanCard — the landing's plan card: the linocut cow head on top, the name, the
// price on one centre axis, the four limits in a 2×2 hairline grid and the call to action. The Super Admin's price
// list and the farm owner's Bảng giá show the same card, so an admin sees exactly what owners will.
// 8 px rhythm: art 168 · name 24 · 4 · sub 16 · 16 · price 40 · 16 · limits 2×52 · CTA 44 · 24.

/** The four limits on a card. Cattle and workers: null is unlimited. */
export interface CardLimits {
  activeCattle: number | null;
  workerSeats: number | null;
  aiAgentMonthly: number;
  aiVisionMonthly: number;
  /** Present on fixed-period v4 plans (e.g. 5 for 5-hour quota window). */
  aiWindowHours?: number | null;
}

/** One plan as a price card, whichever API it comes from. */
export interface PriceItem {
  id: string;
  name: string;
  /** Under the name: the code for admins, who the plan is for for owners. */
  sub: string;
  price: number;
  billingPeriodMonths: number | null;
  /** null: no limits configured yet. */
  limits: CardLimits | null;
  /** Small label in the corner, e.g. "Mặc định", "Đang dùng". */
  chip?: string;
  /** Not on sale: greyed cow, quiet button. */
  muted?: boolean;
}

/** The call to action of the centre card; without one the button is only a preview. */
export interface CardAction {
  label: string;
  informational?: boolean;
  onClick?: () => void;
  disabled?: boolean;
}

const COW_MASK: React.CSSProperties = {
  WebkitMask: `url(${cowHead}) center/100% 100% no-repeat`,
  mask: `url(${cowHead}) center/100% 100% no-repeat`,
};

const limitText = (v: number | null) => (v === null ? '∞' : formatNumber(v));

export const PriceCard: React.FC<{
  item: PriceItem;
  /** The one facing the viewer: green ring, inked cow, filled CTA. */
  hot: boolean;
  /** Limits being edited, shown instead of the item's own. */
  limits?: CardLimits | null;
  action: CardAction;
  /** On a dark glass sheet (every word forced white): the call to action turns brand green. */
  onGlass?: boolean;
}> = ({ item, hot, limits, action, onGlass }) => {
  const { t } = useLingui();
  const l = limits === undefined ? item.limits : limits;
  const free = item.price <= 0;
  const lit = hot && !item.muted;
  const months = item.billingPeriodMonths;
  const per = !months || months === 1 ? t`/tháng` : months === 12 ? t`/ năm` : t`/${months} tháng`;
  const winHours = l?.aiWindowHours;
  const agentLabel = winHours ? t`trợ lý AI / ${winHours} giờ` : t`trợ lý AI / tháng`;
  const visionLabel = winHours ? t`quét bệnh / ${winHours} giờ` : t`quét bệnh / tháng`;
  const cells: [string, string][] = [
    [l ? limitText(l.activeCattle) : '', t`bò đang nuôi`],
    [l ? limitText(l.workerSeats) : '', t`nhân viên`],
    [l ? formatNumber(l.aiAgentMonthly) : '', agentLabel],
    [l ? formatNumber(l.aiVisionMonthly) : '', visionLabel],
  ];
  const live = hot && !!action.onClick;
  const ctaClass = `flex h-11 w-full shrink-0 items-center justify-center gap-1.5 rounded-full border-0 text-[13px] font-bold ${
    lit
      ? `${onGlass ? 'bg-brand text-white' : 'bg-ink text-surface'} shadow-[0_12px_22px_-12px_rgba(0,0,0,.5)]`
      : item.muted
        ? 'bg-surface-sunken text-ink'
        : 'bg-transparent text-ink shadow-[inset_0_0_0_1px_var(--color-line-strong)]'
  }`;

  return (
    <article
      className={`relative flex h-full w-full flex-col overflow-hidden rounded-3xl bg-surface text-left text-ink tabular-nums ${
        lit
          ? 'shadow-[0_0_0_1.5px_var(--color-brand),0_30px_56px_-28px_rgba(0,90,60,.45),0_2px_6px_rgba(15,23,42,.06)]'
          : 'shadow-[0_0_0_1px_var(--color-line),0_14px_30px_-24px_rgba(15,23,42,.35)]'
      }`}
    >
      <div aria-hidden className="relative h-[168px] shrink-0">
        <span
          className={`absolute left-1/2 top-6 h-[168px] w-[248px] -translate-x-1/2 rounded-[50%] bg-[radial-gradient(closest-side,rgba(0,135,90,.13),rgba(0,135,90,0))] transition-opacity duration-500 ${lit ? 'opacity-100' : 'opacity-0'}`}
        />
        <span
          className={`absolute left-1/2 top-[18px] h-[151px] w-[164px] -translate-x-1/2 transition-opacity duration-500 ${
            item.muted ? 'bg-ink-muted' : 'bg-brand-ink'
          } ${lit ? 'opacity-100' : 'opacity-40'}`}
          style={COW_MASK}
        />
        <span className="absolute inset-x-0 bottom-0 h-8 bg-[linear-gradient(180deg,transparent,var(--color-surface)_90%)]" />
        {item.chip && (
          <span className="absolute left-6 top-6 flex h-6 items-center rounded-full bg-surface-sunken px-2.5 text-[10.5px] font-bold uppercase tracking-[.08em] text-ink-muted">
            {item.chip}
          </span>
        )}
      </div>

      <div className="flex min-h-0 flex-1 flex-col px-6 pb-6">
        <h3 className="m-0 h-6 truncate text-center text-xl font-extrabold leading-6 tracking-[-0.02em]">
          {item.name}
        </h3>
        <span className="mt-1 h-4 truncate text-center text-[12px] leading-4 text-ink-muted">
          {item.sub}
        </span>

        <div className="mt-4 flex h-10 items-baseline justify-center gap-1 whitespace-nowrap">
          {free ? (
            <b className="text-[30px] font-extrabold leading-10 tracking-[-0.03em]">{t`Miễn phí`}</b>
          ) : (
            <>
              <b
                className={`text-[30px] font-extrabold leading-10 tracking-[-0.03em] ${lit ? 'text-brand-ink' : ''}`}
              >
                {formatNumber(item.price)}
              </b>
              <span className={`text-base font-bold ${lit ? 'text-brand-ink' : ''}`}>₫</span>
              <span className="ml-1 text-[12.5px] text-ink-muted">{per}</span>
            </>
          )}
        </div>

        <dl className="m-0 mt-4 grid auto-rows-[52px] grid-cols-2 border-t border-line">
          {cells.map(([v, label], i) => (
            <div
              key={label}
              className={`flex min-w-0 flex-col items-center justify-center gap-0.5 px-2 text-center ${i % 2 ? 'border-l border-line' : ''} ${i >= 2 ? 'border-t border-line' : ''}`}
            >
              <dd
                className={`m-0 text-[17px] font-bold leading-5 ${l ? '' : 'text-[#b45309] dark:text-[#fbbf24]'}`}
              >
                {l ? v : t`Chưa đặt`}
              </dd>
              <dt className="truncate text-[11.5px] leading-[14px] text-ink-muted">{label}</dt>
            </div>
          ))}
        </dl>

        <span className="min-h-4 flex-1" />
        {action.informational ? (
          <span className="flex h-11 shrink-0 items-center justify-center text-sm font-semibold text-ink-muted">
            {action.label}
          </span>
        ) : live ? (
          <button
            type="button"
            disabled={action.disabled}
            onClick={(e) => {
              e.stopPropagation();
              action.onClick?.();
            }}
            className={`${ctaClass} cursor-pointer transition-transform focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus active:enabled:scale-[0.98] disabled:cursor-not-allowed disabled:opacity-60`}
          >
            {action.label}
            {!action.disabled && <ArrowRight className="h-4 w-4" aria-hidden />}
          </button>
        ) : (
          <span aria-hidden className={ctaClass}>
            {action.label}
          </span>
        )}
      </div>
    </article>
  );
};
