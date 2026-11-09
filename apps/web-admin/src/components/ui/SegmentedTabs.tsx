export interface SegmentedTab<K extends string> {
  key: K;
  label: string;
  /** A count after the label; hidden when 0 or missing. */
  count?: number;
  /** The count asks for attention (red). */
  alert?: boolean;
}

/** One choice among a few views, for a glass toolbar's actions: a sunken track, the chosen one raised. */
export function SegmentedTabs<K extends string>({
  label,
  tabs,
  value,
  onChange,
}: {
  label: string;
  // K comes from `value` alone, so a state setter fits `onChange` without spelling the type out.
  tabs: SegmentedTab<NoInfer<K>>[];
  value: K;
  onChange: (key: NoInfer<K>) => void;
}) {
  return (
    <span
      role="radiogroup"
      aria-label={label}
      className="inline-flex h-10 items-center gap-0.5 rounded-[11px] bg-surface-sunken p-0.5"
    >
      {tabs.map((t) => {
        const on = t.key === value;
        return (
          <button
            key={t.key}
            type="button"
            role="radio"
            aria-checked={on}
            onClick={() => onChange(t.key)}
            className={`inline-flex h-9 cursor-pointer items-center gap-1.5 rounded-[9px] border-0 px-3 text-[13px] font-bold ${
              on
                ? 'bg-surface text-ink shadow-[0_1px_2px_rgba(0,0,0,.08),0_0_0_1px_var(--color-line)]'
                : 'bg-transparent text-ink-muted hover:text-ink'
            }`}
          >
            {t.label}
            {!!t.count && (
              <span
                className={`inline-flex h-5 min-w-5 items-center justify-center rounded-full px-1.5 text-[11.5px] tabular-nums ${
                  t.alert ? 'bg-[#ff3b30] text-white' : 'bg-surface-sunken text-ink-muted'
                }`}
              >
                {t.count}
              </span>
            )}
          </button>
        );
      })}
    </span>
  );
}
