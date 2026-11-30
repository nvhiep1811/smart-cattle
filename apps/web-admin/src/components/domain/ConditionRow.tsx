import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { SquareCheck } from 'lucide-react';
import { PlainRow, RowPopover } from '@/components/ui/RowPopover';

/**
 * Tình trạng as the field app's checkbox picker shows it, read only: the signs ticked, or Khoẻ. Closed, the row says
 * the first sign and how many more; opened, a panel laid over what is below lists each ticked sign with its tick, the
 * worker's own words last ("Khác"). One sign needs no opening. The owner reads it here; recording is the worker's.
 */
export const ConditionRow: React.FC<{
  /** Ticked signs, in the picker's words. */
  signs: string[];
  /** What the worker typed under Khác. */
  others?: string[];
  /** True Khoẻ was ticked; the row says so in green. */
  healthy?: boolean;
  /** The value's colour class (red for signs, or the waiting glow). */
  tone?: string;
  /** Shown when nothing was ticked and the cow was not said Khoẻ. */
  empty: React.ReactNode;
}> = ({ signs, others = [], healthy = false, tone = 'text-danger', empty }) => {
  const { t } = useLingui();
  const items = [...signs, ...others.map((o) => t`Khác: “${o}”`)];
  const label = t`Tình trạng`;

  if (items.length === 0)
    return (
      <PlainRow label={label}>
        {healthy ? (
          <span
            className={`inline-flex items-center gap-1.5 font-semibold ${tone === 'text-danger' ? 'text-brand-ink' : tone}`}
          >
            <SquareCheck className="h-4 w-4" aria-hidden />
            {t`Khoẻ`}
          </span>
        ) : (
          empty
        )}
      </PlainRow>
    );

  if (items.length === 1)
    return (
      <PlainRow label={label}>
        <span className={`min-w-0 truncate text-right font-semibold ${tone}`}>{items[0]}</span>
      </PlainRow>
    );

  const more = items.length - 1;
  const count = items.length;
  return (
    <RowPopover
      label={label}
      panelLabel={t`${count} dấu hiệu`}
      value={
        <>
          <span className={`min-w-0 truncate text-right font-semibold ${tone}`}>{items[0]}</span>
          <span className="shrink-0 text-[13px] font-semibold text-ink-muted tabular-nums">
            +{more}
          </span>
        </>
      }
    >
      <p className="m-0 px-3 pb-1 pt-1.5 text-[12px] font-semibold text-ink-muted">
        {t`${count} dấu hiệu`}
      </p>
      <ul className="m-0 flex list-none flex-col p-0">
        {items.map((s) => (
          <li
            key={s}
            className={`flex min-h-10 items-center gap-2.5 rounded-[10px] px-3 py-2 text-[14.5px] font-semibold ${tone}`}
          >
            <SquareCheck className="h-4 w-4 shrink-0" aria-hidden />
            <span className="min-w-0">{s}</span>
          </li>
        ))}
      </ul>
    </RowPopover>
  );
};
