import { t } from '@lingui/core/macro';
export type PeriodKey = 'last6Months' | 'thisYear' | 'thisMonth';

export const PERIODS: { key: PeriodKey; label: string }[] = [
  {
    key: 'last6Months',
    get label() {
      return t`6 tháng gần nhất`;
    },
  },
  {
    key: 'thisYear',
    get label() {
      return t`Năm ${{ year: new Date().getFullYear() }}`;
    },
  },
  {
    key: 'thisMonth',
    get label() {
      return t`Tháng này`;
    },
  },
];

const iso = (d: Date) =>
  `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;

/** Half-open range [from, to) as the Core report APIs expect. */
export const periodRange = (key: PeriodKey, now = new Date()) => {
  const nextMonth = new Date(now.getFullYear(), now.getMonth() + 1, 1);
  if (key === 'thisMonth')
    return { from: iso(new Date(now.getFullYear(), now.getMonth(), 1)), to: iso(nextMonth) };
  if (key === 'thisYear')
    return {
      from: iso(new Date(now.getFullYear(), 0, 1)),
      to: iso(new Date(now.getFullYear() + 1, 0, 1)),
    };
  return { from: iso(new Date(now.getFullYear(), now.getMonth() - 5, 1)), to: iso(nextMonth) };
};

/** "2026-09-01" → "T9" */
export const shortMonth = (isoMonth: string) => `T${Number(isoMonth.slice(5, 7))}`;

/** 18_450_000 → "18,45" (millions, for chart labels) */
export const millions = (vnd: number) =>
  new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 2 }).format(vnd / 1_000_000);
