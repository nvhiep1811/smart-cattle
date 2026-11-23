import { t } from '@lingui/core/macro';
import {
  ArrowRightLeft,
  BadgeDollarSign,
  Brush,
  Camera,
  Check,
  ClipboardCheck,
  ClipboardList,
  ClipboardPlus,
  Droplets,
  FileText,
  FileWarning,
  Hash,
  PackagePlus,
  Pill,
  Scale,
  ScanEye,
  Scissors,
  ShowerHead,
  SprayCan,
  Stethoscope,
  Syringe,
  Tag,
  Thermometer,
  Truck,
  Video,
  Soup,
  Wheat,
  Wrench,
  type LucideIcon,
} from 'lucide-react';
import type { EvidenceKind, ReviewLevel, TaskCatalog } from '@/api/tenant/taskAcceptance';

/** One icon per task type of the shared taxonomy (GET /task-types). */
export const TYPE_ICON: Record<string, LucideIcon> = {
  intake: Truck,
  move: ArrowRightLeft,
  sell: BadgeDollarSign,
  cull: FileWarning,
  vacc: Syringe,
  deworm: Pill,
  exam: Stethoscope,
  treat: Pill,
  stockin: PackagePlus,
  stockcount: ClipboardList,
  feed: Wheat,
  water: Droplets,
  clean: Brush,
  bath: ShowerHead,
  hoof: Scissors,
  readings: ClipboardPlus,
  herdcheck: ScanEye,
  repair: Wrench,
  sanit: SprayCan,
  other: ClipboardCheck,
};

export const EVIDENCE_ICON: Record<EvidenceKind, LucideIcon> = {
  cam: Camera,
  vid: Video,
  doc: FileText,
  num: Hash,
  kg: Scale,
  temp: Thermometer,
  tag: Tag,
  ok: Check,
  trough: Soup,
};

/** Evidence kinds as the field app names them. */
export const EVIDENCE_LABEL: Record<EvidenceKind, string> = {
  get cam() {
    return t`Ảnh`;
  },
  vid: 'Video',
  get doc() {
    return t`Giấy tờ`;
  },
  get num() {
    return t`Số đếm`;
  },
  get kg() {
    return t`Cân kg`;
  },
  get temp() {
    return t`Nhiệt độ`;
  },
  get tag() {
    return t`Thẻ tai`;
  },
  get ok() {
    return t`Xác nhận`;
  },
  get trough() {
    return t`Máng`;
  },
};

/** A feeding's trough as the worker saw it: Còn (feed left) or Hết (eaten up). */
export const troughLabel = (value: unknown) =>
  value === 'LEFT' ? t`Còn` : value === 'EMPTY' ? t`Hết` : String(value ?? '');

/** Three choices for the owner: no review, a review, or a review checked against the stock or the records. */
export const REVIEW_LABEL: Record<ReviewLevel, string> = {
  get auto() {
    return t`Không duyệt`;
  },
  get light() {
    return t`Có duyệt`;
  },
  get verify() {
    return t`Có đối soát`;
  },
  get strict() {
    return t`Có duyệt`;
  },
};

/** Work whose result is checked against the stock or the herd record: medicines given, cattle and feed taken in. */
const RECONCILED = new Set(['vacc', 'deworm', 'intake', 'stockin']);
/** Work that writes a cow out of the herd on acceptance: always reviewed. */
const ALWAYS_REVIEWED = new Set(['sell', 'cull']);

/** Given from a cow's case in Sổ bệnh only (culled there, treated by its protocol), never as new work. */
export const CASE_ONLY: ReadonlySet<string> = new Set(['cull', 'treat']);

/** The review choices of a task type; "Có duyệt" keeps a type's own strict level. */
export const reviewChoices = (type: string, own: ReviewLevel | undefined): ReviewLevel[] => {
  const reviewed: ReviewLevel = own === 'strict' ? 'strict' : 'light';
  if (ALWAYS_REVIEWED.has(type)) return [reviewed];
  return RECONCILED.has(type) ? ['auto', reviewed, 'verify'] : ['auto', reviewed];
};

/** A type's name and its group's colour, from the catalog. */
export const typeLook = (catalog: TaskCatalog | undefined, key: string) => {
  const type = catalog?.types.find((t) => t.key === key);
  const group = catalog?.groups.find((g) => g.key === type?.group);
  return { name: type?.name ?? key, color: group?.color ?? '#64748b', group: group?.name ?? '' };
};

/** 135 → "2 giờ 15", 45 → "45 phút". */
export const duration = (minutes: number) => {
  const h = Math.floor(minutes / 60);
  const m = minutes % 60;
  if (h === 0) return t`${m} phút`;
  return m === 0 ? t`${h} giờ` : t`${h} giờ ${m}`;
};

/** "06:00:00" → minutes since midnight. */
export const minutesOf = (time: string) => {
  const [h, m] = time.split(':');
  return Number(h) * 60 + Number(m);
};

/** Why the assignee said the work cannot be done ("Không làm được" in the field app). */
export const BLOCKED_LABEL: Record<string, string> = {
  get MISSING_SUPPLY() {
    return t`Thiếu vật tư`;
  },
  get NO_CATTLE() {
    return t`Không thấy bò`;
  },
  get EQUIPMENT() {
    return t`Thiết bị hỏng`;
  },
  get OTHER() {
    return t`Lý do khác`;
  },
};

/** "Chuồng B" from "Chuồng B - Bò tơ": the name a worker reads on the gate. */
export const barnShort = (name: string | null | undefined) => (name ?? '').split(' - ')[0].trim();

/**
 * One wording for every move, whoever hands it out (as the server words a case walk-back or a field request):
 * "Chuyển SC-26004 sang Chuồng B", and under it where from and why ("Từ Chuồng A · Phân đàn").
 */
export const moveTitle = (codes: string[], toBarn: string | null | undefined) => {
  const cows =
    codes.length <= 3 ? codes.join(', ') : `${codes.slice(0, 2).join(', ')} +${codes.length - 2}`;
  const barn = barnShort(toBarn);
  return t`Chuyển ${cows} sang ${barn}`;
};

export const moveFrom = (fromBarns: (string | null | undefined)[], why?: string | null) => {
  const where = [...new Set(fromBarns.map(barnShort).filter(Boolean))].join(', ');
  const reason = why?.trim() || null;
  if (!where) return reason;
  return reason ? t`Từ ${where} · ${reason}` : t`Từ ${where}`;
};
