import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useEffect, useMemo, useRef, useState } from 'react';
import type { CaseSummary } from '@/api/tenant/healthCases';
import { useDecideHealthCase, useGiveCaseCull } from '@/hooks/queries/tenant/useHealthCases';
import {
  CalendarDays,
  Check,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  Lock,
  Minus,
  Plus,
  ScanLine,
  X,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { ApiError } from '@/api/http';
import type { Evidence, EvidenceKind, ReviewLevel } from '@/api/tenant/taskAcceptance';
import { menuItemClass, menuPanelClass } from '@/components/ui/classes';
import { Button } from '@/components/ui/Button';
import { PaperAttachButton, type PaperAttachValue } from '@/components/domain/PaperAttachButton';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';
import { useBarnHerd, useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import { useCareTemplates } from '@/hooks/queries/tenant/useCareTemplates';
import { useEarTags } from '@/hooks/queries/tenant/useEarTags';
import { useRunningLots } from '@/hooks/queries/tenant/useIntake';
import {
  useCreateDayTask,
  useGiveIntake,
  useRunningLotKeepers,
  useTaskTypes,
} from '@/hooks/queries/tenant/useTaskPlan';
import { useInventory } from '@/hooks/queries/tenant/useInventory';
import { useMedicationDays } from '@/hooks/queries/tenant/useMedications';
import { Select } from '@/components/ui/Select';
import { DAY_END, clashOf, clock, freeOf, linePct, windowOf, type Person } from '../dayModel';
import { DAY_PLAN_TYPES, PLAN_TYPES } from '@/modules/tenant/lots/careCalendar';
import {
  ClockInput,
  EvidenceList,
  IntakeMenuItem,
  Row,
  Stepper,
  StepsEditor,
  TimeAndMinutes,
  sheetField,
} from '@/modules/tenant/lots/components/PlanTaskSheet';
import { dayMonth } from '@/modules/tenant/lots/lotLabels';
import {
  CASE_ONLY,
  REVIEW_LABEL,
  TYPE_ICON,
  duration,
  moveFrom,
  moveTitle,
  reviewChoices,
  typeLook,
} from '../taskLabels';
import { PersonMark } from './TeamFreePanel';
import { barnTaken, freeLotBarns, lotBarnsOf, moveTargetsOf } from '../intakeBarns';
import { barnPlan } from '@/modules/tenant/barns/selfIntake/rows';
import { Tooltip } from '@/components/ui/Tooltip';
import { SaleMenuItem } from './SaleMenuItem';
import { SegmentedTabs } from '@/components/ui/SegmentedTabs';
import { EarTagIcon } from '@/components/domain/EarTagIcon';
import { useAuth } from '@/hooks/useAuth';
import { useFarmSession } from '@/hooks/useFarmSession';
import { clearDraft, readDraft, writeDraft } from '@/utils/drafts';

/** Kinds a step of site or stock work may ask for (video is shown, not open yet). */
const STEP_KINDS: EvidenceKind[] = ['cam', 'doc', 'kg', 'temp', 'num', 'tag', 'ok'];
/** Work done to named cows: the sheet lists them (with their barn and keepers) and hands them to the task. */
const COW_TYPES = new Set(['move', 'sell', 'vacc', 'deworm', 'exam', 'readings', 'herdcheck']);
/** Work done cow by cow with each cow's own readings: given for one cow, some, or a whole barn's (its lot's). */
const BY_COW = new Set(['readings', 'herdcheck']);
/** Work that gives the cows a drug: it names the drug and its cows, so each cow's withdrawal is known when it is sold. */
const MEDICINE_TYPES = new Set(['vacc', 'deworm']);
const LEVEL_TONE: Record<ReviewLevel, string> = {
  auto: '#8e8e93',
  light: '#0f766e',
  verify: '#b45309',
  strict: '#be123c',
};
// Rows as on the lot's sheet (PlanTaskSheet): the label left, its control right; a list sits in a ringed box.
const group = 'flex flex-col gap-3.5';
const rowGrid = 'grid grid-cols-[112px_1fr] items-center gap-4';
const rowLabel = 'text-[14px] text-ink-muted';
const box = `${sheetField} flex w-full min-w-0 items-center gap-1.5 px-3 text-[15px]`;
const listBox =
  'flex flex-col divide-y divide-line rounded-lg shadow-[inset_0_0_0_1px_var(--color-line-strong)]';
const summaryReset = 'cursor-pointer list-none [&::-webkit-details-marker]:hidden';
const STEP = 15;
const local = (date: string, minute: number) => `${date}T${clock(minute)}:00`;

/** "15", "15:30", "15h", "15h30", "1530", "930" → minutes since midnight; null when it is not a clock time. */
const parseClock = (text: string): number | null => {
  const s = text.trim().toLowerCase().replace(/\s+/g, '');
  const m = s.match(/^(\d{1,2})(?:[:h.](\d{1,2})?)?$/) ?? s.match(/^(\d{1,2})(\d{2})$/);
  if (!m) return null;
  const h = Number(m[1]);
  const min = Number(m[2] ?? 0);
  return h < 24 && min < 60 ? h * 60 + min : null;
};

const LAST = 23 * 60 + 59;

const errorText = (e: unknown, move = false) => {
  if (!(e instanceof ApiError)) return t`Không giao được. Kiểm tra kết nối rồi thử lại.`;
  if (e.code === 'BARN_HELD_BY_OTHER_LOT')
    return t`Chuồng đến đang có lô khác. Chọn chuồng của lô này hoặc chuồng trống.`;
  if (move && e.status === 409)
    return t`Chuồng đến vừa hết chỗ hoặc đang chờ nhập bò. Chọn lại chuồng.`;
  if (e.code === 'WORK_TASK_TIME_CONFLICT')
    return t`Người này đã có việc trùng giờ. Đổi giờ hoặc người.`;
  if (e.code === 'WORK_TASK_TIME_UNVERIFIED')
    return t`Lịch của người này chưa rõ giờ. Chọn người khác.`;
  if (e.status === 403) return t`Chỉ chủ trại được giao việc.`;
  if (e.status === 400) return t`Kiểm tra lại giờ: không bắt đầu trong quá khứ, không quá 24 giờ.`;
  return t`Không giao được. Thử lại sau.`;
};

/** What "Việc mới" keeps between openings (utils/drafts): every choice and text, for the day it plans. */
interface TaskDraft {
  date: string;
  type: string;
  cows: string[];
  toBarnId: string;
  breed: string;
  methodId: string;
  count: number;
  tagPick: string[] | null;
  tagMode: 'STOCK' | 'OWN';
  ownText: string;
  restFromStock: boolean;
  intakeBarn: string;
  age: string;
  source: string;
  price: string;
  level: ReviewLevel | null;
  evidence: Evidence[] | null;
  title: string;
  note: string;
  barnId: string;
  who: string;
  start: number;
  end: number;
  due: number | null;
  /** Tiêm phòng / Tẩy giun: the drug and the dose a cow (in the drug's unit). */
  medicineId: string;
  dose: number;
}
const DRAFT_FORM = 'task-new';
const DRAFT_VERSION = 1;
/** A kept draft of this shape: anything else (an older or broken one) is dropped. */
const isTaskDraft = (f: unknown): f is TaskDraft => {
  const d = f as Partial<TaskDraft> | null;
  const text = (v: unknown) => typeof v === 'string';
  const list = (v: unknown) => Array.isArray(v) && v.every(text);
  return (
    !!d &&
    [
      d.date,
      d.type,
      d.toBarnId,
      d.breed,
      d.methodId,
      d.ownText,
      d.intakeBarn,
      d.age,
      d.source,
      d.price,
      d.title,
      d.note,
      d.barnId,
      d.who,
      d.medicineId,
    ].every(text) &&
    list(d.cows) &&
    (d.tagPick === null || list(d.tagPick)) &&
    (d.tagMode === 'STOCK' || d.tagMode === 'OWN') &&
    typeof d.restFromStock === 'boolean' &&
    [d.count, d.start, d.end, d.dose].every((v) => Number.isInteger(v)) &&
    (d.due === null || Number.isInteger(d.due)) &&
    (d.level === null || text(d.level)) &&
    (d.evidence === null || Array.isArray(d.evidence))
  );
};
const dayKey = (d: Date) =>
  `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;

/**
 * "Việc mới" (design TaskNew): one task of the day for one worker. Opened for a cow, the cow comes first (more can be
 * added), with the barn it stands in and who looks after that barn; a move also names the barn the cows go to. Its type from the shared taxonomy (with its group),
 * the review level, the place, what to turn in when done, its name and note, start and end in 15-minute steps with
 * the length between, the deadline, and the person's day as a line with the new task on it; the button says who,
 * when and by when. The task is made with its evidence list, so the field app asks for exactly that.
 */
export const NewTaskSheet: React.FC<{
  date: string;
  nowMin: number | null;
  people: Person[];
  workerId?: string;
  /** Start minute, e.g. the free time it was opened from. */
  start?: number;
  /** The cows it is opened for, the picked one first. */
  cattleIds?: string[];
  /** The type it opens as (back from the lot's day sheet). */
  type?: string;
  /** A move's target barn, already picked (the lot card's "Chuyển bò"). */
  toBarnId?: string;
  /** A lot's care picked as the type: written into the lot's plan instead (DayPlanSheet). */
  onLotWork?: (type: string) => void;
  /**
   * Tiêu huỷ from a case of Sổ bệnh (opened with type "cull" and the case's cow): the same sheet, with what the server
   * sets for a culling locked (type, cow, name, 60 minutes, deadline). Saving closes the case as culled for the
   * reason picked (none: closed already) and hands the culling out.
   */
  cull?: { item: CaseSummary; reason: string | null; onDone?: (now: CaseSummary) => void };
  onClose: () => void;
  onDone?: (text: string) => void;
}> = ({
  date,
  nowMin,
  people,
  workerId,
  start: startAt,
  cattleIds,
  type: type0,
  toBarnId: toBarn0,
  onLotWork,
  cull,
  onClose,
  onDone,
}) => {
  const { t } = useLingui();
  const catalog = useTaskTypes().data;
  const overview = useBarnOverview().data;
  const barns = overview?.barns ?? [];
  const herd = useBarnHerd().data?.cattle;
  // Who keeps each running lot (one worker, one lot): a cow's keepers are its lot's, wherever it stands.
  const keeping = useRunningLotKeepers().data;
  const create = useCreateDayTask();
  const give = useGiveIntake();
  const decide = useDecideHealthCase();
  const giveCull = useGiveCaseCull();
  // A retry after the case closed but the hand-out failed only hands out.
  const [decided, setDecided] = useState(cull?.reason == null);
  const freeTags = useEarTags('FREE').data?.items;
  const allTags = useEarTags().data?.items;
  const methods = useCareTemplates('LOT').data;
  const lots = useRunningLots().data;
  const { ref: refType, close: closeType, onToggle: toggleType } = useDetailsDismiss();
  const { ref: refLevel, close: closeLevel, onToggle: toggleLevel } = useDetailsDismiss();
  const { ref: refArea, close: closeArea, onToggle: toggleArea } = useDetailsDismiss();
  const { ref: refWho, close: closeWho, onToggle: toggleWho } = useDetailsDismiss();
  const { ref: refCow, onToggle: toggleCow } = useDetailsDismiss();
  const { ref: refTo, close: closeTo, onToggle: toggleTo } = useDetailsDismiss();
  const { ref: refBreed, close: closeBreed, onToggle: toggleBreed } = useDetailsDismiss();
  const { ref: refMethod, close: closeMethod, onToggle: toggleMethod } = useDetailsDismiss();
  const { ref: refPen, close: closePen, onToggle: togglePen } = useDetailsDismiss();
  const { ref: refMorePen, close: closeMorePen, onToggle: toggleMorePen } = useDetailsDismiss();
  const { ref: refTags, onToggle: toggleTags } = useDetailsDismiss();

  // Today's work starts from now on, never at a minute already gone; initial suggestion rounds to the next 15-min notch.
  const earliest = nowMin != null ? Math.min(nowMin, LAST - 1) : 0;
  const first = Math.min(
    LAST - 1,
    Math.max(
      earliest,
      startAt != null
        ? Math.ceil(startAt / STEP) * STEP
        : Math.ceil(Math.max(nowMin ?? 7 * 60, 6 * 60) / STEP) * STEP,
    ),
  );

  // Opened from "Giao việc mới" the sheet goes on from its draft; opened for a cow, a person or a free time it starts
  // from that and leaves the draft alone.
  const userId = useAuth().user?.id ?? '';
  const farmId = useFarmSession().currentFarmId ?? '';
  const drafting =
    !cattleIds?.length && workerId == null && startAt == null && !!userId && !!farmId;
  const [saved] = useState(() => {
    if (!drafting) return null;
    const found = readDraft<unknown>(DRAFT_FORM, DRAFT_VERSION, userId, farmId);
    if (!found) return null;
    // A day gone is not planned any more; another day's draft waits for that day.
    if (!isTaskDraft(found.fields) || found.fields.date < dayKey(new Date())) {
      clearDraft(DRAFT_FORM, userId, farmId);
      return null;
    }
    return found.fields.date === date ? { fields: found.fields, savedAt: found.savedAt } : null;
  });
  const s0 = saved?.fields;
  // A start already gone falls back to the next free quarter hour, like a fresh sheet.
  const timeGone = !!s0 && s0.start < earliest;
  const [type, setType] = useState(type0 ?? s0?.type ?? (cattleIds?.length ? 'readings' : 'other'));
  const [cows, setCows] = useState<string[]>(s0?.cows ?? cattleIds ?? []);
  const [cowQuery, setCowQuery] = useState('');
  const [toBarnId, setToBarnId] = useState(s0?.toBarnId ?? toBarn0 ?? '');
  // Nhập bò: the breed and its method, how many cows (the stock's first free tags, or the ones picked), the barn.
  const [breed, setBreed] = useState(s0?.breed ?? '');
  const [methodId, setMethodId] = useState(s0?.methodId ?? '');
  const [count, setCount] = useState(s0?.count ?? 10);
  const [tagPick, setTagPick] = useState<string[] | null>(s0?.tagPick ?? null);
  // Where the cows' ear tags come from: free tags of the stock, or the tags they arrive with (the numbers known now
  // typed in; the rest read off the cows on arrival, or given free tags of the stock).
  const [tagMode, setTagMode] = useState<'STOCK' | 'OWN'>(s0?.tagMode ?? 'STOCK');
  const [ownText, setOwnText] = useState(s0?.ownText ?? '');
  const [restFromStock, setRestFromStock] = useState(s0?.restFromStock ?? false);
  const [intakeBarn, setIntakeBarn] = useState(s0?.intakeBarn ?? '');
  // A small barn: more empty barns for the same intake (one lot), filled after the first in this order.
  const [moreBarns, setMoreBarns] = useState<string[]>([]);
  const [newBarn, setNewBarn] = useState<{ name: string; capacity: string } | null>(null);
  const [papers, setPapers] = useState<PaperAttachValue>({ draftId: null, files: [] });
  const [age, setAge] = useState(s0?.age ?? '');
  const [source, setSource] = useState(s0?.source ?? '');
  const [price, setPrice] = useState(s0?.price ?? '');
  const [level, setLevel] = useState<ReviewLevel | null>(s0?.level ?? null);
  const [evidence, setEvidence] = useState<Evidence[] | null>(s0?.evidence ?? null);
  const [title, setTitle] = useState(s0?.title ?? '');
  const [note, setNote] = useState(s0?.note ?? '');
  const [barnId, setBarnId] = useState(s0?.barnId ?? '');
  const [who, setWho] = useState(s0?.who ?? workerId ?? '');
  const [start, setStart] = useState(s0 && !timeGone ? s0.start : Math.min(first, 23 * 60));
  const [endPicked, setEnd] = useState(
    s0 && !timeGone ? s0.end : Math.min(first + 60, 23 * 60 + 45),
  );
  // A case's culling takes 60 minutes from its start and is due at its end, as the server plans it.
  const end = cull ? start + 60 : endPicked;
  const [due, setDue] = useState<number | null>(s0 && !timeGone ? s0.due : null);
  const [medicineId, setMedicineId] = useState(s0?.medicineId ?? '');
  const [dose, setDose] = useState(s0?.dose ?? 1);
  const stockItems = useInventory().data ?? [];
  const medicines = stockItems.filter((i) => i.kind === 'MEDICATION');
  // Nhập kho: what is bought, how much and at what price. The worker counts blind (the order is the owner's).
  // One delivery, several items: a line each (counted on its own step by the worker).
  const [stockLines, setStockLines] = useState([{ itemId: '', qty: '', price: '' }]);
  const stockOf = (id: string) => stockItems.find((i) => i.itemId === id);
  const setLine = (n: number, patch: Partial<{ itemId: string; qty: string; price: string }>) =>
    setStockLines((all) => all.map((l, i) => (i === n ? { ...l, ...patch } : l)));
  const lineQty = (q: string) => Number(q.replace(',', '.'));
  const medDays = useMedicationDays();

  // The draft: saved a moment after each change and when the sheet closes, cleared once the task is given or when the
  // owner drops it; a sheet left as it opened keeps nothing.
  const fields: TaskDraft = {
    date,
    type,
    cows,
    toBarnId,
    breed,
    methodId,
    count,
    tagPick,
    tagMode,
    ownText,
    restFromStock,
    intakeBarn,
    age,
    source,
    price,
    level,
    evidence,
    title,
    note,
    barnId,
    who,
    start,
    end,
    due,
    medicineId,
    dose,
  };
  const [blank] = useState<TaskDraft>(() => ({
    date,
    type: cattleIds?.length ? 'readings' : 'other',
    cows: cattleIds ?? [],
    toBarnId: '',
    breed: '',
    methodId: '',
    count: 10,
    tagPick: null,
    tagMode: 'STOCK',
    ownText: '',
    restFromStock: false,
    intakeBarn: '',
    age: '',
    source: '',
    price: '',
    level: null,
    evidence: null,
    title: '',
    note: '',
    barnId: '',
    who: workerId ?? '',
    start: Math.min(first, 23 * 60),
    end: Math.min(first + 60, 23 * 60 + 45),
    due: null,
    medicineId: '',
    dose: 1,
  }));
  const json = JSON.stringify(fields);
  const sent = useRef(false);
  const dirty = json !== JSON.stringify(blank);
  const latest = useRef({ json, dirty });
  useEffect(() => {
    latest.current = { json, dirty };
  }, [json, dirty]);
  useEffect(() => {
    if (!drafting) return;
    const keep = () => {
      if (sent.current) return;
      if (latest.current.dirty)
        writeDraft(DRAFT_FORM, DRAFT_VERSION, userId, farmId, JSON.parse(latest.current.json));
      else clearDraft(DRAFT_FORM, userId, farmId);
    };
    const timer = window.setTimeout(keep, 400);
    return () => window.clearTimeout(timer);
  }, [json, drafting, userId, farmId]);
  useEffect(
    () => () => {
      if (!drafting || sent.current) return;
      if (latest.current.dirty)
        writeDraft(DRAFT_FORM, DRAFT_VERSION, userId, farmId, JSON.parse(latest.current.json));
      else clearDraft(DRAFT_FORM, userId, farmId);
    },
    [drafting, userId, farmId],
  );
  const given = () => {
    sent.current = true;
    if (drafting) clearDraft(DRAFT_FORM, userId, farmId);
  };

  // A draft is checked against the farm as it is now, each part once its data is in: what is gone is dropped and said.
  const [resumed, setResumed] = useState(!!saved);
  const [notices, setNotices] = useState<string[]>(() =>
    timeGone ? [t`Giờ trong nháp đã qua, đã đặt lại giờ.`] : [],
  );
  const checked = useRef(new Set<string>());
  useEffect(() => {
    if (!s0) return;
    const once = (part: string, ready: boolean, fix: () => string | null) => {
      if (!ready || checked.current.has(part)) return;
      checked.current.add(part);
      const said = fix();
      if (said) setNotices((list) => [...list, said]);
    };
    once('tags', !!freeTags, () => {
      if (!s0.tagPick) return null;
      const open = new Set((freeTags ?? []).map((x) => x.code));
      if (s0.tagPick.every((c) => open.has(c))) return null;
      setTagPick(null);
      return t`Có thẻ trong nháp không còn trống, đã chọn lại thẻ.`;
    });
    once('who', people.length > 0, () => {
      if (!s0.who || people.some((p) => p.id === s0.who)) return null;
      setWho('');
      return t`Người làm trong nháp không còn trong trại, chọn lại người làm.`;
    });
    once('barns', !!overview, () => {
      const ids = new Set((overview?.barns ?? []).map((b) => b.id));
      const gone = (id: string) => id !== '' && !ids.has(id);
      if (!gone(s0.intakeBarn) && !gone(s0.barnId) && !gone(s0.toBarnId)) return null;
      if (gone(s0.intakeBarn)) setIntakeBarn('');
      setMoreBarns([]);
      if (gone(s0.barnId)) setBarnId('');
      if (gone(s0.toBarnId)) setToBarnId('');
      return t`Có chuồng trong nháp không còn, chọn lại chuồng.`;
    });
    once('cows', !!herd, () => {
      const ids = new Set((herd ?? []).map((c) => c.id));
      const keep = s0.cows.filter((id) => ids.has(id));
      if (keep.length === s0.cows.length) return null;
      setCows(keep);
      return t`Có bò trong nháp không còn trong đàn, đã bỏ ra.`;
    });
    once('method', !!methods, () => {
      if (!s0.methodId || (methods ?? []).some((m) => m.id === s0.methodId)) return null;
      setMethodId('');
      return t`Phương pháp nuôi trong nháp không còn, chọn lại.`;
    });
  }, [s0, freeTags, people, overview, herd, methods, t]);
  const drop = () => {
    clearDraft(DRAFT_FORM, userId, farmId);
    setMedicineId('');
    setDose(blank.dose);
    setType(blank.type);
    setCows(blank.cows);
    setToBarnId('');
    setBreed('');
    setMethodId('');
    setCount(blank.count);
    setTagPick(null);
    setTagMode('STOCK');
    setOwnText('');
    setRestFromStock(false);
    setIntakeBarn('');
    setMoreBarns([]);
    setAge('');
    setSource('');
    setPrice('');
    setLevel(null);
    setEvidence(null);
    setTitle('');
    setNote('');
    setBarnId('');
    setWho(blank.who);
    setStart(blank.start);
    setEnd(blank.end);
    setDue(null);
    setResumed(false);
    setNotices([]);
  };
  const savedAt = saved ? new Date(saved.savedAt) : null;
  const savedToday = !!savedAt && dayKey(savedAt) === dayKey(new Date());
  const savedClock = savedAt ? clock(savedAt.getHours() * 60 + savedAt.getMinutes()) : '';
  const savedDay = savedAt ? `${savedAt.getDate()}/${savedAt.getMonth() + 1}` : '';

  const look = typeLook(catalog, type);
  const TypeIcon = TYPE_ICON[type] ?? TYPE_ICON.other;
  const def = catalog?.types.find((t) => t.key === type);
  const review = level ?? def?.reviewLevel ?? 'auto';
  const isIntake = type === 'intake';
  // An intake is checked against its order: always reconciled.
  const choices = isIntake ? (['verify'] as ReviewLevel[]) : reviewChoices(type, def?.reviewLevel);
  const items = evidence ?? def?.evidence ?? [];
  const person = people.find((p) => p.id === who);
  const deadline = cull ? end : Math.max(due ?? DAY_END, end);
  const clash = person ? clashOf(person, start, end) : undefined;
  const win = windowOf(nowMin);
  const barn = barns.find((b) => b.id === barnId);

  const forCows = COW_TYPES.has(type) || !!cull;
  const isMove = type === 'move';
  const cattleById = useMemo(() => new Map((herd ?? []).map((c) => [c.id, c])), [herd]);
  const picked = forCows
    ? cows.flatMap((id) => {
        const c = cattleById.get(id);
        return c ? [c] : [];
      })
    : [];
  const barnName = (id: string | null | undefined) => barns.find((b) => b.id === id)?.name;
  const fromIds = [...new Set(picked.map((c) => c.barnId).filter((id): id is string => !!id))];
  const fromNames = fromIds.map((id) => barnName(id) ?? '—');
  const toBarn = barns.find((b) => b.id === toBarnId);
  const keepersOf = (lot: string | null | undefined) =>
    lot
      ? people.filter((p) =>
          keeping?.some((k) => k.productionBatchId === lot && k.membershipId === p.id),
        )
      : [];
  const pickedLots = new Set(picked.map((c) => c.productionBatchId).filter(Boolean));
  // A move takes cows of one lot, to a barn of that lot or an empty one (1 chuồng = 1 lô).
  const moveLots = [...pickedLots] as string[];
  const mixedLots = isMove && moveLots.length > 1;
  const moveTargets = isMove && !mixedLots ? moveTargetsOf(barns, lots, moveLots[0], fromIds) : [];
  const isKeeper = (p: Person) =>
    !!keeping?.some((k) => k.membershipId === p.id && pickedLots.has(k.productionBatchId));
  const ordered = [...people].sort((a, b) => Number(isKeeper(b)) - Number(isKeeper(a)));
  const findable = useMemo(() => {
    const q = cowQuery.trim().toLocaleLowerCase('vi');
    return (herd ?? [])
      .filter((c) => !cows.includes(c.id) && (!q || c.code.toLocaleLowerCase('vi').includes(q)))
      .slice(0, 40);
  }, [herd, cows, cowQuery]);
  const codes = picked.map((c) => c.code);
  const name =
    title.trim() ||
    (isMove && toBarn
      ? moveTitle(codes, toBarn.name)
      : codes.length
        ? `${look.name} · ${codes[0]}${codes.length > 1 ? ` +${codes.length - 1}` : ''}`
        : look.name);
  const place = picked.length ? fromNames.join(', ') : barn?.name;

  // The type menu is the lot calendar's (PlanTaskSheet): its 13 types by what they are done to; a lot's daily care
  // goes into that lot's plan for this day (DayPlanSheet), the rest to one person here. Nhập bò opens from Lô nuôi.
  const SUBJECT: Record<string, string> = { cow: t`Bò`, site: t`Cơ sở vật chất`, stock: t`Kho` };
  // Nhập bò (Việc hôm nay only): first of Bò, open while a barn stands empty.
  const intakeHere = !!onLotWork && !cattleIds?.length;
  const freeBarns = freeLotBarns(barns, lots).length;
  // Kho: goods received as work (counted, photographed, booked once accepted); not part of a lot's plan.
  const sections = (['cow', 'site', 'stock'] as const)
    .map((s) => ({
      key: s,
      name: SUBJECT[s],
      types: (s === 'stock' ? ['stockin'] : PLAN_TYPES).filter(
        (k) => !CASE_ONLY.has(k) && catalog?.types.find((x) => x.key === k)?.subject === s,
      ) as string[],
    }))
    .filter((g) => g.types.length > 0);

  const pickType = (k: string) => {
    if (onLotWork && !cattleIds?.length && DAY_PLAN_TYPES.has(k)) {
      onLotWork(k);
      return;
    }
    setType(k);
    setLevel(null);
    setEvidence(null);
  };
  const moveReady =
    !isMove || (picked.length > 0 && !mixedLots && moveTargets.some((x) => x.barn.id === toBarnId));
  // A check of cows names at least one.
  const isMedicine = MEDICINE_TYPES.has(type);
  const isStockIn = type === 'stockin';
  const stockReady =
    !isStockIn ||
    (stockLines.every((l) => !!stockOf(l.itemId) && lineQty(l.qty) > 0 && l.price !== '') &&
      new Set(stockLines.map((l) => l.itemId)).size === stockLines.length);
  // The worker's steps: a blind count per line, then the receipt and the goods.
  const stockSteps: Evidence[] = [
    ...stockLines.map((l) => ({
      kind: 'num' as EvidenceKind,
      // The unit in the label: the worker counts bags, bottles… without seeing the order.
      label: stockOf(l.itemId)
        ? t`Số lượng nhận (${{ unit: stockOf(l.itemId)!.unit }}) · ${{ itemName: stockOf(l.itemId)!.name }}`
        : t`Số lượng nhận`,
      optional: false,
    })),
    { kind: 'cam' as EvidenceKind, label: t`Ảnh biên nhận, hoá đơn`, optional: false },
    { kind: 'cam' as EvidenceKind, label: t`Ảnh hàng nhận`, optional: false },
  ];
  const medicine = medicines.find((m) => m.itemId === medicineId);
  // A drug given names its cows (else no cow would get a dose to check at the sale) and the drug itself.
  const cowsReady = !(BY_COW.has(type) || isMedicine) || picked.length > 0;
  const medicineReady = !isMedicine || !!medicine;
  const doseText = isMedicine && medicine && dose > 0 ? `${dose} ${medicine.unit}/con` : '';
  // Cả chuồng: the barns (one lot each) with cows not picked yet, to take all of them at once.
  const wholeBarns =
    BY_COW.has(type) || isMedicine
      ? barns.flatMap((b) => {
          const rest = (herd ?? []).filter((c) => c.barnId === b.id && !cows.includes(c.id));
          return rest.length ? [{ id: b.id, name: b.name, ids: rest.map((c) => c.id) }] : [];
        })
      : [];
  const free = freeTags ?? [];
  const chosenTags = tagPick ?? free.slice(0, count).map((tag) => tag.code);
  const breeds = useMemo(
    () =>
      [
        ...new Set(
          [
            ...(herd ?? []).map((c) => c.breed),
            ...(methods ?? []).map((m) => m.breed ?? ''),
          ].filter(Boolean),
        ),
      ].sort(),
    [herd, methods],
  );
  const wanted = breed.trim().toLocaleLowerCase('vi');
  const methodsForBreed = [...(methods ?? [])].sort(
    (a, b) =>
      Number((b.breed ?? '').toLocaleLowerCase('vi') === wanted) -
      Number((a.breed ?? '').toLocaleLowerCase('vi') === wanted),
  );
  // The barns a new lot can go into (no isolation barn): only an empty one (1 chuồng = 1 lô, the server refuses others).
  // Barns with a lot and those without room are listed, closed.
  // Tags cows arrive with: one number once, letters, digits and dashes, new to the farm (its stock and herd).
  const ownList = ownText
    .split(/[\s,;]+/)
    .map((c) => c.trim().toUpperCase())
    .filter(Boolean);
  const knownCodes = new Set([
    ...(allTags ?? []).map((x) => x.code),
    ...(herd ?? []).map((c) => c.code),
  ]);
  const ownBad = ownList.filter((c) => c.length > 80 || !/^[A-Z0-9][A-Z0-9-]*$/.test(c));
  const ownTwice = ownList.filter((c, i) => ownList.indexOf(c) !== i);
  const ownKnown = ownList.filter((c) => knownCodes.has(c));
  const ownRest = Math.max(0, count - ownList.length);
  const ownProblem =
    tagMode !== 'OWN'
      ? null
      : ownBad.length > 0
        ? t`Số thẻ chỉ gồm chữ, số, gạch ngang: ${{ invalidTags: ownBad.slice(0, 3).join(', ') }}`
        : ownTwice.length > 0
          ? t`Số thẻ ghi hai lần: ${{ duplicateTags: [...new Set(ownTwice)].slice(0, 3).join(', ') }}`
          : ownKnown.length > 0
            ? t`Trại đã có số này: ${{ knownTags: ownKnown.slice(0, 3).join(', ') }}`
            : ownList.length > count
              ? t`Nhiều số thẻ hơn số con (${{ tagCount: ownList.length }}/${count}).`
              : restFromStock && ownRest > (freeTags ?? []).length
                ? t`Kho chỉ còn ${{ availableTags: (freeTags ?? []).length }} thẻ trống cho ${ownRest} con.`
                : null;
  const stockCodes =
    tagMode === 'STOCK'
      ? chosenTags
      : restFromStock
        ? (freeTags ?? []).slice(0, ownRest).map((x) => x.code)
        : [];
  const head = tagMode === 'STOCK' ? chosenTags.length : count;
  const need = head;
  const roomOf = (b: { capacity: number; occupancy: number }) =>
    Math.max(0, b.capacity - b.occupancy);
  const lotBarns = lotBarnsOf(barns);
  const taken = (b: (typeof barns)[number]) => barnTaken(b, lots);
  // Every empty barn can start the intake: a small one takes more empty barns after it (a barn holds one lot).
  const penGroups = [
    {
      key: 'empty',
      title: t`Chuồng trống`,
      rows: lotBarns.filter((b) => !taken(b) && roomOf(b) > 0),
    },
    { key: 'lot', title: t`Đang có lô`, rows: lotBarns.filter(taken) },
  ].filter((g) => g.rows.length > 0);
  const pen = lotBarns.find((b) => b.id === intakeBarn);
  const newBarnCap = newBarn ? Number(newBarn.capacity) : 0;
  const newBarnValid =
    newBarn != null &&
    newBarn.name.trim() !== '' &&
    Number.isInteger(newBarnCap) &&
    newBarnCap >= 1 &&
    newBarnCap <= 1000;
  const parsedNewBarn =
    newBarn != null
      ? {
          name: newBarn.name.trim(),
          capacity:
            Number.isInteger(newBarnCap) && newBarnCap >= 1 && newBarnCap <= 1000 ? newBarnCap : 0,
        }
      : null;
  // The barns the cows fill in turn (existing empty barns, then optional new barn); unused barns drop off.
  const penPlan = (() => {
    const rooms = (pen ? [pen.id, ...moreBarns] : []).flatMap((id) => {
      const b = lotBarns.find((x) => x.id === id);
      return b && !taken(b)
        ? [{ id: b.id, name: b.name, free: roomOf(b), capacity: b.capacity }]
        : [];
    });
    const byId = new Map(rooms.map((r) => [r.id, r]));
    const planned = barnPlan(need, rooms, parsedNewBarn);
    return {
      rows: planned.rows.map((r) => ({
        id: r.id,
        name: r.name,
        cows: r.cows,
        capacity: r.id === 'new' ? (parsedNewBarn?.capacity ?? 1) : (byId.get(r.id)?.capacity ?? 1),
      })),
      short: planned.short,
    };
  })();
  const spareBarns = lotBarns.filter(
    (b) => !taken(b) && roomOf(b) > 0 && b.id !== intakeBarn && !moreBarns.includes(b.id),
  );
  const newLotName = `${breed.trim() || t`Lô`} · ${date.slice(8, 10)}/${date.slice(5, 7)}`;
  const ageMonths = age === '' ? null : Number(age);
  const ageOk = ageMonths != null && ageMonths >= 0 && ageMonths <= 240;
  const consecutive =
    chosenTags.length > 0 &&
    free.findIndex((x) => x.code === chosenTags[0]) >= 0 &&
    chosenTags.every(
      (c, i) => free[free.findIndex((x) => x.code === chosenTags[0]) + i]?.code === c,
    );
  const tagsLeft = free.length - chosenTags.length;
  const fromAt = Math.max(
    0,
    free.findIndex((x) => x.code === chosenTags[0]),
  );
  const takeFrom = (i: number) => {
    const at = Math.min(Math.max(0, i), Math.max(0, free.length - need));
    setTagPick(free.slice(at, at + Math.max(1, need)).map((x) => x.code));
  };
  const intakeReady =
    !isIntake ||
    (breed.trim() !== '' &&
      head > 0 &&
      price !== '' &&
      ownProblem == null &&
      ageOk &&
      !!pen &&
      !taken(pen) &&
      (newBarn == null || newBarnValid) &&
      penPlan.short === 0);
  const uploadingPapers = isIntake && papers.files.some((f) => f.status === 'uploading');
  const busy =
    create.isPending || give.isPending || decide.isPending || giveCull.isPending || uploadingPapers;
  const canSave =
    !!who &&
    end > start &&
    start >= earliest &&
    moveReady &&
    cowsReady &&
    medicineReady &&
    intakeReady &&
    stockReady &&
    !busy;
  const submit = async () => {
    if (!canSave) return;
    if (cull) {
      try {
        if (!decided) {
          await decide.mutateAsync({
            id: cull.item.id,
            body: {
              action: 'CULL',
              note: cull.reason,
              diagnosis: null,
              expectedVersion: cull.item.version,
            },
          });
          setDecided(true);
        }
        const detail = await giveCull.mutateAsync({
          id: cull.item.id,
          body: { at: local(date, start), membershipId: who },
        });
        cull.onDone?.(detail.summary);
        onDone?.(
          t`Đã giao tiêu huỷ ${{ cattleCode: cull.item.cattleCode }} cho ${{ person: person?.short ?? '' }} lúc ${{ startTime: clock(start) }}.`,
        );
        document.querySelector<HTMLDialogElement>('dialog[open]')?.close();
      } catch {
        // Shown above the button from decide.error / giveCull.error.
      }
      return;
    }
    if (isIntake) {
      try {
        const readyIds = papers.files
          .filter((f) => f.status === 'ready' && f.attachmentId != null)
          .map((f) => f.attachmentId as string);
        const hasPapers = readyIds.length > 0 && papers.draftId != null;
        await give.mutateAsync({
          breed: breed.trim(),
          careTemplateId: methodId || null,
          ageMonths: ageMonths ?? 0,
          earTagCodes: stockCodes,
          ownTagCodes: tagMode === 'OWN' ? ownList : [],
          ownTagsUnknown: tagMode === 'OWN' && !restFromStock ? ownRest : 0,
          barnId: intakeBarn,
          moreBarnIds: penPlan.rows
            .slice(1)
            .filter((r) => r.id !== 'new')
            .map((r) => r.id),
          newBarn:
            penPlan.rows.some((r) => r.id === 'new') && parsedNewBarn && newBarnValid
              ? { name: parsedNewBarn.name, capacity: parsedNewBarn.capacity }
              : null,
          source: source.trim() || null,
          pricePerHead: Number(price),
          scheduledAt: local(date, start),
          busyUntil: local(date, end),
          dueAt: local(date, deadline),
          assignedMembershipId: who,
          note: note.trim() || null,
          documentDraftId: hasPapers ? papers.draftId : null,
          documents: hasPapers
            ? [{ name: t`Giấy mua bò`, kind: 'INVOICE', attachmentIds: readyIds }]
            : undefined,
        });
        given();
        const n = head;
        onDone?.(
          t`Đã giao nhập ${n} bò cho ${{ person: person?.short ?? '' }} lúc ${{ startTime: clock(start) }}.`,
        );
        document.querySelector<HTMLDialogElement>('dialog[open]')?.close();
      } catch {
        // Shown above the button from give.error.
      }
      return;
    }
    try {
      await create.mutateAsync({
        task: {
          title: name,
          description: isMove
            ? moveFrom(fromNames, note)
            : [
                place,
                codes.join(', '),
                medicine ? medicine.name : '',
                isStockIn ? stockLines.map((l) => stockOf(l.itemId)?.name ?? '').join(', ') : '',
                doseText,
                note.trim(),
              ]
                .filter(Boolean)
                .join(' · ') || null,
          scheduledAt: local(date, start),
          busyUntil: local(date, end),
          dueAt: local(date, deadline),
          priority: 'NORMAL',
          assignedMembershipId: who,
        },
        spec: {
          taskType: type,
          reviewLevel: level,
          evidence: isStockIn ? stockSteps : evidence,
          toBarnId: isMove ? toBarnId : null,
          medicationId: isMedicine ? medicineId : null,
        },
        cattleIds: picked.map((c) => c.id),
        stockReceipt: isStockIn
          ? {
              lines: stockLines.map((l) => ({
                kind: stockOf(l.itemId)!.kind,
                itemId: l.itemId,
                quantity: lineQty(l.qty),
                unitPrice: Number(l.price),
              })),
            }
          : undefined,
      });
      given();
      onDone?.(
        t`Đã giao “${name}” cho ${{ person: person?.short ?? '' }} lúc ${{ startTime: clock(start) }}.`,
      );
      document.querySelector<HTMLDialogElement>('dialog[open]')?.close();
    } catch {
      // Shown above the button from create.error.
    }
  };

  return (
    <Dialog
      title={look.name}
      onClose={onClose}
      width="640px"
      height="min(860px, calc(100dvh - 32px))"
      bodyFlush
      tone="plain"
      header={
        <div className="flex items-center gap-2">
          <span className="inline-flex h-7 max-w-full items-center gap-1.5 truncate rounded-full bg-white/15 px-2.5 text-[13px] font-semibold text-white shadow-[inset_0_0_0_1px_rgba(255,255,255,.22)]">
            <CalendarDays className="h-3.5 w-3.5 shrink-0" aria-hidden />
            <span className="truncate">
              {nowMin != null ? t`Hôm nay · ${{ date: dayMonth(date) }}` : dayMonth(date)}
            </span>
          </span>
          {isIntake && (
            <PaperAttachButton
              label={t`Giấy mua bò`}
              value={papers}
              onChange={setPapers}
              disabled={busy}
            />
          )}
        </div>
      }
      footer={
        <div className="flex w-full flex-col gap-2">
          {(create.error ?? give.error ?? decide.error ?? giveCull.error) != null && (
            <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
              {give.error instanceof ApiError &&
              give.error.status === 409 &&
              give.error.code === 'CONFLICT'
                ? tagMode === 'OWN'
                  ? t`Có số thẻ trại đã có, hoặc phiếu nhập khác đang mang số đó. Kiểm tra lại số thẻ.`
                  : t`Có thẻ tai vừa được dùng hoặc giữ cho phiếu khác. Chọn lại thẻ.`
                : errorText(create.error ?? give.error ?? decide.error ?? giveCull.error, isMove)}
            </p>
          )}
          <div className="flex w-full items-center gap-2.5">
            <span className="min-w-0 flex-1 truncate text-[15px] tabular-nums">
              {person ? (
                <>
                  <strong>{person.short}</strong>{' '}
                  <span className="text-ink-muted">
                    · {clock(start)}–{clock(end)} · {t`hạn nộp`} {clock(deadline)}
                  </span>
                </>
              ) : null}
            </span>
            <Button type="button" variant="secondary" onClick={closeDialog}>
              <Trans>Huỷ</Trans>
            </Button>
            <Button type="button" variant="brand" disabled={!canSave} onClick={() => void submit()}>
              {busy
                ? t`Đang giao…`
                : !intakeReady
                  ? !breed.trim()
                    ? t`Nhập giống bò`
                    : !ageOk
                      ? t`Nhập tuổi bò (tháng)`
                      : price === ''
                        ? t`Nhập giá mỗi con`
                        : ownProblem != null
                          ? t`Kiểm tra số thẻ`
                          : head === 0
                            ? t`Chọn thẻ tai`
                            : !pen
                              ? t`Chọn chuồng`
                              : t`Chuồng không đủ chỗ`
                  : !moveReady
                    ? picked.length
                      ? t`Chọn chuồng chuyển đến`
                      : t`Chọn con cần chuyển`
                    : person
                      ? t`Giao việc`
                      : t`Chọn người làm`}
            </Button>
          </div>
        </div>
      }
    >
      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto bg-surface px-7 pb-6 pt-5 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden [&>*+*]:border-t [&>*+*]:border-line [&>*+*]:pt-4">
        {resumed && savedAt && (
          <div
            role="status"
            className="flex flex-col gap-1 rounded-lg bg-surface-sunken px-4 py-2.5"
          >
            <span className="flex items-center justify-between gap-3 text-[13.5px]">
              <span className="text-ink-muted">
                {savedToday
                  ? t`Đang tiếp tục nháp lúc ${savedClock}`
                  : t`Đang tiếp tục nháp ngày ${savedDay}`}
              </span>
              <button
                type="button"
                onClick={drop}
                className="cursor-pointer rounded-lg border-0 bg-transparent px-2 py-1 text-[13px] font-semibold text-ink-muted hover:bg-surface-sunken hover:text-danger"
              >
                <Trans>Bỏ nháp</Trans>
              </button>
            </span>
            {notices.map((n) => (
              <span
                key={n}
                className="text-[13px] font-semibold text-[#b45309] dark:text-[#fbbf24]"
              >
                {n}
              </span>
            ))}
          </div>
        )}

        <div className={group}>
          {cull ? (
            // A case's culling: the type is fixed.
            <div className={rowGrid}>
              <span className={rowLabel}>
                <Trans>Loại việc</Trans>
              </span>
              <span className={`${box} gap-2.5 bg-surface-sunken`}>
                <TypeIcon className="h-4 w-4 shrink-0" style={{ color: look.color }} aria-hidden />
                <strong className="min-w-0 flex-1 truncate text-[15px] text-ink">
                  {look.name}
                </strong>
                <span className="shrink-0 text-[13px] text-ink-muted">{SUBJECT.cow}</span>
                <Lock className="h-3.5 w-3.5 shrink-0 text-ink-muted" aria-hidden />
              </span>
            </div>
          ) : (
            <details ref={refType} onToggle={toggleType} className="relative">
              <summary className={`${summaryReset} ${rowGrid}`}>
                <span className={rowLabel}>
                  <Trans>Loại việc</Trans>
                </span>
                <span className={`${box} gap-2.5`}>
                  <TypeIcon
                    className="h-4 w-4 shrink-0"
                    style={{ color: look.color }}
                    aria-hidden
                  />
                  <strong className="min-w-0 flex-1 truncate text-[15px] text-ink">
                    {look.name}
                  </strong>
                  <span className="shrink-0 text-[13px] text-ink-muted">
                    {SUBJECT[def?.subject ?? 'site']}
                  </span>
                  <ChevronDown className="h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
                </span>
              </summary>
              <div
                role="menu"
                aria-label={t`Loại việc`}
                className={`${menuPanelClass} left-[128px] right-0 max-h-[380px] overflow-y-auto`}
              >
                {sections.map((g) => (
                  <React.Fragment key={g.key}>
                    <span className="px-3 pb-1 pt-2 text-[11.5px] font-bold uppercase tracking-[.07em] text-ink-muted">
                      {g.name}
                    </span>
                    {intakeHere && g.key === 'cow' && (
                      <IntakeMenuItem
                        freeBarns={freeBarns}
                        checked={isIntake}
                        onPick={() => {
                          closeType();
                          pickType('intake');
                        }}
                      />
                    )}
                    {intakeHere && g.key === 'cow' && (
                      <SaleMenuItem
                        onPick={() => {
                          closeType();
                          onLotWork?.('sell');
                        }}
                      />
                    )}
                    {g.types.map((k) => {
                      const Icon = TYPE_ICON[k] ?? TYPE_ICON.other;
                      return (
                        <button
                          key={k}
                          type="button"
                          role="menuitemradio"
                          aria-checked={k === type}
                          onClick={() => {
                            closeType();
                            pickType(k);
                          }}
                          className={`${menuItemClass} ${k === type ? 'bg-[color-mix(in_srgb,var(--color-brand)_8%,transparent)] text-brand-ink' : 'bg-transparent text-ink'}`}
                        >
                          <Icon
                            className="h-4 w-4 shrink-0"
                            style={{ color: typeLook(catalog, k).color }}
                            aria-hidden
                          />
                          <span className="flex-1 truncate">{typeLook(catalog, k).name}</span>
                          {k === type && <Check className="h-4 w-4" aria-hidden />}
                        </button>
                      );
                    })}
                  </React.Fragment>
                ))}
              </div>
            </details>
          )}
        </div>

        <div className={group}>
          <label className={rowGrid}>
            <span className={rowLabel}>
              <Trans>Tên việc</Trans>
            </span>
            <input
              value={title}
              maxLength={200}
              onChange={(e) => setTitle(e.target.value)}
              // An intake is named by the server from what comes in ("Nhập 10 bò Brahman lai").
              placeholder={
                cull
                  ? t`Tiêu huỷ ${{ cattleCode: cull.item.cattleCode }}`
                  : isIntake
                    ? `${t`Nhập`} ${head} ${t`bò`} ${breed.trim()}`.trim()
                    : name
              }
              readOnly={isIntake || !!cull}
              aria-label={t`Tên việc`}
              className={`${box} font-semibold outline-none placeholder:font-normal placeholder:text-ink-placeholder read-only:bg-surface-sunken`}
            />
          </label>
          {cull ? (
            cull.reason && (
              <Row label={t`Lý do`}>
                <span className="truncate text-[15px] text-ink">{cull.reason}</span>
              </Row>
            )
          ) : (
            <label className="grid grid-cols-[112px_1fr] items-start gap-4">
              <span className={`${rowLabel} leading-10`}>
                <Trans>Ghi chú</Trans>
              </span>
              <textarea
                value={note}
                maxLength={1500}
                rows={3}
                onChange={(e) => setNote(e.target.value)}
                placeholder={t`Nhập ghi chú`}
                aria-label={t`Ghi chú`}
                className="resize-none rounded-lg border-0 bg-surface px-3 py-2.5 text-[15px] text-ink shadow-[inset_0_0_0_1px_var(--color-line-strong)] outline-none placeholder:text-ink-placeholder focus-visible:shadow-[inset_0_0_0_2px_var(--color-brand)]"
              />
            </label>
          )}
          {forCows && (
            <section className="grid grid-cols-[112px_1fr] items-start gap-4">
              <span className="flex flex-col pt-2.5 text-[14px] text-ink-muted">
                <Trans>Bò</Trans>
                <span className="text-[12.5px] tabular-nums">{t`${{ selectedCount: picked.length }} con`}</span>
              </span>
              <div className={listBox}>
                {picked.map((c) => {
                  const keepers = keepersOf(c.productionBatchId);
                  const names = keepers.map((k) => k.short).join(', ');
                  return (
                    <div key={c.id} className="flex items-center gap-3 px-3 py-2">
                      <span
                        aria-hidden
                        className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px] bg-[color-mix(in_srgb,var(--color-brand)_12%,var(--color-surface))] text-brand-ink"
                      >
                        <EarTagIcon className="h-[18px] w-[18px]" />
                      </span>
                      <span className="flex min-w-0 flex-1 flex-col">
                        <strong className="whitespace-nowrap text-[17px] text-ink tabular-nums">
                          {c.code}
                        </strong>
                        <span className="truncate text-[13px] text-ink-muted">
                          {barnName(c.barnId) ?? t`Chưa vào chuồng`} ·{' '}
                          {names ? t`Phụ trách: ${names}` : t`Chưa có người phụ trách`}
                        </span>
                      </span>
                      {!cull && (
                        <button
                          type="button"
                          onClick={() => setCows((list) => list.filter((id) => id !== c.id))}
                          aria-label={t`Bỏ ${{ code: c.code }}`}
                          className="inline-flex h-7 w-7 shrink-0 cursor-pointer items-center justify-center rounded-full border-0 bg-transparent text-ink-muted hover:text-[#d70015]"
                        >
                          <X className="h-4 w-4" aria-hidden />
                        </button>
                      )}
                    </div>
                  );
                })}
                {!cull && (
                  <details ref={refCow} onToggle={toggleCow} className="relative">
                    <summary
                      className={`${summaryReset} flex items-center gap-3 rounded-b-lg px-3 py-2.5 text-[15px] font-semibold text-brand-ink hover:bg-surface-sunken`}
                    >
                      <Plus className="h-4 w-4" aria-hidden />
                      {picked.length ? t`Thêm con` : t`Chọn con`}
                    </summary>
                    <div
                      role="menu"
                      aria-label={t`Chọn con`}
                      className={`${menuPanelClass} left-0 right-0 max-h-[340px] overflow-y-auto`}
                    >
                      {wholeBarns.map((b) => {
                        const n = b.ids.length;
                        const barnLabel = b.name;
                        return (
                          <button
                            key={b.id}
                            type="button"
                            role="menuitem"
                            onClick={() => setCows((list) => [...list, ...b.ids])}
                            className={`${menuItemClass} bg-transparent text-brand-ink`}
                          >
                            <span className="flex-1 truncate font-semibold">{t`Cả ${barnLabel}`}</span>
                            <span className="text-xs text-ink-muted tabular-nums">{t`${n} con`}</span>
                          </button>
                        );
                      })}
                      <input
                        value={cowQuery}
                        onChange={(e) => setCowQuery(e.target.value)}
                        placeholder={t`Tìm mã tai`}
                        aria-label={t`Tìm mã tai`}
                        className="mx-1 mb-1 h-9 rounded-lg border-0 bg-surface-sunken px-3 text-[14px] text-ink outline-none placeholder:text-ink-placeholder"
                      />
                      {findable.map((c) => (
                        <button
                          key={c.id}
                          type="button"
                          role="menuitem"
                          onClick={() => setCows((list) => [...list, c.id])}
                          className={`${menuItemClass} bg-transparent text-ink`}
                        >
                          <span className="flex-1 truncate font-semibold tabular-nums">
                            {c.code}
                          </span>
                          <span className="truncate text-xs text-ink-muted">
                            {barnName(c.barnId) ?? '—'}
                          </span>
                        </button>
                      ))}
                      {findable.length === 0 && (
                        <span className="px-3 py-2 text-[13px] text-ink-muted">{t`Không thấy con nào`}</span>
                      )}
                    </div>
                  </details>
                )}
              </div>
            </section>
          )}
          {isMove && (
            <div className={group}>
              <div className={rowGrid}>
                <span className={rowLabel}>
                  <Trans>Từ chuồng</Trans>
                </span>
                <span className="truncate text-[15px] text-ink-muted">
                  {fromNames.join(', ') || '—'}
                </span>
              </div>
              <details ref={refTo} onToggle={toggleTo} className="relative">
                <summary className={`${summaryReset} ${rowGrid}`}>
                  <span className={rowLabel}>
                    <Trans>Chuyển đến</Trans>
                  </span>
                  <span className={box}>
                    <span
                      className={`truncate ${mixedLots ? 'font-semibold text-danger' : toBarn ? 'font-semibold text-ink' : 'text-brand-ink'}`}
                    >
                      {mixedLots ? t`Bò phải cùng một lô` : (toBarn?.name ?? t`Chọn chuồng`)}
                    </span>
                    <ChevronDown className="ml-auto h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
                  </span>
                </summary>
                <div
                  role="menu"
                  aria-label={t`Chuyển đến`}
                  className={`${menuPanelClass} right-0 w-[300px]`}
                >
                  {moveTargets.length === 0 && (
                    <span className="block px-3 py-2.5 text-[13px] text-ink-muted">
                      {mixedLots
                        ? t`Bò phải cùng một lô`
                        : t`Không còn chuồng của lô hay chuồng trống`}
                    </span>
                  )}
                  {moveTargets.map(({ barn: b, empty }) => {
                    const free = b.capacity - b.occupancy;
                    const full = free < Math.max(1, picked.length);
                    return (
                      <button
                        key={b.id}
                        type="button"
                        role="menuitemradio"
                        aria-checked={b.id === toBarnId}
                        disabled={full}
                        onClick={() => {
                          closeTo();
                          setToBarnId(b.id);
                        }}
                        className={`${menuItemClass} bg-transparent text-ink disabled:cursor-not-allowed disabled:opacity-45`}
                      >
                        <span className="flex-1 truncate">{b.name}</span>
                        <span className="text-xs text-ink-muted tabular-nums">
                          {full ? t`đầy` : empty ? t`trống · ${free} chỗ` : t`còn ${free} chỗ`}
                        </span>
                        {b.id === toBarnId && (
                          <Check className="h-4 w-4 text-brand-ink" aria-hidden />
                        )}
                      </button>
                    );
                  })}
                </div>
              </details>
            </div>
          )}
          {isIntake && (
            <section className="flex flex-col">
              <div className={group}>
                {/* Rows as the ones above: the label left, its control right, a menu under it. */}
                <details ref={refBreed} onToggle={toggleBreed} className="relative">
                  <summary className={`${summaryReset} ${rowGrid}`}>
                    <span className={rowLabel}>
                      <Trans>Giống bò</Trans>
                    </span>
                    <span className={box}>
                      <span
                        className={`truncate ${breed.trim() ? 'font-semibold text-ink' : 'text-brand-ink'}`}
                      >
                        {breed.trim() || t`Chọn giống`}
                      </span>
                      <ChevronDown
                        className="ml-auto h-4 w-4 shrink-0 text-ink-muted"
                        aria-hidden
                      />
                    </span>
                  </summary>
                  <div
                    role="menu"
                    aria-label={t`Giống bò`}
                    className={`${menuPanelClass} right-0 w-[280px]`}
                  >
                    <input
                      value={breed}
                      maxLength={100}
                      onChange={(e) => setBreed(e.target.value)}
                      onKeyDown={(e) => {
                        if (e.key === 'Enter') {
                          e.preventDefault();
                          closeBreed();
                        }
                      }}
                      placeholder={t`Nhập tên giống`}
                      aria-label={t`Giống bò`}
                      className="mx-1 mb-1 h-9 rounded-lg border-0 bg-surface-sunken px-3 text-[14px] text-ink outline-none placeholder:text-ink-placeholder"
                    />
                    {breeds.map((b) => (
                      <button
                        key={b}
                        type="button"
                        role="menuitemradio"
                        aria-checked={b === breed.trim()}
                        onClick={() => {
                          closeBreed();
                          setBreed(b);
                        }}
                        className={`${menuItemClass} bg-transparent text-ink`}
                      >
                        <span className="flex-1 truncate">{b}</span>
                        {b === breed.trim() && (
                          <Check className="h-4 w-4 text-brand-ink" aria-hidden />
                        )}
                      </button>
                    ))}
                  </div>
                </details>

                <details ref={refMethod} onToggle={toggleMethod} className="relative">
                  <summary className={`${summaryReset} ${rowGrid}`}>
                    <span className={rowLabel}>
                      <Trans>Phương pháp nuôi</Trans>
                    </span>
                    <span className={box}>
                      <span
                        className={`truncate ${methodId ? 'font-semibold text-ink' : 'text-ink-muted'}`}
                      >
                        {methods?.find((m) => m.id === methodId)?.name ?? t`Chưa chọn`}
                      </span>
                      <ChevronDown
                        className="ml-auto h-4 w-4 shrink-0 text-ink-muted"
                        aria-hidden
                      />
                    </span>
                  </summary>
                  <div
                    role="menu"
                    aria-label={t`Phương pháp nuôi`}
                    className={`${menuPanelClass} right-0 max-h-[320px] w-[320px] overflow-y-auto`}
                  >
                    {[
                      { id: '', name: t`Chưa chọn`, breed: null as string | null | undefined },
                      ...methodsForBreed,
                    ].map((m) => (
                      <button
                        key={m.id || 'none'}
                        type="button"
                        role="menuitemradio"
                        aria-checked={m.id === methodId}
                        onClick={() => {
                          closeMethod();
                          setMethodId(m.id);
                        }}
                        className={`${menuItemClass} h-auto bg-transparent py-2 text-ink`}
                      >
                        <span className="flex min-w-0 flex-1 flex-col">
                          <span className="truncate">{m.name}</span>
                          {m.id && (
                            <span className="truncate text-xs font-medium text-ink-muted">
                              {m.breed ?? t`mọi giống`}
                            </span>
                          )}
                        </span>
                        {m.id === methodId && (
                          <Check className="h-4 w-4 text-brand-ink" aria-hidden />
                        )}
                      </button>
                    ))}
                  </div>
                </details>

                <div className={rowGrid}>
                  <span className={rowLabel}>
                    <Trans>Thẻ tai</Trans>
                  </span>
                  <SegmentedTabs
                    label={t`Thẻ tai`}
                    tone="brand"
                    size="compact"
                    value={tagMode}
                    onChange={(key) => {
                      setTagMode(key);
                      setCount(Math.max(1, head));
                      setTagPick(null);
                    }}
                    tabs={[
                      { key: 'STOCK', label: t`Thẻ kho` },
                      { key: 'OWN', label: t`Bò có thẻ sẵn` },
                    ]}
                  />
                </div>
                <div className={rowGrid}>
                  <span className={rowLabel}>
                    <Trans>Số con</Trans>
                  </span>
                  <span className={`${sheetField} inline-flex w-fit items-center overflow-hidden`}>
                    <button
                      type="button"
                      aria-label={t`Bớt một con`}
                      disabled={head <= 1}
                      onClick={() => {
                        setTagPick(null);
                        setCount(Math.max(1, head - 1));
                      }}
                      className="inline-flex h-10 w-9 cursor-pointer items-center justify-center border-0 bg-transparent text-ink hover:bg-surface-sunken disabled:cursor-not-allowed disabled:text-ink-placeholder"
                    >
                      <Minus className="h-4 w-4" aria-hidden />
                    </button>
                    <strong className="min-w-[36px] text-center text-[15px] font-bold text-ink tabular-nums">
                      {head}
                    </strong>
                    <button
                      type="button"
                      aria-label={t`Thêm một con`}
                      disabled={
                        tagMode === 'STOCK' ? head >= Math.min(50, free.length) : head >= 50
                      }
                      onClick={() => {
                        setTagPick(null);
                        setCount(
                          tagMode === 'STOCK' ? Math.min(50, free.length, head + 1) : head + 1,
                        );
                      }}
                      className="inline-flex h-10 w-9 cursor-pointer items-center justify-center border-0 bg-transparent text-ink hover:bg-surface-sunken disabled:cursor-not-allowed disabled:text-ink-placeholder"
                    >
                      <Plus className="h-4 w-4" aria-hidden />
                    </button>
                  </span>
                </div>
                <label className={rowGrid}>
                  <span className={rowLabel}>
                    <Trans>Tuổi</Trans>
                  </span>
                  <span className={`${box} w-[160px]`}>
                    <input
                      value={age}
                      inputMode="numeric"
                      maxLength={3}
                      onChange={(e) => setAge(e.target.value.replace(/\D/g, ''))}
                      placeholder="0"
                      aria-label={t`Tuổi, tháng`}
                      className="min-w-0 flex-1 border-0 bg-transparent text-[15px] font-semibold text-ink outline-none tabular-nums placeholder:font-normal placeholder:text-ink-muted"
                    />
                    <span className="text-[15px] text-ink-muted">{t`tháng`}</span>
                  </span>
                </label>

                {tagMode === 'STOCK' ? (
                  <details ref={refTags} onToggle={toggleTags} className="relative">
                    <summary className={`${summaryReset} ${rowGrid}`}>
                      <span className={rowLabel}>
                        <Trans>Mã tai</Trans>
                      </span>
                      <span className={`${box} h-auto min-h-10 gap-2.5 py-1.5`}>
                        <span className="flex min-w-0 flex-col items-start">
                          <strong className="truncate text-[15px] text-ink tabular-nums">
                            {chosenTags.length === 0
                              ? t`Chưa có thẻ`
                              : consecutive && chosenTags.length > 1
                                ? `${chosenTags[0]} → ${chosenTags[chosenTags.length - 1]}`
                                : chosenTags.length === 1
                                  ? chosenTags[0]
                                  : t`${{ chosenCount: chosenTags.length }} thẻ đã chọn`}
                          </strong>
                          <span
                            className={`text-[12.5px] ${free.length < count && !tagPick ? 'font-semibold text-[#b45309] dark:text-[#fbbf24]' : 'text-ink-muted'}`}
                          >
                            {free.length === 0
                              ? t`Kho hết thẻ trống`
                              : free.length < count && !tagPick
                                ? t`Kho chỉ còn ${{ availableCount: free.length }} thẻ`
                                : `${consecutive ? t`${{ chosenCount: chosenTags.length }} thẻ liên tiếp` : t`${{ chosenCount: chosenTags.length }} thẻ`} · ${t`kho còn ${tagsLeft} trống`}`}
                          </span>
                        </span>
                        <ChevronDown
                          className="ml-auto h-4 w-4 shrink-0 text-ink-muted"
                          aria-hidden
                        />
                      </span>
                    </summary>
                    <div
                      role="menu"
                      aria-label={t`Mã tai`}
                      className={`${menuPanelClass} right-0 flex w-[400px] flex-col gap-3 p-3`}
                    >
                      {free.length === 0 ? (
                        <span className="px-1 text-[13.5px] font-semibold text-[#b45309] dark:text-[#fbbf24]">
                          {t`Kho hết thẻ trống. Thêm thẻ ở Kho → Mã tai.`}
                        </span>
                      ) : (
                        <>
                          <span className="flex items-center justify-between px-1">
                            <span className="text-[14px] font-semibold text-ink">
                              <Trans>Lấy liên tiếp từ</Trans>
                            </span>
                            <span className="flex items-center gap-1.5">
                              <button
                                type="button"
                                aria-label={t`Thẻ trước`}
                                disabled={fromAt <= 0}
                                onClick={() => takeFrom(fromAt - 1)}
                                className="inline-flex h-[30px] w-[30px] cursor-pointer items-center justify-center rounded-lg border-0 bg-surface-sunken text-ink disabled:cursor-not-allowed disabled:opacity-40"
                              >
                                <ChevronLeft className="h-4 w-4" aria-hidden />
                              </button>
                              <strong className="w-[92px] text-center text-[15px] text-ink tabular-nums">
                                {chosenTags[0] ?? '—'}
                              </strong>
                              <button
                                type="button"
                                aria-label={t`Thẻ sau`}
                                disabled={fromAt + need >= free.length}
                                onClick={() => takeFrom(fromAt + 1)}
                                className="inline-flex h-[30px] w-[30px] cursor-pointer items-center justify-center rounded-lg border-0 bg-surface-sunken text-ink disabled:cursor-not-allowed disabled:opacity-40"
                              >
                                <ChevronRight className="h-4 w-4" aria-hidden />
                              </button>
                            </span>
                          </span>
                          <span className="grid max-h-[220px] grid-cols-5 gap-1.5 overflow-y-auto">
                            {free.map((tag) => {
                              const on = chosenTags.includes(tag.code);
                              return (
                                <button
                                  key={tag.id}
                                  type="button"
                                  role="menuitemcheckbox"
                                  aria-checked={on}
                                  onClick={() =>
                                    setTagPick(
                                      on
                                        ? chosenTags.filter((c) => c !== tag.code)
                                        : [...chosenTags, tag.code].slice(0, 50),
                                    )
                                  }
                                  className={`h-[34px] cursor-pointer rounded-lg border-0 text-[12.5px] font-bold tabular-nums ${
                                    on
                                      ? 'bg-[color-mix(in_srgb,var(--color-brand)_12%,var(--color-surface))] text-brand-ink'
                                      : 'bg-surface-sunken text-ink-muted hover:text-ink'
                                  }`}
                                >
                                  {tag.code.replace(/^[A-Z]+-/, '')}
                                </button>
                              );
                            })}
                          </span>
                        </>
                      )}
                      <span className="flex items-center justify-between border-t border-line px-1 pt-2.5 text-[13px]">
                        <span
                          className={
                            tagsLeft <= 0
                              ? 'font-semibold text-[#b45309] dark:text-[#fbbf24]'
                              : 'text-ink-muted'
                          }
                        >
                          {tagsLeft <= 0
                            ? t`Kho hết thẻ trống sau phiếu này`
                            : t`Kho còn ${tagsLeft} thẻ trống sau phiếu này`}
                        </span>
                        <Link
                          to="/app/inventory/ear-tags"
                          className="font-bold text-brand-ink no-underline"
                        >
                          <Trans>Thêm thẻ</Trans>
                        </Link>
                      </span>
                    </div>
                  </details>
                ) : (
                  <div className="flex flex-col gap-2 px-4 py-3">
                    <label className="flex flex-col gap-1.5">
                      <span className="flex items-baseline justify-between text-[15px] text-ink">
                        <Trans>Số thẻ trên bò</Trans>
                        <span className="text-[12.5px] text-ink-muted tabular-nums">
                          {t`${{ tagCount: ownList.length }}/${count} con đã biết số`}
                        </span>
                      </span>
                      <textarea
                        value={ownText}
                        onChange={(e) => setOwnText(e.target.value)}
                        rows={3}
                        spellCheck={false}
                        autoCapitalize="characters"
                        placeholder={t`Nhập số thẻ, mỗi số một dòng`}
                        aria-invalid={ownProblem != null}
                        className={`resize-none rounded-[10px] border-0 bg-surface-sunken px-3 py-2 text-[14px] text-ink outline-none tabular-nums placeholder:text-ink-placeholder focus-visible:ring-2 focus-visible:ring-focus ${ownProblem != null ? 'ring-2 ring-danger' : ''}`}
                      />
                    </label>
                    {ownProblem != null && (
                      <span role="alert" className="text-[13px] font-semibold text-danger">
                        {ownProblem}
                      </span>
                    )}
                    {ownRest > 0 && (
                      <span className="flex items-center justify-between gap-3">
                        <span className="text-[13.5px] text-ink-muted">{t`${ownRest} con chưa biết số`}</span>
                        <SegmentedTabs
                          label={t`Con chưa biết số`}
                          tone="brand"
                          size="compact"
                          value={restFromStock ? 'STOCK' : 'READ'}
                          onChange={(key) => setRestFromStock(key === 'STOCK')}
                          tabs={[
                            { key: 'READ', label: t`Đọc số khi nhận` },
                            { key: 'STOCK', label: t`Gắn thẻ kho` },
                          ]}
                        />
                      </span>
                    )}
                  </div>
                )}

                <details ref={refPen} onToggle={togglePen} className="relative">
                  <summary className={`${summaryReset} ${rowGrid}`}>
                    <span className={rowLabel}>
                      <Trans>Chuồng</Trans>
                    </span>
                    <span className={box}>
                      <span
                        className={`truncate ${pen ? 'font-semibold text-ink' : 'text-brand-ink'}`}
                      >
                        {pen?.name ?? t`Chọn chuồng`}
                      </span>
                      <ChevronDown
                        className="ml-auto h-4 w-4 shrink-0 text-ink-muted"
                        aria-hidden
                      />
                    </span>
                  </summary>
                  <div
                    role="menu"
                    aria-label={t`Chuồng cho ${need} con`}
                    className={`${menuPanelClass} right-0 max-h-[360px] w-[400px] overflow-y-auto`}
                  >
                    {!penGroups.some((g) => g.key === 'empty') && (
                      <span className="px-2.5 pb-1 pt-2.5 text-[13px] font-semibold text-ink">
                        {t`Chưa có chuồng trống`}
                      </span>
                    )}
                    {penGroups.map((g) => (
                      <div key={g.key} className="flex flex-col">
                        <span className="px-2.5 pb-1 pt-2 text-[11.5px] font-extrabold tracking-[0.06em] text-ink-muted uppercase">
                          {g.title}
                        </span>
                        {g.rows.map((b) => {
                          const room = roomOf(b);
                          const fits = room >= need;
                          const lot = lots?.get(b.id);
                          const open = !taken(b) && room > 0;
                          return (
                            <button
                              key={b.id}
                              type="button"
                              role="menuitemradio"
                              aria-checked={b.id === intakeBarn}
                              disabled={!open}
                              onClick={() => {
                                closePen();
                                setIntakeBarn(b.id);
                                setMoreBarns((list) => list.filter((id) => id !== b.id));
                              }}
                              className={`${menuItemClass} h-auto gap-2.5 py-2 text-left ${b.id === intakeBarn ? 'bg-[color-mix(in_srgb,var(--color-brand)_10%,var(--color-surface))]' : 'bg-transparent'} text-ink disabled:cursor-not-allowed disabled:opacity-50`}
                            >
                              <span className="flex min-w-0 flex-1 flex-col gap-1">
                                <span className="truncate text-[14px] font-semibold">
                                  {b.name}
                                  {lot && (
                                    <span className="font-normal text-ink-muted">
                                      {' '}
                                      · {lot.name}
                                    </span>
                                  )}
                                </span>
                                <span className="flex h-[5px] overflow-hidden rounded-[3px] bg-line">
                                  <span
                                    className="bg-ink-placeholder"
                                    style={{
                                      width: `${(b.occupancy / Math.max(1, b.capacity)) * 100}%`,
                                    }}
                                  />
                                  {!taken(b) && (
                                    <span
                                      className={fits ? 'bg-brand' : 'bg-[#d97706]'}
                                      style={{
                                        width: `${(Math.min(need, room) / Math.max(1, b.capacity)) * 100}%`,
                                      }}
                                    />
                                  )}
                                </span>
                              </span>
                              <span
                                className={`w-[96px] text-right text-[12.5px] font-bold ${taken(b) ? 'text-ink-muted' : !fits ? 'text-[#b45309] dark:text-[#fbbf24]' : 'text-brand-ink'}`}
                              >
                                {taken(b)
                                  ? t`đang nuôi`
                                  : !fits
                                    ? t`${room} chỗ · thêm chuồng`
                                    : t`trống · ${{ capacity: b.capacity }} chỗ`}
                              </span>
                            </button>
                          );
                        })}
                      </div>
                    ))}
                  </div>
                </details>
                {pen && (
                  <div className="flex flex-col gap-1.5 pl-[128px]">
                    {penPlan.rows.map((row, i) => {
                      const isNew = row.id === 'new';
                      const rowName = row.name.trim() || t`Chuồng mới`;
                      const rowCows = row.cows;
                      return (
                        <div key={row.id} className="flex items-center gap-2.5">
                          <span className="flex w-[110px] items-center gap-1 truncate text-[13px] font-semibold text-ink">
                            <span className="truncate">{rowName}</span>
                            {isNew && (
                              <span className="shrink-0 text-[11.5px] font-semibold text-brand-ink">
                                · {t`mới`}
                              </span>
                            )}
                          </span>
                          <span className="flex h-2 flex-1 overflow-hidden rounded bg-line">
                            <span
                              className="bg-brand"
                              style={{ width: `${(row.cows / Math.max(1, row.capacity)) * 100}%` }}
                            />
                          </span>
                          <span className="w-[58px] text-right text-[13px] font-bold tabular-nums text-brand-ink">
                            {t`${rowCows} con`}
                          </span>
                          {i > 0 ? (
                            <Tooltip label={isNew ? t`Bỏ chuồng mới` : t`Bỏ ${rowName}`}>
                              <button
                                type="button"
                                aria-label={isNew ? t`Bỏ chuồng mới` : t`Bỏ ${rowName}`}
                                onClick={() =>
                                  isNew
                                    ? setNewBarn(null)
                                    : setMoreBarns((list) => list.filter((id) => id !== row.id))
                                }
                                className="inline-flex h-6 w-6 cursor-pointer items-center justify-center rounded-md border-0 bg-transparent text-ink-muted hover:bg-surface-sunken hover:text-ink"
                              >
                                <X className="h-3.5 w-3.5" aria-hidden />
                              </button>
                            </Tooltip>
                          ) : (
                            <span className="w-6" aria-hidden />
                          )}
                        </div>
                      );
                    })}
                    {penPlan.short > 0 ? (
                      <div className="flex flex-col gap-2">
                        <div className="flex flex-wrap items-center gap-3">
                          <details ref={refMorePen} onToggle={toggleMorePen} className="relative">
                            <summary
                              className={`${summaryReset} inline-flex cursor-pointer items-center gap-1.5 text-[13px] font-bold text-[#b45309] dark:text-[#fbbf24]`}
                            >
                              <Plus className="h-3.5 w-3.5" aria-hidden />
                              {spareBarns.length
                                ? t`Thêm chuồng cho ${{ shortage: penPlan.short }} con còn lại`
                                : t`Thiếu ${{ shortage: penPlan.short }} chỗ · không còn chuồng trống`}
                            </summary>
                            {spareBarns.length > 0 && (
                              <div
                                role="menu"
                                aria-label={t`Chuồng thêm`}
                                className={`${menuPanelClass} left-0 max-h-[300px] w-[340px] overflow-y-auto`}
                              >
                                {spareBarns.map((b) => (
                                  <button
                                    key={b.id}
                                    type="button"
                                    role="menuitem"
                                    onClick={() => {
                                      closeMorePen();
                                      setMoreBarns((list) => [...list, b.id]);
                                    }}
                                    className={`${menuItemClass} justify-between bg-transparent text-ink`}
                                  >
                                    <span className="truncate text-[14px] font-semibold">
                                      {b.name}
                                    </span>
                                    <span className="text-[12.5px] font-bold text-brand-ink">
                                      {t`trống · ${{ room: roomOf(b) }} chỗ`}
                                    </span>
                                  </button>
                                ))}
                              </div>
                            )}
                          </details>
                          {newBarn == null && (
                            <button
                              type="button"
                              onClick={() =>
                                setNewBarn({ name: '', capacity: String(penPlan.short) })
                              }
                              className="inline-flex cursor-pointer items-center gap-1 border-0 bg-transparent p-0 text-[13px] font-bold text-brand-ink hover:underline"
                            >
                              <Plus className="h-3.5 w-3.5" aria-hidden />
                              {t`Tạo chuồng mới`}
                            </button>
                          )}
                        </div>
                      </div>
                    ) : (
                      <span className="inline-flex items-center gap-1 text-[13px] font-bold text-brand-ink">
                        <Check className="h-3.5 w-3.5" aria-hidden />
                        {penPlan.rows.length > 1
                          ? t`Một lô mới “${newLotName}” ở ${{ penCount: penPlan.rows.length }} chuồng`
                          : t`Chuồng trống · lô mới “${newLotName}” · còn ${{ remaining: roomOf(pen) - need }} chỗ`}
                      </span>
                    )}
                    {newBarn != null && (
                      <div className="flex flex-col gap-1.5 rounded-xl border border-line bg-surface-sunken/60 p-2.5">
                        <div className="flex items-center justify-between gap-2">
                          <span className="text-[12.5px] font-semibold text-ink">
                            {t`Tạo chuồng mới`}
                          </span>
                          <Tooltip label={t`Bỏ chuồng mới`}>
                            <button
                              type="button"
                              aria-label={t`Bỏ chuồng mới`}
                              onClick={() => setNewBarn(null)}
                              className="inline-flex h-6 w-6 cursor-pointer items-center justify-center rounded-md border-0 bg-transparent text-ink-muted hover:bg-surface hover:text-ink"
                            >
                              <X className="h-3.5 w-3.5" aria-hidden />
                            </button>
                          </Tooltip>
                        </div>
                        <div className="grid grid-cols-[minmax(0,1fr)_116px] gap-2">
                          <input
                            type="text"
                            value={newBarn.name}
                            maxLength={150}
                            aria-label={t`Tên chuồng mới`}
                            aria-invalid={newBarn.name.trim() === '' || undefined}
                            onChange={(e) => setNewBarn({ ...newBarn, name: e.target.value })}
                            placeholder={t`Nhập tên chuồng`}
                            className={`h-8 rounded-lg border bg-surface px-2.5 text-[13px] font-semibold text-ink outline-none placeholder:font-normal placeholder:text-ink-placeholder focus:border-focus ${
                              newBarn.name.trim() === '' ? 'border-danger' : 'border-line-strong'
                            }`}
                          />
                          <input
                            type="text"
                            inputMode="numeric"
                            value={newBarn.capacity}
                            aria-label={t`Sức chứa chuồng mới`}
                            aria-invalid={
                              !Number.isInteger(newBarnCap) ||
                              newBarnCap < 1 ||
                              newBarnCap > 1000 ||
                              undefined
                            }
                            onChange={(e) =>
                              setNewBarn({
                                ...newBarn,
                                capacity: e.target.value.replace(/\D/g, '').slice(0, 4),
                              })
                            }
                            placeholder={t`Nhập sức chứa`}
                            className={`h-8 rounded-lg border bg-surface px-2.5 text-right text-[13px] font-semibold text-ink tabular-nums outline-none placeholder:font-normal placeholder:text-ink-placeholder focus:border-focus ${
                              !Number.isInteger(newBarnCap) || newBarnCap < 1 || newBarnCap > 1000
                                ? 'border-danger'
                                : 'border-line-strong'
                            }`}
                          />
                        </div>
                      </div>
                    )}
                  </div>
                )}

                <label className={rowGrid}>
                  <span className={rowLabel}>
                    <Trans>Nguồn</Trans>
                  </span>
                  <input
                    value={source}
                    maxLength={200}
                    onChange={(e) => setSource(e.target.value)}
                    placeholder={t`Nhập người bán`}
                    className={`${box} font-semibold outline-none placeholder:font-normal placeholder:text-ink-muted`}
                  />
                </label>
                <label className={rowGrid}>
                  <span className={rowLabel}>
                    <Trans>Giá mỗi con</Trans>
                  </span>
                  <span className={`${box} w-[220px]`}>
                    <input
                      value={price ? Number(price).toLocaleString('vi-VN') : ''}
                      inputMode="numeric"
                      maxLength={16}
                      // Each cow's purchase in the lot's profit: required, 0 for cows given free; at most 12 digits.
                      onChange={(e) => setPrice(e.target.value.replace(/\D/g, '').slice(0, 12))}
                      placeholder="0"
                      aria-required
                      className="min-w-0 flex-1 border-0 bg-transparent text-[15px] font-semibold text-ink outline-none tabular-nums placeholder:font-normal placeholder:text-ink-muted"
                    />
                    {price !== '' && <span className="text-[15px] text-ink-muted">{t`đ`}</span>}
                  </span>
                </label>
              </div>
            </section>
          )}
          {isStockIn && (
            <Row label={t`Mặt hàng`} top>
              <div className="flex w-full flex-col gap-2">
                {stockLines.map((l, n) => {
                  const item = stockOf(l.itemId);
                  return (
                    <div
                      key={n}
                      className="grid grid-cols-[minmax(0,1fr)_112px_156px_32px] items-center gap-2"
                    >
                      <Select
                        value={l.itemId}
                        onChange={(id) =>
                          setLine(n, {
                            itemId: id,
                            price:
                              stockOf(id)?.referencePrice != null
                                ? String(stockOf(id)!.referencePrice)
                                : l.price,
                          })
                        }
                        aria-label={t`Mặt hàng ${{ number: n + 1 }}`}
                        className="w-full min-w-0"
                        placeholder={t`Chọn thức ăn, thuốc trong kho`}
                        options={stockItems
                          .filter(
                            (i) =>
                              i.itemId === l.itemId ||
                              !stockLines.some((o) => o.itemId === i.itemId),
                          )
                          .map((i) => ({
                            value: i.itemId,
                            label: i.name,
                            description: i.kind === 'FEED' ? t`Thức ăn` : t`Thuốc, vắc-xin`,
                          }))}
                      />
                      <span className={`${box} min-w-0`}>
                        <input
                          value={l.qty}
                          inputMode="decimal"
                          maxLength={12}
                          aria-label={t`Số lượng đặt`}
                          onChange={(e) =>
                            setLine(n, { qty: e.target.value.replace(/[^0-9.,]/g, '') })
                          }
                          placeholder={t`Số lượng`}
                          className="min-w-0 flex-1 border-0 bg-transparent text-[15px] font-semibold text-ink outline-none tabular-nums placeholder:font-normal placeholder:text-ink-muted"
                        />
                        {item && <span className="text-[13px] text-ink-muted">{item.unit}</span>}
                      </span>
                      <span className={`${box} min-w-0`}>
                        <input
                          value={l.price ? Number(l.price).toLocaleString('vi-VN') : ''}
                          inputMode="numeric"
                          maxLength={16}
                          aria-label={t`Đơn giá`}
                          onChange={(e) =>
                            setLine(n, { price: e.target.value.replace(/\D/g, '').slice(0, 12) })
                          }
                          placeholder={t`Đơn giá`}
                          className="min-w-0 flex-1 border-0 bg-transparent text-[15px] font-semibold text-ink outline-none tabular-nums placeholder:font-normal placeholder:text-ink-muted"
                        />
                        {item && (
                          <span className="text-[13px] text-ink-muted">{t`đ/${{ unit: item.unit }}`}</span>
                        )}
                      </span>
                      <button
                        type="button"
                        aria-label={t`Bỏ dòng ${{ number: n + 1 }}`}
                        disabled={stockLines.length === 1}
                        onClick={() => setStockLines((all) => all.filter((_, i) => i !== n))}
                        className="inline-flex h-8 w-8 shrink-0 cursor-pointer items-center justify-center rounded-lg border-0 bg-transparent text-ink-muted hover:text-ink disabled:invisible"
                      >
                        <X className="h-4 w-4" aria-hidden />
                      </button>
                    </div>
                  );
                })}
                {stockLines.length < 20 && stockLines.length < stockItems.length && (
                  <button
                    type="button"
                    onClick={() =>
                      setStockLines((all) => [...all, { itemId: '', qty: '', price: '' }])
                    }
                    className="inline-flex w-fit cursor-pointer items-center gap-1.5 border-0 bg-transparent p-0 text-[14px] font-bold text-brand-ink"
                  >
                    <Plus className="h-4 w-4" aria-hidden />
                    <Trans>Thêm mặt hàng</Trans>
                  </button>
                )}
              </div>
            </Row>
          )}
          {isMedicine && (
            <>
              <Row
                label={t`Thuốc`}
                side={
                  medicine?.onHand != null
                    ? t`kho ${{ medicineStock: medicine.onHand }}`
                    : undefined
                }
              >
                <Select
                  value={medicineId}
                  onChange={setMedicineId}
                  aria-label={t`Thuốc`}
                  className="w-full"
                  placeholder={t`Chọn thuốc trong kho`}
                  options={medicines.map((m) => {
                    const d = medDays.get(m.itemId);
                    const name = m.name;
                    return {
                      value: m.itemId,
                      label: d != null ? t`${name} · phân rã ${d} ngày` : name,
                    };
                  })}
                />
              </Row>
              <Row
                label={t`Liều`}
                side={
                  medicine && dose > 0 && picked.length > 0
                    ? `${dose * picked.length} ${medicine.unit}`
                    : undefined
                }
              >
                <Stepper
                  value={dose}
                  label={t`liều`}
                  onLess={() => setDose(Math.max(0, dose - 1))}
                  onMore={() => setDose(dose + 1)}
                  lessOff={dose <= 0}
                />
                <span className="text-[15px] text-ink">{`${medicine?.unit ?? 'ml'} / ${t`con`}`}</span>
              </Row>
            </>
          )}
          <Row
            label={t`Giờ`}
            side={
              start < earliest ? <span className="text-danger">{t`Giờ đã qua`}</span> : undefined
            }
          >
            <TimeAndMinutes
              time={clock(start)}
              minutes={end - start}
              max={clock(LAST - 1)}
              fixed={!!cull}
              label={t`Giờ bắt đầu`}
              onTime={(text) => {
                const v = parseClock(text);
                if (v == null) return;
                const at = Math.min(v, LAST - 1);
                setEnd(Math.min(LAST, Math.max(at + 1, at + (end - start))));
                setStart(at);
              }}
              onMinutes={(m) => setEnd(Math.min(LAST, start + m))}
            />
          </Row>
          {!cull && (
            <Row label={t`Hạn nộp`}>
              <ClockInput
                value={clock(deadline)}
                min={clock(end)}
                max={clock(LAST)}
                label={t`Hạn nộp`}
                onChange={(text) => {
                  const v = parseClock(text);
                  if (v != null) setDue(Math.max(v, end));
                }}
              />
            </Row>
          )}
          {isIntake ? (
            // What the people doing it record for each cow, in the same rows as any task's "Cần nộp khi xong".
            <Row label={t`Mỗi con cần ghi`} top>
              <EvidenceList
                items={items}
                extra={
                  <div className="flex items-center gap-3 px-3 py-2">
                    <span
                      aria-hidden
                      className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-surface-sunken text-ink-muted"
                    >
                      <ScanLine className="h-4 w-4" />
                    </span>
                    {/* The skin set (SkinSet on the server): a photo of each side, two AI close-ups. */}
                    <span className="min-w-0 flex-1 truncate text-[15px] text-ink">
                      <Trans>Bộ ảnh da</Trans>
                    </span>
                    <span className="shrink-0 text-[13px] text-ink-muted">
                      <Trans>4 mặt + 2 ảnh AI</Trans>
                    </span>
                  </div>
                }
              />
            </Row>
          ) : isStockIn ? (
            <Row label={t`Cần nộp khi xong`} top>
              <EvidenceList items={stockSteps} />
            </Row>
          ) : def?.subject === 'cow' ? (
            // Cow work turns in its type's own steps: shown, not changed here (as on the lot's sheet).
            items.length > 0 && (
              <Row label={t`Cần nộp khi xong`} top>
                <EvidenceList items={items} />
              </Row>
            )
          ) : (
            <Row label={t`Các bước`} top>
              <StepsEditor steps={items} onChange={setEvidence} kinds={STEP_KINDS} />
            </Row>
          )}
        </div>

        <div className={group}>
          {!workerId && (
            <details ref={refWho} onToggle={toggleWho} className="relative">
              <summary className={`${summaryReset} ${rowGrid}`}>
                <span className={rowLabel}>
                  <Trans>Người làm</Trans>
                </span>
                <span className={`${box} gap-2 text-ink-muted`}>
                  {person && <PersonMark person={person} size={24} />}
                  <span className={`truncate ${person ? 'text-ink' : ''}`}>
                    {person?.name ?? t`Chọn người`}
                  </span>
                  <ChevronDown className="ml-auto h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
                </span>
              </summary>
              <div
                role="menu"
                aria-label={t`Người làm`}
                className={`${menuPanelClass} right-0 max-h-[340px] w-[360px] overflow-y-auto`}
              >
                {ordered.map((p) => (
                  <button
                    key={p.id}
                    type="button"
                    role="menuitemradio"
                    aria-checked={p.id === who}
                    onClick={() => {
                      closeWho();
                      setWho(p.id);
                    }}
                    className={`${menuItemClass} h-auto bg-transparent py-2 text-ink`}
                  >
                    <PersonMark person={p} />
                    <span className="flex min-w-0 flex-1 flex-col">
                      <span className="flex items-baseline justify-between gap-3">
                        <span className="truncate">{p.name}</span>
                        {win.from < win.to && (
                          <span className="shrink-0 text-[13px] font-semibold text-ink-muted tabular-nums">
                            {t`Rảnh ${{ freeTime: duration(freeOf(p, win)) }}`}
                          </span>
                        )}
                      </span>
                      <span className="truncate text-xs font-medium text-ink-muted">
                        {clashOf(p, start, end)
                          ? t`Trùng giờ đang chọn`
                          : isKeeper(p)
                            ? t`Phụ trách chuồng này · ${{ taskCount: p.tasks.length }} việc`
                            : t`${{ taskCount: p.tasks.length }} việc trong ngày`}
                      </span>
                    </span>
                  </button>
                ))}
              </div>
            </details>
          )}
          {person && (
            <div className="flex flex-col gap-1.5 pl-[128px]">
              <span className="flex items-center justify-between text-[13px]">
                <span className="font-semibold text-ink">
                  <Trans>Ngày của</Trans> {person.short}
                </span>
                <span
                  className={
                    clash ? 'font-semibold text-[#d70015] dark:text-[#ff6961]' : 'text-ink-muted'
                  }
                >
                  {clash
                    ? t`Trùng: ${{ conflictTitle: clash.task.title ?? t`việc khác` }} ${{ conflictStart: clock(clash.from) }}–${{ conflictEnd: clock(clash.to) }}`
                    : win.from >= win.to
                      ? t`Hết giờ làm hôm nay`
                      : t`Còn rảnh ${{ freeTime: duration(freeOf(person, win)) }} đến 18:00`}
                </span>
              </span>
              <span aria-hidden className="relative block h-3 rounded-full bg-surface-sunken">
                {person.spans.map((s) => (
                  <span
                    key={s.task.id}
                    className="absolute inset-y-0 rounded-full bg-[color-mix(in_srgb,var(--color-ink)_30%,transparent)]"
                    style={{
                      left: linePct(s.from),
                      width: `max(4px, calc(${linePct(s.to)} - ${linePct(s.from)}))`,
                    }}
                  />
                ))}
                <span
                  className={`absolute -inset-y-0.5 rounded-full ring-2 ring-surface ${clash ? 'bg-[#ff3b30]' : 'bg-brand'}`}
                  style={{
                    left: linePct(start),
                    width: `max(6px, calc(${linePct(end)} - ${linePct(start)}))`,
                  }}
                />
              </span>
              <span className="flex justify-between text-[11px] text-ink-muted tabular-nums">
                {['05:00', '07:00', '09:00', '11:00', '13:00', '15:00', '17:00', '19:00'].map(
                  (t) => (
                    <span key={t}>{t}</span>
                  ),
                )}
              </span>
            </div>
          )}
          {!forCows && !isIntake && (
            <details ref={refArea} onToggle={toggleArea} className="relative">
              <summary className={`${summaryReset} ${rowGrid}`}>
                <span className={rowLabel}>
                  <Trans>Khu vực</Trans>
                </span>
                <span className={`${box} text-ink-muted`}>
                  <span className="truncate">{barn?.name ?? t`Cả trại`}</span>
                  <ChevronDown className="ml-auto h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
                </span>
              </summary>
              <div
                role="menu"
                aria-label={t`Khu vực`}
                className={`${menuPanelClass} right-0 w-[280px]`}
              >
                {[{ id: '', name: t`Cả trại`, occupancy: null as number | null }, ...barns].map(
                  (b) => (
                    <button
                      key={b.id || 'farm'}
                      type="button"
                      role="menuitemradio"
                      aria-checked={b.id === barnId}
                      onClick={() => {
                        closeArea();
                        setBarnId(b.id);
                      }}
                      className={`${menuItemClass} bg-transparent text-ink`}
                    >
                      <span className="flex-1 truncate">{b.name}</span>
                      {b.occupancy != null && (
                        <span className="text-xs text-ink-muted tabular-nums">{t`${{ occupancy: b.occupancy }} con`}</span>
                      )}
                      {b.id === barnId && <Check className="h-4 w-4 text-brand-ink" aria-hidden />}
                    </button>
                  ),
                )}
              </div>
            </details>
          )}
          {choices.length > 1 ? (
            <details ref={refLevel} onToggle={toggleLevel} className="relative">
              <summary className={`${summaryReset} ${rowGrid}`}>
                <span className={rowLabel}>
                  <Trans>Duyệt</Trans>
                </span>
                <span className={`${box} gap-2`} style={{ color: LEVEL_TONE[review] }}>
                  <span
                    aria-hidden
                    className="h-2 w-2 rounded-full"
                    style={{ background: LEVEL_TONE[review] }}
                  />
                  {REVIEW_LABEL[review]}
                  <ChevronDown className="ml-auto h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
                </span>
              </summary>
              <div
                role="menu"
                aria-label={t`Mức duyệt`}
                className={`${menuPanelClass} right-0 w-[220px]`}
              >
                {choices.map((l) => (
                  <button
                    key={l}
                    type="button"
                    role="menuitemradio"
                    aria-checked={l === review}
                    onClick={() => {
                      closeLevel();
                      setLevel(l);
                    }}
                    className={`${menuItemClass} bg-transparent text-ink`}
                  >
                    <span
                      aria-hidden
                      className="h-2 w-2 rounded-full"
                      style={{ background: LEVEL_TONE[l] }}
                    />
                    <span className="flex-1">{REVIEW_LABEL[l]}</span>
                    {l === review && <Check className="h-4 w-4 text-brand-ink" aria-hidden />}
                  </button>
                ))}
              </div>
            </details>
          ) : (
            <div className={rowGrid}>
              <span className={rowLabel}>
                <Trans>Duyệt</Trans>
              </span>
              <span
                className={`${box} gap-2 bg-surface-sunken`}
                style={{ color: LEVEL_TONE[review] }}
                title={isIntake ? t`Đối soát với phiếu nhập` : t`Duyệt xong mới ghi bò rời đàn`}
              >
                <Lock className="h-3.5 w-3.5" aria-hidden />
                {REVIEW_LABEL[review]}
              </span>
            </div>
          )}
        </div>
      </div>
    </Dialog>
  );
};
