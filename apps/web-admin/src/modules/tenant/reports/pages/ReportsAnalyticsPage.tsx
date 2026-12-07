import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import {
  AlertTriangle,
  CalendarRange,
  CheckCheck,
  ChevronRight,
  Lock,
  Coins,
  Info,
  Pill,
  Scale,
  TrendingUp,
  Utensils,
} from 'lucide-react';
import { ApiError } from '@/api/http';
import type { FatteningSummary, FcrLateChange, OpenFeedTask } from '@/api/tenant/reports';
import { ActionFooter } from '@/components/ui/ActionFooter';
import { buttonClasses, glassControlClass } from '@/components/ui/classes';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { EmptyState } from '@/components/ui/EmptyState';
import { FilterMenu } from '@/components/ui/FilterMenu';
import { GroupedListbox, type ListGroup } from '@/components/ui/GroupedListbox';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { Tooltip } from '@/components/ui/Tooltip';
import { useLotBoard } from '@/hooks/queries/tenant/useLots';
import {
  useCloseFcr,
  useConfirmFeed,
  useFattening,
  useGrowth,
  useLotFeedLogs,
  useLotWeighRounds,
} from '@/hooks/queries/tenant/useReports';
import { decimal, GAIN_TARGET } from '@/modules/tenant/barns/barnLabels';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { LotBoardFrame } from '@/modules/tenant/lots/components/LotBoardFrame';
import { LotMenu } from '@/modules/tenant/lots/components/LotMenu';
import {
  addDays,
  dayMonth,
  daysBetween,
  lotRows,
  reportWindow,
  type LotRow,
} from '@/modules/tenant/lots/lotLabels';
import {
  cowsOf,
  localToday,
  lotWindow,
  PERIODS,
  weighRounds,
  reasonOf,
  type CowGrowth,
} from '../reportModel';
import { detectOutlierGroups } from '../priceOutlier';
import { LotHistoryDialog, type LotHistoryTab } from '../components/FeedLogsSection';
import { RepriceFeedLogsDialog } from '../components/RepriceFeedLogsDialog';
import type { RepriceTarget } from '../components/repriceForm';
import { WeighGiving } from '../components/WeighGiving';

// Báo cáo tăng trọng & FCR, a board under Lô nuôi (its tab bar on top) built like Mô phỏng lãi: the lot and the period
// in the glass toolbar; the lot's cows on the main sheet under the green band (the lot's daily gain, the same number as
// its card on Danh sách lô and the barn's "Tăng trọng"); FCR, what it still needs, feeding and the other lots in the
// side sheet. FCR is the server's (GET …/fattening); the page never estimates one.

const GRID =
  'md:grid-cols-[minmax(110px,1fr)_minmax(0,0.9fr)_minmax(0,1.3fr)_minmax(0,0.9fr)_minmax(0,1fr)]';
const UP = 'text-[#15803d] dark:text-[#4ade80]';
const WARN = 'text-warning';
const dmy = (d: string | null | undefined) =>
  d ? `${d.slice(8, 10)}/${d.slice(5, 7)}/${d.slice(0, 4)}` : '—';
const kgOf = (v: number | null | undefined, digits = 0) =>
  v == null ? '—' : v.toLocaleString('vi-VN', { maximumFractionDigits: digits });
/** "350 kg", or "—" alone when there is no number. */
const withKg = (v: number | null | undefined, digits = 0) =>
  v == null ? '—' : `${kgOf(v, digits)} kg`;
/** Money in full, as recorded: "3.125.000 đ". */
const vnd = (v: number) => {
  const n = Math.round(v).toLocaleString('vi-VN');
  return t`${n} đ`;
};
const adgOf = (v: number | null | undefined) => (v == null ? '—' : decimal(v));
const gainTone = (v: number | null | undefined) =>
  v == null ? 'text-ink-muted' : v < GAIN_TARGET ? WARN : UP;

/** The weights of the period as a tiny line; no labels (they live in the row and the side sheet). */
const Spark: React.FC<{ kgs: number[] }> = ({ kgs }) => {
  if (kgs.length < 2) return null;
  const lo = Math.min(...kgs);
  const span = Math.max(1, Math.max(...kgs) - lo);
  const points = kgs
    .map((k, i) => `${(i / (kgs.length - 1)) * 60 + 2},${18 - ((k - lo) / span) * 14}`)
    .join(' ');
  return (
    <svg aria-hidden width="64" height="20" viewBox="0 0 64 20" className="shrink-0 text-brand">
      <polyline
        points={points}
        fill="none"
        stroke="currentColor"
        strokeWidth="1.75"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
};

export const ReportsAnalyticsPage: React.FC = () => {
  const { t } = useLingui();
  const board = useLotBoard();
  const [params, setParams] = useSearchParams();
  // ?cow= (from a cow's page) opens that cow's lot with the cow picked.
  const [cowId, setCowId] = useState<string | null>(() => params.get('cow'));
  const today = localToday();
  // ?period=lot|30 is a calendar period; otherwise the period runs between two weigh rounds (?from&to, else the last two).
  const calendar = PERIODS.find((p) => p.key === params.get('period'))?.key ?? null;

  const rows = useMemo(() => (board.data ? lotRows(board.data, today) : []), [board.data, today]);
  const live = rows.filter((r) => !r.done && r.lot.id);
  const done = rows.filter((r) => r.done && r.lot.id);
  const cowLot = board.data?.cattle.find((c) => c.id === params.get('cow'))?.productionBatchId;
  // With no lot asked for: the newest live lot that has a gain to show, else the newest one.
  const lotId =
    params.get('lot') ??
    cowLot ??
    (live.find((r) => r.adg != null) ?? live[0] ?? done[0])?.lot.id ??
    null;
  const row = rows.find((r) => r.lot.id === lotId) ?? null;
  // The lot's weigh-ins since it started, through today (the growth report's `to` is exclusive).
  const growth = useGrowth(row ? reportWindow(row.lot, today).from : '', addDays(today, 1));
  const serverRoundsQuery = useLotWeighRounds(row?.lot.id ?? null);
  const serverRounds = serverRoundsQuery.data ?? null;
  const rounds = serverRounds
    ? [...serverRounds].map((r) => r.date).reverse()
    : row && board.data
      ? weighRounds(row.lot.id!, board.data.cattle, growth.data ?? [])
      : [];
  const hasPostIntakeRound = serverRounds
    ? serverRounds.some((r) => !r.intakeDay)
    : rounds.length > 1;
  // Consecutive rounds, newest first: [prev 00:00, last 00:00).
  const pairs = rounds
    .slice(1)
    .map((to, i) => ({ from: rounds[i], to }))
    .reverse();
  const askedFrom = params.get('from');
  const askedTo = params.get('to');
  const win = (() => {
    if (!row?.lot.id) return null;
    const span =
      calendar != null
        ? lotWindow(row.lot, calendar, today)
        : askedFrom && askedTo && askedFrom < askedTo && askedTo <= today
          ? { from: askedFrom, to: askedTo }
          : (pairs[0] ?? lotWindow(row.lot, 'lot', today));
    return { id: row.lot.id, ...span };
  })();
  const byRounds = calendar == null && pairs.some((p) => p.from === win?.from && p.to === win?.to);
  // Other lots answer from cache only (useFattening), so their windows just need stable keys.
  const windows = rows.flatMap((r) =>
    !r.lot.id
      ? []
      : r.lot.id === win?.id
        ? [win]
        : [{ id: r.lot.id, ...lotWindow(r.lot, 'lot', today) }],
  );
  const fattening = useFattening(windows, lotId);
  const cows =
    row && win && board.data
      ? cowsOf(
          row.lot.id!,
          board.data.cattle,
          growth.data ?? [],
          win.from,
          byRounds ? win.to : today,
        )
      : [];

  const set = (next: { lot?: string; period?: string }) => {
    const p = new URLSearchParams(params);
    if (next.lot) {
      p.set('lot', next.lot);
      ['cow', 'from', 'to'].forEach((k) => p.delete(k));
    }
    if (next.period) {
      ['period', 'from', 'to'].forEach((k) => p.delete(k));
      const [from, to] = next.period.split('|');
      if (to) {
        p.set('from', from);
        p.set('to', to);
      } else p.set('period', from);
    }
    setParams(p, { replace: true });
  };
  const periodKey: string = calendar ?? (win ? `${win.from}|${win.to}` : 'lot');
  const periodOptions: { key: string; label: string; icon: typeof Scale }[] = [
    ...pairs.slice(0, 6).map((p) => {
      const fromDay = dayMonth(p.from);
      const toDay = dayMonth(p.to);
      return { key: `${p.from}|${p.to}`, label: t`Đợt cân ${fromDay} → ${toDay}`, icon: Scale };
    }),
    ...PERIODS.map((p) => ({ key: p.key, label: p.label(), icon: CalendarRange })),
  ];
  const pickLot = (id: string) => {
    setCowId(null);
    set({ lot: id });
  };
  const summary = lotId ? (fattening.byLot.get(lotId) ?? null) : null;
  const codeOf = useMemo(
    () => new Map((board.data?.cattle ?? []).map((c) => [c.id, c.code] as const)),
    [board.data],
  );
  const days = win ? daysBetween(win.from, win.to) : 0;
  const winFromDay = win ? dayMonth(win.from) : '';
  const winToDay = win ? dayMonth(win.to) : '';
  const winEndDay = win ? dayMonth(addDays(win.to, -1)) : '';

  return (
    <LotBoardFrame
      title={t`Tăng trọng & FCR`}
      isLoading={board.isLoading}
      error={board.error}
      onRetry={() => void board.refetch()}
      isEmpty={!!board.data && !row}
      empty={{
        icon: <TrendingUp />,
        title: t`Chưa có lô nào`,
        description: t`Nhập một lô và cân bò để xem tăng trọng và FCR.`,
        action: (
          <Link
            to="/app/lots"
            className={`${buttonClasses({ variant: 'brand', size: 'compact' })} no-underline`}
          >
            {t`Mở danh sách lô`}
          </Link>
        ),
      }}
      toolbar={
        row && win ? (
          <>
            <LotMenu
              label={t`Lô`}
              badge={row.code}
              current={row.lot.name ?? t`Lô`}
              selectedId={lotId}
              onPick={pickLot}
              groups={[
                {
                  title: t`Lô đang nuôi`,
                  items: live.map((r) => {
                    const heads = r.heads;
                    const adgText = adgOf(r.adg);
                    return {
                      id: r.lot.id!,
                      name: r.lot.name ?? t`Lô`,
                      sub: t`${heads} con · ${adgText} kg/ngày`,
                    };
                  }),
                },
                {
                  title: t`Lô đã bán`,
                  items: done.map((r) => {
                    const startDay = dmy(r.lot.startDate);
                    return { id: r.lot.id!, name: r.lot.name ?? t`Lô`, sub: t`nhập ${startDay}` };
                  }),
                },
              ]}
            />
            <FilterMenu
              variant="glass"
              label={t`Kỳ báo cáo`}
              value={periodKey}
              allKey={periodOptions[0]?.key ?? 'lot'}
              onChange={(p: string) => set({ period: p })}
              options={periodOptions}
            />
            <span className="flex min-w-0 flex-col px-2">
              <strong className="truncate text-[14px] text-ink">
                {byRounds
                  ? t`Giữa 2 đợt cân`
                  : (PERIODS.find((p) => p.key === calendar)?.label() ?? t`Từ đầu lô`)}
              </strong>
              <span className="truncate text-[12.5px] text-ink-muted tabular-nums">
                {days <= 0
                  ? t`Lô mới nhập hôm nay`
                  : byRounds
                    ? t`${winFromDay} → ${winToDay} · ${days} ngày`
                    : t`${winFromDay} – hết ${winEndDay} · ${days} ngày`}
              </span>
            </span>
            <Link
              to={`/app/lots/profit?lot=${lotId}`}
              className={`${glassControlClass} ml-auto font-bold text-ink no-underline hover:bg-white/80 dark:hover:bg-white/10`}
            >
              <Coins className="h-4 w-4" aria-hidden />
              <Trans>Mô phỏng lãi</Trans>
            </Link>
          </>
        ) : null
      }
      mainLabel={t`Tăng trọng từng con`}
      main={
        row && win ? (
          <CowsSheet
            row={row}
            cows={cows}
            loading={growth.isLoading}
            cowId={cowId}
            onCow={setCowId}
          />
        ) : (
          <div className="flex flex-1 items-center justify-center p-8">
            <EmptyState
              icon={<TrendingUp className="h-6 w-6" />}
              title={t`Chưa có lô nào`}
              description={t`Nhập một lô và cân bò để xem tăng trọng và FCR.`}
            />
          </div>
        )
      }
      asideLabel={t`FCR và so sánh`}
      aside={
        row && win ? (
          <SideSheet
            row={row}
            win={win}
            byRounds={byRounds}
            today={today}
            hasPostIntakeRound={hasPostIntakeRound}
            activeLotCattleIds={cows.filter((c) => c.cow.status === 'ACTIVE').map((c) => c.cow.id)}
            summary={summary}
            loading={fattening.isLoading && !summary}
            error={!summary && fattening.error ? fattening.error : null}
            cow={cows.find((c) => c.cow.id === cowId) ?? null}
            rows={rows}
            byLot={fattening.byLot}
            codeOf={codeOf}
            onLot={pickLot}
          />
        ) : null
      }
    />
  );
};

const CowsSheet: React.FC<{
  row: LotRow;
  cows: CowGrowth[];
  loading: boolean;
  cowId: string | null;
  onCow: (id: string) => void;
}> = ({ row, cows, loading, cowId, onCow }) => {
  const { t } = useLingui();
  const target = decimal(GAIN_TARGET, 1);
  const active = cows.filter((c) => c.cow.status === 'ACTIVE');
  const groups: ListGroup<CowGrowth>[] = [
    {
      key: 'low',
      name: t`Dưới mục tiêu ${target} kg/ngày`,
      color: '#d97706',
      items: active.filter((c) => c.sinceIntakeAdg != null && c.sinceIntakeAdg < GAIN_TARGET),
    },
    {
      key: 'ok',
      name: t`Đạt mục tiêu`,
      color: '#15803d',
      items: active.filter((c) => c.sinceIntakeAdg != null && c.sinceIntakeAdg >= GAIN_TARGET),
    },
    {
      key: 'wait',
      name: t`Chưa đủ một tuần từ lúc nhập tới lần cân cuối`,
      color: '#71717a',
      items: active.filter((c) => c.sinceIntakeAdg == null),
    },
    {
      key: 'gone',
      name: t`Đã rời lô · cân trong kỳ`,
      color: '#a1a1aa',
      items: cows.filter((c) => c.cow.status !== 'ACTIVE'),
    },
  ];
  const weighIns = cows.reduce((n, c) => n + c.weighIns.length, 0);
  const name = row.lot.name ?? t`Lô`;
  const adg = adgOf(row.adg);
  const avg = kgOf(row.avgKg);
  const gain = kgOf(row.gainKg, 1);
  const headCount = row.heads;
  const entryText = (c: CowGrowth) => {
    const day = dmy(c.cow.entryDate);
    const kg = kgOf(c.cow.initialWeightKg);
    return t`nhập ${day} · ${kg} kg`;
  };
  const timesText = (n: number) => t`${n} lần`;
  return (
    <>
      <CarePanelHeader
        tile={<TrendingUp className="h-[22px] w-[22px]" aria-hidden />}
        title={row.adg != null ? t`${adg} kg/con/ngày · ${name}` : t`Chưa đủ cân · ${name}`}
        sub={
          row.adg != null
            ? t`Mục tiêu ${target} · ${headCount} con · cân TB ${avg} kg · tăng TB ${gain} kg/con`
            : t`Mục tiêu ${target} · ${headCount} con · cân TB ${avg} kg · cần cân sau 7 ngày nuôi`
        }
      />
      <GroupedListbox
        groups={groups}
        columns={[
          t`Bò`,
          t`Cân gần nhất`,
          t`Các lần cân trong kỳ`,
          t`Tăng lần cân cuối`,
          t`Tăng từ lúc nhập`,
        ]}
        grid={GRID}
        getKey={(c) => c.cow.id}
        selectedKey={cowId ?? undefined}
        onPick={(c) => onCow(c.cow.id)}
        empty={
          <EmptyState
            icon={<Scale className="h-6 w-6" />}
            title={loading ? t`Đang tải các lần cân…` : t`Lô chưa có con nào`}
          />
        }
        renderRow={(c) => (
          <>
            <span className="flex min-w-0 flex-col">
              <span className="truncate text-[15px] font-bold text-ink tabular-nums">
                {c.cow.code}
              </span>
              <span className="truncate text-[12.5px] text-ink-muted tabular-nums">
                {entryText(c)}
              </span>
            </span>
            <span className="hidden min-w-0 flex-col md:flex">
              <span className="text-[14px] text-ink tabular-nums">{kgOf(c.latestKg)} kg</span>
              <span className="truncate text-[12.5px] text-ink-muted tabular-nums">
                {c.latestAt ? dmy(c.latestAt.slice(0, 10)) : t`chưa cân trong kỳ`}
              </span>
            </span>
            <span className="hidden min-w-0 items-center gap-3 md:flex">
              <Spark kgs={c.weighIns.map((m) => m.weightKg)} />
              <span className="text-[13px] text-ink-muted tabular-nums">
                {c.weighIns.length ? timesText(c.weighIns.length) : '—'}
              </span>
            </span>
            <span
              className={`hidden text-[14px] tabular-nums md:block ${gainTone(c.lastAdg)}`}
              title={t`So với lần cân ngay trước, chia số ngày giữa hai lần`}
            >
              {adgOf(c.lastAdg)}
            </span>
            <span className="flex flex-col items-end md:items-start">
              <span
                className={`text-[14.5px] font-bold tabular-nums ${gainTone(c.sinceIntakeAdg)}`}
              >
                {adgOf(c.sinceIntakeAdg)}
              </span>
              {c.sinceIntakeAdg != null && (
                <span className="text-[12px] text-ink-muted">{t`kg/ngày`}</span>
              )}
            </span>
          </>
        )}
      />
      <div
        className={`grid shrink-0 items-center gap-4 border-t border-line bg-[color-mix(in_srgb,var(--color-surface-sunken)_60%,var(--color-surface))] px-5 py-3 text-[14px] font-bold text-ink tabular-nums ${GRID}`}
      >
        <span>
          <Trans>Cả lô ·</Trans> {row.heads} {t`con`}
        </span>
        <span className="hidden md:block">{kgOf(row.avgKg)} kg</span>
        <span className="hidden md:block">{t`${weighIns} lần cân`}</span>
        <span className="hidden md:block" />
        <span className={`text-right md:text-left ${gainTone(row.adg)}`}>{adgOf(row.adg)}</span>
      </div>
      <p className="m-0 shrink-0 border-t border-line px-4 py-3 text-xs text-ink-muted">
        <Trans>
          Tăng từ lúc nhập = (cân gần nhất − cân lúc nhập) ÷ số ngày, khi đã nuôi ít nhất 7 ngày; số
          của lô là trung bình các con đang nuôi, giống thẻ lô và chuồng. Tăng lần cân cuối = chênh
          với lần cân trước ÷ số ngày giữa hai lần.
        </Trans>
      </p>
    </>
  );
};

const actionClass =
  'inline-flex h-8 shrink-0 cursor-pointer items-center gap-1 rounded-lg border-0 bg-surface-sunken px-2.5 text-[13px] font-bold text-brand-ink no-underline hover:bg-line focus-visible:outline-2 focus-visible:outline-focus disabled:cursor-wait disabled:opacity-60';

const openTaskStateLabel = (state: OpenFeedTask['state']) => {
  if (state === 'SUBMITTED') return t`Chờ duyệt`;
  if (state === 'LATE') return t`Trễ`;
  if (state === 'RETURNED') return t`Trả làm lại`;
  if (state === 'MISSING_LOG') return t`Thiếu bản ghi`;
  return t`Chưa làm`;
};

const openTaskDotClass = (state: OpenFeedTask['state']) => {
  if (state === 'SUBMITTED') return 'bg-brand';
  if (state === 'LATE' || state === 'RETURNED' || state === 'MISSING_LOG') return 'bg-danger';
  return 'bg-warning';
};

const openTaskMealWord = (scheduledAt: string) => {
  const hour = Number(scheduledAt.slice(11, 13));
  if (hour >= 4 && hour < 12) return t`sáng`;
  if (hour >= 12 && hour < 19) return t`chiều`;
  return scheduledAt.slice(11, 16);
};

const SideSheet: React.FC<{
  row: LotRow;
  win: { id: string; from: string; to: string };
  /** The window runs between two weigh rounds: its end is the second weighing day, not an exclusive midnight. */
  byRounds: boolean;
  today: string;
  hasPostIntakeRound: boolean;
  activeLotCattleIds: string[];
  summary: FatteningSummary | null;
  loading: boolean;
  error: unknown;
  cow: CowGrowth | null;
  rows: LotRow[];
  byLot: Map<string, FatteningSummary>;
  codeOf: Map<string, string>;
  onLot: (id: string) => void;
}> = ({
  row,
  win,
  byRounds,
  today,
  hasPostIntakeRound,
  activeLotCattleIds,
  summary,
  loading,
  error,
  cow,
  rows,
  byLot,
  codeOf,
  onLot,
}) => {
  const { t } = useLingui();
  const confirm = useConfirmFeed();
  const feedLogs = useLotFeedLogs(row.lot.id ?? null, win.from, win.to);
  const [asking, setAsking] = useState(false);
  const closeFcr = useCloseFcr();
  const [closing, setClosing] = useState(false);
  const [historyTab, setHistoryTab] = useState<LotHistoryTab | null>(null);
  const [weighTargetIds, setWeighTargetIds] = useState<string[] | null>(null);
  const [repriceTarget, setRepriceTarget] = useState<RepriceTarget | null>(null);

  const fcr = summary?.fcr ?? null;
  const basis = summary?.fcrBasis ?? null;
  const openTasks = basis?.openFeedTasks ?? [];
  const logItems = useMemo(() => feedLogs.data?.items ?? [], [feedLogs.data]);
  const logTotals = useMemo(() => feedLogs.data?.totals ?? [], [feedLogs.data]);
  const outlierGroups = useMemo(() => {
    const medianMap = new Map(
      logTotals.map((tot) => [tot.feedTypeId, tot.medianUnitPrice] as const),
    );
    return detectOutlierGroups(logItems, medianMap);
  }, [logItems, logTotals]);

  const missingToIds = (basis?.missingWeights ?? [])
    .filter((m) => m.side === 'TO')
    .map((m) => m.cattleId);
  const missingCount = missingToIds.length;
  const missingCodes = (side: 'FROM' | 'TO') =>
    (basis?.missingWeights ?? [])
      .filter((m) => m.side === side)
      .map((m) => codeOf.get(m.cattleId) ?? '?')
      .join(', ');
  const movesJoined = basis?.joined ?? 0;
  const movesSold = basis?.sold ?? 0;
  const movesExited = basis?.exited ?? 0;
  const movesOut = basis?.movedOut ?? 0;
  const exitedUnweighed = basis?.exitedWithoutWeighing ?? 0;
  const cowCode = cow?.cow.code ?? '';
  const cowEntryDay = cow ? dmy(cow.cow.entryDate) : '';
  const adgPerDay = (v: number) => {
    const value = adgOf(v);
    return t`${value} kg/ngày`;
  };
  const moves = basis
    ? [
        movesJoined ? t`${movesJoined} nhập` : '',
        movesSold ? t`${movesSold} bán` : '',
        movesExited ? t`${movesExited} chết, loại` : '',
        movesOut ? t`${movesOut} chuyển lô` : '',
      ]
        .filter(Boolean)
        .join(' · ')
    : '';
  const feeding = summary?.feeding ?? null;
  const health = summary?.health ?? null;
  const lotName = row.lot.name ?? '';
  const lotStart = row.lot.startDate ?? win.from;
  const confirmFrom = lotStart < win.from ? lotStart : win.from;
  const confirmFromText = dmy(confirmFrom);
  const confirmToText = dmy(addDays(win.to, -1));
  const endDayText = dayMonth(addDays(win.to, -1));
  // Same words as the toolbar: a calendar window's `to` is exclusive, a round window ends on its weighing day.
  const fromDayText = dayMonth(win.from);
  const toDayText = dayMonth(win.to);
  const span = byRounds ? t`${fromDayText} → ${toDayText}` : t`${fromDayText} – hết ${endDayText}`;
  const perKgGain =
    feeding && fcr?.totalGainKg && fcr.totalGainKg > 0
      ? vnd(feeding.recordedFeedCost / fcr.totalGainKg)
      : null;

  // A closed period keeps its numbers; what came after shows against them (round 3).
  const closedFcr = summary?.closed ?? null;
  const lateChanges = summary?.lateChanges ?? [];
  const liveFcr = fcr?.fcr ?? null;
  const canClose = liveFcr != null && (fcr?.reasons ?? []).length === 0;
  const closedChanged =
    closedFcr != null &&
    (lateChanges.length > 0 || (liveFcr != null && Math.abs(liveFcr - closedFcr.fcr) > 0.000001));
  const closedDay = closedFcr ? dmy(closedFcr.closedAt.slice(0, 10)) : '';
  const closedFcrText = closedFcr ? decimal(closedFcr.fcr) : '';
  const liveFcrText = liveFcr == null ? '—' : decimal(liveFcr);
  const closedBy = closedFcr?.closedByName ?? '';
  const changeLabel = (c: FcrLateChange) => {
    const when = `${dmy(c.fedAt.slice(0, 10))} ${c.fedAt.slice(11, 16)}`;
    return c.kind === 'ADDED'
      ? t`Thêm bữa ${when}`
      : c.kind === 'REPRICED'
        ? t`Sửa giá bữa ${when}`
        : t`Huỷ bữa ${when}`;
  };
  const changeSub = (c: FcrLateChange) => {
    const kg = withKg(c.quantityKg, 1);
    const who = c.byName ?? '—';
    const at = new Date(c.at).toLocaleDateString('vi-VN', { day: '2-digit', month: '2-digit' });
    return t`${kg} · ${who} · ghi ngày ${at}`;
  };
  // Feedings against their meals (round 4).
  const punct = feedLogs.data?.punctuality ?? null;
  const punctOnTime = punct?.onTime ?? 0;
  const punctMeals = punct?.meals ?? 0;
  const punctLate = punct?.late ?? 0;
  const punctEarly = punct?.early ?? 0;
  const punctSentLater = punct?.sentLater ?? 0;
  const punctParts = [
    punctLate ? t`${punctLate} trễ` : '',
    punctEarly ? t`${punctEarly} sớm` : '',
    punctSentLater ? t`${punctSentLater} gửi muộn` : '',
  ].filter(Boolean);

  const missingReasonCodes = (fcr?.reasons ?? []).filter((c) => c !== 'FEED_TASKS_OPEN');
  const hasMissingSection =
    (summary && ((fcr?.reasons.length ?? 0) > 0 || !hasPostIntakeRound)) ||
    outlierGroups.length > 0;
  const showNoWeighRoundRow =
    !hasPostIntakeRound && !(fcr?.reasons ?? []).includes('MISSING_BOUNDARY_WEIGHT');

  return (
    <>
      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto p-4 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
        {cow && (
          <IosSection
            title={t`Con ${cowCode}`}
            aside={
              <Link
                to={`/app/cattle/${cow.cow.id}`}
                className="text-[13px] font-bold text-brand-ink no-underline"
              >
                <Trans>Bản sao số</Trans>
              </Link>
            }
          >
            <IosRow label={t`Nhập lô ${cowEntryDay}`}>{kgOf(cow.cow.initialWeightKg)} kg</IosRow>
            {cow.weighIns.length === 0 ? (
              <p className="m-0 px-4 py-3 text-[14px] text-ink-muted">
                <Trans>Chưa cân trong kỳ này.</Trans>
              </p>
            ) : (
              [...cow.weighIns].reverse().map((m) => (
                <div
                  key={m.id}
                  className="flex min-h-12 items-center justify-between gap-4 px-4 py-2 text-[14.5px]"
                >
                  <span className="flex min-w-0 flex-col">
                    <span className="text-ink tabular-nums">
                      {dmy(m.measuredAt.slice(0, 10))} · {m.measuredAt.slice(11, 16)}
                    </span>
                    {m.note && (
                      <span className="truncate text-[12px] text-ink-muted">{m.note}</span>
                    )}
                  </span>
                  <span className="flex shrink-0 flex-col items-end">
                    <strong className="text-ink tabular-nums">{kgOf(m.weightKg, 1)} kg</strong>
                    <span className={`text-[12px] tabular-nums ${gainTone(m.adgKgPerDay)}`}>
                      {m.adgKgPerDay == null ? t`cùng ngày` : adgPerDay(m.adgKgPerDay)}
                    </span>
                  </span>
                </div>
              ))
            )}
          </IosSection>
        )}

        <IosSection
          title={t`FCR · ${span}`}
          aside={
            closedFcr ? (
              <span className="inline-flex items-center gap-1.5 text-[12.5px] font-semibold text-brand-ink">
                <span aria-hidden className="h-1.5 w-1.5 rounded-full bg-brand" />
                {t`Đã chốt ${closedDay}`}
              </span>
            ) : undefined
          }
        >
          {loading ? (
            <p className="m-0 px-4 py-3 text-[14px] text-ink-muted">
              <Trans>Đang tính…</Trans>
            </p>
          ) : !summary ? (
            <p className="m-0 px-4 py-3 text-[14px] text-ink-muted">
              {error instanceof ApiError && error.status === 429
                ? t`Bạn xem quá nhiều lô trong một phút. Đợi một lát rồi chọn lại lô.`
                : error
                  ? t`Chưa đọc được số của lô. Thử tải lại trang.`
                  : t`FCR tính trên những ngày đã qua; lô nhập hôm nay có số từ ngày mai.`}
            </p>
          ) : (
            <>
              <div className="flex min-h-14 items-center justify-between gap-4 px-4 py-2.5">
                <span className="inline-flex items-center gap-1.5 text-[14.5px] font-medium text-ink-muted">
                  <span>FCR</span>
                  <Tooltip label={t`kg thức ăn cho 1 kg tăng trọng`} side="top">
                    <button
                      type="button"
                      aria-label={t`Giải thích FCR`}
                      className="inline-flex h-5 w-5 items-center justify-center rounded-full border-0 bg-transparent text-ink-subtle hover:text-ink focus-visible:outline-2 focus-visible:outline-focus"
                    >
                      <Info className="h-3.5 w-3.5" aria-hidden />
                    </button>
                  </Tooltip>
                </span>
                <strong
                  className={`text-[22px] tabular-nums ${fcr?.fcr == null ? 'text-ink-muted' : 'text-ink'}`}
                >
                  {fcr?.fcr == null ? '—' : decimal(fcr.fcr)}
                </strong>
              </div>
              <IosRow label={t`Thức ăn`}>
                {withKg(fcr?.totalFeedKg ?? feeding?.knownQuantityKg, 1)}
              </IosRow>
              <IosRow label={t`Tăng trọng`}>{withKg(fcr?.totalGainKg, 1)}</IosRow>
              {perKgGain && <IosRow label={t`Tiền thức ăn / kg tăng`}>{perKgGain}</IosRow>}
              {closedFcr && (
                <IosRow label={t`Lúc chốt`}>
                  <span className={closedChanged ? 'text-warning' : ''}>
                    {closedChanged ? t`${closedFcrText} → nay ${liveFcrText}` : closedFcrText}
                  </span>
                  <span className="block text-[12px] font-normal text-ink-muted">
                    {t`${closedDay} · ${closedBy}`}
                  </span>
                </IosRow>
              )}
              {punctMeals > 0 && (
                <button
                  type="button"
                  onClick={() => setHistoryTab('feed')}
                  className="flex min-h-14 w-full cursor-pointer items-center justify-between gap-4 border-0 bg-transparent px-4 py-2.5 text-left text-[14.5px] hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus"
                >
                  <span className="shrink-0 text-ink-muted">{t`Đúng giờ`}</span>
                  <span className="flex min-w-0 items-center gap-2">
                    <span className="flex min-w-0 flex-col items-end">
                      <strong className="text-ink tabular-nums">{t`${punctOnTime}/${punctMeals} bữa`}</strong>
                      {punctParts.length > 0 && (
                        <span className="truncate text-[12px] text-warning tabular-nums">
                          {punctParts.join(' · ')}
                        </span>
                      )}
                    </span>
                    <ChevronRight className="h-4 w-4 shrink-0 text-ink-placeholder" aria-hidden />
                  </span>
                </button>
              )}
              {moves && (
                <IosRow label={t`Vào, ra trong kỳ`}>
                  {moves}
                  {basis?.exitedWithoutWeighing ? (
                    <span className={`block text-[12px] ${WARN}`}>
                      {t`${exitedUnweighed} con chết chưa cân: tính không tăng`}
                    </span>
                  ) : null}
                </IosRow>
              )}
            </>
          )}
        </IosSection>

        {closedChanged && (
          <IosSection title={t`Sau khi chốt`}>
            {lateChanges.map((c) => (
              <div
                key={`${c.kind}-${c.feedLogId}`}
                className="flex min-h-14 items-center gap-3 px-4 py-2.5"
              >
                <span aria-hidden className="h-2 w-2 shrink-0 rounded-full bg-warning" />
                <span className="flex min-w-0 flex-1 flex-col">
                  <span className="truncate text-[14px] leading-5 text-ink">{changeLabel(c)}</span>
                  <span className="truncate text-[12px] text-ink-muted tabular-nums">
                    {changeSub(c)}
                  </span>
                </span>
              </div>
            ))}
            <div className="flex min-h-14 items-center gap-3 px-4 py-2.5">
              <span className="min-w-0 flex-1 text-[14px] leading-5 text-ink">
                {t`FCR ${closedFcrText} → ${liveFcrText}`}
              </span>
              <button
                type="button"
                disabled={!canClose || closeFcr.isPending}
                onClick={() => setClosing(true)}
                className={actionClass}
              >
                <Trans>Chốt lại</Trans>
                <ChevronRight className="h-3.5 w-3.5" aria-hidden />
              </button>
            </div>
          </IosSection>
        )}

        {hasMissingSection && (
          <IosSection title={t`Còn thiếu`}>
            {showNoWeighRoundRow && (
              <div className="flex min-h-14 items-center gap-3 px-4 py-2.5">
                <span aria-hidden className="h-2 w-2 shrink-0 rounded-full bg-warning" />
                <span className="min-w-0 flex-1 text-[14px] leading-5 text-ink">
                  <Trans>Chưa cân cả lô sau khi nhập</Trans>
                </span>
                <button
                  type="button"
                  disabled={activeLotCattleIds.length === 0}
                  onClick={() => setWeighTargetIds(activeLotCattleIds)}
                  className={actionClass}
                >
                  <Trans>Giao cân cả lô</Trans>
                  <ChevronRight className="h-3.5 w-3.5" aria-hidden />
                </button>
              </div>
            )}

            {openTasks.map((task) => {
              const taskDay = dayMonth(task.scheduledAt.slice(0, 10));
              const mealWord = openTaskMealWord(task.scheduledAt);
              const who = task.assigneeName ?? t`Chưa giao`;
              const stateText = openTaskStateLabel(task.state);
              const targetUrl =
                task.state === 'SUBMITTED'
                  ? `/app/approvals?id=${task.workTaskId}`
                  : `/app/tasks?date=${task.scheduledAt.slice(0, 10)}`;
              return (
                <div key={task.workTaskId} className="flex min-h-14 items-center gap-3 px-4 py-2.5">
                  <span
                    aria-hidden
                    className={`h-2 w-2 shrink-0 rounded-full ${openTaskDotClass(task.state)}`}
                  />
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-[14px] leading-5 text-ink">
                      {t`Cho ăn ${taskDay} ${mealWord} · ${who}`}
                    </span>
                    <span className="block text-[12px] font-medium text-ink-muted">
                      {stateText}
                    </span>
                  </span>
                  <Link to={targetUrl} className={actionClass}>
                    {task.state === 'SUBMITTED' ? t`Duyệt` : t`Xử lý`}
                    <ChevronRight className="h-3.5 w-3.5" aria-hidden />
                  </Link>
                </div>
              );
            })}

            {missingReasonCodes.map((code) => {
              const r = reasonOf(code);
              if (code === 'MISSING_BOUNDARY_WEIGHT') {
                const fromMissing = missingCodes('FROM');
                const toMissing = missingCodes('TO');
                const text = !hasPostIntakeRound
                  ? t`Chưa cân cả lô sau khi nhập`
                  : basis?.missingWeights.length
                    ? [
                        fromMissing && t`Chưa cân đầu kỳ: ${fromMissing}`,
                        toMissing && t`Chưa cân cuối kỳ: ${toMissing}`,
                      ]
                        .filter(Boolean)
                        .join('. ')
                    : r.text();
                const idsToWeigh =
                  missingToIds.length > 0 && missingToIds.length < activeLotCattleIds.length
                    ? missingToIds
                    : activeLotCattleIds;
                const weighBtnLabel =
                  missingToIds.length > 0 && missingToIds.length < activeLotCattleIds.length
                    ? t`Giao cân ${missingCount} con`
                    : t`Giao cân cả lô`;
                return (
                  <div key={code} className="flex min-h-14 items-center gap-3 px-4 py-2.5">
                    <span aria-hidden className="h-2 w-2 shrink-0 rounded-full bg-warning" />
                    <span className="min-w-0 flex-1 text-[14px] leading-5 text-ink">{text}</span>
                    <button
                      type="button"
                      disabled={idsToWeigh.length === 0}
                      onClick={() => setWeighTargetIds(idsToWeigh)}
                      className={actionClass}
                    >
                      {weighBtnLabel}
                      <ChevronRight className="h-3.5 w-3.5" aria-hidden />
                    </button>
                  </div>
                );
              }
              if (code === 'FEED_NOT_CONFIRMED') {
                return (
                  <div key={code} className="flex min-h-14 items-center gap-3 px-4 py-2.5">
                    <span aria-hidden className="h-2 w-2 shrink-0 rounded-full bg-warning" />
                    <span className="min-w-0 flex-1 text-[14px] leading-5 text-ink">
                      {t`Bạn tự ghi thức ăn cho lô này; xác nhận đã ghi đủ tới ${endDayText}`}
                    </span>
                    <button
                      type="button"
                      disabled={confirm.isPending}
                      onClick={() => setAsking(true)}
                      className={actionClass}
                    >
                      <CheckCheck className="h-4 w-4" aria-hidden />
                      <Trans>Xác nhận</Trans>
                    </button>
                  </div>
                );
              }
              return (
                <div key={code} className="flex min-h-14 items-center gap-3 px-4 py-2.5">
                  <span aria-hidden className="h-2 w-2 shrink-0 rounded-full bg-warning" />
                  <span className="min-w-0 flex-1 text-[14px] leading-5 text-ink">{r.text()}</span>
                  {r.action.kind === 'link' ? (
                    <Link
                      to={
                        r.action.to === '/app/lots/plan'
                          ? `/app/lots/plan/${row.lot.id}`
                          : r.action.to
                      }
                      className={actionClass}
                    >
                      {r.action.label()}
                      <ChevronRight className="h-3.5 w-3.5" aria-hidden />
                    </Link>
                  ) : null}
                </div>
              );
            })}

            {outlierGroups.map((og) => {
              const feedName = og.feedTypeName;
              const mult = og.maxMultiplier;
              return (
                <div
                  key={`outlier-${og.feedTypeId}`}
                  className="flex min-h-14 items-center gap-3 px-4 py-2.5"
                >
                  <span aria-hidden className="h-2 w-2 shrink-0 rounded-full bg-warning" />
                  <span className="min-w-0 flex-1 text-[14px] leading-5 text-ink">
                    {t`Giá ${feedName} lệch ${mult}× so với trung vị`}
                  </span>
                  <button
                    type="button"
                    onClick={() =>
                      setRepriceTarget({
                        feedTypeId: og.feedTypeId,
                        feedTypeName: og.feedTypeName,
                        unit: og.unit,
                        batchId: row.lot.id ?? undefined,
                        fromDay: og.fromDay,
                        toDayExclusive: og.toDayExclusive,
                        suggestedPrice: og.medianUnitPrice,
                        affectedCount: og.outlierCount,
                      })
                    }
                    className={actionClass}
                  >
                    <Trans>Sửa giá</Trans>
                    <ChevronRight className="h-3.5 w-3.5" aria-hidden />
                  </button>
                </div>
              );
            })}

            {confirm.error && (
              <p role="alert" className="m-0 px-4 py-2.5 text-[13px] font-semibold text-danger">
                {confirm.error.message}
              </p>
            )}
          </IosSection>
        )}

        <IosSection title={t`Các lô cùng kỳ`}>
          {rows
            .filter((r) => r.lot.id)
            .map((r) => {
              const f = byLot.get(r.lot.id!)?.fcr.fcr ?? null;
              const lotHeads = r.heads;
              return (
                <button
                  key={r.lot.id}
                  type="button"
                  onClick={() => onLot(r.lot.id!)}
                  className="flex min-h-12 w-full cursor-pointer items-center justify-between gap-3 border-0 bg-transparent px-4 py-2.5 text-left hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus"
                >
                  <span className="flex min-w-0 flex-col">
                    <span
                      className={`truncate text-[14.5px] text-ink ${r.lot.id === row.lot.id ? 'font-bold' : ''}`}
                    >
                      {r.lot.name ?? t`Lô`}
                    </span>
                    <span className="text-[12px] text-ink-muted tabular-nums">
                      {r.done ? t`đã bán` : t`${lotHeads} con`} ·{' '}
                      {r.adg == null ? (
                        t`chưa đủ cân`
                      ) : (
                        <>
                          <span className={gainTone(r.adg)}>{adgOf(r.adg)}</span> {t`kg/ngày`}
                        </>
                      )}
                    </span>
                  </span>
                  <span className="flex shrink-0 flex-col items-end">
                    <strong className="text-[14.5px] text-ink tabular-nums">
                      {f == null ? '—' : decimal(f)}
                    </strong>
                    <span className="text-[11px] text-ink-muted">FCR</span>
                  </span>
                </button>
              );
            })}
        </IosSection>
      </div>

      {/* Thao tác: pinned under the scrolling body, opening upward like WorkerPanel. */}
      <ActionFooter
        actions={[
          {
            key: 'feed-history',
            icon: Utensils,
            color: '#15803d',
            label: t`Lịch sử cho ăn`,
            onSelect: () => setHistoryTab('feed'),
          },
          {
            key: 'health-history',
            icon: Pill,
            color: '#ea580c',
            label: t`Lịch sử thuốc & điều trị`,
            onSelect: () => setHistoryTab('health'),
          },
          ...(canClose && !closedFcr
            ? [
                {
                  key: 'close-fcr',
                  icon: Lock,
                  color: '#00875a',
                  label: t`Chốt kỳ FCR`,
                  onSelect: () => setClosing(true),
                },
              ]
            : []),
          ...(activeLotCattleIds.length > 0
            ? [
                {
                  key: 'weigh-lot',
                  icon: Scale,
                  color: '#0f766e',
                  label: t`Giao cân cả lô`,
                  onSelect: () => setWeighTargetIds(activeLotCattleIds),
                },
              ]
            : []),
          ...(outlierGroups.length > 0
            ? [
                {
                  key: 'reprice-outlier',
                  icon: AlertTriangle,
                  color: '#d97706',
                  label: t`Sửa giá thức ăn`,
                  onSelect: () => {
                    const og = outlierGroups[0];
                    setRepriceTarget({
                      feedTypeId: og.feedTypeId,
                      feedTypeName: og.feedTypeName,
                      unit: og.unit,
                      batchId: row.lot.id ?? undefined,
                      fromDay: og.fromDay,
                      toDayExclusive: og.toDayExclusive,
                      suggestedPrice: og.medianUnitPrice,
                      affectedCount: og.outlierCount,
                    });
                  },
                },
              ]
            : []),
        ]}
      />

      {historyTab && row.lot.id && (
        <LotHistoryDialog
          lotId={row.lot.id}
          lotName={lotName}
          spanLabel={span}
          byRounds={byRounds}
          initialTab={historyTab}
          items={logItems}
          totals={logTotals}
          outlierGroups={outlierGroups}
          health={health}
          loadingFeed={feedLogs.isLoading}
          onClose={() => setHistoryTab(null)}
        />
      )}

      {closing && row.lot.id && (
        <ConfirmDialog
          title={closedFcr ? t`Chốt lại kỳ FCR` : t`Chốt kỳ FCR`}
          body={t`Kỳ ${span}: FCR ${liveFcrText}. Số này được giữ lại; bữa ghi sau đó hiện ở mục Sau khi chốt.`}
          confirm={closedFcr ? t`Chốt lại` : t`Chốt kỳ`}
          icon={Lock}
          onConfirm={() => closeFcr.mutate({ lotId: row.lot.id!, from: win.from, to: win.to })}
          onClose={() => setClosing(false)}
        />
      )}

      {asking && (
        <ConfirmDialog
          title={t`Xác nhận đủ thức ăn`}
          body={t`Mọi lần cho ăn của lô ${lotName} từ ${confirmFromText} tới hết ${confirmToText} đã được ghi. Lời xác nhận này dùng được cho các kỳ sau cho tới khi có bản ghi cho ăn mới.`}
          confirm={t`Xác nhận`}
          icon={CheckCheck}
          onConfirm={() => confirm.mutate({ lotId: row.lot.id!, from: confirmFrom, to: win.to })}
          onClose={() => setAsking(false)}
        />
      )}

      {weighTargetIds && weighTargetIds.length > 0 && (
        <WeighGiving
          cattleIds={weighTargetIds}
          today={today}
          onClose={() => setWeighTargetIds(null)}
        />
      )}

      {repriceTarget && (
        <RepriceFeedLogsDialog target={repriceTarget} onClose={() => setRepriceTarget(null)} />
      )}
    </>
  );
};

export default ReportsAnalyticsPage;
