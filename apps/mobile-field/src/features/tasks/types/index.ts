/** 8 canonical evidence / checklist actions defined across SmartCattle */
export type EvidenceKind = 'cam' | 'vid' | 'doc' | 'num' | 'kg' | 'temp' | 'tag' | 'ok' | 'trough';

export interface EvidenceAction {
  kind: EvidenceKind;
  label: string;
  iconName: string;
  optional?: boolean;
}

/** 6 macro task groups */
export type TaskGroupKey = 'life' | 'vet' | 'stock' | 'care' | 'measure' | 'site';

export interface TaskGroup {
  key: TaskGroupKey;
  name: string;
  color: string;
}

/** Task item structure matching the design artboard and backend work_tasks */
export interface DailyTaskItem {
  id: string;
  timeStr: string; // e.g. "10:00", "11:00", "13:30"
  timeMinutes: number; // e.g. 600, 660, 810
  title: string;
  description: string;
  groupKey: TaskGroupKey;
  taskTypeKey: string;
  /** The type's name in the shared taxonomy ("Cho ăn"); empty until it loads. */
  typeName: string;
  barnBadge?: string; // e.g. "A", "C"
  priority?: 'LOW' | 'NORMAL' | 'HIGH' | 'URGENT';
  isUrgent?: boolean;
  assignedBy?: string; // e.g. "Chủ trại giao"
  status: 'PLANNED' | 'IN_PROGRESS' | 'COMPLETED' | 'CANCELLED';
  progressPercent: number;
  progressNote?: string;
  evidenceActions: EvidenceAction[];
  /** Work taken up and still open: being done, or handed in and waiting for the owner. */
  state?: 'DOING' | 'WAITING';
}

/** One day of the week strip (no weather: there is no forecast source yet). */
export interface DayWeather {
  dayOfWeek: string; // "T2", "T3", ... "CN"
  dayNumber: string; // "05", "06", ...
  isSelected?: boolean;
  isPast?: boolean;
  /** A day before today whose own work is still open: its number glows red. */
  late?: boolean;
  date?: string; // "YYYY-MM-DD"
  fullDate?: Date;
}

/** Active in-progress task for the Hero card */
export interface ActiveShiftTask {
  id: string;
  title: string;
  targetInfo: string; // e.g. "Còn 9 con · Chuồng C"
  completedCount: number;
  totalCount: number;
  progressPercent: number;
  startTimeStr: string;
  endTimeStr: string;
  badgeText?: string;
  ratioText?: string;
  badgeColor?: string;
  isUrgent?: boolean;
}
