import { t } from '@lingui/core/macro';
import {
  Ban,
  CircleAlert,
  CircleCheck,
  CircleSlash,
  ClipboardList,
  Eye,
  FolderOpen,
  HeartOff,
  Hourglass,
  Pill,
  RotateCcw,
  ShieldAlert,
  Stethoscope,
  Syringe,
  Undo2,
  Warehouse,
  type LucideIcon,
} from 'lucide-react';
import type { CaseAction, CaseSummary } from '@/api/tenant/healthCases';
import type { DecisionAction } from '@/components/ui/DecisionBar';
import { span, whenOf } from '@/modules/tenant/approvals/reviewLabels';

// Sổ bệnh (design: luồng làm việc, mục 10): what a case's status, outcome, severity and log lines are called, their
// colour and icon, and what the owner may decide in each status. One place, so the list, the panel and later the cow
// profile read the same words.

export interface Look {
  label: string;
  color: string;
  icon: LucideIcon;
}

export const STATUS: Record<CaseSummary['status'], Look> = {
  SUSPECTED: {
    get label() {
      return t`Nghi bệnh`;
    },
    color: '#dc2626',
    icon: CircleAlert,
  },
  REVIEW: {
    get label() {
      return t`Chờ đánh giá`;
    },
    color: '#7c3aed',
    icon: Hourglass,
  },
  // Watching and treating are one step for the owner: the case is being handled until it ends well or badly.
  TREATING: {
    get label() {
      return t`Đang xử lý`;
    },
    color: '#ea580c',
    icon: Pill,
  },
  MONITORING: {
    get label() {
      return t`Đang xử lý`;
    },
    color: '#ea580c',
    icon: Pill,
  },
  CLOSED: {
    get label() {
      return t`Đã đóng`;
    },
    color: '#64748b',
    icon: FolderOpen,
  },
};

export const OUTCOME: Record<string, Look> = {
  RECOVERED: {
    get label() {
      return t`Khỏi`;
    },
    color: '#16a34a',
    icon: CircleCheck,
  },
  NOT_SICK: {
    get label() {
      return t`Không bệnh`;
    },
    color: '#64748b',
    icon: CircleSlash,
  },
  DIED: {
    get label() {
      return t`Chết`;
    },
    color: '#334155',
    icon: HeartOff,
  },
  CULLED: {
    get label() {
      return t`Tiêu huỷ`;
    },
    color: '#475569',
    icon: Ban,
  },
};

/**
 * Decided as culled but the cow is still on the farm: the culling is being done or waits for the owner's review. Such
 * a case is still handled (Đang xử lý) and only ends (Đã đóng) once the accepted work has taken the cow off the farm.
 */
export const isCulling = (c: Pick<CaseSummary, 'status' | 'outcome'> & { exited?: boolean }) =>
  c.status === 'CLOSED' && c.outcome === 'CULLED' && !c.exited;
/** Culling handed in, waiting for the owner's review. */
export const cullInReview = (c: CaseSummary) => isCulling(c) && c.cullReview === 'SUBMITTED';

export const CULLING: Record<'WAITING' | 'REVIEW', Look> = {
  WAITING: {
    get label() {
      return t`Chờ tiêu huỷ`;
    },
    color: '#475569',
    icon: Ban,
  },
  REVIEW: {
    get label() {
      return t`Chờ duyệt tiêu huỷ`;
    },
    color: '#7c3aed',
    icon: Hourglass,
  },
};

/** The case's look: its status while open, its outcome once closed (cases closed before the book have none). */
export const lookOf = (c: CaseSummary): Look =>
  isCulling(c)
    ? CULLING[cullInReview(c) ? 'REVIEW' : 'WAITING']
    : c.status === 'CLOSED'
      ? (OUTCOME[c.outcome ?? ''] ?? { ...STATUS.CLOSED, label: t`Đã đóng · ghi trước đây` })
      : STATUS[c.status];

/**
 * Mức độ nghiêm trọng, by the signs' points (HealthSigns): Nhẹ, Vừa, and Khẩn where the server says SEVERE (the cow is
 * pulled out now). `color` paints the dot, `tone` the word.
 */
export const SEVERITY: Record<string, { label: string; tone: string; color: string }> = {
  SEVERE: {
    get label() {
      return t`Khẩn`;
    },
    tone: 'text-danger',
    color: 'var(--color-danger)',
  },
  MODERATE: {
    get label() {
      return t`Vừa`;
    },
    tone: 'text-[#c2410c] dark:text-[#fb923c]',
    color: '#ea580c',
  },
  MILD: {
    get label() {
      return t`Nhẹ`;
    },
    tone: 'text-[#a16207] dark:text-[#facc15]',
    color: '#ca8a04',
  },
};

export const SOURCE: Record<string, string> = {
  get WORKER() {
    return t`Nhân viên báo`;
  },
  get OWNER() {
    return t`Chủ trại ghi`;
  },
  get AI() {
    return t`Quét da AI`;
  },
  get TEMPERATURE() {
    return t`Đo nhiệt`;
  },
  get LEGACY() {
    return t`Ghi trước khi có sổ bệnh`;
  },
};

/** A log line: what it was. */
export const ENTRY: Record<string, Look> = {
  REPORT: {
    get label() {
      return t`Báo bất thường`;
    },
    color: '#dc2626',
    icon: CircleAlert,
  },
  TREATMENT: {
    get label() {
      return t`Điều trị`;
    },
    color: '#ea580c',
    icon: Syringe,
  },
  OPENED: {
    get label() {
      return t`Mở ca`;
    },
    color: '#64748b',
    icon: FolderOpen,
  },
  // "Cập nhật thông số" showing a sign of illness, in the book at once and waiting for the owner.
  READINGS: {
    get label() {
      return t`Cập nhật thông số · chờ duyệt`;
    },
    color: '#dc2626',
    icon: ClipboardList,
  },
  REOPENED: {
    get label() {
      return t`Mở lại ca · tái phát`;
    },
    color: '#dc2626',
    icon: RotateCcw,
  },
  WATCH: {
    get label() {
      return t`Chủ trại cho theo dõi`;
    },
    color: '#d97706',
    icon: Eye,
  },
  TREAT: {
    get label() {
      return t`Chuyển sang xử lý`;
    },
    color: '#ea580c',
    icon: Pill,
  },
  REVIEW: {
    get label() {
      return t`Hết điều trị, chờ đánh giá`;
    },
    color: '#7c3aed',
    icon: Hourglass,
  },
  RECOVERED: {
    get label() {
      return t`Đóng ca: khỏi`;
    },
    color: '#16a34a',
    icon: CircleCheck,
  },
  NOT_SICK: {
    get label() {
      return t`Đóng ca: không bệnh`;
    },
    color: '#64748b',
    icon: CircleSlash,
  },
  DIED: {
    get label() {
      return t`Đóng ca: chết`;
    },
    color: '#334155',
    icon: HeartOff,
  },
  CULLED: {
    get label() {
      return t`Đóng ca: tiêu huỷ`;
    },
    color: '#475569',
    icon: Ban,
  },
  DIAGNOSIS: {
    get label() {
      return t`Chẩn đoán`;
    },
    color: '#0369a1',
    icon: Stethoscope,
  },
  SEPARATED: {
    get label() {
      return t`Tách ngay khỏi đàn`;
    },
    color: '#0369a1',
    icon: ShieldAlert,
  },
  RETURN: {
    get label() {
      return t`Giao đưa về chuồng`;
    },
    color: '#0369a1',
    icon: Undo2,
  },
  RETURNED: {
    get label() {
      return t`Đã về chuồng`;
    },
    color: '#16a34a',
    icon: Warehouse,
  },
};

const diagnosisField = (c: CaseSummary) => ({
  label: t`Chẩn đoán (không bắt buộc)`,
  placeholder: t`Nhập chẩn đoán`,
  initial: c.diagnosis,
});

/** Opening the readings a case waits on, in Duyệt kết quả. */
export type CaseChoice = CaseAction | 'READINGS';

/** What the owner may decide on a case, in the order of the buttons (the main one last). */
export const actionsFor = (c: CaseSummary): DecisionAction<CaseChoice>[] => {
  const notSick: DecisionAction<CaseAction> = {
    key: 'NOT_SICK',
    label: t`Không bệnh`,
    tone: 'plain',
    note: {
      label: t`Vì sao không bệnh?`,
      placeholder: t`Nhập lý do`,
      required: true,
    },
    confirm: t`Đóng ca: không bệnh`,
  };
  const handle: DecisionAction<CaseAction> = {
    key: 'TREAT',
    label: t`Xử lý`,
    icon: Pill,
    tone: 'primary',
    field: diagnosisField(c),
    note: { label: t`Ghi chú (không bắt buộc)`, placeholder: t`Nhập ghi chú` },
    confirm: t`Chuyển sang đang xử lý`,
  };
  const recovered: DecisionAction<CaseAction> = {
    key: 'RECOVERED',
    label: t`Khoẻ`,
    icon: CircleCheck,
    tone: 'primary',
    field: diagnosisField(c),
    note: {
      label: t`Kiểm tra cuối (không bắt buộc)`,
      placeholder: t`Nhập kết quả kiểm tra`,
    },
    confirm: t`Đóng ca: khỏi`,
  };
  const cull: DecisionAction<CaseAction> = {
    key: 'CULL',
    label: t`Tiêu huỷ`,
    icon: Ban,
    tone: 'plain',
    // Only a cow of the case book is culled; dying is one of the reasons.
    note: {
      label: t`Vì sao tiêu huỷ?`,
      placeholder: t`Nhập lý do`,
      required: true,
      reasons: [
        { label: t`Bò đã chết` },
        { label: t`Bệnh nặng theo thú y` },
        { label: t`Lý do khác`, needsText: true },
      ],
    },
    // Next: the giao-việc sheet, where closing the case and handing out the culling are one step.
    confirm: t`Giao tiêu huỷ`,
  };
  // Readings wait on the case: taking it up (Xử lý) accepts them; refusing them, or answering readings the worker
  // held, is done on the readings.
  if (c.awaiting) {
    const readings: DecisionAction<CaseChoice> = {
      key: 'READINGS',
      label: t`Xem phiếu`,
      icon: ClipboardList,
      tone: 'plain',
    };
    const canHandle = !c.awaitingHeld && (c.status === 'SUSPECTED' || c.status === 'MONITORING');
    return canHandle ? [readings, handle] : [readings];
  }
  switch (c.status) {
    case 'SUSPECTED':
      return [notSick, handle];
    case 'MONITORING':
    case 'TREATING':
    case 'REVIEW':
      return [cull, recovered];
    default:
      return [];
  }
};

/** Minutes from one local date-time to another. */
const minutes = (from: string, to: string) =>
  Math.round((new Date(to).getTime() - new Date(from).getTime()) / 60_000);

/**
 * The case's clock, as the list's last column shows it: how long is left to decide (red once overdue), the day of
 * monitoring or treatment, or when it was closed.
 */
export const clockFor = (c: CaseSummary, now: string, today: string) => {
  if (c.status === 'SUSPECTED' && c.decideBy) {
    const left = minutes(now, c.decideBy);
    return left >= 0
      ? {
          text: t`Còn ${{ remaining: span(left) }}`,
          tone: left < 30 ? 'text-danger font-bold' : 'text-ink',
        }
      : { text: t`Quá ${{ overdue: span(-left) }}`, tone: 'text-danger font-bold' };
  }
  // A culling under way: when it is set for, or that it still has to be handed out.
  if (isCulling(c))
    return c.cullAt
      ? { text: whenOf(c.cullAt, today), tone: 'text-ink' }
      : { text: t`Chưa giao`, tone: 'text-danger font-bold' };
  if (c.status === 'CLOSED') return { text: whenOf(c.closedAt, today), tone: 'text-ink-muted' };
  const day = Math.floor(minutes(c.openedAt.slice(0, 10) + 'T00:00:00', now) / 1440) + 1;
  return { text: t`Ngày ${day}`, tone: 'text-ink' };
};

/** "39,6 °C", red from 39.5. */
export const temperatureText = (t: number | null | undefined) =>
  t == null ? null : `${t.toLocaleString('vi-VN', { maximumFractionDigits: 1 })} °C`;

/** "12/11" from "2026-11-12". */
export const dayMonth = (date: string | null | undefined) =>
  date ? `${date.slice(8, 10)}/${date.slice(5, 7)}` : null;
