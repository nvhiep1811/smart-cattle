import { useLingui, Trans } from '@lingui/react/macro';
import React, { useCallback, useMemo, useRef, useState } from 'react';
import { Plus, Warehouse, X } from 'lucide-react';
import { useSearchParams } from 'react-router-dom';
import { ApiError } from '@/api/http';
import type { BarnSummary } from '@/api/tenant/barns';
import { Button } from '@/components/ui/Button';
import { glassBackdropClass, glassCardClass } from '@/components/ui/classes';
import { EmptyState } from '@/components/ui/EmptyState';
import { QueryState } from '@/components/ui/QueryState';
import {
  useBarnBulk,
  useBarnHerd,
  useBarnOverview,
  type BarnBulkAction,
} from '@/hooks/queries/tenant/useBarns';
import { useRunningLots } from '@/hooks/queries/tenant/useIntake';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useHideOnScroll } from '@/hooks/useHideOnScroll';
import { freeLotBarns } from '@/modules/tenant/tasks/intakeBarns';
import { barnHerd, lotPalette } from '../barnLabels';
import { BarnCard } from '../components/BarnCard';
import { BarnKpis } from '../components/BarnKpis';
import { BarnSetupDialog } from '../components/BarnSetupDialog';
import { BarnTabs } from '../components/BarnTabs';
import { BarnToolbar } from '../components/BarnToolbar';
import { DeleteBarnsDialog } from '../components/DeleteBarnsDialog';
import { SelfIntakeDrawer } from '../components/SelfIntakeDrawer';

// Design: "SmartCattle Cổng trang trại" · Barns board — https://claude.ai/artifact/JChZ4szwARiAswdmpKQmQN
// One 52px tab bar, the glass number widgets and toolbar (search, lot filter, add), then the barns two by
// two; only the barns scroll. Cells in a row share their height and pin the numbers to the bottom, whatever the barn's size.

const BarnsPage: React.FC = () => {
  const { t } = useLingui();
  const { currentFarmId, isLoading: farmLoading, role } = useFarmSession();
  const overview = useBarnOverview();
  const herd = useBarnHerd();
  const runningLots = useRunningLots();
  const owner = role === 'FARM_OWNER';
  // null: closed; 'new': adding a barn; otherwise the barn being set up.
  const [setup, setSetup] = useState<BarnSummary | 'new' | null>(null);
  // Owner self-intake drawer opened from an empty eligible BarnCard.
  const [intakeBarn, setIntakeBarn] = useState<BarnSummary | null>(null);
  const [query, setQuery] = useState('');
  // 'all', 'none' (cattle outside any lot) or a lot id; a lot card links here with ?lot=<id>.
  const [params] = useSearchParams();
  const [lot, setLot] = useState(() => params.get('lot') ?? 'all');
  // Picking barns to pause or delete: the action, the picked ids, the delete confirmation and the outcome.
  const [picking, setPicking] = useState<BarnBulkAction | null>(null);
  const [picked, setPicked] = useState<ReadonlySet<string>>(new Set());
  const [confirming, setConfirming] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const bulk = useBarnBulk();
  // The numbers scroll away with the barns; the toolbar then sticks, and slides away while they scroll down
  // (not while picking).
  const kpis = useRef<HTMLDivElement>(null);
  const stuckAt = useCallback(() => kpis.current?.offsetHeight ?? 0, []);
  const bar = useHideOnScroll(stuckAt, picking != null);

  const herdByBarn = useMemo(() => {
    if (!overview.data || !herd.data) return null;
    return new Map(overview.data.barns.map((b) => [b.id, barnHerd(b.id, herd.data, b.attention)]));
  }, [overview.data, herd.data]);

  const freeBarnIds = useMemo(() => {
    if (!overview.data || !runningLots.data) return new Set<string>();
    return new Set(freeLotBarns(overview.data.barns, runningLots.data).map((b) => b.id));
  }, [overview.data, runningLots.data]);

  // Why a barn's intake button is dimmed (1 chuồng = 1 lô); undefined while the barns and lots still load.
  const intakeBlockedReason = (barn: BarnSummary): string | undefined => {
    if (!overview.data || !runningLots.data) return undefined;
    if (barn.status !== 'ACTIVE') return t`Chuồng đang tạm ngưng`;
    if (barn.layout?.purpose === 'ISOLATION') return t`Chuồng cách ly không nhận lô mới`;
    const lotName = runningLots.data.get(barn.id)?.name;
    if (lotName) return t`Chuồng đang có lô ${lotName}`;
    if (barn.occupancy > 0) return t`Chuồng đang có bò`;
    if (barn.capacity <= 0) return t`Chuồng chưa có chỗ nuôi`;
    return t`Chuồng chưa nhận được lô mới`;
  };

  // Per barn: the lots its cattle belong to ('none' for cattle outside a lot) and their codes, for the
  // toolbar's lot filter and search.
  const byBarn = useMemo(() => {
    const map = new Map<string, { lots: Set<string>; codes: string[] }>();
    for (const cow of herd.data?.cattle ?? []) {
      if (!cow.barnId) continue;
      const entry = map.get(cow.barnId) ?? { lots: new Set<string>(), codes: [] };
      entry.lots.add(cow.productionBatchId ?? 'none');
      entry.codes.push(cow.code.toLowerCase());
      map.set(cow.barnId, entry);
    }
    return map;
  }, [herd.data]);

  const lotOptions = useMemo(() => {
    const palette = lotPalette(herd.data?.lots ?? []);
    const barnsWith = (key: string) => [...byBarn.values()].filter((b) => b.lots.has(key)).length;
    const lots = (herd.data?.lots ?? []).flatMap((l) => {
      const count = l.id ? barnsWith(l.id) : 0;
      return l.id && count > 0
        ? [{ key: l.id, label: l.name ?? t`Lô`, swatch: palette.get(l.id)?.color[0], count }]
        : [];
    });
    const none = barnsWith('none');
    return none > 0
      ? [...lots, { key: 'none', label: t`Chưa vào lô`, swatch: '#5c6b7a', count: none }]
      : lots;
  }, [herd.data, byBarn, t]);

  const nameOf = (id: string) => overview.data?.barns.find((b) => b.id === id)?.name ?? t`Chuồng`;
  // Occupied barns can be neither paused nor deleted (the server refuses both); paused ones are already paused.
  const blockedFor = (b: BarnSummary) =>
    b.occupancy > 0
      ? t`Còn ${{ occupancy: b.occupancy }} con`
      : picking === 'pause' && b.status === 'INACTIVE'
        ? t`Đã tạm ngưng`
        : null;
  const startPicking = (action: BarnBulkAction) => {
    setNotice(null);
    setPicked(new Set());
    setPicking(action);
  };
  const stopPicking = () => {
    setPicking(null);
    setPicked(new Set());
  };
  const toggle = (id: string) =>
    setPicked((prev) => {
      const next = new Set(prev);
      if (!next.delete(id)) next.add(id);
      return next;
    });
  const run = (action: BarnBulkAction) =>
    bulk.mutate(
      { action, ids: [...picked] },
      {
        onSuccess: ({ done, refused }) => {
          const kept = refused.filter((r) => r.error instanceof ApiError && r.error.status === 409);
          const failed = refused.filter((r) => !kept.includes(r));
          const names = (list: typeof refused) => list.map((r) => nameOf(r.id)).join(', ');
          setNotice(
            [
              done > 0 &&
                (action === 'delete' ? t`Đã xoá ${done} chuồng.` : t`Đã tạm ngưng ${done} chuồng.`),
              kept.length > 0 &&
                (action === 'delete'
                  ? t`${{ keptNames: names(kept) }} đã có lịch sử nên được giữ lại, hãy chọn Tạm ngưng.`
                  : t`${{ keptNames: names(kept) }} vừa có bò nên chưa tạm ngưng được.`),
              failed.length > 0 && t`${{ failedNames: names(failed) }} chưa xong, thử lại sau.`,
            ]
              .filter(Boolean)
              .join(' '),
          );
          stopPicking();
        },
      },
    );

  const needle = query.trim().toLowerCase();
  const barns = (overview.data?.barns ?? []).filter((b) => {
    const entry = byBarn.get(b.id);
    return (
      (lot === 'all' || !!entry?.lots.has(lot)) &&
      (needle === '' ||
        b.name.toLowerCase().includes(needle) ||
        !!entry?.codes.some((c) => c.includes(needle)))
    );
  });

  if (!farmLoading && !currentFarmId) {
    return (
      <div className="flex h-full items-center justify-center bg-ground p-8">
        <EmptyState
          icon={<Warehouse className="h-6 w-6" />}
          title={t`Tài khoản chưa thuộc trang trại nào`}
          description={t`Chuồng trại theo từng trang trại. Nhờ chủ trại mời bạn vào trang trại, hoặc đăng ký trang trại mới.`}
        />
      </div>
    );
  }

  return (
    <section aria-label={t`Chuồng trại`} className="flex h-full min-h-0 flex-col bg-ground">
      <h1 className="sr-only">
        <Trans>Chuồng trại</Trans>
      </h1>
      <BarnTabs />
      <QueryState
        isLoading={overview.isLoading}
        error={overview.error}
        onRetry={() => void overview.refetch()}
        isEmpty={!!overview.data && overview.data.barns.length === 0}
        empty={{
          icon: <Warehouse />,
          title: t`Chưa có chuồng nào`,
          description: t`Chủ trại thêm chuồng để bắt đầu xếp bò.`,
          // A new farm has no barns yet, so no toolbar either: its owner adds the first one here.
          action: owner ? (
            <Button
              variant="brand"
              size="compact"
              onClick={() => setSetup('new')}
              icon={<Plus className="h-4 w-4" aria-hidden />}
            >
              {t`Thêm chuồng`}
            </Button>
          ) : undefined,
        }}
      >
        {overview.data && (
          <>
            {/* One scroller: the numbers scroll away, the toolbar sticks above the barns. */}
            <div
              aria-label={t`Danh sách chuồng`}
              onScroll={bar.onScroll}
              className="relative isolate min-h-0 flex-1 overflow-y-auto [scrollbar-width:none] [&::-webkit-scrollbar]:hidden"
            >
              {/* The colour field behind the glass numbers is content too, so it scrolls on the GPU with them. */}
              <div
                aria-hidden
                className={`${glassBackdropClass} pointer-events-none absolute inset-x-0 top-0 -z-10 h-[460px]`}
              />
              <div ref={kpis}>
                <BarnKpis
                  farm={overview.data.farm}
                  awaitingCount={overview.data.barns.reduce(
                    (n, b) => n + b.attention.filter((a) => a.awaiting).length,
                    0,
                  )}
                />
              </div>
              <BarnToolbar
                query={query}
                onQuery={setQuery}
                lot={lot}
                onLot={setLot}
                lots={lotOptions}
                barnCount={overview.data.barns.length}
                hidden={bar.hidden}
                stuck={bar.stuck}
                onReveal={bar.show}
                tools={owner ? { onAdd: () => setSetup('new'), onPick: startPicking } : undefined}
                picking={
                  picking
                    ? {
                        action: picking,
                        count: picked.size,
                        busy: bulk.isPending,
                        onCancel: stopPicking,
                        onConfirm: () =>
                          picking === 'delete' ? setConfirming(true) : run('pause'),
                      }
                    : undefined
                }
              >
                {notice && (
                  <div className="pt-2">
                    <p
                      role="status"
                      className={`${glassCardClass} m-0 flex items-center gap-3 bg-white/82! py-2.5 pl-4 pr-2 text-[13px] font-semibold text-ink dark:bg-[#111714]/82!`}
                    >
                      <span className="flex-1">{notice}</span>
                      <button
                        type="button"
                        onClick={() => setNotice(null)}
                        aria-label={t`Đóng thông báo`}
                        className="inline-flex h-7 w-7 shrink-0 cursor-pointer items-center justify-center rounded-full border-0 bg-transparent text-ink-muted hover:bg-surface-sunken"
                      >
                        <X className="h-4 w-4" aria-hidden />
                      </button>
                    </p>
                  </div>
                )}
              </BarnToolbar>
              {/* iOS-rounded barn sheets on the ground, the same gutter as the barn page. */}
              <div className="grid content-start gap-4 px-4 pb-4 pt-1 lg:grid-cols-2">
                {barns.map((barn) => {
                  const barnHerdData = herdByBarn?.get(barn.id);
                  const heldLot = barn.occupancy === 0 ? runningLots.data?.get(barn.id) : undefined;
                  return (
                    <BarnCard
                      key={barn.id}
                      barn={barn}
                      herd={barnHerdData}
                      onSetup={owner ? () => setSetup(barn) : undefined}
                      onIntake={
                        owner && !picking && freeBarnIds.has(barn.id)
                          ? () => setIntakeBarn(barn)
                          : undefined
                      }
                      intakeBlocked={
                        owner && !freeBarnIds.has(barn.id) ? intakeBlockedReason(barn) : undefined
                      }
                      emptyLot={
                        heldLot?.id && heldLot.name ? { id: heldLot.id, name: heldLot.name } : null
                      }
                      pick={
                        picking
                          ? {
                              action: picking,
                              picked: picked.has(barn.id),
                              blocked: blockedFor(barn),
                              onToggle: () => toggle(barn.id),
                            }
                          : undefined
                      }
                    />
                  );
                })}
              </div>
              {barns.length === 0 && (
                <div className="px-4 pb-8">
                  <EmptyState
                    icon={<Warehouse className="h-6 w-6" />}
                    title={t`Không có chuồng nào khớp`}
                    description={t`Thử tên chuồng hay mã bò khác, hoặc bỏ bộ lọc lô.`}
                  />
                </div>
              )}
            </div>
          </>
        )}
      </QueryState>
      {confirming && (
        <DeleteBarnsDialog
          names={[...picked].map(nameOf)}
          onConfirm={() => run('delete')}
          onClose={() => setConfirming(false)}
        />
      )}
      {setup && (
        <BarnSetupDialog
          barn={setup === 'new' ? undefined : setup}
          onClose={() => setSetup(null)}
        />
      )}
      {intakeBarn && (
        <SelfIntakeDrawer
          barn={intakeBarn}
          onDone={(text) => setNotice(text)}
          onClose={() => setIntakeBarn(null)}
        />
      )}
    </section>
  );
};

export default BarnsPage;
