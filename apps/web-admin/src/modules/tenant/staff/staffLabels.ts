import { formatVnPhone } from '@/utils/phone';
import { t } from '@lingui/core/macro';
import {
  Briefcase,
  CircleCheck,
  CircleEllipsis,
  CupSoda,
  FileText,
  Hourglass,
  Leaf,
  Lock,
  LogOut,
  Mail,
  Users,
  type LucideIcon,
} from 'lucide-react';
import type { EmploymentType, LeaveReason, Worker, WorkerState } from '@/api/tenant/workers';

// Every state reads as icon + colour + word, so it is recognisable without reading (canvas v3).

export type StateFilter = WorkerState | 'ALL';

/** --sc is the state hue; pills and tabs mix it for fills and borders. */
export const STATE_META: Record<StateFilter, { label: string; icon: LucideIcon; color: string }> = {
  ALL: {
    get label() {
      return t`Tất cả`;
    },
    icon: Users,
    color: '[--sc:#111827] dark:[--sc:#f4f4f5]',
  },
  ACTIVE: {
    get label() {
      return t`Đang làm việc`;
    },
    icon: CircleCheck,
    color: '[--sc:#047857] dark:[--sc:#34d399]',
  },
  INVITED: {
    get label() {
      return t`Chờ kích hoạt`;
    },
    icon: Mail,
    color: '[--sc:#b45309] dark:[--sc:#fbbf24]',
  },
  INVITE_EXPIRED: {
    get label() {
      return t`Lời mời hết hạn`;
    },
    icon: Hourglass,
    color: '[--sc:#be123c] dark:[--sc:#fb7185]',
  },
  SUSPENDED: {
    get label() {
      return t`Tạm khoá`;
    },
    icon: Lock,
    color: '[--sc:#475569] dark:[--sc:#cbd5e1]',
  },
  LEFT: {
    get label() {
      return t`Đã nghỉ việc`;
    },
    icon: LogOut,
    color: '[--sc:#71717a] dark:[--sc:#a1a1aa]',
  },
};

export const STATE_ORDER: StateFilter[] = [
  'ALL',
  'ACTIVE',
  'INVITED',
  'INVITE_EXPIRED',
  'SUSPENDED',
  'LEFT',
];

export const EMPLOYMENT_META: Record<EmploymentType, { label: string; icon: LucideIcon }> = {
  PERMANENT: {
    get label() {
      return t`Chính thức`;
    },
    icon: Briefcase,
  },
  SEASONAL: {
    get label() {
      return t`Thời vụ`;
    },
    icon: Leaf,
  },
  PROBATION: {
    get label() {
      return t`Thử việc`;
    },
    icon: CupSoda,
  },
};

export const EMPLOYMENT_ORDER: EmploymentType[] = ['PERMANENT', 'SEASONAL', 'PROBATION'];

export const LEAVE_META: Record<LeaveReason, { label: string; icon: LucideIcon }> = {
  SEASON_ENDED: {
    get label() {
      return t`Hết thời vụ`;
    },
    icon: Leaf,
  },
  CONTRACT_ENDED: {
    get label() {
      return t`Hết hợp đồng`;
    },
    icon: FileText,
  },
  RESIGNED: {
    get label() {
      return t`Tự nghỉ`;
    },
    icon: LogOut,
  },
  OTHER: {
    get label() {
      return t`Lý do khác`;
    },
    icon: CircleEllipsis,
  },
};

export const LEAVE_ORDER: LeaveReason[] = ['SEASON_ENDED', 'CONTRACT_ENDED', 'RESIGNED', 'OTHER'];

/** The name the farm shows: its own name for the worker, else the account's, else the login (server contract). */
export const nameOf = (
  w: Pick<Worker, 'displayName' | 'username'> & { farmDisplayName?: string | null },
) => w.farmDisplayName || w.displayName || w.username;

/** Last two words' initials: "Lê Thị Mai" → "TM". */
export const initials = (name: string) =>
  name
    .split(/\s+/)
    .filter(Boolean)
    .slice(-2)
    .map((part) => part[0]?.toUpperCase())
    .join('');

/** "0912345678" → "0912 345 678"; anything else is shown as stored. */
/** A stored phone for reading (0912 345 678, 0263 3123 456), "—" when none; same rules as utils/phone. */
export const formatPhone = (phone: string | null | undefined) => formatVnPhone(phone) || '—';

/** Short barn mark for chips: "Chuồng A - Vỗ béo" → "A", "Kho" → "Kho", "Cách ly" → "CL". */
export const barnMark = (name: string) => {
  const rest = name.replace(/^chuồng\s+/i, '').trim();
  const words = rest.split(/[\s\-–·]+/).filter(Boolean);
  const first = words[0] ?? rest;
  if (first.length <= 3) return first;
  return words
    .slice(0, 3)
    .map((w) => w[0]?.toUpperCase())
    .join('');
};

/** The barn's name without the "Chuồng A -" part its mark already shows: "Chuồng A - Vỗ béo" → "Vỗ béo". */
export const barnTitle = (name: string) => {
  const rest = name.replace(/^chuồng\s+\S{1,3}\s*[-–·:]\s*/i, '').trim();
  return rest || name;
};

const DAY = 86_400_000;

/** Today in the farm's calendar (yyyy-mm-dd), used to compare with LocalDate fields. */
export const todayIso = () => {
  const now = new Date();
  const local = new Date(now.getTime() - now.getTimezoneOffset() * 60_000);
  return local.toISOString().slice(0, 10);
};

/** Whole days from today to a yyyy-mm-dd date (negative when past). */
export const daysUntil = (date: string) =>
  Math.round((Date.parse(`${date}T00:00:00Z`) - Date.parse(`${todayIso()}T00:00:00Z`)) / DAY);

/** "31/10" for a yyyy-mm-dd date. */
export const dayMonth = (date: string | null | undefined) =>
  date ? `${date.slice(8, 10)}/${date.slice(5, 7)}` : '—';

/** "31/10/2026" for a yyyy-mm-dd date, without time-zone shifts. */
export const fullDate = (date: string | null | undefined) =>
  date ? `${date.slice(8, 10)}/${date.slice(5, 7)}/${date.slice(0, 4)}` : '—';

/** Days since the last sync, or null if the worker never synced. */
export const daysSinceSync = (w: Worker) =>
  w.lastSyncAt ? Math.floor((Date.now() - Date.parse(w.lastSyncAt)) / DAY) : null;

/** A contract (seasonal / probation) ending within this many days asks for attention. */
export const ENDING_SOON_DAYS = 30;
/** No sync for this many days while working asks for attention. */
export const STALE_SYNC_DAYS = 3;

export type Attention =
  | { kind: 'ENDING'; worker: Worker; days: number }
  | { kind: 'STALE'; worker: Worker; days: number }
  | { kind: 'EXPIRED'; worker: Worker };

/** The "Cần xử lý" strip: contracts ending soon, phones silent for days, activations that lapsed. */
export const attentionOf = (workers: Worker[]): Attention[] => {
  const items: Attention[] = [];
  for (const w of workers) {
    if (w.state === 'ACTIVE' && w.endDate && w.employmentType !== 'PERMANENT') {
      const days = daysUntil(w.endDate);
      if (days >= 0 && days <= ENDING_SOON_DAYS) items.push({ kind: 'ENDING', worker: w, days });
    }
    if (w.state === 'ACTIVE') {
      const days = daysSinceSync(w);
      if (days != null && days >= STALE_SYNC_DAYS) items.push({ kind: 'STALE', worker: w, days });
    }
    if (w.state === 'INVITE_EXPIRED') items.push({ kind: 'EXPIRED', worker: w });
  }
  return items;
};
