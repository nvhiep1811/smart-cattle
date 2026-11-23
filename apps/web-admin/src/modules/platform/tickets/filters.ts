import { t } from '@lingui/core/macro';
import type { TicketSummary } from '@/api/admin/tickets';

/** The desk works one status at a time; closed tickets live in the separate history view. */
export type DeskTab = 'OPEN' | 'IN_PROGRESS' | 'RESOLVED';
export type TicketView = 'desk' | 'history';
export type CloseFilter = 'ALL' | NonNullable<TicketSummary['closeReason']>;
export type HistoryPeriod = '7' | '30' | '90' | 'all';

export interface TicketFilters {
  view: TicketView;
  tab: DeskTab;
  close: CloseFilter;
  period: HistoryPeriod;
  q: string;
}

export const DESK_TABS: { key: DeskTab; label: string }[] = [
  {
    key: 'OPEN',
    get label() {
      return t`Mới`;
    },
  },
  {
    key: 'IN_PROGRESS',
    get label() {
      return t`Đang xử lý`;
    },
  },
  {
    key: 'RESOLVED',
    get label() {
      return t`Chờ xác nhận`;
    },
  },
];

export const CLOSE_FILTERS: { key: CloseFilter; label: string }[] = [
  {
    key: 'ALL',
    get label() {
      return t`Tất cả`;
    },
  },
  {
    key: 'MEMBER_ACCEPTED',
    get label() {
      return t`Khách xác nhận`;
    },
  },
  {
    key: 'AUTO',
    get label() {
      return t`Tự đóng`;
    },
  },
  {
    key: 'ADMIN',
    get label() {
      return t`Admin đóng`;
    },
  },
];

export const HISTORY_PERIODS: { key: HistoryPeriod; label: string }[] = [
  {
    key: '7',
    get label() {
      return t`7 ngày gần nhất`;
    },
  },
  {
    key: '30',
    get label() {
      return t`30 ngày gần nhất`;
    },
  },
  {
    key: '90',
    get label() {
      return t`90 ngày gần nhất`;
    },
  },
  {
    key: 'all',
    get label() {
      return t`Toàn bộ`;
    },
  },
];

const DEFAULT_PERIOD: HistoryPeriod = '30';

/**
 * Start of the period as an ISO instant: local midnight N−1 days ago, so "7 ngày" covers today and
 * the six days before, and the value (a query key) stays the same all day.
 */
export const periodStart = (period: HistoryPeriod): string | undefined => {
  if (period === 'all') return undefined;
  const d = new Date();
  d.setHours(0, 0, 0, 0);
  d.setDate(d.getDate() - (Number(period) - 1));
  return d.toISOString();
};

/** Filters live in the query string so they survive opening a ticket or reloading. */
export const readFilters = (params: URLSearchParams): TicketFilters => {
  const tab = params.get('tab') as DeskTab | null;
  const close = params.get('close') as CloseFilter | null;
  const period = params.get('period') as HistoryPeriod | null;
  return {
    view: params.get('view') === 'history' ? 'history' : 'desk',
    tab: tab && DESK_TABS.some((t) => t.key === tab) ? tab : 'OPEN',
    close: close && CLOSE_FILTERS.some((c) => c.key === close) ? close : 'ALL',
    period: period && HISTORY_PERIODS.some((p) => p.key === period) ? period : DEFAULT_PERIOD,
    q: params.get('q') ?? '',
  };
};

export const writeFilters = (f: TicketFilters) => {
  const params = new URLSearchParams();
  if (f.view === 'history') {
    params.set('view', 'history');
    if (f.close !== 'ALL') params.set('close', f.close);
    if (f.period !== DEFAULT_PERIOD) params.set('period', f.period);
  } else if (f.tab !== 'OPEN') {
    params.set('tab', f.tab);
  }
  if (f.q.trim()) params.set('q', f.q.trim());
  return params;
};

/** The closed-ticket filters the history table, its numbers and the history list share. */
export const historyQuery = (f: TicketFilters) => ({
  q: f.q.trim() || undefined,
  closeReason: f.close === 'ALL' ? undefined : f.close,
  closedFrom: periodStart(f.period),
});
