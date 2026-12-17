import { useLingui, Trans } from '@lingui/react/macro';
import React, { useMemo, useState } from 'react';
import { ArrowRightLeft, ChevronDown, Plus, Warehouse, X } from 'lucide-react';
import { ApiError } from '@/api/http';
import type { BarnSummary } from '@/api/tenant/barns';
import { lotBarnIds, type ProductionBatch } from '@/api/tenant/herd';
import { glassSheetClass } from '@/components/ui/classes';
import { Tooltip } from '@/components/ui/Tooltip';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';
import { useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import { useLotBoard, useSetLotBarns } from '@/hooks/queries/tenant/useLots';
import { usePlanDay } from '@/hooks/queries/tenant/useTaskPlan';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { NewTaskSheet } from '@/modules/tenant/tasks/components/NewTaskSheet';
import { MoveCowsDialog } from './MoveCowsDialog';
import { peopleOf } from '@/modules/tenant/tasks/dayModel';

const summaryReset = 'list-none [&::-webkit-details-marker]:hidden';

/** A barn's heads over its places, as a small bar in the lot's colour and the numbers. */
const Fill: React.FC<{ barn: BarnSummary }> = ({ barn }) => (
  <>
    <span
      aria-hidden
      className="block h-1 w-12 shrink-0 overflow-hidden rounded-full bg-surface-sunken"
    >
      <span
        className="block h-full rounded-full bg-[var(--cl,var(--color-brand))] dark:bg-[var(--cd,var(--color-brand))]"
        style={{
          width: `${barn.capacity ? Math.min(100, (barn.occupancy / barn.capacity) * 100) : 0}%`,
        }}
      />
    </span>
    <span className="w-12 shrink-0 text-right text-[12.5px] tabular-nums text-ink-muted">
      {barn.occupancy}/{barn.capacity}
    </span>
  </>
);

/**
 * The barns a running lot stands in (an intake sets them; a lot may span several, a barn holds one lot). On the lot
 * card under its keepers, one row as tall as the keepers row: the first barn, "+N" and the lot's heads/places. It drops
 * down a frosted list, each barn with its fill, floating over the card so the card keeps its height. The owner acts in
 * that list: move a barn's cows elsewhere (Việc hôm nay's "Chuyển chuồng" sheet, prefilled: a worker moves them and
 * the owner accepts), drop a barn the lot's cows have left, or take an empty barn with one press. Workers just read it.
 */
export const LotBarns: React.FC<{ lot: ProductionBatch; owner: boolean }> = ({ lot, owner }) => {
  const { t } = useLingui();
  const overview = useBarnOverview();
  const board = useLotBoard();
  const save = useSetLotBarns(lot.id ?? '');
  // ⇄ on a barn: the move sheet (Giao / Tôi tự chuyển); "Giao" goes on to Việc hôm nay's task sheet, prefilled.
  const [moving, setMoving] = useState<BarnSummary | null>(null);
  const [giving, setGiving] = useState<{ cattleIds: string[]; toBarnId: string } | null>(null);
  const { ref, open, onToggle } = useDetailsDismiss();
  const ids = lotBarnIds(lot);
  const barns = overview.data?.barns ?? [];
  const mine = ids.flatMap((id) => barns.filter((b) => b.id === id));
  const first = mine[0];
  const more = mine.length - 1;
  const heads = mine.reduce((sum, b) => sum + b.occupancy, 0);
  const places = mine.reduce((sum, b) => sum + b.capacity, 0);
  const barnCount = mine.length;

  // Empty barns no running lot holds: the ones the owner can add (isolation never takes a lot).
  const held = new Set(
    (board.data?.lots ?? []).filter((l) => l.status === 'ACTIVE').flatMap((l) => lotBarnIds(l)),
  );
  const free = owner
    ? barns.filter(
        (b) =>
          b.status === 'ACTIVE' &&
          b.layout?.purpose !== 'ISOLATION' &&
          b.occupancy === 0 &&
          !b.lotId &&
          !b.intakePending &&
          !held.has(b.id) &&
          !ids.includes(b.id),
      )
    : [];
  // The lot's cows in a barn: a barn they still stand in stays, and the lot keeps at least one barn.
  const lotCows = (barnId: string) =>
    (board.data?.cattle ?? []).filter(
      (c) => c.status === 'ACTIVE' && c.productionBatchId === lot.id && c.barnId === barnId,
    ).length;
  const cowsIn = (barnId: string) =>
    (board.data?.cattle ?? [])
      .filter((c) => c.status === 'ACTIVE' && c.productionBatchId === lot.id && c.barnId === barnId)
      .map((c) => ({ id: c.id, code: c.code }));
  const canDrop = (barnId: string) =>
    owner && mine.length > 1 && board.data != null && lotCows(barnId) === 0;
  const error =
    save.error instanceof ApiError && save.error.status === 409
      ? t`Chuồng vừa có lô khác hoặc còn bò của lô. Tải lại rồi thử lại.`
      : save.error
        ? t`Chưa lưu được. Thử lại.`
        : null;

  // The owner always gets the list (moving is there); a worker reading one barn gets it inline.
  const plain = !first || (!owner && more === 0);

  return (
    <div className="flex min-h-12 items-center gap-3 border-b border-line py-2 pl-6 pr-5">
      <span className="w-[72px] shrink-0 text-[13px] font-semibold text-ink-muted">
        <Trans>Chuồng</Trans>
      </span>
      {!first ? (
        <span className="min-w-0 flex-1 text-[13.5px] font-semibold text-[#b45309] dark:text-[#fbbf24]">
          {t`Chưa có chuồng`}
        </span>
      ) : plain ? (
        <span className="flex min-w-0 flex-1 items-center gap-2.5">
          <Warehouse className="h-[15px] w-[15px] shrink-0 text-ink-subtle" aria-hidden />
          <span
            className="min-w-0 flex-1 truncate text-[14px] font-semibold text-ink"
            title={first.name}
          >
            {first.name}
          </span>
          <Fill barn={first} />
        </span>
      ) : (
        <details ref={ref} onToggle={onToggle} className="relative min-w-0 flex-1">
          <summary
            aria-label={t`${barnCount} chuồng của lô`}
            className={`${summaryReset} -mx-2 flex h-9 cursor-pointer items-center gap-2.5 rounded-lg px-2 hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus`}
          >
            <Warehouse className="h-[15px] w-[15px] shrink-0 text-ink-subtle" aria-hidden />
            <span className="min-w-0 truncate text-[14px] font-semibold text-ink">
              {first.name}
            </span>
            {more > 0 && (
              <span className="shrink-0 text-[13px] font-bold text-brand-ink tabular-nums">
                +{more}
              </span>
            )}
            <span className="ml-auto shrink-0 text-[12.5px] tabular-nums text-ink-muted">
              {heads}/{places}
            </span>
            <ChevronDown
              aria-hidden
              className={`h-4 w-4 shrink-0 text-ink-subtle transition-transform ${open ? 'rotate-180' : ''}`}
            />
          </summary>
          {/* Floats over the numbers below: the card keeps its height. Built only while open. */}
          {open && (
            <div
              className={`${glassSheetClass} absolute left-0 right-0 top-[calc(100%+6px)] z-30 flex flex-col p-1.5 transition-[opacity,translate] duration-200 ease-out starting:-translate-y-1 starting:opacity-0`}
            >
              <ul className="m-0 flex list-none flex-col p-0">
                {mine.map((b) => {
                  const barnName = b.name;
                  return (
                    <li
                      key={b.id}
                      className="flex h-10 min-w-0 items-center gap-2.5 rounded-lg pl-2.5 pr-1.5"
                    >
                      <Warehouse
                        className="h-[15px] w-[15px] shrink-0 text-ink-subtle"
                        aria-hidden
                      />
                      <span
                        className="min-w-0 flex-1 truncate text-[14px] font-semibold text-ink"
                        title={b.name}
                      >
                        {b.name}
                      </span>
                      <Fill barn={b} />
                      {owner && (
                        <span className="flex w-7 shrink-0 justify-center">
                          {canDrop(b.id) ? (
                            <Tooltip label={t`Bỏ chuồng khỏi lô`} align="end">
                              <button
                                type="button"
                                disabled={save.isPending}
                                onClick={() => save.mutate({ add: [], remove: [b.id] })}
                                aria-label={t`Bỏ ${barnName} khỏi lô`}
                                className="inline-flex h-7 w-7 cursor-pointer items-center justify-center rounded-full border-0 bg-transparent text-ink-subtle hover:bg-surface-sunken hover:text-danger disabled:cursor-wait"
                              >
                                <X className="h-4 w-4" aria-hidden />
                              </button>
                            </Tooltip>
                          ) : (
                            lotCows(b.id) > 0 && (
                              <Tooltip label={t`Chuyển bò sang chuồng khác`} align="end">
                                <button
                                  type="button"
                                  onClick={() => {
                                    ref.current?.removeAttribute('open');
                                    setMoving(b);
                                  }}
                                  aria-label={t`Chuyển bò của ${barnName}`}
                                  className="inline-flex h-7 w-7 cursor-pointer items-center justify-center rounded-full border-0 bg-transparent text-brand-ink hover:bg-brand/10"
                                >
                                  <ArrowRightLeft className="h-4 w-4" aria-hidden />
                                </button>
                              </Tooltip>
                            )
                          )}
                        </span>
                      )}
                    </li>
                  );
                })}
              </ul>
              {free.length > 0 && (
                <>
                  <span aria-hidden className="mx-2.5 my-1 h-px bg-line" />
                  <ul className="m-0 flex list-none flex-col p-0">
                    {free.map((b) => {
                      const barnName = b.name;
                      const room = b.capacity;
                      return (
                        <li key={b.id}>
                          <button
                            type="button"
                            disabled={save.isPending}
                            onClick={() => save.mutate({ add: [b.id], remove: [] })}
                            aria-label={t`Thêm ${barnName} vào lô`}
                            className="flex h-10 w-full min-w-0 cursor-pointer items-center gap-2.5 rounded-lg border-0 bg-transparent px-2.5 text-left hover:bg-surface-sunken disabled:cursor-wait"
                          >
                            <Plus
                              className="h-[15px] w-[15px] shrink-0 text-brand-ink"
                              aria-hidden
                            />
                            <span className="min-w-0 flex-1 truncate text-[14px] font-semibold text-brand-ink">
                              {b.name}
                            </span>
                            <span className="shrink-0 text-[12.5px] tabular-nums text-ink-muted">
                              {t`${room} chỗ trống`}
                            </span>
                          </button>
                        </li>
                      );
                    })}
                  </ul>
                </>
              )}
              {error && (
                <p
                  role="alert"
                  className="m-0 px-2.5 pb-1 pt-1.5 text-[13px] font-semibold text-danger"
                >
                  {error}
                </p>
              )}
            </div>
          )}
        </details>
      )}
      {moving && (
        <MoveCowsDialog
          lot={lot}
          from={moving}
          cows={cowsIn(moving.id)}
          barns={barns}
          onAssign={(cattleIds, toBarnId) => {
            setMoving(null);
            setGiving({ cattleIds, toBarnId });
          }}
          onClose={() => setMoving(null)}
        />
      )}
      {giving && <MoveGiving {...giving} onClose={() => setGiving(null)} />}
    </div>
  );
};

const today = () => {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
};

/** Việc hôm nay's task sheet, opened as "Chuyển chuồng" for a barn's cows of the lot (the target picker keeps to the lot). */
const MoveGiving: React.FC<{ cattleIds: string[]; toBarnId: string; onClose: () => void }> = ({
  cattleIds,
  toBarnId,
  onClose,
}) => {
  const date = useMemo(() => today(), []);
  const { work } = usePlanDay(date);
  const workers = useWorkers();
  const people = useMemo(
    () => peopleOf(workers.data?.items ?? [], work.data ?? []),
    [workers.data, work.data],
  );
  const now = new Date();
  return (
    <NewTaskSheet
      date={date}
      nowMin={now.getHours() * 60 + now.getMinutes()}
      people={people}
      type="move"
      cattleIds={cattleIds}
      toBarnId={toBarnId}
      onClose={onClose}
    />
  );
};
