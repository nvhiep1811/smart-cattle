import { useLingui } from '@lingui/react/macro';

export function BillingPeriodToggle({
  months,
  onChange,
  savings: bestSavingsPct,
}: {
  months: 1 | 12;
  onChange: (months: 1 | 12) => void;
  savings?: string | null;
}) {
  const { t } = useLingui();
  return (
    <div
      role="group"
      aria-label={t`Chu kỳ thanh toán`}
      className="inline-flex shrink-0 items-center rounded-full bg-surface-sunken p-1 text-xs font-bold shadow-[inset_0_0_0_1px_var(--color-line)]"
    >
      {([1, 12] as const).map((period) => (
        <button
          key={period}
          type="button"
          aria-pressed={months === period}
          onClick={() => onChange(period)}
          className={`cursor-pointer rounded-full border-0 px-3.5 py-1.5 transition-colors focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus ${months === period ? 'bg-ink text-surface' : 'bg-transparent text-ink-muted hover:text-ink'}`}
        >
          {period === 1
            ? t`1 tháng`
            : bestSavingsPct
              ? t`12 tháng · -${bestSavingsPct}`
              : t`12 tháng`}
        </button>
      ))}
    </div>
  );
}
