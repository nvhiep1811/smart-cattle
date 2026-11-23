import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { CalendarRange, CheckCheck, ChevronRight, Coins, Scale, TrendingUp } from 'lucide-react';
import { ApiError } from '@/api/http';
import type { FatteningSummary } from '@/api/tenant/reports';
import { glassControlClass } from '@/components/ui/classes';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { EmptyState } from '@/components/ui/EmptyState';
import { FilterMenu } from '@/components/ui/FilterMenu';
import { GroupedListbox, type ListGroup } from '@/components/ui/GroupedListbox';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { useLotBoard } from '@/hooks/queries/tenant/useLots';
import { useConfirmFeed, useFattening, useGrowth } from '@/hooks/queries/tenant/useReports';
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
  const rounds =
    row && board.data ? weighRounds(row.lot.id!, board.data.cattle, growth.data ?? []) : [];
  // Consecutive rounds, newest first.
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
    ...pairs.slice(0, 6).map((p) => ({
      key: `${p.from}|${p.to}`,
      label: t`Đợt cân ${dayMonth(p.from)} → ${dayMonth(p.to)}`,
      icon: Scale,
    })),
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

  return (
    <LotBoardFrame
      title={t`Tăng trọng & FCR`}
      isLoading={board.isLoading}
      error={board.error}
      onRetry={() => void board.refetch()}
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
                  items: live.map((r) => ({
                    id: r.lot.id!,
                    name: r.lot.name ?? t`Lô`,
                    sub: t`${r.heads} con · ${adgOf(r.adg)} kg/ngày`,
                  })),
                },
                {
                  title: t`Lô đã bán`,
                  items: done.map((r) => ({
                    id: r.lot.id!,
                    name: r.lot.name ?? t`Lô`,
                    sub: t`nhập ${dmy(r.lot.startDate)}`,
                  })),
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
                    ? t`${dayMonth(win.from)} → ${dayMonth(win.to)} · ${days} ngày`
                    : t`${dayMonth(win.from)} – hết ${dayMonth(addDays(win.to, -1))} · ${days} ngày`}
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
  const active = cows.filter((c) => c.cow.status === 'ACTIVE');
  const groups: ListGroup<CowGrowth>[] = [
    {
      key: 'low',
      name: t`Dưới mục tiêu ${decimal(GAIN_TARGET, 1)} kg/ngày`,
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
  const target = decimal(GAIN_TARGET, 1);
  const avg = kgOf(row.avgKg);
  const gain = kgOf(row.gainKg, 1);
  return (
    <>
      <CarePanelHeader
        tile={<TrendingUp className="h-[22px] w-[22px]" aria-hidden />}
        title={row.adg != null ? t`${adg} kg/con/ngày · ${name}` : t`Chưa đủ cân · ${name}`}
        sub={
          row.adg != null
            ? t`Mục tiêu ${target} · ${row.heads} con · cân TB ${avg} kg · tăng TB ${gain} kg/con`
            : t`Mục tiêu ${target} · ${row.heads} con · cân TB ${avg} kg · cần cân sau 7 ngày nuôi`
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
                {t`nhập ${dmy(c.cow.entryDate)} · ${kgOf(c.cow.initialWeightKg)} kg`}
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
                {c.weighIns.length ? t`${c.weighIns.length} lần` : '—'}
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

const SideSheet: React.FC<{
  row: LotRow;
  win: { id: string; from: string; to: string };
  summary: FatteningSummary | null;
  loading: boolean;
  error: unknown;
  cow: CowGrowth | null;
  rows: LotRow[];
  byLot: Map<string, FatteningSummary>;
  codeOf: Map<string, string>;
  onLot: (id: string) => void;
}> = ({ row, win, summary, loading, error, cow, rows, byLot, codeOf, onLot }) => {
  const { t } = useLingui();
  const confirm = useConfirmFeed();
  const [asking, setAsking] = useState(false);
  const fcr = summary?.fcr ?? null;
  const basis = summary?.fcrBasis ?? null;
  // Animals still missing their in-weight (FROM) or out-weight (TO), by code.
  const missingCodes = (side: 'FROM' | 'TO') =>
    (basis?.missingWeights ?? [])
      .filter((m) => m.side === side)
      .map((m) => codeOf.get(m.cattleId) ?? '?')
      .join(', ');
  const moves = basis
    ? [
        basis.joined ? t`${basis.joined} nhập` : '',
        basis.sold ? t`${basis.sold} bán` : '',
        basis.exited ? t`${basis.exited} chết, loại` : '',
        basis.movedOut ? t`${basis.movedOut} chuyển lô` : '',
      ]
        .filter(Boolean)
        .join(' · ')
    : '';
  const feeding = summary?.feeding ?? null;
  const health = summary?.health ?? null;
  // What a kg of feed cost on average: the bag prices the feedings were recorded at, over their kg.
  const perKg =
    feeding && feeding.knownQuantityKg > 0 && feeding.recordedFeedCost > 0
      ? Math.round(feeding.recordedFeedCost / feeding.knownQuantityKg).toLocaleString('vi-VN')
      : null;
  const feedPerKg = perKg ? t`${perKg} đ/kg` : null;
  const lotName = row.lot.name ?? '';
  const span = t`${dayMonth(win.from)} → ${dayMonth(win.to)}`;
  // Feed cost of one kg gained = FCR × the feed's price per kg, from the prices the feedings were recorded at.
  const perKgGain =
    feeding && fcr?.totalGainKg && fcr.totalGainKg > 0
      ? vnd(feeding.recordedFeedCost / fcr.totalGainKg)
      : null;
  return (
    <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto p-4 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
      {cow && (
        <IosSection
          title={t`Con ${cow.cow.code}`}
          aside={
            <Link
              to={`/app/cattle/${cow.cow.id}`}
              className="text-[13px] font-bold text-brand-ink no-underline"
            >
              <Trans>Bản sao số</Trans>
            </Link>
          }
        >
          <IosRow label={t`Nhập lô ${dmy(cow.cow.entryDate)}`}>
            {kgOf(cow.cow.initialWeightKg)} kg
          </IosRow>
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
                  {m.note && <span className="truncate text-[12px] text-ink-muted">{m.note}</span>}
                </span>
                <span className="flex shrink-0 flex-col items-end">
                  <strong className="text-ink tabular-nums">{kgOf(m.weightKg, 1)} kg</strong>
                  <span className={`text-[12px] tabular-nums ${gainTone(m.adgKgPerDay)}`}>
                    {m.adgKgPerDay == null ? t`cùng ngày` : t`${adgOf(m.adgKgPerDay)} kg/ngày`}
                  </span>
                </span>
              </div>
            ))
          )}
        </IosSection>
      )}

      <IosSection title={t`FCR · ${span}`}>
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
            <IosRow label={t`Thức ăn đã ghi`}>
              {withKg(fcr?.totalFeedKg ?? feeding?.knownQuantityKg, 1)}
            </IosRow>
            <IosRow label={t`Tăng trọng cả lô`}>{withKg(fcr?.totalGainKg, 1)}</IosRow>
            <div className="flex min-h-14 items-center justify-between gap-4 px-4 py-2.5">
              <span className="flex flex-col">
                <span className="text-[14.5px] text-ink-muted">FCR</span>
                <span className="text-[12px] text-ink-muted">
                  <Trans>kg thức ăn cho 1 kg tăng trọng</Trans>
                </span>
              </span>
              <strong
                className={`text-[22px] tabular-nums ${fcr?.fcr == null ? 'text-ink-muted' : 'text-ink'}`}
              >
                {fcr?.fcr == null ? '—' : decimal(fcr.fcr)}
              </strong>
            </div>
            {perKgGain && <IosRow label={t`Tiền thức ăn / kg tăng`}>{perKgGain}</IosRow>}
            {moves && (
              <IosRow label={t`Vào, ra trong kỳ`}>
                {moves}
                {basis?.exitedWithoutWeighing ? (
                  <span className={`block text-[12px] ${WARN}`}>
                    {t`${basis.exitedWithoutWeighing} con chết chưa cân: tính không tăng`}
                  </span>
                ) : null}
              </IosRow>
            )}
          </>
        )}
      </IosSection>

      {summary && (fcr?.reasons.length ?? 0) > 0 && (
        <IosSection title={t`Cần bổ sung để tính FCR`}>
          {fcr!.reasons.map((code) => {
            const r = reasonOf(code);
            return (
              <div key={code} className="flex min-h-14 items-center gap-3 px-4 py-2.5">
                <span aria-hidden className="h-2 w-2 shrink-0 rounded-full bg-warning" />
                <span className="min-w-0 flex-1 text-[14px] leading-5 text-ink">
                  {code === 'MISSING_BOUNDARY_WEIGHT' && basis?.missingWeights.length
                    ? [
                        missingCodes('FROM') && t`Chưa cân đầu kỳ: ${missingCodes('FROM')}`,
                        missingCodes('TO') && t`Chưa cân cuối kỳ: ${missingCodes('TO')}`,
                      ]
                        .filter(Boolean)
                        .join('. ')
                    : r.text()}
                </span>
                {r.action.kind === 'confirm' ? (
                  <button
                    type="button"
                    disabled={confirm.isPending}
                    onClick={() => setAsking(true)}
                    className={actionClass}
                  >
                    <CheckCheck className="h-4 w-4" aria-hidden />
                    <Trans>Xác nhận</Trans>
                  </button>
                ) : r.action.kind === 'link' ? (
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
          {confirm.error && (
            <p role="alert" className="m-0 px-4 py-2.5 text-[13px] font-semibold text-danger">
              {confirm.error.message}
            </p>
          )}
        </IosSection>
      )}

      {feeding && (
        <IosSection
          title={t`Cho ăn trong kỳ`}
          aside={
            <Link to="/app/inventory" className="text-[13px] font-bold text-brand-ink no-underline">
              <Trans>Giá thức ăn</Trans>
            </Link>
          }
        >
          <IosRow label={t`Lần ghi cho ăn`}>{feeding.activeLogCount}</IosRow>
          <IosRow label={t`Quy ra kg`}>{kgOf(feeding.knownQuantityKg, 1)} kg</IosRow>
          {feeding.unconvertedLogCount > 0 && (
            <IosRow label={t`Chưa quy đổi ra kg`}>
              <span className={WARN}>{t`${feeding.unconvertedLogCount} lần`}</span>
            </IosRow>
          )}
          <IosRow label={t`Tiền thức ăn đã ghi`}>{vnd(feeding.recordedFeedCost)}</IosRow>
          {feedPerKg && <IosRow label={t`Giá trung bình`}>{feedPerKg}</IosRow>}
        </IosSection>
      )}

      {health && (
        <IosSection
          title={t`Thuốc, điều trị trong kỳ`}
          aside={
            <Link to="/app/inventory" className="text-[13px] font-bold text-brand-ink no-underline">
              <Trans>Giá thuốc</Trans>
            </Link>
          }
        >
          <IosRow label={t`Lần điều trị`}>{health.treatmentCount}</IosRow>
          <IosRow label={t`Tiền thuốc đã ghi`}>{vnd(health.recordedTreatmentCost)}</IosRow>
          {health.unknownPriceTreatmentCount > 0 && (
            <IosRow label={t`Chưa có giá thuốc`}>
              <span className={WARN}>{t`${health.unknownPriceTreatmentCount} lần`}</span>
            </IosRow>
          )}
        </IosSection>
      )}

      <IosSection title={t`Các lô cùng kỳ`}>
        {rows
          .filter((r) => r.lot.id)
          .map((r) => {
            const f = byLot.get(r.lot.id!)?.fcr.fcr ?? null;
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
                    {r.done ? t`đã bán` : t`${r.heads} con`} ·{' '}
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

      {asking && (
        <ConfirmDialog
          title={t`Xác nhận đủ thức ăn`}
          body={t`Mọi lần cho ăn của lô ${lotName} từ ${dmy(win.from)} tới hết ${dmy(addDays(win.to, -1))} đã được ghi. FCR sẽ tính từ số đã ghi này.`}
          confirm={t`Xác nhận`}
          icon={CheckCheck}
          onConfirm={() => confirm.mutate({ lotId: row.lot.id!, from: win.from, to: win.to })}
          onClose={() => setAsking(false)}
        />
      )}
    </div>
  );
};

export default ReportsAnalyticsPage;
