import type { TicketCategory, TicketStatus } from '@/api/admin/tickets';

export type TicketTab = 'all' | 'mine' | 'unassigned';
/** "UNCLOSED" is every status except CLOSED; the others map to the API's `status` filter. */
export type StatusFilter = 'UNCLOSED' | 'ALL' | TicketStatus;

export interface TicketFilters {
  tab: TicketTab;
  status: StatusFilter;
  category: TicketCategory | 'ALL';
}

export const STATUS_FILTERS: { key: StatusFilter; label: string }[] = [
  { key: 'UNCLOSED', label: 'Chưa đóng' },
  { key: 'OPEN', label: 'Mở' },
  { key: 'IN_PROGRESS', label: 'Đang xử lý' },
  { key: 'RESOLVED', label: 'Đã giải quyết' },
  { key: 'CLOSED', label: 'Đã đóng' },
  { key: 'ALL', label: 'Tất cả' },
];

const TABS: TicketTab[] = ['all', 'mine', 'unassigned'];

/** Filters live in the query string so they survive opening a ticket or reloading. */
export const readFilters = (params: URLSearchParams): TicketFilters => {
  const tab = params.get('tab') as TicketTab | null;
  const status = params.get('status') as StatusFilter | null;
  const category = params.get('category') as TicketFilters['category'] | null;
  return {
    tab: tab && TABS.includes(tab) ? tab : 'all',
    status: status && STATUS_FILTERS.some((s) => s.key === status) ? status : 'UNCLOSED',
    category: category ?? 'ALL',
  };
};

export const writeFilters = (f: TicketFilters) => {
  const params = new URLSearchParams();
  if (f.tab !== 'all') params.set('tab', f.tab);
  if (f.status !== 'UNCLOSED') params.set('status', f.status);
  if (f.category !== 'ALL') params.set('category', f.category);
  return params;
};

/** The server filter for a status choice (undefined = fetch every status). */
export const serverStatus = (s: StatusFilter): TicketStatus | undefined =>
  s === 'UNCLOSED' || s === 'ALL' ? undefined : s;
