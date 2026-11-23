import { useLayoutEffect, useRef, useState } from 'react';

export interface SegmentedTab<K extends string> {
  key: K;
  label: string;
  /** A count after the label; hidden when 0 or missing. */
  count?: number;
  /** The count asks for attention (red). */
  alert?: boolean;
}

/**
 * One choice among a few: a sunken track and a thumb that slides to the chosen one. `plain` (a glass toolbar's views):
 * a raised white thumb; `brand` (a form's either/or): the project green with white text. `compact` fits a form row.
 */
export function SegmentedTabs<K extends string>({
  label,
  tabs,
  value,
  onChange,
  tone = 'plain',
  size = 'regular',
}: {
  label: string;
  // K comes from `value` alone, so a state setter fits `onChange` without spelling the type out.
  tabs: SegmentedTab<NoInfer<K>>[];
  value: K;
  onChange: (key: NoInfer<K>) => void;
  tone?: 'plain' | 'brand';
  size?: 'regular' | 'compact';
}) {
  const track = useRef<HTMLSpanElement>(null);
  const [thumb, setThumb] = useState<{ left: number; width: number } | null>(null);
  const shape = tabs.map((t) => `${t.key}:${t.label}:${t.count ?? ''}`).join('|');

  // The thumb sits under the chosen tab: measured after layout, again when the track resizes (fonts, counts).
  useLayoutEffect(() => {
    const el = track.current;
    if (!el) return;
    const place = () => {
      const on = el.querySelector<HTMLElement>('[aria-checked="true"]');
      setThumb(on ? { left: on.offsetLeft, width: on.offsetWidth } : null);
    };
    place();
    const watch = new ResizeObserver(place);
    watch.observe(el);
    return () => watch.disconnect();
  }, [value, shape]);

  const brand = tone === 'brand';
  const small = size === 'compact';
  const raised = brand
    ? 'bg-brand shadow-[0_1px_2px_rgba(0,0,0,.12)]'
    : 'bg-surface shadow-[0_1px_2px_rgba(0,0,0,.08),0_0_0_1px_var(--color-line)]';
  return (
    <span
      ref={track}
      role="radiogroup"
      aria-label={label}
      className={`relative isolate inline-flex items-center gap-0.5 bg-surface-sunken p-0.5 ${small ? 'h-8 rounded-[10px]' : 'h-10 rounded-[11px]'}`}
    >
      {thumb && (
        <span
          aria-hidden
          className={`absolute inset-y-0.5 -z-10 transition-[left,width] duration-200 ease-out motion-reduce:transition-none ${small ? 'rounded-[8px]' : 'rounded-[9px]'} ${raised}`}
          style={{ left: thumb.left, width: thumb.width }}
        />
      )}
      {tabs.map((t) => {
        const on = t.key === value;
        return (
          <button
            key={t.key}
            type="button"
            role="radio"
            aria-checked={on}
            onClick={() => onChange(t.key)}
            className={`inline-flex cursor-pointer items-center gap-1.5 border-0 px-3 font-bold transition-colors duration-200 ${
              small ? 'h-7 rounded-[8px] text-[13px]' : 'h-9 rounded-[9px] text-[13px]'
            } ${
              on
                ? `${brand ? 'text-on-brand' : 'text-ink'} ${thumb ? 'bg-transparent' : raised}`
                : 'bg-transparent text-ink-muted hover:text-ink'
            }`}
          >
            {t.label}
            {!!t.count && (
              <span
                className={`inline-flex h-5 min-w-5 items-center justify-center rounded-full px-1.5 text-[11.5px] tabular-nums ${
                  t.alert
                    ? 'bg-[#ff3b30] text-white'
                    : on && brand
                      ? 'bg-white/20 text-on-brand'
                      : 'bg-surface-sunken text-ink-muted'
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
