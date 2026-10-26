import React, { useState } from 'react';
import { ChevronLeft, MousePointerClick, Settings } from 'lucide-react';
import { Link, useParams } from 'react-router-dom';
import { QueryState } from '@/components/ui/QueryState';
import { useBarnOverview, useBarnSlots } from '@/hooks/queries/tenant/useBarns';
import { useFarmSession } from '@/hooks/useFarmSession';
import { TONE_COLOR, TONE_LABEL, kg, purposeLabel, type Tone } from '../barnLabels';
import { BarnSetupDialog } from '../components/BarnSetupDialog';
import { BarnSlotMap } from '../components/BarnSlotMap';
import { ChangeSlotDialog } from '../components/ChangeSlotDialog';
import { CowStage } from '../components/CowStage';
import { MoveCattleDialog } from '../components/MoveCattleDialog';

// Design: "SmartCattle Cổng trang trại" · Chi tiết chuồng / Chuyển chuồng — https://claude.ai/artifact/JChZ4szwARiAswdmpKQmQN
// The plan on the left places every animal in its slot; the right side shows the selected one, with the stage
// reserved for its 3D hologram model. Owners move cattle between barns or to another slot.

type Dialog = { kind: 'move'; targetId?: string } | { kind: 'slot' } | { kind: 'setup' } | null;

const LEGEND: { tone: Tone; note: string }[] = [
  { tone: 'ok', note: ' · từ 80' },
  { tone: 'moderate', note: ' · 60–79 hoặc ca vừa' },
  { tone: 'severe', note: ' · dưới 60 hoặc ca nặng' },
];

const BarnDetailPage: React.FC = () => {
  const { barnId = '' } = useParams();
  const { role } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const overview = useBarnOverview();
  const slots = useBarnSlots(barnId);
  const [picked, setPicked] = useState<string | null>(null);
  const [dialog, setDialog] = useState<Dialog>(null);

  const summary = overview.data?.barns.find((b) => b.id === barnId);
  const barn = slots.data;
  const attention = summary?.attention ?? [];
  const cattle = barn?.cattle ?? [];
  // Keep the pick while the animal is still here; otherwise start from the most urgent one.
  const selected =
    cattle.find((c) => c.id === picked) ??
    cattle.find((c) => c.id === attention[0]?.cattleId) ??
    cattle[0] ??
    null;
  const slotted = barn != null && barn.layout.layoutType !== 'GROUP';
  const isolation = overview.data?.barns.find(
    (b) =>
      b.layout.purpose === 'ISOLATION' &&
      b.status === 'ACTIVE' &&
      b.occupancy < b.capacity &&
      b.id !== barnId,
  );
  const selectedAttention = attention.find((a) => a.cattleId === selected?.id);

  return (
    <section
      aria-label={summary?.name ?? 'Chuồng'}
      className="flex h-full min-h-0 flex-col gap-4 bg-ground px-4 pb-6 pt-5 sm:px-7"
    >
      <QueryState
        isLoading={slots.isLoading || overview.isLoading}
        error={slots.error ?? overview.error}
        onRetry={() => {
          void slots.refetch();
          void overview.refetch();
        }}
      >
        {barn && summary && (
          <>
            <div className="flex flex-wrap items-end justify-between gap-4">
              <div className="flex min-w-0 flex-col gap-1">
                <Link
                  to="/app/barns"
                  className="inline-flex w-fit items-center gap-1 text-xs font-bold leading-4 text-ink-muted no-underline hover:text-ink focus-visible:outline-2 focus-visible:outline-focus"
                >
                  <ChevronLeft className="h-3.5 w-3.5" aria-hidden />
                  Chuồng trại
                </Link>
                <div className="flex items-baseline gap-2.5">
                  <h1 className="m-0 truncate text-[22px] font-black leading-7 tracking-[-0.02em] text-ink">
                    {barn.name}
                  </h1>
                  {purposeLabel(barn.layout.purpose) && (
                    <span className="text-sm leading-5 text-ink-muted">
                      {purposeLabel(barn.layout.purpose)}
                    </span>
                  )}
                </div>
                <span className="text-xs leading-4 text-ink-muted tabular-nums">
                  {barn.occupancy}/{barn.capacity} con ·{' '}
                  {slotted
                    ? `${barn.layout.rowCount} dãy × ${barn.layout.slotsPerRow} ô`
                    : 'Nhốt chung'}{' '}
                  · cân TB {kg(summary.averageWeightKg)} · {attention.length} con cần chú ý ·{' '}
                  {summary.careDueToday} việc hôm nay
                </span>
              </div>
              {owner && (
                <button
                  type="button"
                  onClick={() => setDialog({ kind: 'setup' })}
                  className="inline-flex h-8 cursor-pointer items-center gap-1.5 rounded-[10px] border border-line-strong bg-surface px-3 text-[13px] font-bold text-ink hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus"
                >
                  <Settings className="h-4 w-4" aria-hidden />
                  Thiết lập chuồng
                </button>
              )}
            </div>

            <div className="grid min-h-0 flex-1 gap-5 lg:grid-cols-[minmax(340px,auto)_minmax(0,1fr)]">
              <section
                aria-label={`Sơ đồ ${barn.name}`}
                className="flex min-h-0 max-w-full flex-col gap-3 rounded-[18px] border border-line bg-surface p-4 lg:max-w-[min(760px,52vw)]"
              >
                <div className="flex items-baseline justify-between gap-3">
                  <h2 className="m-0 text-sm font-extrabold leading-5 text-ink">Sơ đồ chuồng</h2>
                  <span className="text-xs leading-4 text-ink-muted">
                    Bấm một con để xem chi tiết
                  </span>
                </div>
                <div
                  tabIndex={0}
                  aria-label="Các ô trong chuồng"
                  className="-mr-2 min-h-0 flex-1 overflow-auto pr-2 focus-visible:outline-2 focus-visible:outline-focus"
                >
                  <BarnSlotMap
                    barn={barn}
                    attention={attention}
                    selectedId={selected?.id ?? null}
                    onSelect={setPicked}
                  />
                </div>
                <div className="flex flex-wrap gap-x-3.5 gap-y-1.5 text-[11px] leading-[14px] text-ink-muted">
                  {LEGEND.map(({ tone, note }) => (
                    <span
                      key={tone}
                      className={`${TONE_COLOR[tone]} inline-flex items-center gap-1.5`}
                    >
                      <span aria-hidden className="h-2 w-2 rounded-full bg-[var(--c)]" />
                      {TONE_LABEL[tone]}
                      {note}
                    </span>
                  ))}
                </div>
              </section>

              <div className="min-h-0 overflow-y-auto">
                {selected ? (
                  <CowStage
                    cow={selected}
                    barnName={barn.name}
                    attention={selectedAttention}
                    onMove={owner ? () => setDialog({ kind: 'move' }) : undefined}
                    onChangeSlot={owner && slotted ? () => setDialog({ kind: 'slot' }) : undefined}
                    onIsolate={
                      owner && selectedAttention && isolation
                        ? () => setDialog({ kind: 'move', targetId: isolation.id })
                        : undefined
                    }
                  />
                ) : (
                  <div className="flex h-full min-h-[240px] flex-col items-center justify-center gap-2 rounded-[18px] border border-dashed border-line-strong text-center">
                    <MousePointerClick className="h-6 w-6 text-ink-muted" aria-hidden />
                    <p className="m-0 text-[13px] text-ink-muted">Chuồng chưa có bò.</p>
                  </div>
                )}
              </div>
            </div>
          </>
        )}
      </QueryState>

      {dialog?.kind === 'move' && selected && summary && overview.data && (
        <MoveCattleDialog
          cow={selected}
          from={summary}
          barns={overview.data.barns}
          initialTargetId={dialog.targetId}
          onClose={() => setDialog(null)}
        />
      )}
      {dialog?.kind === 'slot' && selected && barn && (
        <ChangeSlotDialog cow={selected} barn={barn} onClose={() => setDialog(null)} />
      )}
      {dialog?.kind === 'setup' && summary && (
        <BarnSetupDialog barn={summary} onClose={() => setDialog(null)} />
      )}
    </section>
  );
};

export default BarnDetailPage;
