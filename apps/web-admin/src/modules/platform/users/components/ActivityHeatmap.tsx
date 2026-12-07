import { useLingui } from '@lingui/react/macro';
import React, { useMemo, useState } from 'react';
import type { AccountActivityDay } from '@/api/admin/activity';

const WEEKS = 20;
const VN = 'Asia/Ho_Chi_Minh';
const isoDay = (d: Date) => new Intl.DateTimeFormat('en-CA', { timeZone: VN }).format(d);
const bits = (mask: number) => {
  let n = 0;
  for (let m = mask; m; m &= m - 1) n += 1;
  return n;
};

/** Five steps of the brand green by active hours that day; the empty step is the sunken surface. */
const LEVEL = [
  'bg-surface-sunken',
  'bg-[color-mix(in_srgb,var(--color-brand)_25%,var(--color-surface))]',
  'bg-[color-mix(in_srgb,var(--color-brand)_50%,var(--color-surface))]',
  'bg-[color-mix(in_srgb,var(--color-brand)_75%,var(--color-surface))]',
  'bg-brand',
];
const level = (hours: number) =>
  hours === 0 ? 0 : hours === 1 ? 1 : hours <= 3 ? 2 : hours <= 6 ? 3 : 4;

/**
 * 20 weeks of an account's activity, a column per week (Monday on top), each day shaded by how many hours it was
 * active. Hover or focus a day for its date, hours and channel.
 */
export const ActivityHeatmap: React.FC<{ days: AccountActivityDay[] }> = ({ days }) => {
  const { t } = useLingui();
  const [tip, setTip] = useState<string | null>(null);
  const cells = useMemo(() => {
    const byDay = new Map(days.map((d) => [d.day, d]));
    const today = new Date(`${isoDay(new Date())}T00:00:00Z`);
    const weekday = (today.getUTCDay() + 6) % 7; // 0 = Monday
    const start = new Date(today.getTime() - (weekday + (WEEKS - 1) * 7) * 86_400_000);
    return Array.from({ length: WEEKS * 7 }, (_, i) => {
      const date = new Date(start.getTime() + i * 86_400_000);
      const key = date.toISOString().slice(0, 10);
      const day = byDay.get(key);
      const hours = day ? bits(day.hours) : 0;
      const future = date > today;
      const label = `${key.slice(8, 10)}/${key.slice(5, 7)}`;
      const channel = day ? [day.web && t`web`, day.app && t`app`].filter(Boolean).join(' + ') : '';
      return {
        key,
        future,
        level: level(hours),
        text: day
          ? t`${label}: ${hours} giờ có hoạt động · ${channel}`
          : t`${label}: không hoạt động`,
      };
    });
  }, [days, t]);
  const activeDays = days.length;
  const appDays = days.filter((d) => d.app).length;
  const webDays = days.filter((d) => d.web).length;

  return (
    <div className="flex flex-col gap-3 px-4 py-3">
      <div className="flex items-baseline justify-between gap-3 text-[12.5px]">
        <span className="font-semibold text-ink tabular-nums">
          {t`${activeDays} ngày`}{' '}
          <span className="font-normal text-ink-muted">
            · web {webDays} · app {appDays}
          </span>
        </span>
        <span className="truncate text-right font-semibold text-brand-ink" aria-live="polite">
          {tip ?? ''}
        </span>
      </div>
      <div
        role="grid"
        aria-label={t`Hoạt động 20 tuần`}
        className="grid grid-flow-col grid-rows-7 gap-[3px]"
        style={{ gridTemplateColumns: `repeat(${WEEKS}, minmax(0, 1fr))` }}
        onMouseLeave={() => setTip(null)}
      >
        {cells.map((c) =>
          c.future ? (
            <span key={c.key} aria-hidden className="aspect-square" />
          ) : (
            <button
              key={c.key}
              type="button"
              aria-label={c.text}
              onMouseEnter={() => setTip(c.text)}
              onFocus={() => setTip(c.text)}
              className={`aspect-square cursor-default rounded-[3px] border-0 p-0 focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-focus ${LEVEL[c.level]}`}
            />
          ),
        )}
      </div>
    </div>
  );
};
