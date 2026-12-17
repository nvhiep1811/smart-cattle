import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo, useState } from 'react';
import {
  BookOpen,
  CalendarDays,
  CalendarPlus,
  ChevronDown,
  Copy,
  Layers,
  Pencil,
  Save,
  Trash2,
  X,
} from 'lucide-react';
import { ApiError } from '@/api/http';
import { useSearchParams } from 'react-router-dom';
import type { CareScope, CareTaskKind, CareTemplate } from '@/api/tenant/careTemplates';
import {
  glassBackdropClass,
  glassCardClass,
  glassChipClass,
  glassIconButtonClass,
  menuItemClass,
  menuPanelClass,
  panelClass,
} from '@/components/ui/classes';
import { SegmentedTabs } from '@/components/ui/SegmentedTabs';
import { useConfirm } from '@/components/ui/useConfirm';
import { EmptyState } from '@/components/ui/EmptyState';
import { FilterMenu } from '@/components/ui/FilterMenu';
import { glassRoundClass } from '@/components/ui/GlassToolbar';
import { QueryState } from '@/components/ui/QueryState';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';
import {
  useCareTemplates,
  useDeleteCareTemplate,
  useSaveCareTemplate,
} from '@/hooks/queries/tenant/useCareTemplates';
import { useFarmSession } from '@/hooks/useFarmSession';
import {
  KIND,
  KIND_ORDER,
  PROTOCOL_TYPES,
  newKey,
  resize,
  runs,
  toInput,
  totals,
  type Draft,
  type DraftTask,
} from '../careCalendar';
import { CareCalendar, type PickMode } from '../components/CareCalendar';
import { CareDayPanel, CarePanelHeader } from '../components/CareDayPanel';
import { CareTaskForm } from '../components/CareTaskForm';
import { PlanTaskSheet } from '../components/PlanTaskSheet';
import { DuplicateMethodDialog } from '../components/DuplicateMethodDialog';
import { LotTabs } from '../components/LotTabs';
import { MethodPicker } from '../components/MethodPicker';
import { PhaseDialog } from '../components/PhaseBar';
import { ProtocolButton, ProtocolDialog } from '../components/ProtocolDialog';
import { Tooltip } from '@/components/ui/Tooltip';

// Design: "SmartCattle Cổng trang trại" · TemplateStock board (tab "Mẫu chăm sóc", here "Phương pháp chăm sóc").
// One way of raising at a time, iOS style like the barns and lots: a glass toolbar (saved methods, name and the
// icon chain Lưu · Nhân bản · Xoá · Tạo mới), then the day calendar, tinted by phase, whose green head holds the
// phases editor (days and phases in one modal), the kind filter and the quick picks, and the picked day's panel
// built like the cow panel.

/** A new lot method, or a new treatment protocol (a week, judged on its last day). */
const blank = (scope: CareScope): Draft =>
  scope === 'CATTLE'
    ? {
        name: t`Phác đồ mới`,
        lengthDays: 7,
        phases: [{ name: t`Điều trị`, fromDay: 1, toDay: 7 }],
        tasks: [],
        scope,
        protocol: { disease: '', signs: [], assessDay: 7, contagious: false, escalation: null },
      }
    : {
        name: t`Phương pháp mới`,
        lengthDays: 40,
        phases: [{ name: t`Cả kỳ`, fromDay: 1, toDay: 40 }],
        tasks: [],
        scope,
      };

const fromTemplate = (t: CareTemplate): Draft => ({
  id: t.id,
  name: t.name,
  lengthDays: t.lengthDays,
  phases: t.phases,
  tasks: t.tasks.map((task) => ({ ...task, key: newKey() })),
  scope: t.scope,
  protocol: t.protocol ?? null,
  breed: t.breed ?? null,
});

const SCOPES: { key: CareScope; label: string }[] = [
  {
    key: 'LOT',
    get label() {
      return t`Vỗ béo theo lô`;
    },
  },
  {
    key: 'CATTLE',
    get label() {
      return t`Phác đồ điều trị`;
    },
  },
];

const same = (a: Draft, b: Draft) => JSON.stringify(toInput(a)) === JSON.stringify(toInput(b));

/** "Chọn nhanh": the whole length, each phase, each week. */
const QuickPick: React.FC<{ draft: Draft; onPick: (from: number, to: number) => void }> = ({
  draft,
  onPick,
}) => {
  const { t } = useLingui();
  const { ref, close, onToggle } = useDetailsDismiss();
  const weeks = Math.ceil(draft.lengthDays / 7);
  const options = [
    { label: t`Cả kỳ`, from: 1, to: draft.lengthDays },
    ...draft.phases.map((p) => ({ label: p.name, from: p.fromDay, to: p.toDay })),
    ...Array.from({ length: weeks }, (_, i) => ({
      label: t`Tuần ${{ number: i + 1 }}`,
      from: i * 7 + 1,
      to: Math.min(draft.lengthDays, i * 7 + 7),
    })),
  ];
  return (
    <details ref={ref} onToggle={onToggle} className="relative shrink-0">
      <summary
        className={`${glassChipClass} h-9 cursor-pointer list-none font-bold hover:bg-white/24 focus-visible:outline-2 focus-visible:outline-white [&::-webkit-details-marker]:hidden`}
      >
        <Trans>Chọn nhanh</Trans>
        <ChevronDown className="h-4 w-4 text-white/80" aria-hidden />
      </summary>
      <div role="menu" className={`${menuPanelClass} right-0 max-h-[360px] overflow-y-auto`}>
        {options.map((o, i) => (
          <button
            key={i}
            type="button"
            role="menuitem"
            onClick={() => {
              close();
              onPick(o.from, o.to);
            }}
            className={`${menuItemClass} bg-transparent text-ink`}
          >
            <span className="flex-1 truncate">{o.label}</span>
            <span className="text-xs font-medium text-ink-muted tabular-nums">
              {o.from}–{o.to}
            </span>
          </button>
        ))}
      </div>
    </details>
  );
};

const CareMethodsPage: React.FC = () => {
  const { t } = useLingui();
  const { currentFarmId, isLoading: farmLoading, role } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  // Lot methods or treatment protocols; the health book links here with ?scope=CATTLE.
  const [params, setParams] = useSearchParams();
  const scope: CareScope = params.get('scope') === 'CATTLE' ? 'CATTLE' : 'LOT';
  const protocolMode = scope === 'CATTLE';
  const noun = protocolMode ? t`phác đồ` : t`phương pháp`;
  const methods = useCareTemplates(scope);
  const save = useSaveCareTemplate();
  const remove = useDeleteCareTemplate();
  const [confirmDialog, ask] = useConfirm();

  // The method being edited and its last saved state; until one is opened, the last edited method of the list
  // (or a new blank one when there is none).
  const [edit, setEdit] = useState<{ draft: Draft; saved: Draft | null } | null>(null);
  const initial = useMemo(() => {
    if (!methods.data) return null;
    const first = methods.data[0];
    const d = first ? fromTemplate(first) : blank(scope);
    return { draft: d, saved: first ? d : null };
  }, [methods.data, scope]);
  const current = edit ?? initial;
  const draft = current?.draft ?? null;
  const saved = current?.saved ?? null;
  const setDraft = (next: Draft) => setEdit({ draft: next, saved });
  const [picked, setPicked] = useState<number[]>([1]);
  const [anchor, setAnchor] = useState(1);
  const [panel, setPanel] = useState<'day' | 'add' | { edit: string }>('day');
  const [repeating, setRepeating] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [kind, setKind] = useState<CareTaskKind | 'all'>('all');
  const [duplicating, setDuplicating] = useState(false);
  const [editingPhases, setEditingPhases] = useState(false);
  const [editingProtocol, setEditingProtocol] = useState(false);

  const dirty = !!draft && (!saved || !same(draft, saved));
  const sum = useMemo(() => (draft ? totals(draft) : { work: 0, marks: 0 }), [draft]);
  const selected = useMemo(() => new Set(picked), [picked]);
  const shownTasks = useMemo(
    () =>
      draft ? (kind === 'all' ? draft.tasks : draft.tasks.filter((t) => t.kind === kind)) : [],
    [draft, kind],
  );

  const open = async (next: Draft, isSaved: boolean) => {
    if (
      dirty &&
      !(await ask({
        title: t`Bỏ thay đổi chưa lưu?`,
        body: t`Các sửa đổi của “${{ draftName: draft?.name ?? '' }}” sẽ mất nếu chuyển sang phương pháp khác.`,
        confirm: t`Bỏ thay đổi`,
        danger: true,
      }))
    )
      return;
    setEdit({ draft: next, saved: isSaved ? next : null });
    setPicked([1]);
    setAnchor(1);
    setPanel('day');
    setRepeating(false);
    setError(null);
  };

  /** Lot methods or treatment protocols: the list, the new blank and the task types change with it. */
  const switchScope = async (next: CareScope) => {
    if (next === scope) return;
    if (
      dirty &&
      !(await ask({
        title: t`Bỏ thay đổi chưa lưu?`,
        body: t`Các sửa đổi của “${{ draftName: draft?.name ?? '' }}” sẽ mất nếu chuyển sang loại khác.`,
        confirm: t`Bỏ thay đổi`,
        danger: true,
      }))
    )
      return;
    setEdit(null);
    setPicked([1]);
    setAnchor(1);
    setPanel('day');
    setError(null);
    setParams(next === 'CATTLE' ? { scope: next } : {}, { replace: true });
  };

  const pick = (day: number, mode: PickMode) => {
    // A lot method opens its sheet once a drag is let go (onPickRange) or from the day's panel; a protocol's form
    // follows the picks as they come.
    setPanel(mode === 'single' || !protocolMode ? 'day' : 'add');
    if (mode === 'range') {
      const [a, b] = anchor <= day ? [anchor, day] : [day, anchor];
      setPicked(Array.from({ length: b - a + 1 }, (_, i) => a + i));
    } else if (mode === 'toggle') {
      setPicked((prev) => (prev.includes(day) ? prev.filter((d) => d !== day) : [...prev, day]));
      setAnchor(day);
    } else {
      setPicked([day]);
      setAnchor(day);
    }
  };

  const update = (fn: (d: Draft) => Draft) => {
    if (draft) setDraft(fn(draft));
  };
  const putTasks = (tasks: DraftTask[], replacing?: string) =>
    update((d) => ({ ...d, tasks: [...d.tasks.filter((t) => t.key !== replacing), ...tasks] }));
  const dropTask = (key: string) =>
    update((d) => ({ ...d, tasks: d.tasks.filter((t) => t.key !== key) }));

  const saveError = (e: unknown) =>
    setError(
      e instanceof ApiError && e.status === 400
        ? t`Kiểm tra lại: việc và giai đoạn phải nằm trong số ngày của phương pháp.`
        : t`Chưa lưu được. Thử lại sau.`,
    );

  const submit = async () => {
    if (!draft || !owner) return;
    setError(null);
    if (protocolMode && !draft.protocol?.disease.trim()) {
      setError(t`Ghi tên bệnh mà phác đồ này điều trị.`);
      return;
    }
    try {
      const result = await save.mutateAsync({ id: draft.id, body: toInput(draft) });
      const next = { ...draft, id: result.id };
      setEdit({ draft: next, saved: next });
    } catch (e) {
      saveError(e);
    }
  };

  /** Saves a copy under a new name (with the edits on screen) and opens it. */
  const duplicate = async (name: string) => {
    if (!draft) return;
    setError(null);
    try {
      const copy = { ...draft, id: undefined, name };
      const result = await save.mutateAsync({ body: toInput(copy) });
      const next = { ...copy, id: result.id };
      setEdit({ draft: next, saved: next });
      setDuplicating(false);
    } catch (e) {
      saveError(e);
      setDuplicating(false);
    }
  };

  const drop = async () => {
    if (!draft) return;
    if (!draft.id) {
      // Never saved: just leave it.
      void open(
        methods.data?.[0] ? fromTemplate(methods.data[0]) : blank(scope),
        !!methods.data?.[0],
      );
      return;
    }
    const ok = await ask({
      title: t`Xoá phương pháp?`,
      body: (
        <>
          <strong className="text-ink">{draft.name}</strong>{' '}
          <Trans>sẽ bị xoá. Các lô đã áp vẫn giữ bản lịch của mình.</Trans>
        </>
      ),
      confirm: t`Xoá phương pháp`,
      icon: Trash2,
      danger: true,
    });
    if (!ok) return;
    try {
      await remove.mutateAsync(draft.id);
    } catch {
      setError(t`Chưa xoá được phương pháp. Thử lại sau.`);
      return;
    }
    const rest = (methods.data ?? []).filter((m) => m.id !== draft.id);
    const next = rest[0] ? fromTemplate(rest[0]) : blank(scope);
    setEdit({ draft: next, saved: rest[0] ? next : null });
    setPicked([1]);
    setPanel('day');
  };

  if (!farmLoading && !currentFarmId) {
    return (
      <div className="flex h-full items-center justify-center bg-ground p-8">
        <EmptyState
          icon={<BookOpen className="h-6 w-6" />}
          title={t`Tài khoản chưa thuộc trang trại nào`}
          description={t`Phương pháp chăm sóc theo từng trang trại.`}
        />
      </div>
    );
  }

  const editing =
    typeof panel === 'object' ? draft?.tasks.find((t) => t.key === panel.edit) : undefined;
  const sortedPick = [...picked].sort((a, b) => a - b);
  const firstDay = sortedPick[0] ?? 1;
  const closeForm = () => {
    setPanel('day');
    setPicked([firstDay]);
  };
  const icon = (
    label: string,
    onClick: () => void,
    Icon: typeof Save,
    extra = '',
    disabled = false,
  ) => (
    <Tooltip label={label} align="end">
      <button
        type="button"
        onClick={onClick}
        disabled={disabled}
        aria-label={label}
        className={`${glassRoundClass} disabled:cursor-not-allowed disabled:opacity-40 ${extra}`}
      >
        <Icon className="h-[18px] w-[18px]" aria-hidden />
      </button>
    </Tooltip>
  );

  return (
    <section
      aria-label={t`Phương pháp chăm sóc`}
      className="relative isolate flex h-full min-h-0 flex-col bg-ground"
    >
      <h1 className="sr-only">
        <Trans>Phương pháp chăm sóc</Trans>
      </h1>
      {/* Colour field behind the glass toolbar; this part of the page does not scroll. */}
      <div
        aria-hidden
        className={`${glassBackdropClass} pointer-events-none absolute inset-x-0 top-0 -z-10 h-[420px]`}
      />
      <LotTabs />
      <QueryState
        isLoading={methods.isLoading || !draft}
        error={methods.error}
        onRetry={() => void methods.refetch()}
      >
        {draft && (
          <>
            {/* Glass toolbar: the saved methods, name, days, phases and the icon chain. */}
            <div className="shrink-0 px-4 pt-3">
              <div
                role="toolbar"
                aria-label={t`Công cụ phương pháp`}
                className={`${glassCardClass} flex flex-wrap items-center gap-2 bg-white/92! p-2 dark:bg-[#111714]/92!`}
              >
                <SegmentedTabs
                  label={t`Loại`}
                  value={scope}
                  onChange={(next) => void switchScope(next)}
                  tabs={SCOPES}
                />
                <MethodPicker
                  methods={methods.data ?? []}
                  currentId={draft.id}
                  label={saved ? saved.name : protocolMode ? t`Phác đồ mới` : t`Phương pháp mới`}
                  onOpen={(id) => {
                    const t = methods.data?.find((m) => m.id === id);
                    if (t) void open(fromTemplate(t), true);
                  }}
                />
                {protocolMode && draft.protocol && (
                  <ProtocolButton
                    protocol={draft.protocol}
                    onClick={() => setEditingProtocol(true)}
                  />
                )}
                {/* A protocol is named by its disease, typed in its protocol dialog; only lot methods take a name here. */}
                {!protocolMode && (
                  <label className="flex h-10 min-w-[200px] flex-1 items-center gap-2 rounded-full bg-[color-mix(in_srgb,var(--color-ink)_6%,transparent)] px-4 sm:max-w-[280px]">
                    <span className="shrink-0 text-[13px] text-ink-muted">
                      <Trans>Tên</Trans>
                    </span>
                    <input
                      value={draft.name}
                      maxLength={150}
                      readOnly={!owner}
                      onChange={(e) => update((d) => ({ ...d, name: e.target.value }))}
                      aria-label={t`Tên ${noun}`}
                      placeholder={t`Nhập tên ${noun}`}
                      className="min-w-0 flex-1 border-0 bg-transparent text-[15px] font-bold text-ink outline-none"
                    />
                  </label>
                )}
                {!protocolMode && (
                  // The breed the method is for: intake suggests the method of the breed coming in.
                  <label className="flex h-10 min-w-[170px] items-center gap-2 rounded-full bg-[color-mix(in_srgb,var(--color-ink)_6%,transparent)] px-4 sm:max-w-[220px]">
                    <span className="shrink-0 text-[13px] text-ink-muted">
                      <Trans>Giống</Trans>
                    </span>
                    <input
                      value={draft.breed ?? ''}
                      maxLength={100}
                      readOnly={!owner}
                      placeholder={t`Tất cả giống`}
                      onChange={(e) => update((d) => ({ ...d, breed: e.target.value }))}
                      aria-label={t`Giống bò của phương pháp`}
                      className="min-w-0 flex-1 border-0 bg-transparent text-[15px] font-bold text-ink outline-none placeholder:font-medium placeholder:text-ink-placeholder"
                    />
                  </label>
                )}
                {owner && (
                  <span className="ml-auto flex shrink-0 items-center gap-1.5">
                    {icon(
                      dirty ? t`Lưu thay đổi` : t`Đã lưu`,
                      () => void submit(),
                      Save,
                      dirty ? 'bg-brand! text-on-brand! ring-white/25! hover:bg-brand-hover!' : '',
                      !dirty || save.isPending || draft.name.trim() === '',
                    )}
                    {icon(t`Nhân bản`, () => setDuplicating(true), Copy, '', save.isPending)}
                    {icon(
                      t`Xoá ${noun}`,
                      () => void drop(),
                      Trash2,
                      'text-[#d70015]! dark:text-[#ff6961]!',
                      remove.isPending,
                    )}
                    {icon(
                      protocolMode ? t`Tạo phác đồ mới` : t`Tạo lịch mới`,
                      () => void open(blank(scope), false),
                      CalendarPlus,
                    )}
                  </span>
                )}
              </div>
              {error && (
                <p
                  role="alert"
                  className="m-0 mt-2 rounded-xl bg-[#fff1f0] px-4 py-2 text-sm font-semibold text-[#d70015] dark:bg-[#3a1210] dark:text-[#ff6961]"
                >
                  {error}
                </p>
              )}
            </div>

            <div className="grid min-h-0 flex-1 gap-4 px-4 pb-4 pt-4 lg:grid-cols-[minmax(0,1fr)_360px]">
              {/* The calendar as a card like the day panel: green head band with the range, its size, the kind
                  filter and the quick picks, then the days. */}
              <section
                aria-label={t`Ngày 1 – ${{ lengthDays: draft.lengthDays }}`}
                className={`${panelClass} flex min-h-0 min-w-0 flex-col bg-surface`}
              >
                <CarePanelHeader
                  tile={<CalendarDays className="h-[22px] w-[22px]" aria-hidden />}
                  title={t`Ngày 1 – ${{ lengthDays: draft.lengthDays }}`}
                  sub={
                    t`${{ phaseCount: draft.phases.length }} giai đoạn · ${{ workCount: sum.work }} việc · ${{ markCount: sum.marks }} mốc` +
                    (dirty ? t` · chưa lưu` : '')
                  }
                  actions={
                    <>
                      {owner && (
                        <button
                          type="button"
                          onClick={() => setEditingPhases(true)}
                          aria-label={t`Sửa số ngày và giai đoạn`}
                          title={t`Sửa số ngày và giai đoạn`}
                          className={glassIconButtonClass}
                        >
                          <Pencil className="h-4 w-4" aria-hidden />
                        </button>
                      )}
                      <FilterMenu
                        variant="band"
                        label={t`Lọc loại việc`}
                        value={kind}
                        allKey="all"
                        onChange={setKind}
                        options={[
                          {
                            key: 'all',
                            label: t`Mọi việc`,
                            icon: Layers,
                            count: draft.tasks.length,
                          },
                          ...KIND_ORDER.filter(
                            (k) => !protocolMode || (k !== 'FEED' && k !== 'WATER'),
                          ).map((k) => ({
                            key: k,
                            label: KIND[k].label,
                            swatch: KIND[k].color,
                            count: draft.tasks.filter((t) => t.kind === k).length,
                          })),
                        ]}
                      />
                      <QuickPick
                        draft={draft}
                        onPick={(from, to) => {
                          setPicked(Array.from({ length: to - from + 1 }, (_, i) => from + i));
                          setAnchor(from);
                          setPanel(to > from ? 'add' : 'day');
                        }}
                      />
                    </>
                  }
                />
                <div className="min-h-0 flex-1 overflow-y-auto">
                  <CareCalendar
                    flush
                    lengthDays={draft.lengthDays}
                    tasks={shownTasks}
                    phases={draft.phases}
                    selected={selected}
                    onPick={pick}
                    onPickRange={
                      owner && !protocolMode
                        ? (a, b) => {
                            setPicked(Array.from({ length: b - a + 1 }, (_, i) => a + i));
                            setAnchor(a);
                            setPanel('add');
                          }
                        : undefined
                    }
                  />
                  {picked.length > 1 && (
                    <div
                      role="status"
                      className="pointer-events-none sticky bottom-4 z-10 -mb-2 mt-4 flex justify-center px-4"
                    >
                      <span className="pointer-events-auto flex h-11 items-center gap-3 rounded-full bg-[#1c1c1e]/92 pl-5 pr-1.5 text-[14px] text-white shadow-[0_14px_36px_-12px_rgba(0,0,0,.5)] ring-1 ring-white/10">
                        <strong className="font-bold tabular-nums">
                          <Trans>Đang chọn</Trans> {picked.length} <Trans>ngày</Trans>
                        </strong>
                        <span className="text-white/65 tabular-nums">
                          {runs(picked).length === 1
                            ? t`Ngày ${firstDay} → ${{ lastDay: sortedPick.at(-1) }}`
                            : t`${{ rangeCount: runs(picked).length }} khoảng ngày`}
                        </span>
                        <button
                          type="button"
                          onClick={closeForm}
                          aria-label={t`Bỏ chọn`}
                          title={t`Bỏ chọn`}
                          className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-full border-0 bg-white/14 text-white hover:bg-white/24"
                        >
                          <X className="h-4 w-4" aria-hidden />
                        </button>
                      </span>
                    </div>
                  )}
                </div>
                <p className="m-0 shrink-0 border-t border-line px-4 py-3 text-xs text-ink-muted">
                  <Trans>
                    Kéo qua các ô để chọn nhiều ngày · Shift chọn một dải · ⌘ / Ctrl chọn thêm từng
                    ngày.
                  </Trans>
                </p>
              </section>

              <aside
                aria-label={t`Ngày đang chọn`}
                className={`${panelClass} flex min-h-0 flex-col bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))]`}
              >
                {(panel === 'day' && picked.length === 1) || !protocolMode ? (
                  <CareDayPanel
                    draft={draft}
                    day={firstDay}
                    editable={owner}
                    repeating={repeating}
                    onToggleRepeating={() => setRepeating((r) => !r)}
                    onAdd={() => setPanel('add')}
                    onEdit={(t) => setPanel({ edit: t.key })}
                    onRemove={(t) => dropTask(t.key)}
                  />
                ) : (
                  <>
                    <CarePanelHeader
                      tile={editing ? KIND[editing.kind].label.slice(0, 1) : picked.length}
                      title={
                        editing
                          ? editing.title
                          : t`${{ selectedCount: picked.length }} ngày đang chọn`
                      }
                      sub={
                        editing
                          ? t`Ngày ${{ fromDay: editing.fromDay }} → ${{ toDay: editing.toDay }}`
                          : t`Ngày ${firstDay} → ${{ lastDay: sortedPick.at(-1) }} của phương pháp`
                      }
                      onClose={closeForm}
                      closeLabel={editing ? t`Đóng` : t`Bỏ chọn`}
                    />
                    <div className="flex min-h-0 flex-1 flex-col">
                      {owner ? (
                        <CareTaskForm
                          key={editing?.key ?? sortedPick.join(',')}
                          days={sortedPick}
                          editing={editing}
                          lengthDays={draft.lengthDays}
                          types={protocolMode ? PROTOCOL_TYPES : undefined}
                          byWeight={protocolMode}
                          onSubmit={(tasks) => {
                            putTasks(tasks, editing?.key);
                            closeForm();
                          }}
                          onDelete={
                            editing
                              ? () => {
                                  dropTask(editing.key);
                                  setPanel('day');
                                }
                              : undefined
                          }
                          onCancel={closeForm}
                        />
                      ) : (
                        <p className="m-0 px-4 pt-4 text-sm text-ink-muted">
                          <Trans>Chỉ chủ trại sửa được phương pháp.</Trans>
                        </p>
                      )}
                    </div>
                  </>
                )}
              </aside>
            </div>
          </>
        )}
      </QueryState>

      {editingProtocol && draft?.protocol && (
        <ProtocolDialog
          name={draft.name}
          protocol={draft.protocol}
          lengthDays={draft.lengthDays}
          editable={owner}
          onSave={(protocol) => {
            // A protocol is named by its disease: renamed when the disease changes, so a copy keeps the name it got.
            update((d) => ({
              ...d,
              protocol,
              name: protocol.disease !== d.protocol?.disease ? protocol.disease : d.name,
            }));
            setEditingProtocol(false);
          }}
          onClose={() => setEditingProtocol(false)}
        />
      )}
      {owner && !protocolMode && draft && panel !== 'day' && (
        <PlanTaskSheet
          key={editing?.key ?? sortedPick.join(',')}
          lotName={draft.name.trim() || t`Phương pháp mới`}
          lengthDays={draft.lengthDays}
          from={editing ? editing.fromDay : firstDay}
          to={editing ? editing.toDay : (sortedPick.at(-1) ?? firstDay)}
          editing={editing}
          onSave={(tasks) => {
            putTasks(
              tasks.map((task, i) => ({
                ...task,
                key: i === 0 && editing ? editing.key : newKey(),
              })),
              editing?.key,
            );
            closeForm();
          }}
          onRemove={
            editing
              ? () => {
                  dropTask(editing.key);
                  setPanel('day');
                }
              : undefined
          }
          onClose={closeForm}
        />
      )}
      {editingPhases && draft && (
        <PhaseDialog
          methodName={draft.name}
          lengthDays={draft.lengthDays}
          phases={draft.phases}
          lastTaskDay={Math.max(0, ...draft.tasks.map((t) => t.toDay))}
          onSave={(lengthDays, phases) => {
            update((d) => ({ ...resize(d, lengthDays), phases }));
            setPicked((prev) => prev.filter((day) => day <= lengthDays));
            setEditingPhases(false);
          }}
          onClose={() => setEditingPhases(false)}
        />
      )}
      {confirmDialog}
      {duplicating && draft && (
        <DuplicateMethodDialog
          source={draft.name}
          taken={[...(methods.data ?? []).map((m) => m.name), draft.name]}
          busy={save.isPending}
          onConfirm={(name) => void duplicate(name)}
          onClose={() => setDuplicating(false)}
        />
      )}
    </section>
  );
};

export default CareMethodsPage;
