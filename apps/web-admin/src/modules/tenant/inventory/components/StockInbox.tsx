import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { CircleAlert, CircleCheck, Inbox, Package, Plus, Syringe } from 'lucide-react';
import type { StockItem } from '@/api/tenant/inventory';
import { glassIconButtonClass, glassSheetClass } from '@/components/ui/classes';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';
import { amount, dayLabel, suggestion } from '../inventoryLabels';

const summaryReset = 'list-none [&::-webkit-details-marker]:hidden';

/**
 * "Cần nhập" as an inbox on the stock's green band: a glass button with a red count of the items to buy (green dot
 * when nothing is short), dropping down a frosted panel; each row opens the item, "Nhập" opens its filled-in
 * receipt. Nothing is pushed down.
 */
export const StockInbox: React.FC<{
  items: StockItem[];
  today: string;
  onOpen: (item: StockItem) => void;
  onReceive: (item: StockItem, quantity: number) => void;
}> = ({ items, today, onOpen, onReceive }) => {
  const { t } = useLingui();
  const { ref, open, close, onToggle } = useDetailsDismiss();
  const short = items.flatMap((i) => {
    const tip = suggestion(i, today);
    return tip ? [{ item: i, tip }] : [];
  });
  const label = short.length
    ? t`Cần nhập ${{ shortCount: short.length }} mặt hàng`
    : t`Kho đủ dùng`;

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
          <span className="absolute right-0.5 top-0.5 h-2.5 w-2.5 rounded-full bg-[#34c759] shadow-[0_0_0_2px_var(--color-brand)]" />
        )}
      </summary>
      {/* Built only while open: a closed glass sheet must not take part in painting. */}
      {open && (
        <div
          role="dialog"
          aria-label={label}
          className={`${glassSheetClass} absolute right-0 top-[calc(100%+10px)] z-30 flex w-[min(400px,calc(100vw-48px))] origin-top-right flex-col transition-[opacity,translate,scale] duration-200 ease-out starting:-translate-y-1.5 starting:scale-[.98] starting:opacity-0`}
        >
          <header
            className={`flex items-center gap-2 px-4 pb-2 pt-3.5 text-[14.5px] font-bold ${short.length ? 'text-[#d70015] dark:text-[#ff6961]' : 'text-brand-ink'}`}
          >
            {short.length ? (
              <CircleAlert className="h-[18px] w-[18px] shrink-0" aria-hidden />
            ) : (
              <CircleCheck className="h-[18px] w-[18px] shrink-0" aria-hidden />
            )}
            {label}
          </header>
          {short.length === 0 ? (
            <p className="m-0 border-t border-black/[.08] px-4 py-3 text-[13px] text-ink-muted dark:border-white/[.08]">
              <Trans>Mọi mặt hàng đủ cho lịch các lô và lịch cho ăn hằng ngày.</Trans>
            </p>
          ) : (
            <ul className="m-0 flex max-h-[360px] list-none flex-col overflow-y-auto p-0">
              {short.map(({ item, tip }) => {
                const Icon = item.kind === 'FEED' ? Package : Syringe;
                return (
                  <li
                    key={item.itemId}
                    className="flex items-center gap-3 border-t border-black/[.08] px-4 py-2.5 dark:border-white/[.08]"
                  >
                    <button
                      type="button"
                      onClick={() => {
                        onOpen(item);
                        close();
                      }}
                      className="flex min-w-0 flex-1 cursor-pointer items-center gap-3 border-0 bg-transparent p-0 text-left"
                    >
                      <span
                        aria-hidden
                        className="flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px] bg-surface-sunken dark:bg-white/10 text-[#d70015] dark:text-[#ff6961]"
                      >
                        <Icon className="h-[18px] w-[18px]" />
                      </span>
                      <span className="flex min-w-0 flex-col">
                        <strong className="truncate text-[14px] text-ink">{item.name}</strong>
                        <span className="text-[12px] leading-[17px] text-ink-muted tabular-nums">
                          <Trans>Thiếu</Trans> {amount(item, tip.quantity, 0)}{' '}
                          <Trans>· trước</Trans> {dayLabel(tip.by)}
                          {tip.plan ? t` · theo lịch lô` : ''}
                        </span>
                      </span>
                    </button>
                    <button
                      type="button"
                      onClick={() => {
                        onReceive(item, tip.quantity);
                        close();
                      }}
                      className="inline-flex h-8 shrink-0 cursor-pointer items-center gap-1 rounded-[9px] border-0 bg-brand px-2.5 text-[12.5px] font-bold text-on-brand hover:bg-brand-hover"
                    >
                      <Plus className="h-3.5 w-3.5" strokeWidth={2.4} aria-hidden />

                      <Trans>Nhập</Trans>
                    </button>
                  </li>
                );
              })}
            </ul>
          )}
        </div>
      )}
    </details>
  );
};
