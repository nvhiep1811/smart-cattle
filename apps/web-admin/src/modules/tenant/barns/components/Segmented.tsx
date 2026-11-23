/** One-of choice in the barn dialogs' style (white thumb on a sunken track), as native radios. */
export const Segmented = <T extends string>({
  name,
  value,
  options,
  onChange,
}: {
  name: string;
  value: T;
  // T comes from `value` alone, so a state setter fits `onChange` without spelling the type out.
  options: readonly { key: NoInfer<T>; label: string }[];
  onChange: (value: NoInfer<T>) => void;
}) => (
  <div
    className="grid gap-1 rounded-xl bg-surface-sunken p-1 dark:bg-black/30 dark:ring-1 dark:ring-inset dark:ring-white/10"
    style={{ gridTemplateColumns: `repeat(${options.length}, minmax(0, 1fr))` }}
  >
    {options.map((o) => (
      <label
        key={o.key}
        className={`flex h-9 cursor-pointer items-center justify-center rounded-[9px] text-[13px] has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-focus transition-all ${
          value === o.key
            ? 'bg-surface font-extrabold text-ink shadow-[0_1px_2px_rgba(0,0,0,0.12),0_0_0_1px_var(--color-line)] dark:bg-white/16 dark:text-white dark:shadow-[inset_0_1px_0_rgba(255,255,255,.2)]'
            : 'font-semibold text-ink-muted hover:text-ink dark:text-white/60 dark:hover:text-white'
        }`}
      >
        <input
          type="radio"
          name={name}
          checked={value === o.key}
          onChange={() => onChange(o.key)}
          className="sr-only"
        />
        {o.label}
      </label>
    ))}
  </div>
);
