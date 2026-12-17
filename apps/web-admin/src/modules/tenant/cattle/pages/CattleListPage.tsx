import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { Layers, Loader2, Search, X } from 'lucide-react';
import type { HerdCow } from '@/api/tenant/lotEconomics';
import { buttonClasses, glassBackdropClass, panelClass } from '@/components/ui/classes';
import { HistoryLog } from '@/components/domain/HistoryLog';
import { WorkPhotoSet } from '@/components/domain/WorkPhotoSet';
import { EmptyState } from '@/components/ui/EmptyState';
import { GlassToolbar } from '@/components/ui/GlassToolbar';
import { GroupedListbox } from '@/components/ui/GroupedListbox';
import { MedicalStatusIcon } from '@/components/ui/MedicalStatusIcon';
import { QueryState } from '@/components/ui/QueryState';
import { SegmentedTabs } from '@/components/ui/SegmentedTabs';
import { Tooltip } from '@/components/ui/Tooltip';
import { useHealthCases } from '@/hooks/queries/tenant/useHealthCases';
import { useOwnerCapabilities } from '@/hooks/queries/tenant/useAccount';
import {
  useCowLog,
  useLotBoard,
  useLotEconomics,
  useLotHerd,
  useLotLog,
} from '@/hooks/queries/tenant/useLots';
import { usePeekCow } from '@/hooks/queries/tenant/usePeekCow';
import { useCattleTwin } from '@/hooks/queries/tenant/useCattleTwin';
import { useCattleIntake } from '@/hooks/queries/tenant/useIntake';
import { ScanThumb } from '@/modules/tenant/intake/ScanThumb';
import { worstScan } from '@/modules/tenant/intake/skin';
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
  'md:grid-cols-[minmax(96px,0.8fr)_minmax(0,1fr)_minmax(0,1fr)_minmax(0,0.9fr)_minmax(0,1.3fr)]';
const pad = (n: number) => String(n).padStart(2, '0');
const isoToday = () => {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
};
const dmy = (d: string | null | undefined) =>
  d ? `${d.slice(8, 10)}/${d.slice(5, 7)}/${d.slice(0, 4)}` : '—';
const dm = (d: string | null | undefined) => (d ? `${d.slice(8, 10)}/${d.slice(5, 7)}` : '—');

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
        isEmpty={!!board.data && shown.length === 0}
        empty={{
          icon: <Layers />,
          title: needle
            ? t`Không có lô nào khớp`
            : tab === 'sold'
              ? t`Chưa có lô nào bán xong`
              : t`Chưa có lô đang nuôi`,
          description: needle
            ? t`Thử từ khoá khác hoặc xoá ô tìm kiếm.`
            : tab === 'sold'
              ? t`Lô tự chuyển sang đây khi con cuối cùng được bán hoặc loại.`
              : t`Lô tự mở khi bạn nhập bò vào chuồng.`,
          action:
            !needle && rows.length === 0 ? (
              <Link
                to="/app/barns"
                className={`${buttonClasses({ variant: 'brand', size: 'compact' })} no-underline`}
              >
                {t`Đến Chuồng`}
              </Link>
            ) : undefined,
        }}
      >
        <div className="grid min-h-0 flex-1 gap-4 px-4 pb-4 max-lg:auto-rows-max max-lg:overflow-y-auto lg:grid-cols-[clamp(240px,24vw,320px)_minmax(0,1fr)]">
          <aside
            aria-label={t`Các lô`}
            className={`${panelClass} flex min-h-0 min-w-0 flex-col bg-surface max-lg:max-h-[360px]`}
          >
            <CarePanelHeader
              tile={<span className="text-[17px] tabular-nums">{shown.length}</span>}
              title={tab === 'sold' ? t`Lô đã bán` : t`Lô đang nuôi`}
              sub={
                tab === 'sold'
                  ? t`Lịch sử và giá bán từng lô`
                  : t`${{ totalHeads: inTab.reduce((t, r) => t + r.heads, 0) }} con trong ${{ lotCount: inTab.length }} lô`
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
                        {r.done ? t`${{ intake: r.intake }} con` : t`${{ heads: r.heads }} con`}{' '}
                        <Trans>· nhập</Trans> {dmy(r.lot.startDate)}
                      </span>
                    </span>
                  </span>
                  <span className="flex flex-col items-end gap-1 text-[13px] tabular-nums">
                    <span className="font-semibold text-ink">
                      {r.done
                        ? t`Đã bán`
                        : r.length
                          ? `${r.day}/${r.length}`
                          : t`ngày ${{ day: r.day }}`}
                    </span>
                    {!r.done && (
                      <MedicalStatusIcon
                        surface="plain"
                        status={r.awaitingCases > 0 ? 'urgent' : r.cases > 0 ? 'sick' : 'healthy'}
                        size={14}
                        label={
                          r.awaitingCases > 0
                            ? t`${{ awaitingCases: r.awaitingCases }} ca chờ duyệt`
                            : r.cases > 0
                              ? t`${{ cases: r.cases }} ca đang theo dõi`
                              : t`Lô khoẻ mạnh`
                        }
                      />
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
  cowId: string | null;
  onCow: (id: string) => void;
  onCloseCow: () => void;
}> = ({ row, cowId, onCow, onCloseCow }) => {
  const { t } = useLingui();
  const { role, currentFarmId } = useFarmSession();
  const openCases = useHealthCases('OPEN', role === 'FARM_OWNER').data;
  const openCaseByCow = useMemo(
    () => new Map((openCases ?? []).map((c) => [c.cattleId, c])),
    [openCases],
  );
  const peek = usePeekCow();
  const lotId = row.lot.id!;
  // The cows come from the herd list (every plan); sale prices only when the plan includes lot profit.
  const herd = useLotHerd(lotId);
  const caps = useOwnerCapabilities(currentFarmId, role === 'FARM_OWNER');
  const economics = useLotEconomics(lotId, caps.lotProfit === true);
  const pricePerKg = useMemo(
    () => new Map((economics.data?.cows ?? []).map((c) => [c.cattleId, c.salePricePerKg ?? null])),
    [economics.data],
  );
  const log = useLotLog(lotId);
  const [view, setView] = useState<View>(cowId ? 'cows' : 'log');
  const [query, setQuery] = useState('');
  const cows = herd.data?.cows ?? [];
  const needle = query.trim().toLocaleLowerCase('vi');
  const shownCows = cows.filter((c) => !needle || c.code.toLocaleLowerCase('vi').includes(needle));
  const cow = cows.find((c) => c.cattleId === cowId) ?? null;
  const live = cows.filter((c) => c.status === 'ACTIVE' && !c.leftOn);
  const sold = cows.filter((c) => c.status === 'SOLD');
  const soldKg = sold.reduce((t, c) => t + (c.saleWeightKg ?? 0), 0);
  const soldAmount = (economics.data?.cows ?? [])
    .filter((c) => c.status === 'SOLD')
    .reduce((t, c) => t + (c.saleAmount ?? 0), 0);
  const withMoney = !!economics.data;
  const soldKgEach = sold.length ? kgOf(soldKg / sold.length) : '';
  const mean = (list: HerdCow[], f: (c: HerdCow) => number | null | undefined) => {
    const v = list.map(f).filter((x): x is number => x != null);
    return v.length ? v.reduce((t, x) => t + x, 0) / v.length : null;
  };
  const intakeDate = row.lot.startDate;
  const latestWeighedOn =
    (live.length ? live : cows)
      .map((c) => c.lastWeighedOn)
      .filter((d): d is string => !!d)
      .sort()
      .at(-1) ?? null;
  const hasNewWeigh = !!latestWeighedOn && latestWeighedOn !== intakeDate;
  const weightLabel = hasNewWeigh
    ? t`Cân TB (${{ intakeDate: dm(intakeDate) }} → ${{ lastWeighed: dm(latestWeighedOn) }})`
    : t`Cân TB (${{ intakeDate: dm(intakeDate) }} → nay)`;
  const weightTip = hasNewWeigh
    ? t`Ngày nhập lô: ${{ intakeDate: dmy(intakeDate) }} · Cân gần nhất: ${{ lastWeighed: dmy(latestWeighedOn) }}`
    : t`Ngày nhập lô: ${{ intakeDate: dmy(intakeDate) }} · Chưa có lần cân mới`;

  const facts: { key: string; label: string; value: string; sub: string; tip?: string }[] = [
    {
      key: 'count',
      label: t`Số lượng`,
      value: t`${{ cattleCount: cows.length }} con`,
      sub: t`${{ liveCount: live.length }} đang ở lô`,
    },
    {
      key: 'weight',
      label: weightLabel,
      value: `${kgOf(mean(cows, (c) => c.intakeWeightKg))} → ${kgOf(mean(live, (c) => c.lastWeightKg))} kg`,
      sub: t`tăng ${{ averageGain: (mean(cows, (c) => c.adgKgPerDay) ?? 0).toLocaleString('vi-VN', { maximumFractionDigits: 2 }) }} kg/ngày`,
      tip: weightTip,
    },
    {
      key: 'health',
      label: t`Ca bệnh`,
      value: t`${{ healthCases: cows.reduce((sum, c) => sum + c.healthCases, 0) }} ca`,
      sub: t`${{ affectedCount: cows.filter((c) => c.healthCases > 0).length }} con từng mắc`,
    },
    {
      key: 'sold',
      label: t`Xuất bán`,
      value: sold.length ? t`${{ soldCount: sold.length }} con` : t`Chưa bán`,
      sub: !sold.length
        ? '—'
        : withMoney
          ? t`${{ averagePrice: moneyOf(soldKg ? soldAmount / soldKg : 0) }}đ/kg · ${{ averageWeight: kgOf(soldKg / sold.length) }} kg`
          : t`${soldKgEach} kg mỗi con`,
    },
  ];

  return (
    <>
      <CarePanelHeader
        tile={<span className="text-[14px]">{row.code}</span>}
        title={row.lot.name ?? t`Lô`}
        sub={`${t`nhập ${{ startDate: dmy(row.lot.startDate) }}`}${row.lot.expectedEndDate ? t` · xuất dự kiến ${{ endDate: dmy(row.lot.expectedEndDate) }}` : ''} · ${row.done ? t`đã bán` : t`ngày ${{ day: row.day }}` + (row.length ? `/${row.length}` : '')}`}
      />
      <div className="grid shrink-0 grid-cols-2 border-b border-line sm:grid-cols-4">
        {facts.map(({ key, label, value, sub, tip }, i) => (
          <div
            key={key}
            className={`flex min-w-0 flex-col gap-0.5 px-5 py-3 ${i ? 'sm:border-l sm:border-line' : ''}`}
          >
            {tip ? (
              <Tooltip label={tip} side="bottom">
                <span
                  tabIndex={0}
                  className="w-fit max-w-full cursor-help truncate text-[12.5px] text-ink-muted underline decoration-dotted decoration-ink-muted/50 underline-offset-4 outline-none focus-visible:text-ink"
                >
                  {label}
                </span>
              </Tooltip>
            ) : (
              <span className="truncate text-[12.5px] text-ink-muted">{label}</span>
            )}
            <strong className="truncate text-[18px] font-extrabold text-ink tabular-nums">
              {value}
            </strong>
            <span className="truncate text-[12px] text-ink-muted tabular-nums">{sub}</span>
          </div>
        ))}
      </div>
      <div className="flex min-h-[52px] shrink-0 flex-wrap items-center justify-between gap-2.5 border-b border-line px-5 py-1.5">
        <SegmentedTabs
          label="Xem"
          value={view}
          onChange={setView}
          tabs={[
            { key: 'log' as View, label: t`Lịch sử` },
            { key: 'cows' as View, label: t`Số lượng`, count: cows.length },
          ]}
        />
        {view === 'cows' && (
          <label className="flex h-10 min-w-[150px] max-w-[220px] flex-1 items-center gap-2 rounded-[11px] bg-surface-sunken px-3 text-ink-muted">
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
          <HistoryLog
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
        <div
          className={`grid min-h-0 flex-1 ${cowId ? '2xl:grid-cols-[minmax(0,1fr)_380px]' : ''}`}
        >
          <div className="flex min-h-0 min-w-0 flex-col">
            {herd.isLoading ? (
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
                  {[t`Mã bò`, t`Cân nhập`, t`Cân hiện tại`, t`Tăng trọng`, t`Tình trạng`].map(
                    (c) => (
                      <span key={c} role="columnheader" className="truncate">
                        {c}
                      </span>
                    ),
                  )}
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
                  onPeek={(c) => peek(c.cattleId)}
                  empty={
                    <EmptyState
                      icon={<Layers className="h-6 w-6" />}
                      title={needle ? t`Không có con nào khớp` : t`Lô chưa có con nào`}
                    />
                  }
                  renderRow={(c) => {
                    // Lúc nhập → nay: the weight the cow came with, its latest (or at sale), and the change.
                    const now = c.saleWeightKg ?? c.lastWeightKg ?? c.intakeWeightKg;
                    const gain =
                      now != null && c.intakeWeightKg != null ? now - c.intakeWeightKg : null;
                    const state = cowState(c, pricePerKg.get(c.cattleId) ?? null);
                    const openCase = openCaseByCow.get(c.cattleId);
                    const isLiveInLot = c.status === 'ACTIVE' && !c.leftOn;
                    const medicalStatus = openCase
                      ? openCase.status === 'SUSPECTED' ||
                        openCase.status === 'REVIEW' ||
                        openCase.awaiting
                        ? ('urgent' as const)
                        : ('sick' as const)
                      : ('healthy' as const);
                    const perDay = c.adgKgPerDay?.toLocaleString('vi-VN');
                    return (
                      <>
                        <span className="truncate text-[15px] font-bold text-ink tabular-nums">
                          {c.code}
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
                          <span className="text-[14px] font-semibold text-ink tabular-nums">
                            {now == null ? '—' : `${kgOf(now)} kg`}
                          </span>
                          <span className="text-[12.5px] text-ink-muted tabular-nums">
                            {c.saleWeightKg != null
                              ? t`cân lúc bán`
                              : c.weighIns
                                ? t`${{ weighIns: c.weighIns }} lần cân · ${{ lastWeighed: dmy(c.lastWeighedOn).slice(0, 5) }}`
                                : t`cân lúc nhập`}
                          </span>
                        </span>
                        <span className="hidden min-w-0 flex-col md:flex">
                          <span
                            className={`text-[14px] font-semibold tabular-nums ${gain == null || Math.round(gain) === 0 ? 'text-ink-muted' : gain > 0 ? 'text-brand-ink' : 'text-danger'}`}
                          >
                            {gain == null
                              ? '—'
                              : Math.round(gain) === 0
                                ? '±0'
                                : `${gain > 0 ? '+' : '−'}${kgOf(Math.abs(gain))} kg`}
                          </span>
                          {c.adgKgPerDay != null && (
                            <span className="text-[12.5px] text-ink-muted tabular-nums">
                              {t`${perDay} kg/ngày`}
                            </span>
                          )}
                        </span>
                        <span className="flex min-w-0 flex-col items-end md:items-start">
                          {isLiveInLot ? (
                            <MedicalStatusIcon
                              surface="plain"
                              status={medicalStatus}
                              size={16}
                              label={
                                medicalStatus === 'urgent'
                                  ? t`Có báo gấp chờ duyệt`
                                  : medicalStatus === 'sick'
                                    ? t`Đang có ca bệnh`
                                    : t`Khoẻ`
                              }
                            />
                          ) : (
                            <>
                              <span
                                className="inline-flex items-center gap-1.5 text-[14px] font-semibold"
                                style={{ color: state.color }}
                              >
                                <span
                                  aria-hidden
                                  className="h-2 w-2 shrink-0 rounded-full"
                                  style={{ background: state.color }}
                                />
                                {state.label}
                              </span>
                              {state.sub && (
                                <span className="truncate text-[12.5px] text-ink-muted tabular-nums">
                                  {state.sub}
                                </span>
                              )}
                            </>
                          )}
                        </span>
                      </>
                    );
                  }}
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

/**
 * Where the cow stands, as one word with its colour and a line under it: sold or out (with when and how), moved to
 * another lot, ill so many times, or well.
 */
const cowState = (
  c: HerdCow,
  /** Sale price per kg, only when the plan includes lot profit. */
  perKg: number | null,
): { label: string; color: string; sub: string | null } => {
  if (c.status === 'SOLD') {
    const on = dmy(c.soldOn);
    const kg = kgOf(c.saleWeightKg);
    const price = moneyOf(perKg ?? 0);
    return {
      label: t`Đã bán`,
      color: '#15803d',
      sub: perKg == null ? t`${on} · ${kg} kg` : t`${on} · ${kg} kg × ${price}đ`,
    };
  }
  if (c.status === 'EXITED')
    return { label: c.exitType ?? t`Xuất loại`, color: '#64748b', sub: dmy(c.exitedOn) };
  if (c.leftOn) return { label: t`Đã chuyển lô`, color: '#64748b', sub: dmy(c.leftOn) };
  if (c.healthCases) {
    const n = c.healthCases;
    return { label: t`Ốm ${n} lần`, color: 'var(--color-warning)', sub: null };
  }
  return { label: t`Khoẻ`, color: 'var(--color-brand)', sub: null };
};

/** A cow's log beside the cows' table: its numbers in the lot, then every record with its time and who wrote it. */
const CowLog: React.FC<{ cattleId: string; cow: HerdCow | null; onClose: () => void }> = ({
  cattleId,
  cow,
  onClose,
}) => {
  const { t } = useLingui();
  const log = useCowLog(cattleId);
  return (
    <aside
      aria-label={t`Nhật ký con bò`}
      className="flex min-h-0 flex-col border-t border-line bg-[color-mix(in_srgb,var(--color-surface-sunken)_45%,var(--color-surface))] 2xl:border-l 2xl:border-t-0"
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
      <div className="min-h-0 flex-1 overflow-y-auto">
        {cow && <CowCompare cattleId={cattleId} cow={cow} />}
        <HistoryLog events={log.data} loading={log.isLoading} failed={log.isError} />
      </div>
    </aside>
  );
};

const deg = (n: number | null | undefined) =>
  n == null ? '—' : `${n.toLocaleString('vi-VN', { maximumFractionDigits: 1 })}°`;

/**
 * The cow's skin at intake or now: the photo set of that intake or check (up to five photos, AI and plain), which
 * opens to be turned over photo by photo, beside the AI's word (no nodules or LSD suspected) and how sure it was.
 */
const SkinCell: React.FC<{
  thumb: React.ReactNode;
  set: { taskId: string; source: 'INTAKE' | 'READINGS' } | null;
  cattleId: string;
  code: string;
  label: string;
  confidence: number;
}> = ({ thumb, set, cattleId, code, label, confidence }) => {
  const pct = Math.round(confidence <= 1 ? confidence * 100 : confidence);
  return (
    <>
      {set ? (
        <WorkPhotoSet
          taskId={set.taskId}
          source={set.source}
          cattleId={cattleId}
          code={code}
          compact
          counted={false}
        />
      ) : (
        thumb
      )}
      <span className="flex min-w-0 flex-col leading-tight">
        <span className={`font-semibold ${label === 'LSD' ? 'text-danger' : 'text-ink'}`}>
          {label === 'HEALTHY' ? t`Không nốt` : t`Nghi LSD`}
        </span>
        <span className="text-[12px] text-ink-muted">{t`AI ${pct}%`}</span>
      </span>
    </>
  );
};

/**
 * Lúc nhập ↔ Bây giờ (direction B): the cow as it came in beside the cow today, row by row — weight (with the change),
 * temperature, condition and its skin (photo and the AI's word) — so how it is going reads at a glance.
 */
const CowCompare: React.FC<{ cattleId: string; cow: HerdCow }> = ({ cattleId, cow }) => {
  const { t } = useLingui();
  const intake = useCattleIntake(cattleId).data;
  const index = useCattleTwin(cattleId).data?.healthIndex;
  const first = intake ? worstScan(intake.scans) : null;
  const sold = cow.status === 'SOLD';
  const now = cow.saleWeightKg ?? cow.lastWeightKg ?? cow.intakeWeightKg;
  const gain = now != null && cow.intakeWeightKg != null ? now - cow.intakeWeightKg : null;
  const temp = index?.temperature?.celsius ?? null;
  const skin = index?.skinScan ?? null;
  const ill = !!index?.cases.worst;
  const days = Math.max(
    0,
    Math.round(
      (Date.parse(`${(cow.soldOn ?? isoToday()).slice(0, 10)}T00:00:00Z`) -
        Date.parse(`${cow.joinedOn.slice(0, 10)}T00:00:00Z`)) /
        86_400_000,
    ),
  );
  const warm = (c: number | null | undefined) => c != null && (c < 38 || c >= 39.5);
  const cell = 'flex min-w-0 items-center gap-2 py-2.5 text-[14px] tabular-nums';
  const row = (label: string, before: React.ReactNode, after: React.ReactNode) => (
    <div className="grid grid-cols-[84px_minmax(0,1fr)_minmax(0,1fr)] items-center gap-3 border-t border-line">
      <span className="py-2.5 text-[13px] text-ink-muted">{label}</span>
      <span className={cell}>{before}</span>
      <span className={cell}>{after}</span>
    </div>
  );
  const dash = <span className="text-ink-placeholder">—</span>;
  return (
    <section aria-label={t`Lúc nhập và bây giờ`} className="border-b border-line px-5 pt-3 pb-1">
      <div className="grid grid-cols-[84px_minmax(0,1fr)_minmax(0,1fr)] items-end gap-3 pb-2">
        <span />
        <span className="flex flex-col">
          <span className="text-[12px] font-semibold text-ink-muted">{t`Lúc nhập`}</span>
          <span className="text-[13px] font-bold text-ink tabular-nums">{dm(cow.joinedOn)}</span>
        </span>
        <span className="flex flex-col">
          <span className="text-[12px] font-semibold text-ink-muted">
            {sold ? t`Lúc bán` : t`Bây giờ`}
          </span>
          <span className="text-[13px] font-bold text-ink tabular-nums">{t`${days} ngày nuôi`}</span>
        </span>
      </div>
      {row(
        t`Cân`,
        <strong>{kgOf(cow.intakeWeightKg)} kg</strong>,
        <>
          <strong>{now == null ? '—' : `${kgOf(now)} kg`}</strong>
          {gain != null && (
            <span
              className={`rounded-md px-1.5 text-[12px] font-bold ${Math.round(gain) === 0 ? 'bg-surface-sunken text-ink-muted' : gain > 0 ? 'bg-[color-mix(in_srgb,var(--color-brand)_12%,var(--color-surface))] text-brand-ink' : 'bg-[color-mix(in_srgb,var(--color-danger)_10%,var(--color-surface))] text-danger'}`}
            >
              {Math.round(gain) === 0 ? '±0' : `${gain > 0 ? '+' : '−'}${kgOf(Math.abs(gain))}`}
            </span>
          )}
        </>,
      )}
      {row(
        t`Nhiệt`,
        intake?.temperature != null ? (
          <strong className={warm(intake.temperature) ? 'text-warning' : ''}>
            {deg(intake.temperature)}
          </strong>
        ) : (
          dash
        ),
        temp != null ? (
          <strong className={warm(temp) ? 'text-warning' : ''}>{deg(temp)}</strong>
        ) : (
          dash
        ),
      )}
      {row(
        t`Tình trạng`,
        intake ? (
          <strong className={intake.healthy === false ? 'text-danger' : 'text-brand-ink'}>
            {intake.healthy === false ? t`Không khoẻ` : t`Khoẻ`}
          </strong>
        ) : (
          dash
        ),
        index ? (
          <strong className={ill ? 'text-warning' : 'text-brand-ink'}>
            {ill ? t`Đang theo dõi` : t`Khoẻ`}
          </strong>
        ) : (
          dash
        ),
      )}
      {row(
        t`Da`,
        first?.label ? (
          <SkinCell
            thumb={<ScanThumb scan={first} size={32} radius={8} dot={false} />}
            set={intake ? { taskId: intake.workTaskId, source: 'INTAKE' } : null}
            cattleId={cattleId}
            code={cow.code}
            label={first.label}
            confidence={first.confidence ?? 0}
          />
        ) : (
          dash
        ),
        skin ? (
          <SkinCell
            thumb={
              <ScanThumb
                scan={{ id: skin.id, label: skin.label, reasons: [] }}
                source={skin.source}
                size={32}
                radius={8}
                dot={false}
              />
            }
            set={
              skin.workTaskId
                ? {
                    taskId: skin.workTaskId,
                    source: skin.source === 'INTAKE' ? 'INTAKE' : 'READINGS',
                  }
                : null
            }
            cattleId={cattleId}
            code={cow.code}
            label={skin.label}
            confidence={skin.confidence}
          />
        ) : (
          dash
        ),
      )}
    </section>
  );
};
