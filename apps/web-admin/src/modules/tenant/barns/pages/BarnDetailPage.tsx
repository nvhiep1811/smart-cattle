import { useLingui, Trans } from '@lingui/react/macro';
import React, { useMemo, useState } from 'react';
import { Layers, MousePointerClick, Pencil, ShieldPlus, TriangleAlert, Wrench } from 'lucide-react';
import { useNavigate, useParams } from 'react-router-dom';
import { ActionMenu } from '@/components/ui/ActionMenu';
import { FilterMenu, type FilterOption } from '@/components/ui/FilterMenu';
import { GlassToolbar, glassRoundClass } from '@/components/ui/GlassToolbar';
import { QueryState } from '@/components/ui/QueryState';
import { useBarnHerd, useBarnOverview, useBarnSlots } from '@/hooks/queries/tenant/useBarns';
import { useFarmSession } from '@/hooks/useFarmSession';
import { lotOf, lotPalette, sheetCows, type LotInfo } from '../barnLabels';
import { BarnCattleSheet } from '../components/BarnCattleSheet';
import { BarnSetupDialog } from '../components/BarnSetupDialog';
import { BarnTabs } from '../components/BarnTabs';
import { ChangeSlotDialog } from '../components/ChangeSlotDialog';
import { CowHistorySheet } from '../components/CowHistorySheet';
import { CowPanel } from '../components/CowPanel';
import { MoveCattleDialog } from '../components/MoveCattleDialog';

// Design: "SmartCattle Cổng trang trại" · BarnDetail board — https://claude.ai/artifact/JChZ4szwARiAswdmpKQmQN
// The barn's cattle as a sheet on the left (green head band, capacity by lot, filters, rows) and the selected
// animal on the right as an iOS grouped list. Owners move cattle between barns or to another slot.

type Dialog =
  | { kind: 'move'; targetId?: string }
  | { kind: 'slot' }
  | { kind: 'setup' }
  | { kind: 'history' }
  | null;

const BarnDetailPage: React.FC = () => {
  const { t } = useLingui();
  const { barnId = '' } = useParams();
  const navigate = useNavigate();
  const { role } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const overview = useBarnOverview();
  const slots = useBarnSlots(barnId);
  const herd = useBarnHerd();
  const [picked, setPicked] = useState<string | null>(null);
  const [dialog, setDialog] = useState<Dialog>(null);
  const [query, setQuery] = useState('');
  const [filter, setFilter] = useState('all');

  const barns = overview.data?.barns ?? [];
  const at = barns.findIndex((b) => b.id === barnId);
  const summary = barns[at];
  const barn = slots.data;

  // Lot, age and intake come from the herd list; until it loads every animal reads "Chưa vào lô".
  const herdById = useMemo(
    () => new Map((herd.data?.cattle ?? []).map((c) => [c.id, c])),
    [herd.data],
  );
  const cows = useMemo(() => {
    if (!barn || !summary) return [];
    const palette = lotPalette(herd.data?.lots ?? []);
    return sheetCows(barn, summary, (id) => lotOf(palette, herdById.get(id)?.productionBatchId));
  }, [barn, summary, herd.data, herdById]);

  const attentionCount = cows.filter((c) => c.tone !== 'ok').length;
  const free = barn ? Math.max(0, barn.capacity - barn.occupancy) : 0;

  const lots = useMemo(() => {
    const byName = new Map<string, { lot: LotInfo; count: number }>();
    for (const c of cows) {
      const entry = byName.get(c.lot.name) ?? { lot: c.lot, count: 0 };
      entry.count += 1;
      byName.set(c.lot.name, entry);
    }
    return [...byName.values()].sort((a, b) => b.count - a.count);
  }, [cows]);

  const filterOptions = useMemo<FilterOption<string>[]>(
    () => [
      { key: 'all', label: t`Tất cả bò`, icon: Layers, count: cows.length },
      {
        key: 'attention',
        label: t`Cần chú ý`,
        icon: TriangleAlert,
        count: attentionCount,
        countClassName: attentionCount > 0 ? 'text-[#b45309]' : undefined,
      },
      ...lots.map(({ lot, count }) => ({
        key: `lot:${lot.name}`,
        label: lot.name,
        swatch: lot.color[0],
        count,
      })),
    ],
    [cows.length, attentionCount, lots, t],
  );

  // Keep the pick while the animal is still here; otherwise start from the most urgent one (rows sort worst first).
  const selected = cows.find((c) => c.cow.id === picked) ?? cows[0] ?? null;
  const slotted = barn != null && barn.layout.layoutType !== 'GROUP';
  const isolation = barns.find(
    (b) =>
      b.layout.purpose === 'ISOLATION' &&
      b.status === 'ACTIVE' &&
      b.occupancy < b.capacity &&
      b.id !== barnId,
  );
  const flagged = summary?.attention.some((a) => a.cattleId === selected?.cow.id) ?? false;
  const detail = selected ? herdById.get(selected.cow.id) : undefined;

  return (
    <section
      aria-label={summary?.name ?? t`Chuồng`}
      className="flex h-full min-h-0 flex-col bg-ground"
    >
      <BarnTabs current={false} />
      <QueryState
        isLoading={slots.isLoading || overview.isLoading}
        error={slots.error ?? overview.error}
        onRetry={() => {
          void slots.refetch();
          void overview.refetch();
        }}
      >
        {barn && summary && (
          <div className="flex min-h-0 flex-1 flex-col">
            <GlassToolbar
              label={t`Công cụ chuồng`}
              query={query}
              onQuery={setQuery}
              searchLabel={t`Tìm mã bò`}
              hidden={false}
              stuck={false}
              onReveal={() => undefined}
              filter={
                <FilterMenu
                  variant="glass"
                  label={t`Lọc bò`}
                  align="left"
                  value={filter}
                  allKey="all"
                  onChange={setFilter}
                  options={filterOptions}
                />
              }
              actions={
                <>
                  {/* A barn not for isolation holding a cow kept apart says so, until it leaves or its case closes. */}
                  {barn.layout.purpose !== 'ISOLATION' && barn.isolated > 0 && (
                    <span className="inline-flex items-center gap-1 text-[13px] font-semibold text-danger">
                      <ShieldPlus className="h-3.5 w-3.5" aria-hidden />
                      {t`Đang cách ly · ${barn.isolated} con`}
                    </span>
                  )}
                  <span className="hidden text-[13px] font-semibold text-ink-muted sm:inline">
                    <strong className="text-ink">{barn.occupancy}</strong>/{barn.capacity} {t`con`}{' '}
                    ·{' '}
                    <span className={free ? 'text-ink-muted' : 'text-[#b45309]'}>
                      {free ? t`còn ${free} chỗ` : t`đã đầy`}
                    </span>
                  </span>
                  {owner && (
                    <ActionMenu
                      label={t`Thao tác chuồng`}
                      icon={Wrench}
                      triggerClassName={glassRoundClass}
                      items={[
                        {
                          key: 'edit',
                          label: t`Sửa chuồng`,
                          icon: Pencil,
                          onSelect: () => setDialog({ kind: 'setup' }),
                        },
                      ]}
                    />
                  )}
                </>
              }
            />
            <div className="grid min-h-0 flex-1 gap-4 px-4 pb-4 max-lg:auto-rows-max max-lg:overflow-y-auto lg:grid-cols-[minmax(0,1fr)_clamp(320px,32vw,400px)]">
              <BarnCattleSheet
                barn={barn}
                cows={cows}
                query={query}
                filter={filter}
                onFilterChange={setFilter}
                selectedId={selected?.cow.id ?? null}
                onSelect={setPicked}
                position={{
                  index: at,
                  total: barns.length,
                  prevId: barns[at - 1]?.id,
                  nextId: barns[at + 1]?.id,
                }}
                onEdit={owner ? () => setDialog({ kind: 'setup' }) : undefined}
              />
              {selected ? (
                <CowPanel
                  sheet={selected}
                  barnName={barn?.name}
                  ageMonths={detail?.estimatedAgeMonths}
                  entryDate={detail?.entryDate}
                  onAssign={owner ? () => navigate(`/app/tasks?cow=${selected.cow.id}`) : undefined}
                  // Its history is its log on the herd records (Hồ sơ đàn bò), beside its lot's other cows.
                  onHistory={() =>
                    detail?.productionBatchId
                      ? navigate(
                          `/app/cattle?lot=${detail.productionBatchId}&cow=${selected.cow.id}`,
                        )
                      : setDialog({ kind: 'history' })
                  }
                  onChangeSlot={owner && slotted ? () => setDialog({ kind: 'slot' }) : undefined}
                  onIsolate={
                    owner && flagged && isolation
                      ? () => setDialog({ kind: 'move', targetId: isolation.id })
                      : undefined
                  }
                />
              ) : (
                <div className="flex min-h-[240px] flex-col items-center justify-center gap-2 rounded-2xl border border-dashed border-line-strong text-center">
                  <MousePointerClick className="h-6 w-6 text-ink-muted" aria-hidden />
                  <p className="m-0 text-[13px] text-ink-muted">
                    <Trans>Chuồng chưa có bò.</Trans>
                  </p>
                </div>
              )}
            </div>
          </div>
        )}
      </QueryState>

      {dialog?.kind === 'move' && selected && summary && (
        <MoveCattleDialog
          cow={selected.cow}
          from={summary}
          barns={barns}
          initialTargetId={dialog.targetId}
          onClose={() => setDialog(null)}
        />
      )}
      {dialog?.kind === 'slot' && selected && barn && (
        <ChangeSlotDialog cow={selected.cow} barn={barn} onClose={() => setDialog(null)} />
      )}
      {dialog?.kind === 'history' && selected && (
        <CowHistorySheet
          cattleId={selected.cow.id}
          code={selected.cow.code}
          place={barn?.name}
          onClose={() => setDialog(null)}
        />
      )}
      {dialog?.kind === 'setup' && summary && (
        <BarnSetupDialog barn={summary} onClose={() => setDialog(null)} />
      )}
    </section>
  );
};

export default BarnDetailPage;
