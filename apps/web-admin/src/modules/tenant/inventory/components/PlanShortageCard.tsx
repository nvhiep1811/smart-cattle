import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import {
  CalendarPlus,
  CircleAlert,
  CircleCheck,
  Inbox,
  Package,
  Plus,
  Syringe,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { glassIconButtonClass, glassSheetClass } from '@/components/ui/classes';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';
import { useCarePlans } from '@/hooks/queries/tenant/useCareTemplates';
import { useInventory } from '@/hooks/queries/tenant/useInventory';
import { amount, dayLabel, receiveLink } from '../inventoryLabels';

const summaryReset = 'list-none [&::-webkit-details-marker]:hidden';

/**
 * The lot's stock inbox on a green band (its card, its plan): a glass button with a red count when the plan runs
 * short of an item, a green dot when the stock covers it (or the plan uses nothing from it), an amber dot when the
 * lot has no plan yet. It drops down a frosted panel: per item short, what this lot and the others need, what is
 * left, by how much it falls short and a filled-in receipt; or the way to put a plan on the lot. Nothing is pushed
 * down.
 */
export const PlanShortageMenu: React.FC<{ lotId: string }> = ({ lotId }) => {
  const { t } = useLingui();
  const stock = useInventory();
  const plans = useCarePlans();
  const { ref, open, close, onToggle } = useDetailsDismiss();
  const used = (stock.data ?? []).filter((i) =>
    i.consumers.some((c) => c.scope === 'LOT' && c.id === lotId && (c.need ?? 0) > 0),
  );
  if (stock.isLoading || plans.isLoading) return null;
  const short = used.filter((i) => (i.toBuy ?? 0) > 0);
  const state = !plans.data?.has(lotId)
    ? 'none'
    : used.length === 0
      ? 'free'
      : short.length
        ? 'short'
        : 'ok';
  const label = {
    none: t`Lô chưa có lịch chăm sóc`,
    free: t`Lịch của lô không dùng vật tư trong kho`,
    short: t`Kho thiếu ${{ shortCount: short.length }} mặt hàng cho lịch này`,
    ok: t`Kho đủ ${{ usedCount: used.length }} mặt hàng cho lịch này`,
  }[state];

  return (
    <details ref={ref} onToggle={onToggle} className="relative">
      <summary
        aria-label={label}
        title={label}
        className={`${summaryReset} ${glassIconButtonClass} relative`}
      >
        <Inbox className="h-[18px] w-[18px]" aria-hidden />
        {short.length > 0 ? (
          <span className="absolute -right-1 -top-1 inline-flex h-[18px] min-w-[18px] items-center justify-center rounded-full bg-[#ff3b30] px-1 text-[11px] font-extrabold text-white shadow-[0_0_0_2px_var(--color-brand)] tabular-nums">
            {short.length}
          </span>
        ) : (
          <span
            className={`absolute right-0.5 top-0.5 h-2.5 w-2.5 rounded-full shadow-[0_0_0_2px_var(--color-brand)] ${state === 'none' ? 'bg-[#ff9500]' : 'bg-[#34c759]'}`}
          />
        )}
      </summary>

      {/* Frosted glass sheet that settles in from just above; it floats over the calendar, no layout shift. */}
      {/* Built only while open: a closed glass sheet must not take part in painting. */}
      {open && (
        <div
          role="dialog"
          aria-label={label}
          className={`${glassSheetClass} absolute right-0 top-[calc(100%+10px)] z-30 flex w-[min(420px,calc(100vw-48px))] origin-top-right flex-col transition-[opacity,translate,scale] duration-200 ease-out starting:-translate-y-1.5 starting:scale-[.98] starting:opacity-0`}
        >
          {state === 'none' || state === 'free' ? (
            <div className="flex flex-col gap-2 px-4 py-3.5">
              <strong
                className={`flex items-center gap-2 text-[14.5px] ${state === 'none' ? 'text-[#c93400] dark:text-[#ffb340]' : 'text-brand-ink'}`}
              >
                {state === 'none' ? (
                  <CircleAlert className="h-[18px] w-[18px] shrink-0" aria-hidden />
                ) : (
                  <CircleCheck className="h-[18px] w-[18px] shrink-0" aria-hidden />
                )}
                {label}
              </strong>
              <span className="text-[13px] text-ink-muted">
                {state === 'none'
                  ? t`Áp một phương pháp để biết lô cần thức ăn, thuốc gì và kho có đủ không.`
                  : t`Lịch không có việc nào lấy thức ăn hay thuốc từ kho.`}
              </span>
              {state === 'none' && (
                <Link
                  to={`/app/lots/plan/${lotId}`}
                  onClick={close}
                  className="inline-flex h-9 items-center justify-center gap-1.5 self-start rounded-[10px] bg-brand px-3.5 text-[13px] font-bold text-on-brand no-underline hover:bg-brand-hover"
                >
                  <CalendarPlus className="h-4 w-4" aria-hidden />

                  <Trans>Áp phương pháp</Trans>
                </Link>
              )}
            </div>
          ) : (
            <>
              <header
                className={`flex items-center gap-2 px-4 pb-2 pt-3.5 text-[14.5px] font-bold ${short.length ? 'text-[#d70015] dark:text-[#ff6961]' : 'text-brand-ink'}`}
              >
                {short.length ? (
                  <CircleAlert className="h-[18px] w-[18px] shrink-0" aria-hidden />
                ) : (
                  <CircleCheck className="h-[18px] w-[18px] shrink-0" aria-hidden />
                )}
                {short.length
                  ? t`Thiếu ${{ shortCount: short.length }} mặt hàng`
                  : t`Kho đủ cho cả lịch`}
                {short.length > 0 && used.length > short.length && (
                  <span className="ml-auto text-[12px] font-semibold text-ink-muted">
                    {used.length - short.length} <Trans>mặt hàng đủ</Trans>
                  </span>
                )}
              </header>
              <ul className="m-0 flex max-h-[360px] list-none flex-col overflow-y-auto p-0">
                {(short.length ? short : used).map((i) => {
                  const mine = i.consumers.find((c) => c.scope === 'LOT' && c.id === lotId);
                  const others = (i.planNeed ?? 0) - (mine?.need ?? 0);
                  const Icon = i.kind === 'FEED' ? Package : Syringe;
                  const lacking = (i.toBuy ?? 0) > 0;
                  return (
                    <li
                      key={i.itemId}
                      className="flex items-center gap-3 border-t border-black/[.08] px-4 py-2.5 dark:border-white/[.08]"
                    >
                      <span
                        aria-hidden
                        className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px] bg-surface-sunken dark:bg-white/10 ${lacking ? 'text-[#d70015] dark:text-[#ff6961]' : 'text-brand-ink'}`}
                      >
                        <Icon className="h-[18px] w-[18px]" />
                      </span>
                      <span className="flex min-w-0 flex-1 flex-col">
                        <span className="flex items-baseline justify-between gap-2">
                          <strong className="truncate text-[14px]">{i.name}</strong>
                          {lacking && (
                            <strong className="shrink-0 text-[13.5px] text-[#d70015] tabular-nums dark:text-[#ff6961]">
                              −{amount(i, Math.ceil(i.toBuy ?? 0), 0)}
                            </strong>
                          )}
                        </span>
                        <span className="text-[12px] leading-[17px] text-ink-muted tabular-nums">
                          <Trans>Lô này</Trans> {amount(i, mine?.need)}
                          {others > 1e-9 &&
                            t` · lô khác ${{ otherAmount: amount(i, others) }}`}{' '}
                          <Trans>· còn</Trans> {amount(i, i.onHand ?? 0)}
                          {lacking &&
                            i.runsOutOn &&
                            t` · hết ${{ runsOutOn: dayLabel(i.runsOutOn) }}`}
                        </span>
                      </span>
                      {lacking && (
                        <Link
                          to={receiveLink(i, i.toBuy ?? 0)}
                          onClick={close}
                          className="inline-flex h-8 shrink-0 items-center gap-1 rounded-[9px] bg-brand px-2.5 text-[12.5px] font-bold text-on-brand no-underline hover:bg-brand-hover"
                        >
                          <Plus className="h-3.5 w-3.5" strokeWidth={2.4} aria-hidden />

                          <Trans>Nhập</Trans>
                        </Link>
                      )}
                    </li>
                  );
                })}
              </ul>
            </>
          )}
        </div>
      )}
    </details>
  );
};
