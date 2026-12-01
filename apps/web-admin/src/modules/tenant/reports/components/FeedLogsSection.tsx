import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { AlertTriangle, Camera, ChevronLeft, ChevronRight, Pill, Utensils } from 'lucide-react';
import type { HistoryEvent } from '@/api/tenant/history';
import type { FatteningSummary, FeedTypeTotal, LotFeedLogItem } from '@/api/tenant/reports';
import { HistoryLog } from '@/components/domain/HistoryLog';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { useLotLog } from '@/hooks/queries/tenant/useLots';
import { isPriceOutlier, type FeedPriceOutlierGroup } from '../priceOutlier';
import { FeedLogDetailPane } from './FeedLogDetailSheet';
import { RepriceFields } from './RepriceFeedLogsDialog';
import { nextDay, repriceErrorText, useRepriceForm, type RepriceTarget } from './repriceForm';
import { dayMonthOf, mealOffsetText } from './feedTimes';

export type LotHistoryTab = 'feed' | 'health';

const HEALTH_KINDS: HistoryEvent['kind'][] = ['TREAT', 'VACCINE', 'CASE', 'REPORT'];

const vnd = (v: number | null) => {
  if (v == null) return '—';
  const n = Math.round(v).toLocaleString('vi-VN');
  return t`${n} đ`;
};

const dayLabel = (isoDate: string) =>
  `${isoDate.slice(8, 10)}/${isoDate.slice(5, 7)}/${isoDate.slice(0, 4)}`;
const hhmm = (isoDateTime: string) => isoDateTime.slice(11, 16);

const groupByDay = (list: LotFeedLogItem[]) => {
  const groups: { day: string; rows: LotFeedLogItem[] }[] = [];
  for (const row of list) {
    const day = row.fedAt.slice(0, 10);
    const last = groups[groups.length - 1];
    if (last && last.day === day) last.rows.push(row);
    else groups.push({ day, rows: [row] });
  }
  return groups;
};

/** The reprice form inside the history modal's side pane. */
const RepricePane: React.FC<{ target: RepriceTarget; onDone: () => void; onBack: () => void }> = ({
  target,
  onDone,
  onBack,
}) => {
  const { t } = useLingui();
  const form = useRepriceForm(target, onDone);
  return (
    <form
      className="flex min-h-0 flex-1 flex-col"
      onSubmit={(e) => void form.submit(e)}
      aria-label={t`Sửa giá bản ghi cho ăn`}
    >
      <div className="min-h-0 flex-1 overflow-y-auto px-4 py-4 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
        <RepriceFields form={form} idPrefix="hist-rp" />
      </div>
      <div className="flex shrink-0 flex-wrap items-center justify-end gap-2 border-t border-line px-4 py-3">
        {form.error != null && (
          <p role="alert" className="m-0 mr-auto text-xs font-semibold text-danger">
            {repriceErrorText(form.error)}
          </p>
        )}
        <Button type="button" variant="secondary" size="compact" onClick={onBack}>
          <Trans>Quay lại</Trans>
        </Button>
        <Button type="submit" variant="brand" size="compact" disabled={!form.canSave}>
          {form.pending ? t`Đang cập nhật…` : t`Lưu giá mới`}
        </Button>
      </div>
    </form>
  );
};

type Pane = { kind: 'detail' } | { kind: 'reprice'; target: RepriceTarget };

/**
 * Spacious, fixed-size modal for inspecting a lot's feeding history and medication/treatment
 * history. Opened from the pinned ActionFooter ("Thao tác") on the FCR side sheet so the main
 * sidebar stays clean and scannable. Feeding is a master-detail view in this one modal: the list on the left,
 * the selected feeding (or its reprice form) on the right — never a dialog on top of it. On a narrow screen the
 * pane replaces the list, with a back chevron.
 */
export const LotHistoryDialog: React.FC<{
  lotId: string;
  lotName: string;
  spanLabel: string;
  /** The FCR period runs between two weigh rounds: a later feeding belongs to the next round, not to tomorrow. */
  byRounds: boolean;
  initialTab: LotHistoryTab;
  items: LotFeedLogItem[];
  totals: FeedTypeTotal[];
  outlierGroups: FeedPriceOutlierGroup[];
  health: FatteningSummary['health'] | null;
  loadingFeed: boolean;
  onClose: () => void;
}> = ({
  lotId,
  lotName,
  spanLabel,
  byRounds,
  initialTab,
  items,
  totals,
  outlierGroups,
  health,
  loadingFeed,
  onClose,
}) => {
  const { t } = useLingui();
  const [tab, setTab] = useState<LotHistoryTab>(initialTab);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [pane, setPane] = useState<Pane>({ kind: 'detail' });
  // Narrow screens show either the list or the pane.
  const [paneOpen, setPaneOpen] = useState(false);
  const lotLog = useLotLog(lotId);

  const medianByType = useMemo(
    () => new Map(totals.map((tot) => [tot.feedTypeId, tot.medianUnitPrice] as const)),
    [totals],
  );

  // The selected feeding, else the newest one, so the pane is never empty on a wide screen.
  const selected = items.find((i) => i.id === selectedId) ?? items[0] ?? null;
  const selectedOutlier =
    selected != null &&
    selected.status === 'ACTIVE' &&
    isPriceOutlier(selected.unitPrice, medianByType.get(selected.feedTypeId));
  const backToList = () => {
    setPane({ kind: 'detail' });
    setPaneOpen(false);
  };
  const afterChange = () => {
    // The changed log is replaced or gone from the ACTIVE list: fall back to the newest one.
    setSelectedId(null);
    backToList();
  };
  const repriceTargetOf = (item: LotFeedLogItem): RepriceTarget => {
    const day = item.fedAt.slice(0, 10);
    const median = medianByType.get(item.feedTypeId);
    return {
      feedTypeId: item.feedTypeId,
      feedTypeName: item.feedTypeName,
      unit: item.unit,
      batchId: lotId,
      fromDay: day,
      toDayExclusive: nextDay(day),
      suggestedPrice: median ?? item.unitPrice,
    };
  };
  const repriceOutlier = (og: FeedPriceOutlierGroup) => {
    setPane({
      kind: 'reprice',
      target: {
        feedTypeId: og.feedTypeId,
        feedTypeName: og.feedTypeName,
        unit: og.unit,
        batchId: lotId,
        fromDay: og.fromDay,
        toDayExclusive: og.toDayExclusive,
        suggestedPrice: og.medianUnitPrice,
        affectedCount: og.outlierCount,
      },
    });
    setPaneOpen(true);
  };

  const inWindow = useMemo(() => items.filter((i) => i.inFcrWindow), [items]);
  const outsideWindow = useMemo(() => items.filter((i) => !i.inFcrWindow), [items]);
  const activeFeedCount = useMemo(() => items.filter((i) => i.status === 'ACTIVE').length, [items]);
  const activeTotals = useMemo(() => totals.filter((tot) => tot.logCount > 0), [totals]);

  const healthEvents = useMemo(
    () => (lotLog.data ?? []).filter((e) => HEALTH_KINDS.includes(e.kind)),
    [lotLog.data],
  );
  const unknownPriceCount = health?.unknownPriceTreatmentCount ?? 0;

  const renderFeedRow = (row: LotFeedLogItem) => {
    const voided = row.status !== 'ACTIVE';
    const outlier = !voided && isPriceOutlier(row.unitPrice, medianByType.get(row.feedTypeId));
    const mealName =
      row.meal === 'MORNING' ? t`Sáng` : row.meal === 'AFTERNOON' ? t`Chiều` : t`Khác`;
    // The meal's own day when it was fed on another day ("Chiều 30/11" under 00:30 of 01/12).
    const mealText =
      row.mealAt && row.mealAt.slice(0, 10) !== row.fedAt.slice(0, 10)
        ? `${mealName} ${dayMonthOf(row.mealAt)}`
        : mealName;
    const offset = mealOffsetText(row.lateMinutes);
    const qtyNum = row.quantity.toLocaleString('vi-VN', { maximumFractionDigits: 2 });
    const kgNum =
      row.quantityKg != null
        ? row.quantityKg.toLocaleString('vi-VN', { maximumFractionDigits: 1 })
        : null;
    const feeder = row.fedByName ?? '—';
    const approver = row.approvedByName;
    const approverPart =
      row.source === 'MANUAL'
        ? t`Ghi tay`
        : row.autoApproved
          ? t`Tự duyệt`
          : approver
            ? t`${approver} duyệt`
            : '';
    const troughPart =
      row.trough === 'EMPTY' ? t`Máng hết` : row.trough === 'LEFT' ? t`Máng còn` : '';
    const subParts = [t`${feeder} cho ăn`, approverPart, troughPart].filter(Boolean);
    const timeStr = hhmm(row.fedAt);
    const rowTitle = `${dayLabel(row.fedAt.slice(0, 10))} ${timeStr} ${row.feedTypeName}`;
    const isSelected = selected?.id === row.id && pane.kind === 'detail';

    return (
      <button
        key={row.id}
        type="button"
        aria-label={rowTitle}
        aria-current={isSelected ? 'true' : undefined}
        onClick={() => {
          setSelectedId(row.id);
          setPane({ kind: 'detail' });
          setPaneOpen(true);
        }}
        className={`flex min-h-[60px] w-full cursor-pointer items-center justify-between gap-4 border-0 px-6 py-3 text-left transition-colors hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus ${
          isSelected ? 'md:bg-brand/8' : 'bg-transparent'
        }`}
      >
        <span className="flex w-[88px] shrink-0 flex-col tabular-nums">
          <span
            className={`text-[14px] font-bold leading-5 ${
              voided ? 'text-ink-muted line-through' : 'text-ink'
            }`}
          >
            {timeStr}
          </span>
          <span className="text-[12px] text-ink-muted">{mealText}</span>
        </span>

        <span className="min-w-0 flex-1">
          <span
            className={`block truncate text-[14.5px] leading-5 ${
              voided ? 'text-ink-muted line-through' : 'font-semibold text-ink'
            }`}
          >
            {row.feedTypeName}
          </span>
          <span className="mt-0.5 flex flex-wrap items-center gap-x-2 text-[12.5px] leading-4 text-ink-muted">
            {voided ? (
              <span>
                <Trans>Đã huỷ</Trans>
                {row.voidReason ? ` · ${row.voidReason}` : ''}
              </span>
            ) : (
              <>
                <span className="truncate">{subParts.join(' · ')}</span>
                {offset && (
                  <span className="inline-flex shrink-0 items-center gap-1 font-semibold text-warning">
                    <span aria-hidden className="h-1.5 w-1.5 rounded-full bg-warning" />
                    {offset}
                  </span>
                )}
                {row.photoCount > 0 && (
                  <span className="inline-flex items-center gap-0.5 tabular-nums text-ink-subtle">
                    <Camera className="h-3.5 w-3.5" aria-hidden />
                    {row.photoCount}
                  </span>
                )}
              </>
            )}
          </span>
        </span>

        <span className="flex shrink-0 flex-col items-end text-right tabular-nums">
          <span
            className={`text-[14px] font-semibold leading-5 ${
              voided ? 'text-ink-muted line-through' : 'text-ink'
            }`}
          >
            {qtyNum} {row.unit}
            {kgNum ? ` · ${kgNum} kg` : ''}
          </span>
          <span
            className={`mt-0.5 inline-flex items-center gap-1.5 text-[12.5px] leading-4 ${
              voided
                ? 'text-ink-muted line-through'
                : outlier
                  ? 'font-semibold text-warning'
                  : 'text-ink-muted'
            }`}
          >
            {outlier && <span aria-hidden className="h-1.5 w-1.5 rounded-full bg-warning" />}
            <span>{vnd(row.costAmount)}</span>
            {outlier && <span>{t`giá lạ`}</span>}
          </span>
        </span>

        <ChevronRight className="h-4 w-4 shrink-0 text-ink-placeholder" aria-hidden />
      </button>
    );
  };

  /**
   * When a feeding outside the FCR period gets counted: a calendar period ends at 00:00 of today, so a day's feedings
   * count once that day is over (the next day); a weigh-round period hands them to the next round.
   */
  const countsFromOf = (day: string) => {
    const next = dayMonthOf(nextDay(day));
    return byRounds ? t`thuộc kỳ cân sau` : t`tính vào FCR từ ${next}`;
  };

  const renderFeedGroups = (list: LotFeedLogItem[], outside = false) =>
    groupByDay(list).map((g) => (
      <div key={g.day}>
        <div className="sticky top-0 z-10 border-y border-line bg-surface-sunken/85 px-6 py-1.5 text-[12px] font-bold tracking-[0.02em] text-ink-muted tabular-nums backdrop-blur">
          {dayLabel(g.day)}
          {outside && <span className="font-semibold text-warning"> · {countsFromOf(g.day)}</span>}
        </div>
        <div className="divide-y divide-line">{g.rows.map(renderFeedRow)}</div>
      </div>
    ));

  const title = lotName ? t`Lịch sử · ${lotName}` : t`Lịch sử lô`;

  return (
    <Dialog
      title={title}
      description={t`Lịch sử cho ăn và thuốc, điều trị của lô ${lotName} trong kỳ ${spanLabel}`}
      onClose={onClose}
      width="1080px"
      height="min(680px, calc(100dvh - 40px))"
      tone="plain"
      bodyFlush
      header={
        <span className="hidden truncate text-[13px] font-medium text-white/80 sm:inline">
          {spanLabel}
        </span>
      }
      footer={
        tab === 'feed' && activeTotals.length > 0 ? (
          <div className="flex w-full flex-col gap-1">
            {activeTotals.map((tot) => {
              const qtyStr = tot.totalQuantity.toLocaleString('vi-VN', {
                maximumFractionDigits: 2,
              });
              const kgStr =
                tot.totalQuantityKg != null
                  ? tot.totalQuantityKg.toLocaleString('vi-VN', { maximumFractionDigits: 1 })
                  : null;
              return (
                <div
                  key={tot.feedTypeId}
                  className="flex items-center justify-between gap-4 text-[13.5px] tabular-nums"
                >
                  <span className="min-w-0 truncate font-semibold text-ink">
                    {tot.feedTypeName}
                  </span>
                  <span className="shrink-0 text-ink-muted">
                    {qtyStr} {tot.unit}
                    {kgStr ? ` (${kgStr} kg)` : ''} ·{' '}
                    <strong className="text-ink">{vnd(tot.totalCost)}</strong>
                  </span>
                </div>
              );
            })}
          </div>
        ) : tab === 'health' ? (
          <div className="flex w-full items-center justify-between gap-3">
            <span className="text-[13px] text-ink-muted">
              <Trans>Số liệu chi phí thuốc tính theo giá ghi nhận tại thời điểm điều trị.</Trans>
            </span>
            <Link
              to="/app/inventory"
              onClick={onClose}
              className="inline-flex h-9 shrink-0 items-center gap-1 rounded-xl bg-surface-sunken px-3 text-[13px] font-bold text-brand-ink no-underline transition-colors hover:bg-line"
            >
              <Trans>Giá thuốc</Trans>
              <ChevronRight className="h-3.5 w-3.5" aria-hidden />
            </Link>
          </div>
        ) : undefined
      }
    >
      {/* Tab bar: fixed height, instant switch between Cho ăn and Thuốc & điều trị. */}
      <div
        role="tablist"
        aria-label={t`Nhóm lịch sử`}
        className="flex shrink-0 items-center gap-2 border-b border-line bg-surface-sunken/40 px-6 py-3"
      >
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'feed'}
          onClick={() => setTab('feed')}
          className={`inline-flex h-10 cursor-pointer items-center gap-2 rounded-xl border-0 px-4 text-[14px] font-bold transition-colors focus-visible:outline-2 focus-visible:outline-focus ${
            tab === 'feed'
              ? 'bg-brand text-on-brand shadow-xs'
              : 'bg-surface text-ink-muted ring-1 ring-inset ring-line hover:bg-surface-sunken hover:text-ink'
          }`}
        >
          <Utensils className="h-4 w-4" aria-hidden />
          <span>
            <Trans>Cho ăn</Trans>
          </span>
          <span
            className={`inline-flex h-5 min-w-5 items-center justify-center rounded-full px-1.5 text-[12px] font-bold tabular-nums ${
              tab === 'feed' ? 'bg-white/20 text-white' : 'bg-surface-sunken text-ink-muted'
            }`}
          >
            {activeFeedCount}
          </span>
          {outlierGroups.length > 0 && (
            <span aria-label={t`Có giá bất thường`} className="h-2 w-2 rounded-full bg-warning" />
          )}
        </button>

        <button
          type="button"
          role="tab"
          aria-selected={tab === 'health'}
          onClick={() => setTab('health')}
          className={`inline-flex h-10 cursor-pointer items-center gap-2 rounded-xl border-0 px-4 text-[14px] font-bold transition-colors focus-visible:outline-2 focus-visible:outline-focus ${
            tab === 'health'
              ? 'bg-brand text-on-brand shadow-xs'
              : 'bg-surface text-ink-muted ring-1 ring-inset ring-line hover:bg-surface-sunken hover:text-ink'
          }`}
        >
          <Pill className="h-4 w-4" aria-hidden />
          <span>
            <Trans>Thuốc & điều trị</Trans>
          </span>
          <span
            className={`inline-flex h-5 min-w-5 items-center justify-center rounded-full px-1.5 text-[12px] font-bold tabular-nums ${
              tab === 'health' ? 'bg-white/20 text-white' : 'bg-surface-sunken text-ink-muted'
            }`}
          >
            {lotLog.isLoading ? '…' : healthEvents.length}
          </span>
        </button>
      </div>

      {/* Scrollable body — fixed modal height ensures zero resizing between tabs */}
      {tab === 'feed' ? (
        <div role="tabpanel" className="flex min-h-0 flex-1 bg-surface">
          <div
            className={`min-h-0 min-w-0 flex-1 overflow-y-auto [scrollbar-width:none] [&::-webkit-scrollbar]:hidden ${
              paneOpen ? 'hidden md:block' : 'block'
            }`}
          >
            {outlierGroups.length > 0 && (
              <div className="flex flex-col gap-2 border-b border-line bg-warning/10 px-6 py-3">
                {outlierGroups.map((og) => {
                  const feedName = og.feedTypeName;
                  const mult = og.maxMultiplier;
                  return (
                    <div
                      key={og.feedTypeId}
                      className="flex items-center justify-between gap-3 text-[13.5px]"
                    >
                      <span className="inline-flex min-w-0 items-center gap-2 font-semibold text-warning">
                        <AlertTriangle className="h-4 w-4 shrink-0" aria-hidden />
                        <span className="truncate">
                          {t`Giá ${feedName} lệch ${mult}× so với trung vị`}
                        </span>
                      </span>
                      <button
                        type="button"
                        onClick={() => repriceOutlier(og)}
                        className="inline-flex h-8 shrink-0 cursor-pointer items-center gap-1 rounded-lg border-0 bg-surface px-3 text-[13px] font-bold text-ink ring-1 ring-inset ring-line transition-colors hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus"
                      >
                        <Trans>Sửa giá</Trans>
                        <ChevronRight className="h-3.5 w-3.5" aria-hidden />
                      </button>
                    </div>
                  );
                })}
              </div>
            )}

            {loadingFeed ? (
              <p className="m-0 px-6 py-12 text-center text-[14px] text-ink-muted">
                <Trans>Đang tải danh sách cho ăn…</Trans>
              </p>
            ) : items.length === 0 ? (
              <p className="m-0 px-6 py-12 text-center text-[14px] text-ink-muted">
                <Trans>Chưa có lần cho ăn nào trong kỳ này.</Trans>
              </p>
            ) : (
              <>
                {inWindow.length > 0 ? (
                  <>
                    {outsideWindow.length > 0 && (
                      <div className="bg-surface px-6 py-2 text-[11.5px] font-bold uppercase tracking-[0.04em] text-brand-ink">
                        <Trans>Trong kỳ FCR</Trans>
                      </div>
                    )}
                    {renderFeedGroups(inWindow)}
                  </>
                ) : (
                  <p className="m-0 px-6 py-5 text-[14px] text-ink-muted">
                    <Trans>Chưa có lần cho ăn nào trong kỳ này.</Trans>
                  </p>
                )}

                {outsideWindow.length > 0 && (
                  <div className="border-t-2 border-line">
                    <div className="bg-warning/10 px-6 py-2 text-[11.5px] font-bold uppercase tracking-[0.04em] text-warning">
                      <Trans>Ngoài kỳ FCR</Trans>
                    </div>
                    {renderFeedGroups(outsideWindow, true)}
                  </div>
                )}
              </>
            )}
          </div>

          {/* The selected feeding, or its reprice form: the right column of the same modal. */}
          {(selected || pane.kind === 'reprice') && (
            <aside
              aria-label={
                pane.kind === 'reprice' ? t`Sửa giá bản ghi cho ăn` : t`Chi tiết lần cho ăn`
              }
              className={`min-h-0 w-full shrink-0 flex-col border-line bg-surface-sunken/40 md:w-[420px] md:border-l ${
                paneOpen ? 'flex' : 'hidden md:flex'
              }`}
            >
              <div className="flex min-h-14 shrink-0 items-center gap-2 border-b border-line px-3">
                <button
                  type="button"
                  onClick={pane.kind === 'reprice' ? () => setPane({ kind: 'detail' }) : backToList}
                  aria-label={t`Quay lại`}
                  className={`h-9 w-9 shrink-0 cursor-pointer items-center justify-center rounded-lg border-0 bg-transparent text-ink-muted transition-colors hover:bg-surface-sunken hover:text-ink focus-visible:outline-2 focus-visible:outline-focus ${
                    pane.kind === 'reprice' ? 'inline-flex' : 'inline-flex md:hidden'
                  }`}
                >
                  <ChevronLeft className="h-5 w-5" aria-hidden />
                </button>
                <span className="flex min-w-0 flex-col px-1">
                  <strong className="truncate text-[15px] text-ink">
                    {pane.kind === 'reprice' ? t`Sửa giá` : (selected?.feedTypeName ?? '')}
                  </strong>
                  <span className="truncate text-[12.5px] text-ink-muted tabular-nums">
                    {pane.kind === 'reprice'
                      ? pane.target.feedTypeName
                      : selected
                        ? `${dayLabel(selected.fedAt.slice(0, 10))} · ${hhmm(selected.fedAt)}`
                        : ''}
                  </span>
                </span>
              </div>
              {pane.kind === 'reprice' ? (
                <RepricePane
                  key={`${pane.target.feedTypeId}|${pane.target.fromDay}|${pane.target.toDayExclusive}`}
                  target={pane.target}
                  onDone={afterChange}
                  onBack={() => setPane({ kind: 'detail' })}
                />
              ) : selected ? (
                <FeedLogDetailPane
                  key={selected.id}
                  item={selected}
                  outlier={selectedOutlier}
                  onReprice={() => setPane({ kind: 'reprice', target: repriceTargetOf(selected) })}
                  onVoided={afterChange}
                  onOpenTask={onClose}
                  countsFrom={
                    selected.inFcrWindow ? null : countsFromOf(selected.fedAt.slice(0, 10))
                  }
                />
              ) : null}
            </aside>
          )}
        </div>
      ) : (
        <div role="tabpanel" className="flex min-h-0 flex-1 flex-col overflow-hidden bg-surface">
          {health && (
            <div className="grid shrink-0 grid-cols-3 gap-3 border-b border-line bg-surface-sunken/35 px-6 py-3.5">
              <div className="rounded-xl bg-surface px-3.5 py-2.5 ring-1 ring-inset ring-line">
                <div className="text-[12px] text-ink-muted">
                  <Trans>Lần điều trị</Trans>
                </div>
                <div className="mt-0.5 text-[18px] font-bold text-ink tabular-nums">
                  {health.treatmentCount}
                </div>
              </div>
              <div className="rounded-xl bg-surface px-3.5 py-2.5 ring-1 ring-inset ring-line">
                <div className="text-[12px] text-ink-muted">
                  <Trans>Tiền thuốc đã ghi</Trans>
                </div>
                <div className="mt-0.5 text-[18px] font-bold text-ink tabular-nums">
                  {vnd(health.recordedTreatmentCost)}
                </div>
              </div>
              <div className="rounded-xl bg-surface px-3.5 py-2.5 ring-1 ring-inset ring-line">
                <div className="text-[12px] text-ink-muted">
                  <Trans>Chưa có giá thuốc</Trans>
                </div>
                <div
                  className={`mt-0.5 text-[18px] font-bold tabular-nums ${
                    unknownPriceCount > 0 ? 'text-warning' : 'text-ink'
                  }`}
                >
                  {unknownPriceCount > 0 ? t`${unknownPriceCount} lần` : '0'}
                </div>
              </div>
            </div>
          )}

          <div className="min-h-0 flex-1 overflow-y-auto">
            <HistoryLog
              events={healthEvents}
              loading={lotLog.isLoading}
              failed={lotLog.isError}
              byMonth
            />
          </div>
        </div>
      )}
    </Dialog>
  );
};
