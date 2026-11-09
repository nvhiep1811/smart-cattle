import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import {
  ArrowRightLeft,
  BadgeDollarSign,
  Ban,
  CircleAlert,
  Layers,
  Loader2,
  LogIn,
  LogOut,
  Pill,
  Scale,
  Search,
  Stethoscope,
  Syringe,
  Thermometer,
  Truck,
  X,
  type LucideIcon,
} from 'lucide-react';
import type { HistoryEvent } from '@/api/tenant/history';
import type { CowEconomics } from '@/api/tenant/lotEconomics';
import { glassBackdropClass, panelClass } from '@/components/ui/classes';
import { EmptyState } from '@/components/ui/EmptyState';
import { GlassToolbar } from '@/components/ui/GlassToolbar';
import { GroupedListbox } from '@/components/ui/GroupedListbox';
import { PanelPager } from '@/components/ui/PanelPager';
import { QueryState } from '@/components/ui/QueryState';
import { SegmentedTabs } from '@/components/ui/SegmentedTabs';
import { useCowLog, useLotBoard, useLotEconomics, useLotLog } from '@/hooks/queries/tenant/useLots';
import { useFarmSession } from '@/hooks/useFarmSession';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { lotRows, type LotRow } from '@/modules/tenant/lots/lotLabels';
import { kgOf, moneyOf } from '@/modules/tenant/lots/lotProfit';

// Hồ sơ đàn bò: the lots are only the picker, so they take the narrow sheet on the left; the picked lot's record is
// what is read, so it takes the wide sheet: its numbers, its history (cows coming in, weighing days, reports,
// decisions, vaccines, moves, sales) and its cows. A cow opens its log beside the table: every weighing, temperature,
// medicine, vaccine and move with its time and who recorded it, up to its sale or exit.

type Tab = 'live' | 'sold';
type View = 'log' | 'cows';

const LOOK: Record<HistoryEvent['kind'], { icon: LucideIcon; color: string }> = {
  INTAKE: { icon: Truck, color: '#4b5d8a' },
  JOIN: { icon: LogIn, color: '#4b5d8a' },
  LEAVE: { icon: LogOut, color: '#71717a' },
  WEIGH: { icon: Scale, color: '#0f766e' },
  TEMP: { icon: Thermometer, color: '#0369a1' },
  REPORT: { icon: CircleAlert, color: '#dc2626' },
  CASE: { icon: Stethoscope, color: '#ea580c' },
  TREAT: { icon: Pill, color: '#ea580c' },
  VACCINE: { icon: Syringe, color: '#7c3aed' },
  MOVE: { icon: ArrowRightLeft, color: '#0369a1' },
  SALE: { icon: BadgeDollarSign, color: '#15803d' },
  EXIT: { icon: Ban, color: '#475569' },
};
const STATE: Record<string, string> = {
  get ACTIVE() {
    return t`Đang nuôi`;
  },
  get SOLD() {
    return t`Đã bán`;
  },
  get EXITED() {
    return t`Chết, loại`;
  },
};
const COWS =
  'md:grid-cols-[minmax(120px,1fr)_minmax(0,1fr)_minmax(0,1fr)_84px_56px_minmax(0,1.1fr)]';
const pad = (n: number) => String(n).padStart(2, '0');
const isoToday = () => {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
};
const dmy = (d: string | null | undefined) =>
  d ? `${d.slice(8, 10)}/${d.slice(5, 7)}/${d.slice(0, 4)}` : '—';

/** A history, flat on its sheet: the time, the kind's tinted icon, what happened, its detail and who recorded it. */
const LogList: React.FC<{
  events: HistoryEvent[] | undefined;
  loading: boolean;
  failed: boolean;
  onCow?: (id: string) => void;
}> = ({ events, loading, failed, onCow }) => {
  if (loading)
    return (
      <div className="flex min-h-24 items-center justify-center">
        <Loader2 className="h-5 w-5 animate-spin text-ink-muted" aria-hidden />
      </div>
    );
  if (failed)
    return (
      <p className="m-0 px-5 py-4 text-[14px] text-danger">
        <Trans>Chưa tải được lịch sử.</Trans>
      </p>
    );
  if (!events?.length)
    return (
      <p className="m-0 px-5 py-4 text-[14px] text-ink-muted">
        <Trans>Chưa có ghi nhận nào.</Trans>
      </p>
    );
  return (
    <ol className="m-0 list-none p-0">
      {events.map((e, i) => {
        const look = LOOK[e.kind] ?? LOOK.CASE;
        const Icon = look.icon;
        return (
          <li
            key={`${e.at}-${i}`}
            className="flex gap-3.5 border-b border-line px-5 py-3 last:border-b-0"
          >
            <span className="flex w-[76px] shrink-0 flex-col pt-0.5 text-[13px] font-semibold tabular-nums text-ink">
              {e.at.slice(11, 16)}
              <span className="text-[11.5px] font-medium text-ink-muted">{dmy(e.at)}</span>
            </span>
            <span
              aria-hidden
              className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-[9px]"
              style={{
                color: look.color,
                background: `color-mix(in srgb, ${look.color} 12%, var(--color-surface))`,
              }}
            >
              <Icon className="h-4 w-4" />
            </span>
            <span className="flex min-w-0 flex-1 flex-col gap-0.5">
              {e.cattleId && onCow ? (
                <button
                  type="button"
                  onClick={() => onCow(e.cattleId!)}
                  className="cursor-pointer border-0 bg-transparent p-0 text-left text-[14.5px] font-semibold text-ink hover:underline"
                >
                  {e.title}
                </button>
              ) : (
                <span className="text-[14.5px] font-semibold text-ink">{e.title}</span>
              )}
              {e.detail && (
                <span className="text-[13px] leading-[18px] text-ink-muted">{e.detail}</span>
              )}
              {e.by && <span className="text-[12.5px] text-ink-muted">{e.by}</span>}
            </span>
          </li>
        );
      })}
    </ol>
  );
};

export const CattleListPage: React.FC = () => {
  const { t } = useLingui();
  const { role } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const board = useLotBoard();
  const [params, setParams] = useSearchParams();
  const [query, setQuery] = useState('');
  const today = isoToday();
  const rows = useMemo(() => (board.data ? lotRows(board.data, today) : []), [board.data, today]);
  const tab: Tab = params.get('tab') === 'sold' ? 'sold' : 'live';
  const needle = query.trim().toLocaleLowerCase('vi');
  const inTab = rows.filter((r) => (tab === 'sold') === r.done);
  const shown = inTab.filter(
    (r) => !needle || `${r.lot.name ?? ''} ${r.code}`.toLocaleLowerCase('vi').includes(needle),
  );
  const picked = shown.find((r) => r.lot.id === params.get('lot')) ?? shown[0] ?? null;
  const at = picked ? shown.indexOf(picked) : -1;
  const set = (next: Record<string, string | null>) => {
    const p = new URLSearchParams(params);
    for (const [k, v] of Object.entries(next)) {
      if (v == null) p.delete(k);
      else p.set(k, v);
    }
    setParams(p, { replace: true });
  };
  const pick = (r: LotRow) => set({ lot: r.lot.id ?? null, cow: null });

  if (!owner) {
    return (
      <div className="flex h-full items-center justify-center bg-ground p-8">
        <EmptyState
          icon={<Layers className="h-6 w-6" />}
          title={t`Chỉ chủ trại xem hồ sơ đàn bò`}
        />
      </div>
    );
  }

  return (
    <section
      aria-label={t`Hồ sơ đàn bò`}
      className="relative isolate flex h-full min-h-0 flex-col bg-ground"
    >
      <h1 className="sr-only">
        <Trans>Hồ sơ đàn bò</Trans>
      </h1>
      <div
        aria-hidden
        className={`${glassBackdropClass} pointer-events-none absolute inset-x-0 top-0 -z-10 h-[420px]`}
      />
      <GlassToolbar
        label={t`Công cụ hồ sơ đàn bò`}
        query={query}
        onQuery={setQuery}
        searchLabel={t`Tìm lô`}
        hidden={false}
        stuck={false}
        onReveal={() => undefined}
        actions={
          <SegmentedTabs
            label={t`Lô`}
            value={tab}
            onChange={(t) => set({ tab: t === 'sold' ? 'sold' : null, lot: null, cow: null })}
            tabs={[
              {
                key: 'live' as Tab,
                label: t`Đang nuôi`,
                count: rows.filter((r) => !r.done).length,
              },
              { key: 'sold' as Tab, label: t`Đã bán`, count: rows.filter((r) => r.done).length },
            ]}
          />
        }
      />
      <QueryState
        isLoading={board.isLoading}
        error={board.error}
        onRetry={() => void board.refetch()}
      >
        <div className="grid min-h-0 flex-1 gap-4 px-4 pb-4 lg:grid-cols-[340px_minmax(0,1fr)]">
          <aside
            aria-label={t`Các lô`}
            className={`${panelClass} flex min-h-0 flex-col bg-surface`}
          >
            <CarePanelHeader
              tile={<span className="text-[17px] tabular-nums">{shown.length}</span>}
              title={tab === 'sold' ? t`Lô đã bán` : t`Lô đang nuôi`}
              sub={
                tab === 'sold'
                  ? t`Lịch sử và giá bán từng lô`
                  : t`${inTab.reduce((t, r) => t + r.heads, 0)} con trong ${inTab.length} lô`
              }
            />
            <GroupedListbox
              groups={[
                {
                  key: tab,
                  name: tab === 'sold' ? t`Đã bán` : t`Đang nuôi`,
                  color: tab === 'sold' ? '#64748b' : '#00875a',
                  items: shown,
                },
              ]}
              grid="md:grid-cols-[minmax(0,1fr)_auto]"
              getKey={(r) => r.lot.id ?? r.code}
              selectedKey={picked?.lot.id}
              onPick={pick}
              empty={
                <EmptyState
                  icon={<Layers className="h-6 w-6" />}
                  title={
                    needle
                      ? t`Không có lô nào khớp`
                      : tab === 'sold'
                        ? t`Chưa có lô nào bán xong`
                        : t`Chưa có lô đang nuôi`
                  }
                  description={
                    tab === 'sold'
                      ? t`Lô tự chuyển sang đây khi con cuối cùng được bán hoặc loại.`
                      : undefined
                  }
                />
              }
              renderRow={(r) => (
                <>
                  <span className="flex min-w-0 items-center gap-3">
                    <span className="inline-flex h-9 min-w-9 shrink-0 items-center justify-center rounded-[10px] bg-[color-mix(in_srgb,var(--color-brand)_12%,var(--color-surface))] px-1 text-[12px] font-extrabold text-brand-ink">
                      {r.code}
                    </span>
                    <span className="flex min-w-0 flex-col">
                      <span className="truncate text-[15px] font-bold text-ink">{r.lot.name}</span>
                      <span className="truncate text-[12.5px] text-ink-muted tabular-nums">
                        {r.done ? t`${r.intake} con` : t`${r.heads} con`} <Trans>· nhập</Trans>{' '}
                        {dmy(r.lot.startDate)}
                      </span>
                    </span>
                  </span>
                  <span className="flex flex-col items-end text-[13px] tabular-nums">
                    <span className="font-semibold text-ink">
                      {r.done ? t`Đã bán` : r.length ? `${r.day}/${r.length}` : t`ngày ${r.day}`}
                    </span>
                    {r.cases > 0 && (
                      <span className="font-semibold text-warning">
                        {r.cases} <Trans>ốm</Trans>
                      </span>
                    )}
                  </span>
                </>
              )}
            />
          </aside>
          <section
            aria-label={t`Hồ sơ lô`}
            className={`${panelClass} flex min-h-0 min-w-0 flex-col bg-surface`}
          >
            {picked?.lot.id ? (
              <LotRecord
                key={picked.lot.id}
                row={picked}
                position={`${at + 1}/${shown.length}`}
                onPrev={at > 0 ? () => pick(shown[at - 1]) : undefined}
                onNext={at < shown.length - 1 ? () => pick(shown[at + 1]) : undefined}
                cowId={params.get('cow')}
                onCow={(id) => set({ cow: id })}
                onCloseCow={() => set({ cow: null })}
              />
            ) : (
              <div className="flex flex-1 items-center justify-center p-8">
                <EmptyState
                  icon={<Layers className="h-6 w-6" />}
                  title={t`Chọn một lô`}
                  description={t`Lịch sử, các con và nhật ký từng con hiện ở đây.`}
                />
              </div>
            )}
          </section>
        </div>
      </QueryState>
    </section>
  );
};

const LotRecord: React.FC<{
  row: LotRow;
  position: string;
  onPrev?: () => void;
  onNext?: () => void;
  cowId: string | null;
  onCow: (id: string) => void;
  onCloseCow: () => void;
}> = ({ row, position, onPrev, onNext, cowId, onCow, onCloseCow }) => {
  const { t } = useLingui();
  const lotId = row.lot.id!;
  const economics = useLotEconomics(lotId, true);
  const log = useLotLog(lotId);
  const [view, setView] = useState<View>(cowId ? 'cows' : 'log');
  const [query, setQuery] = useState('');
  const cows = economics.data?.cows ?? [];
  const needle = query.trim().toLocaleLowerCase('vi');
  const shownCows = cows.filter((c) => !needle || c.code.toLocaleLowerCase('vi').includes(needle));
  const cow = cows.find((c) => c.cattleId === cowId) ?? null;
  const live = cows.filter((c) => c.status === 'ACTIVE' && !c.leftOn);
  const sold = cows.filter((c) => c.status === 'SOLD');
  const soldKg = sold.reduce((t, c) => t + (c.saleWeightKg ?? 0), 0);
  const soldAmount = sold.reduce((t, c) => t + (c.saleAmount ?? 0), 0);
  const mean = (list: CowEconomics[], f: (c: CowEconomics) => number | null | undefined) => {
    const v = list.map(f).filter((x): x is number => x != null);
    return v.length ? v.reduce((t, x) => t + x, 0) / v.length : null;
  };
  const facts: [string, string, string][] = [
    [t`Số con`, t`${cows.length} con`, t`${live.length} đang ở lô`],
    [
      t`Cân vào → hiện tại`,
      `${kgOf(mean(cows, (c) => c.intakeWeightKg))} → ${kgOf(mean(live, (c) => c.lastWeightKg))} kg`,
      t`tăng ${(mean(cows, (c) => c.adgKgPerDay) ?? 0).toLocaleString('vi-VN', { maximumFractionDigits: 2 })} kg/ngày`,
    ],
    [
      t`Lần ốm`,
      t`${cows.reduce((t, c) => t + c.healthCases, 0)} lần`,
      t`${cows.filter((c) => c.healthCases > 0).length} con từng ốm`,
    ],
    [
      t`Đã bán`,
      sold.length ? t`${sold.length} con` : t`chưa bán`,
      sold.length
        ? t`${moneyOf(soldKg ? soldAmount / soldKg : 0)}đ/kg · ${kgOf(soldKg / sold.length)} kg`
        : '—',
    ],
  ];

  return (
    <>
      <CarePanelHeader
        tile={<span className="text-[14px]">{row.code}</span>}
        title={row.lot.name ?? t`Lô`}
        sub={`${t`nhập ${dmy(row.lot.startDate)}`}${row.lot.expectedEndDate ? t` · xuất dự kiến ${dmy(row.lot.expectedEndDate)}` : ''} · ${row.done ? t`đã bán` : t`ngày ${row.day}` + (row.length ? `/${row.length}` : '')}`}
        actions={
          <PanelPager
            position={position}
            prevLabel={t`Lô trước`}
            nextLabel={t`Lô sau`}
            onPrev={onPrev}
            onNext={onNext}
          />
        }
      />
      <div className="grid shrink-0 grid-cols-2 border-b border-line sm:grid-cols-4">
        {facts.map(([k, v, sub], i) => (
          <div
            key={k}
            className={`flex min-w-0 flex-col gap-0.5 px-5 py-3 ${i ? 'sm:border-l sm:border-line' : ''}`}
          >
            <span className="text-[12.5px] text-ink-muted">{k}</span>
            <strong className="truncate text-[18px] font-extrabold text-ink tabular-nums">
              {v}
            </strong>
            <span className="truncate text-[12px] text-ink-muted tabular-nums">{sub}</span>
          </div>
        ))}
      </div>
      <div className="flex h-[52px] shrink-0 items-center justify-between gap-3 border-b border-line px-5">
        <SegmentedTabs
          label="Xem"
          value={view}
          onChange={setView}
          tabs={[
            { key: 'log' as View, label: t`Lịch sử lô` },
            { key: 'cows' as View, label: t`Các con`, count: cows.length },
          ]}
        />
        {view === 'cows' && (
          <label className="flex h-10 w-[220px] items-center gap-2 rounded-[11px] bg-surface-sunken px-3 text-ink-muted">
            <Search className="h-4 w-4 shrink-0" aria-hidden />
            <span className="sr-only">
              <Trans>Tìm mã bò</Trans>
            </span>
            <input
              type="search"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder={t`Tìm mã bò`}
              className="min-w-0 flex-1 border-0 bg-transparent text-[14px] text-ink outline-none"
            />
          </label>
        )}
      </div>
      {view === 'log' ? (
        <div className="min-h-0 flex-1 overflow-y-auto">
          <LogList
            events={log.data}
            loading={log.isLoading}
            failed={log.isError}
            onCow={(id) => {
              setView('cows');
              onCow(id);
            }}
          />
        </div>
      ) : (
        <div className={`grid min-h-0 flex-1 ${cowId ? 'xl:grid-cols-[minmax(0,1fr)_380px]' : ''}`}>
          <div className="flex min-h-0 min-w-0 flex-col">
            {economics.isLoading ? (
              <div className="flex min-h-24 items-center justify-center">
                <Loader2 className="h-5 w-5 animate-spin text-ink-muted" aria-hidden />
              </div>
            ) : (
              <>
                {/* One 48px line of titles, level with the cow log's title beside it. */}
                <div
                  role="row"
                  className={`hidden h-12 shrink-0 items-center gap-4 border-b border-line px-5 text-xs font-bold uppercase tracking-[0.08em] whitespace-nowrap text-ink-muted md:grid ${COWS}`}
                >
                  {[t`Bò`, t`Vào lô`, t`Cân mới nhất`, t`Tăng/ngày`, t`Ốm`, 'Ra'].map((c) => (
                    <span key={c} role="columnheader" className="truncate">
                      {c}
                    </span>
                  ))}
                </div>
                <GroupedListbox
                  groups={[
                    {
                      key: 'live',
                      name: t`Đang ở lô`,
                      color: '#00875a',
                      items: shownCows.filter((c) => c.status === 'ACTIVE' && !c.leftOn),
                    },
                    {
                      key: 'sold',
                      name: t`Đã bán`,
                      color: '#15803d',
                      items: shownCows.filter((c) => c.status === 'SOLD'),
                    },
                    {
                      key: 'out',
                      name: t`Chết, loại, chuyển lô`,
                      color: '#64748b',
                      items: shownCows.filter(
                        (c) => c.status === 'EXITED' || (c.status === 'ACTIVE' && c.leftOn),
                      ),
                    },
                  ]}
                  grid={COWS}
                  getKey={(c) => c.cattleId}
                  selectedKey={cowId ?? undefined}
                  onPick={(c) => onCow(c.cattleId)}
                  empty={
                    <EmptyState
                      icon={<Layers className="h-6 w-6" />}
                      title={needle ? t`Không có con nào khớp` : t`Lô chưa có con nào`}
                    />
                  }
                  renderRow={(c) => (
                    <>
                      <span className="flex min-w-0 flex-col">
                        <span className="truncate text-[15px] font-bold text-ink tabular-nums">
                          {c.code}
                        </span>
                        <span
                          className={`truncate text-[12.5px] ${c.healthCases ? 'font-semibold text-warning' : 'text-ink-muted'}`}
                        >
                          {c.leftOn && c.status === 'ACTIVE' ? t`Đã chuyển lô` : STATE[c.status]}
                          {c.healthCases ? t` · ${c.healthCases} lần ốm` : ''}
                        </span>
                      </span>
                      <span className="hidden min-w-0 flex-col md:flex">
                        <span className="text-[14px] text-ink tabular-nums">
                          {kgOf(c.intakeWeightKg)} kg
                        </span>
                        <span className="text-[12.5px] text-ink-muted tabular-nums">
                          {dmy(c.joinedOn)}
                        </span>
                      </span>
                      <span className="hidden min-w-0 flex-col md:flex">
                        <span className="text-[14px] text-ink tabular-nums">
                          {c.lastWeightKg == null ? '—' : `${kgOf(c.lastWeightKg)} kg`}
                        </span>
                        <span className="text-[12.5px] text-ink-muted tabular-nums">
                          {c.weighIns
                            ? t`${c.weighIns} lần cân · ${dmy(c.lastWeighedOn).slice(0, 5)}`
                            : t`chưa cân`}
                        </span>
                      </span>
                      <span
                        className={`hidden text-[14px] tabular-nums md:block ${c.adgKgPerDay != null && c.adgKgPerDay < 0 ? 'font-bold text-warning' : 'text-ink'}`}
                      >
                        {c.adgKgPerDay == null ? '—' : c.adgKgPerDay.toLocaleString('vi-VN')}
                      </span>
                      <span
                        className={`hidden text-[14px] tabular-nums md:block ${c.healthCases ? 'font-bold text-warning' : 'text-ink-muted'}`}
                      >
                        {c.healthCases || '—'}
                      </span>
                      <span className="flex min-w-0 flex-col items-end md:items-start">
                        <span className="text-[14px] text-ink tabular-nums">
                          {c.status === 'SOLD'
                            ? t`${kgOf(c.saleWeightKg)} kg × ${moneyOf(c.salePricePerKg ?? 0)}đ`
                            : c.status === 'EXITED'
                              ? (c.exitType ?? t`Xuất loại`)
                              : '—'}
                        </span>
                        <span className="text-[12.5px] text-ink-muted tabular-nums">
                          {c.soldOn || c.exitedOn || c.leftOn
                            ? dmy(c.soldOn ?? c.exitedOn ?? c.leftOn)
                            : ''}
                        </span>
                      </span>
                    </>
                  )}
                />
              </>
            )}
          </div>
          {cowId && <CowLog cattleId={cowId} cow={cow} onClose={onCloseCow} />}
        </div>
      )}
    </>
  );
};

/** A cow's log beside the cows' table: its numbers in the lot, then every record with its time and who wrote it. */
const CowLog: React.FC<{ cattleId: string; cow: CowEconomics | null; onClose: () => void }> = ({
  cattleId,
  cow,
  onClose,
}) => {
  const { t } = useLingui();
  const log = useCowLog(cattleId);
  return (
    <aside
      aria-label={t`Nhật ký con bò`}
      className="flex min-h-0 flex-col border-t border-line bg-[color-mix(in_srgb,var(--color-surface-sunken)_45%,var(--color-surface))] xl:border-l xl:border-t-0"
    >
      <div className="flex h-12 shrink-0 items-center justify-between gap-3 border-b border-line pl-5 pr-3">
        <span className="flex min-w-0 items-baseline gap-2 whitespace-nowrap">
          <strong className="text-[15px] text-ink">
            <Trans>Nhật ký</Trans> {cow?.code ?? ''}
          </strong>
          {cow && (
            <span className="truncate text-[12.5px] text-ink-muted">{STATE[cow.status]}</span>
          )}
        </span>
        <span className="flex shrink-0 items-center gap-2">
          <Link
            to={`/app/cattle/${cattleId}`}
            className="text-[13px] font-bold text-brand-ink no-underline"
          >
            <Trans>Bản sao số</Trans>
          </Link>
          <button
            type="button"
            aria-label={t`Đóng nhật ký`}
            onClick={onClose}
            className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-lg border-0 bg-transparent text-ink-muted hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus"
          >
            <X className="h-4 w-4" aria-hidden />
          </button>
        </span>
      </div>
      {cow && (
        <div className="grid shrink-0 grid-cols-3 border-b border-line text-[12.5px] tabular-nums">
          {[
            [t`Vào lô`, dmy(cow.joinedOn)],
            [t`Cân vào`, `${kgOf(cow.intakeWeightKg)} kg`],
            [
              cow.status === 'SOLD' ? t`Cân bán` : t`Cân mới nhất`,
              (cow.saleWeightKg ?? cow.lastWeightKg)
                ? `${kgOf(cow.saleWeightKg ?? cow.lastWeightKg)} kg`
                : t`chưa cân`,
            ],
          ].map(([k, v], i) => (
            <span key={k} className={`flex flex-col px-5 py-2 ${i ? 'border-l border-line' : ''}`}>
              <span className="text-ink-muted">{k}</span>
              <strong className="text-[14px] text-ink">{v}</strong>
            </span>
          ))}
        </div>
      )}
      <div className="min-h-0 flex-1 overflow-y-auto">
        <LogList events={log.data} loading={log.isLoading} failed={log.isError} />
      </div>
    </aside>
  );
};
