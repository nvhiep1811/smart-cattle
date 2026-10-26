import React from 'react';

export interface BarDatum {
  label: string;
  value: number;
}

interface BarChartProps {
  data: BarDatum[];
  /** Axis/label formatter, e.g. millions of VND. */
  formatValue: (value: number) => string;
  /** Screen-reader summary of the chart. */
  ariaLabel: string;
  height?: number;
  /** Index of the bar to emphasise (defaults to the last one). */
  highlightIndex?: number;
}

const niceMax = (max: number) => {
  if (max <= 0) return 1;
  // Four gridline steps; each step is 1, 2, 2.5 or 5 × a power of ten.
  const raw = max / 4;
  const exp = 10 ** Math.floor(Math.log10(raw));
  const step = [1, 2, 2.5, 5, 10].find((s) => s * exp >= raw) ?? 10;
  return step * exp * 4;
};

// Vertical bar chart on one scale: bars, gridlines and axis labels all derive from `top`.
export const BarChart: React.FC<BarChartProps> = ({
  data,
  formatValue,
  ariaLabel,
  height = 200,
  highlightIndex = data.length - 1,
}) => {
  const top = niceMax(Math.max(0, ...data.map((d) => d.value)));
  const ticks = [4, 3, 2, 1, 0].map((i) => (top / 4) * i);

  return (
    <figure className="m-0 grid grid-cols-[48px_minmax(0,1fr)] gap-2" aria-label={ariaLabel}>
      <div
        className="flex flex-col justify-between -mt-1.5"
        style={{ height: height + 12 }}
        aria-hidden="true"
      >
        {ticks.map((t) => (
          <span key={t} className="text-right text-[11px] leading-3 text-ink-muted tabular-nums">
            {formatValue(t)}
          </span>
        ))}
      </div>
      <div className="flex flex-col gap-2 min-w-0">
        <div className="relative" style={{ height }}>
          {ticks.map((t, i) => (
            <div
              key={t}
              aria-hidden="true"
              className="absolute inset-x-0 border-t border-dashed border-line"
              style={{ top: (height / 4) * i }}
            />
          ))}
          <ul
            className="absolute inset-0 m-0 p-0 list-none grid gap-4 px-2"
            style={{ gridTemplateColumns: `repeat(${data.length}, minmax(0, 1fr))` }}
          >
            {data.map((d, i) => {
              const strong = i === highlightIndex;
              return (
                <li key={d.label} className="flex flex-col items-center justify-end gap-1 h-full">
                  <span
                    className={`text-[11px] leading-[14px] font-bold tabular-nums ${strong ? 'text-brand-ink' : 'text-ink-muted'}`}
                  >
                    {formatValue(d.value)}
                  </span>
                  <span
                    title={`${d.label}: ${formatValue(d.value)}`}
                    className={`w-full max-w-12 rounded-t-lg rounded-b-sm ${strong ? 'bg-brand' : 'bg-brand-soft'}`}
                    style={{ height: Math.round((d.value / top) * height) }}
                  />
                </li>
              );
            })}
          </ul>
        </div>
        <div
          className="grid gap-4 px-2"
          style={{ gridTemplateColumns: `repeat(${data.length}, minmax(0, 1fr))` }}
          aria-hidden="true"
        >
          {data.map((d) => (
            <span
              key={d.label}
              className="text-center text-xs leading-4 font-semibold text-ink-muted"
            >
              {d.label}
            </span>
          ))}
        </div>
      </div>
    </figure>
  );
};
