import { t } from '@lingui/core/macro';
import {
  ArrowRightLeft,
  BadgeDollarSign,
  Brush,
  Camera,
  Check,
  ClipboardCheck,
  ClipboardList,
  Droplets,
  FileText,
  FileWarning,
  Hash,
  PackagePlus,
  Pill,
  Scale,
  ScanLine,
  ShieldAlert,
  Sparkles,
  SprayCan,
  Stethoscope,
  Syringe,
  Tag,
  Thermometer,
  Truck,
  Video,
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
  dead: FileWarning,
  cull: FileWarning,
  vacc: Syringe,
  deworm: Pill,
  exam: Stethoscope,
  treat: Pill,
  iso: ShieldAlert,
  stockin: PackagePlus,
  stockcount: ClipboardList,
  feed: Wheat,
  water: Droplets,
  clean: Brush,
  groom: Sparkles,
  temp: Thermometer,
  weigh: Scale,
  skin: ScanLine,
  headcount: Hash,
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
};

export const REVIEW_LABEL: Record<ReviewLevel, string> = {
  get auto() {
    return t`Tự qua`;
  },
  get light() {
    return t`Duyệt nhanh`;
  },
  get verify() {
    return t`Đối soát`;
  },
  get strict() {
    return t`Bắt buộc duyệt`;
  },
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
