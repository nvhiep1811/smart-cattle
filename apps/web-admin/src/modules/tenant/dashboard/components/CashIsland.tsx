import { useLingui } from '@lingui/react/macro';
import { ChevronLeft, ChevronRight } from 'lucide-react';
import React, { useMemo, useState } from 'react';
import type { FinancialSummary } from '@/api/tenant/dashboard';
import { useLanguage } from '@/hooks/useLanguage';
import { millions, type Cash } from '../utils/overview';

const H = 128;
const PAD = 8;

/** 1, 2 or 5 × 10ⁿ just above a quarter of the range, so three to five grid lines show. */
const niceStep = (range: number) => {
  const raw = Math.max(range / 4, 1);
  const p = 10 ** Math.floor(Math.log10(raw));
  return [1, 2, 5, 10].map((k) => k * p).find((s) => s >= raw) ?? raw;
};

/** The month's geometry: y of a value, x of a day, the running line and its area, grid and day ticks. */
const buildChart = (cash: Cash | null) => {
  if (!cash || !cash.days.length) return null;
  const { days, daysInMonth: n } = cash;
  const top = Math.max(0, ...days.map((d) => Math.max(d.income, d.balance)));
  const bottom = Math.min(0, ...days.map((d) => Math.min(d.balance, -d.spend)));
  const span = top - bottom || 1;
  const y = (v: number) => PAD + ((top - v) / span) * (H - 2 * PAD);
  const x = (day: number) => ((day - 0.5) / n) * 1000;
  const pct = (day: number) => `${((day - 0.5) / n) * 100}%`;
  let line = `M${x(1).toFixed(1)} ${y(days[0].balance).toFixed(1)}`;
  for (let i = 1; i < days.length; i++) {
    const x0 = x(days[i - 1].day);
    const y0 = y(days[i - 1].balance);
    const x1 = x(days[i].day);
    const y1 = y(days[i].balance);
    const h = (x1 - x0) / 2;
    line += ` C${(x0 + h).toFixed(1)} ${y0.toFixed(1)} ${(x1 - h).toFixed(1)} ${y1.toFixed(1)} ${x1.toFixed(1)} ${y1.toFixed(1)}`;
  }
  const last = days[days.length - 1];
  const zero = y(0);
  const area = `${line} L${x(last.day).toFixed(1)} ${zero.toFixed(1)} L${x(1).toFixed(1)} ${zero.toFixed(1)} Z`;
  const step = niceStep(span / 1_000_000) * 1_000_000;
  const grid: { v: number; y: number }[] = [];
  for (let v = Math.ceil(bottom / step) * step; v <= top; v += step) grid.push({ v, y: y(v) });
  const ticks = [1, 8, 15, 22, n].map((day, i, all) => ({
    day,
    left: i === all.length - 1 ? '100%' : `${((day - 1) / n) * 100}%`,
    shift: i === 0 ? '0%' : i === all.length - 1 ? '-100%' : '-50%',
  }));
  return {
    days,
    n,
    y,
    pct,
    line,
    area,
    grid,
    zero,
    last,
    ticks,
    negative: last.balance < 0,
  };
};
type Chart = NonNullable<ReturnType<typeof buildChart>>;

/**
 * Thu chi of one month: the running difference as a smooth line over the zero line, each day's income as a
 * green bar up and expenses as a red bar down. Hovering a day shows what was recorded that day.
 */
export const CashIsland: React.FC<{
  month: string;
  cash: Cash | null;
  summary: FinancialSummary | undefined;
  canNext: boolean;
  onMonth: (step: -1 | 1) => void;
}> = ({ month, cash, summary, canNext, onMonth }) => {
  const { t } = useLingui();
  const { format } = useLanguage();
  const monthNo = Number(month.slice(5, 7));
  const year = month.slice(0, 4);

  const chart = useMemo(() => buildChart(cash), [cash]);

  const diff = summary?.periodDifference;

  return (
    <section className="ov-island ov-cash flex flex-col" aria-label={t`Thu chi tháng ${monthNo}`}>
      <div className="ov-cash-head">
        <div className="flex min-w-0 flex-col gap-0.5">
          <div className="flex items-center gap-1.5">
            <h2 className="ov-h">{t`Thu chi tháng ${monthNo}/${year}`}</h2>
            <button
              type="button"
              className="ov-btn ml-1 flex h-6 w-6 items-center justify-center rounded-md"
              aria-label={t`Tháng trước`}
              onClick={() => onMonth(-1)}
            >
              <ChevronLeft className="h-3.5 w-3.5" aria-hidden />
            </button>
            <button
              type="button"
              className="ov-btn flex h-6 w-6 items-center justify-center rounded-md"
              aria-label={t`Tháng sau`}
              disabled={!canNext}
              onClick={() => onMonth(1)}
            >
              <ChevronRight className="h-3.5 w-3.5" aria-hidden />
            </button>
          </div>
          <span className="ov-k ov-n ov-ellipsis">
            {t`Lũy kế theo ngày · di chuột để xem từng ngày`}
          </span>
        </div>
        <div className="ov-amounts">
          <span className="flex flex-col items-end">
            <span className="ov-k">{t`Thu`}</span>
            <b
              className="ov-n text-[18px] font-semibold leading-[22px]"
              style={{ color: 'var(--ov-lime)' }}
            >
              {summary ? `${millions(format, summary.revenue)} ${t`tr`}` : '…'}
            </b>
          </span>
          <span className="flex flex-col items-end">
            <span className="ov-k">{t`Chi`}</span>
            <b
              className="ov-n text-[18px] font-semibold leading-[22px]"
              style={{ color: 'var(--ov-rose)' }}
            >
              {summary ? `${millions(format, summary.expenses)} ${t`tr`}` : '…'}
            </b>
          </span>
          <span className="flex flex-col items-end">
            <span className="ov-k">{t`Chênh lệch`}</span>
            <b className="ov-n text-[30px] font-semibold leading-8 tracking-[-0.03em]">
              {diff == null ? '…' : millions(format, diff)}{' '}
              <span
                className="text-[14px] font-medium tracking-normal"
                style={{ color: 'var(--ov-muted)' }}
              >
                {t`tr ₫`}
              </span>
            </b>
          </span>
        </div>
      </div>

      <div className="ov-cash-chart relative mt-2.5 flex-1" style={{ minHeight: H + 22 }}>
        {chart ? (
          <CashChart chart={chart} todayDay={cash?.todayDay ?? null} month={month} />
        ) : (
          <span className="ov-k">{cash ? t`Tháng này chưa có thu chi.` : t`Đang tải…`}</span>
        )}
      </div>
    </section>
  );
};

/**
 * The chart under the pointer: the static drawing and the day zones are memoised, so moving across days redraws only
 * the hover marks (the day's line and dot, its bars lit, the floating capsule).
 */
const CashChart: React.FC<{
  chart: Chart;
  todayDay: number | null;
  month: string;
}> = ({ chart, todayDay, month }) => {
  const [on, setOn] = useState<number | null>(null);
  const hovered = on != null ? chart.days[on] : null;
  return (
    <>
      <ChartStatic chart={chart} todayDay={todayDay} />
      {hovered && <HoverMarks chart={chart} day={hovered} month={month} />}
      <ChartHits chart={chart} month={month} onHover={setOn} />
    </>
  );
};

const ChartStatic = React.memo(function ChartStatic({
  chart,
  todayDay,
}: {
  chart: Chart;
  todayDay: number | null;
}) {
  const { t } = useLingui();
  const { format } = useLanguage();
  return (
    <>
      {chart.grid.map((g) => (
        <React.Fragment key={g.v}>
          <span
            aria-hidden
            className="absolute inset-x-0"
            style={{
              top: g.y,
              borderTop: `1px ${g.v === 0 ? 'solid' : 'dashed'} var(--ov-line2)`,
            }}
          />
          <span
            aria-hidden
            className="ov-n absolute pr-2.5 text-[10.5px]"
            style={{ right: '100%', top: g.y - 8, color: 'var(--ov-faint)' }}
          >
            {g.v === 0 ? '0' : millions(format, g.v).replace(/,0$/, '')}
          </span>
        </React.Fragment>
      ))}
      {todayDay != null && todayDay < chart.n && (
        <span
          aria-hidden
          className="absolute right-0 top-0 rounded-lg"
          style={{
            left: `${(todayDay / chart.n) * 100}%`,
            height: H,
            background:
              'repeating-linear-gradient(135deg, rgba(255,255,255,.035) 0 6px, transparent 6px 12px)',
          }}
        />
      )}
      <svg
        aria-hidden
        width="100%"
        height={H}
        viewBox={`0 0 1000 ${H}`}
        preserveAspectRatio="none"
        className="absolute left-0 top-0 block overflow-visible"
      >
        <defs>
          <linearGradient id="ov-cash-area" x1="0" y1="0" x2="0" y2="1">
            <stop
              offset="0"
              stopColor={chart.negative ? '#fb7185' : '#a3e635'}
              stopOpacity={chart.negative ? 0 : 0.32}
            />
            <stop
              offset="1"
              stopColor={chart.negative ? '#fb7185' : '#a3e635'}
              stopOpacity={chart.negative ? 0.32 : 0}
            />
          </linearGradient>
        </defs>
        <path d={chart.area} fill="url(#ov-cash-area)" />
        <path
          d={chart.line}
          fill="none"
          stroke="#ffffff"
          strokeOpacity={0.16}
          strokeWidth={7}
          strokeLinecap="round"
          strokeLinejoin="round"
          vectorEffect="non-scaling-stroke"
        />
        <path
          d={chart.line}
          fill="none"
          stroke="#ffffff"
          strokeWidth={2}
          strokeLinecap="round"
          strokeLinejoin="round"
          vectorEffect="non-scaling-stroke"
        />
      </svg>
      {chart.days.flatMap((d) => [
        d.income > 0 && (
          <span
            key={`i${d.day}`}
            aria-hidden
            className="absolute rounded"
            style={{
              left: chart.pct(d.day),
              width: 8,
              marginLeft: -4,
              top: chart.y(d.income),
              height: Math.max(3, chart.zero - chart.y(d.income)),
              background: 'linear-gradient(180deg, #c6f36f, #a3e635)',
            }}
          />
        ),
        d.spend > 0 && (
          <span
            key={`s${d.day}`}
            aria-hidden
            className="absolute rounded"
            style={{
              left: chart.pct(d.day),
              width: 8,
              marginLeft: -4,
              top: chart.zero,
              height: Math.max(3, chart.y(-d.spend) - chart.zero),
              background: 'linear-gradient(180deg, #fb7185, #e11d48)',
            }}
          />
        ),
      ])}
      {todayDay != null && (
        <>
          <span
            aria-hidden
            className="absolute"
            style={{
              left: `${(todayDay / chart.n) * 100}%`,
              top: -6,
              height: H + 8,
              borderLeft: '1px dashed var(--ov-faint)',
            }}
          />
          <span
            className="absolute text-[10.5px] font-semibold"
            style={{
              ...(todayDay / chart.n > 0.65
                ? { right: `calc(${(1 - todayDay / chart.n) * 100}% + 6px)` }
                : { left: `calc(${(todayDay / chart.n) * 100}% + 6px)` }),
              top: -8,
              color: 'var(--ov-faint)',
            }}
          >
            {t`hôm nay`}
          </span>
        </>
      )}
      <span
        aria-hidden
        className="absolute h-3 w-3 rounded-full bg-white"
        style={{
          left: chart.pct(chart.last.day),
          top: chart.y(chart.last.balance),
          margin: '-6px 0 0 -6px',
          boxShadow: '0 0 0 4px rgba(255,255,255,.16), 0 0 18px rgba(255,255,255,.5)',
        }}
      />
    </>
  );
});

const ChartHits = React.memo(function ChartHits({
  chart,
  month,
  onHover,
}: {
  chart: Chart;
  month: string;
  onHover: (i: number | null) => void;
}) {
  const { t } = useLingui();
  const { format } = useLanguage();
  return (
    <>
      {chart.days.map((d, i) => (
        <button
          key={d.day}
          type="button"
          aria-label={`${String(d.day).padStart(2, '0')}/${month.slice(5, 7)}: ${d.what ?? t`không phát sinh`}, ${t`lũy kế`} ${millions(format, d.balance)} ${t`tr`}`}
          onMouseEnter={() => onHover(i)}
          onMouseLeave={() => onHover(null)}
          onFocus={() => onHover(i)}
          onBlur={() => onHover(null)}
          className="absolute top-0 cursor-crosshair border-0 bg-transparent p-0"
          style={{
            left: `${((d.day - 1) / chart.n) * 100}%`,
            width: `${100 / chart.n}%`,
            height: H,
          }}
        />
      ))}
      {chart.ticks.map((tk) => (
        <span
          key={tk.day}
          className="ov-n absolute text-[10.5px]"
          style={{
            top: H + 6,
            left: tk.left,
            transform: `translateX(${tk.shift})`,
            color: 'var(--ov-faint)',
          }}
        >
          {`${String(tk.day).padStart(2, '0')}/${month.slice(5, 7)}`}
        </span>
      ))}
    </>
  );
});

/** The hovered day: its line and dot, its bars lit, and a capsule with what happened, next to the point. */
const HoverMarks: React.FC<{
  chart: Chart;
  day: Chart['days'][number];
  month: string;
}> = ({ chart, day, month }) => {
  const { t } = useLingui();
  const { format } = useLanguage();
  const hovered = day;
  const at = (day.day - 0.5) / chart.n;
  // Kept inside the chart: hung to the right of early days, to the left of late ones, centred in between.
  const shift = at < 0.3 ? '-12px' : at > 0.7 ? 'calc(-100% + 12px)' : '-50%';
  const what = day.what ?? t`không phát sinh`;
  const date = `${String(day.day).padStart(2, '0')}/${month.slice(5, 7)}`;
  const balance = millions(format, day.balance);
  return (
    <>
      {day.income > 0 && (
        <span
          aria-hidden
          className="pointer-events-none absolute rounded"
          style={{
            left: chart.pct(day.day),
            width: 8,
            marginLeft: -4,
            top: chart.y(day.income),
            height: Math.max(3, chart.zero - chart.y(day.income)),
            background: 'linear-gradient(180deg, #d9fb98, #a3e635)',
            boxShadow: '0 0 14px rgba(163,230,53,.55)',
          }}
        />
      )}
      {day.spend > 0 && (
        <span
          aria-hidden
          className="pointer-events-none absolute rounded"
          style={{
            left: chart.pct(day.day),
            width: 8,
            marginLeft: -4,
            top: chart.zero,
            height: Math.max(3, chart.y(-day.spend) - chart.zero),
            background: 'linear-gradient(180deg, #fda4af, #e11d48)',
            boxShadow: '0 0 14px rgba(251,113,133,.55)',
          }}
        />
      )}

      <span
        aria-hidden
        className="pointer-events-none absolute top-0"
        style={{
          left: chart.pct(hovered.day),
          height: H,
          borderLeft: '1px solid rgba(255,255,255,.35)',
        }}
      />
      <span
        aria-hidden
        className="pointer-events-none absolute h-2.5 w-2.5 rounded-full"
        style={{
          left: chart.pct(hovered.day),
          top: chart.y(hovered.balance),
          margin: '-5px 0 0 -5px',
          background: 'var(--ov-lime)',
          boxShadow: '0 0 0 3px rgba(163,230,53,.25)',
        }}
      />

      <span
        role="status"
        className="ov-cap pointer-events-none absolute"
        style={{
          left: chart.pct(day.day),
          top: Math.max(0, chart.y(day.balance) - 14),
          transform: `translate(${shift}, -100%)`,
        }}
      >
        <span className="block">
          <b>{date}</b> · {t`lũy kế`} {balance} {t`tr`}
        </span>
        <span className="ov-cap-what">{what}</span>
      </span>
    </>
  );
};
