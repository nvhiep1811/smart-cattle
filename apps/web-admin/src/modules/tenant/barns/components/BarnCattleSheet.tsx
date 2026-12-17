import { useLingui, Trans } from '@lingui/react/macro';
import React, { useMemo } from 'react';
import { MedicalStatusIcon } from '@/components/ui/MedicalStatusIcon';
import {
  brandHeaderClass,
  glassChipClass,
  glassGroupClass,
  glassGroupItemClass,
  panelClass,
} from '@/components/ui/classes';
import { ArrowRight, ChevronLeft, ChevronRight, ShieldPlus } from 'lucide-react';
import { Link } from 'react-router-dom';
import type { BarnSlots } from '@/api/tenant/barns';
import { usePendingMoves } from '@/hooks/queries/tenant/useBarns';
import {
  GAIN_TARGET,
  STATUS_COLOR,
  STATUS_LABEL,
  TEMP_HIGH,
  celsius,
  decimal,
  purposeLabel,
  type SheetCow,
} from '../barnLabels';
import { heldRipple } from '@/components/ui/waitingGlow';
import { waitGlow } from '@/components/ui/waitGlow';

// Columns from the design: code, lot, health bar, weight, daily gain, temperature, status.
const COLS =
  'grid grid-cols-[88px_minmax(0,1.2fr)_minmax(0,1.3fr)_88px_96px_84px_90px] items-center gap-3 pl-6 pr-5';

interface BarnCattleSheetProps {
  barn: BarnSlots;
  cows: SheetCow[];
  query?: string;
  filter?: string;
  onFilterChange?: (filter: string) => void;
  selectedId: string | null;
  onSelect: (cattleId: string) => void;
  /** Neighbouring barns of the overview, for ‹ › and "1/8". */
  position: { index: number; total: number; prevId?: string; nextId?: string };
}

/**
 * The barn's cattle sheet (design: BarnDetail board): a green head band with the barn and its neighbours,
 * and one row per animal.
 */
export const BarnCattleSheet: React.FC<BarnCattleSheetProps> = ({
  barn,
  cows,
  query = '',
  filter = 'all',
  onFilterChange,
  selectedId,
  onSelect,
  position,
}) => {
  const { t } = useLingui();
  // Walked to another barn, waiting for the owner's acceptance: it stays here on the record, marked with where it went.
  const pending = usePendingMoves();
  const goingTo = useMemo(
    () => new Map((pending.data ?? []).map((m) => [m.cattleId, m.toBarnName])),
    [pending.data],
  );
  const attention = cows.filter(
    (c) => c.tone !== 'ok' || c.awaiting || c.cow.pending.length > 0,
  ).length;
  const free = Math.max(0, barn.capacity - barn.occupancy);
  const purpose = purposeLabel(barn.layout.purpose);

  const shown = useMemo(() => {
    const q = query.trim().toLowerCase();
    return cows.filter((c) => {
      if (q && !c.cow.code.toLowerCase().includes(q)) return false;
      if (filter === 'all' || !filter) return true;
      if (filter === 'attention') return c.tone !== 'ok' || c.awaiting || c.cow.pending.length > 0;
      if (filter.startsWith('lot:')) return c.lot.name === filter.slice(4);
      return true;
    });
  }, [cows, query, filter]);

  const filtering = filter === 'attention';
  // The purpose chip only when the name does not already say it ("Chuồng A - Bò vỗ béo").
  const showPurpose =
    purpose != null && !barn.name.toLocaleLowerCase('vi').includes(purpose.toLocaleLowerCase('vi'));

  const neighbour = (id: string | undefined, label: string, icon: React.ReactNode) =>
    id ? (
      <Link
        to={`/app/barns/${id}`}
        aria-label={label}
        title={label}
        className={glassGroupItemClass}
      >
        {icon}
      </Link>
    ) : (
      <span aria-hidden className={`${glassGroupItemClass} pointer-events-none opacity-35`}>
        {icon}
      </span>
    );

  return (
    <section
      aria-label={t`Bò trong ${{ barnName: barn.name }}`}
      className={`${panelClass} flex min-h-0 flex-col bg-surface`}
    >
      {/* iOS 26 bar: the ‹ › capsule, the title, the attention capsule, and one ⋯ menu for the commands. */}
      <header
        className={`flex min-h-20 shrink-0 items-center gap-2.5 px-4 py-3 ${brandHeaderClass}`}
      >
        {/* ‹ 2/7 › in one fixed capsule ahead of the title, so the arrows never move with the name. */}
        <nav aria-label={t`Chuyển chuồng`} className={glassGroupClass}>
          {neighbour(
            position.prevId,
            t`Chuồng trước`,
            <ChevronLeft className="h-[18px] w-[18px]" strokeWidth={2.4} aria-hidden />,
          )}
          <span className="min-w-[42px] text-center text-[13px] font-semibold text-white/80 tabular-nums">
            {position.index + 1}/{position.total}
          </span>
          {neighbour(
            position.nextId,
            t`Chuồng sau`,
            <ChevronRight className="h-[18px] w-[18px]" strokeWidth={2.4} aria-hidden />,
          )}
        </nav>
        <h1 className="m-0 min-w-0 truncate pl-1.5 text-[21px] font-bold leading-[26px] tracking-[-0.02em] text-white">
          {barn.name}
        </h1>
        {showPurpose && <span className={glassChipClass}>{purpose}</span>}
        <span className="ml-auto flex shrink-0 items-center gap-2">
          {attention > 0 ? (
            <button
              type="button"
              aria-pressed={filtering}
              aria-label={filtering ? t`Xem tất cả bò` : t`${attention} bò cần chú ý`}
              title={filtering ? t`Xem tất cả bò` : t`${attention} bò cần chú ý`}
              onClick={() => onFilterChange?.(filtering ? 'all' : 'attention')}
              className={`inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-full border-0 transition-colors focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-white ${
                filtering ? 'bg-white' : 'bg-transparent hover:bg-white/15'
              }`}
            >
              <MedicalStatusIcon
                surface={filtering ? 'plain' : 'brand'}
                status={
                  cows.some((c) => c.awaiting || c.cow.pending.length > 0) ? 'urgent' : 'sick'
                }
                size={17}
              />
            </button>
          ) : (
            <MedicalStatusIcon
              surface="brand"
              status="healthy"
              size={17}
              label={t`Chuồng khoẻ mạnh`}
            />
          )}
        </span>
      </header>

      <div
        aria-hidden
        className={`${COLS} h-[30px] shrink-0 bg-ground text-[11px] font-bold tracking-[.06em] text-ink-muted shadow-[inset_0_-1px_0_var(--color-line)]`}
      >
        <span>
          <Trans>MÃ BÒ</Trans>
        </span>
        <span>
          <Trans>LÔ</Trans>
        </span>
        <span>
          <Trans>SỨC KHOẺ</Trans>
        </span>
        <span className="text-center">
          <Trans>CÂN</Trans>
        </span>
        <span className="text-center">
          <Trans>TĂNG/NGÀY</Trans>
        </span>
        <span className="text-center">
          <Trans>NHIỆT</Trans>
        </span>
        <span className="text-center">
          <Trans>TÌNH TRẠNG</Trans>
        </span>
      </div>
      <ul
        aria-label={t`Danh sách bò`}
        className="m-0 min-h-0 flex-1 list-none overflow-y-auto bg-surface p-0 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden"
      >
        {shown.map(({ cow, lot, tone, awaiting }) => {
          const score = cow.healthIndex.score;
          const gain = cow.healthIndex.dailyGain;
          const temp = cow.healthIndex.temperature;
          // The latest readings waiting are the cow's state until the owner decides.
          const tempGlow = waitGlow(cow, 'TEMPERATURE');
          const kgGlow = waitGlow(cow, 'WEIGHT');
          const waitTemp = tempGlow ? (cow.waiting?.temperature ?? null) : null;
          const waitKg = kgGlow ? (cow.waiting?.weightKg ?? null) : null;
          const on = cow.id === selectedId;
          return (
            <li key={cow.id}>
              <button
                type="button"
                onClick={() => onSelect(cow.id)}
                aria-pressed={on}
                aria-label={`${cow.code}, ${lot.name}, ${STATUS_LABEL[tone]}`}
                style={{ '--cl': lot.color[0], '--cd': lot.color[1] } as React.CSSProperties}
                className={`${COLS} ${STATUS_COLOR[tone]} h-10 w-full cursor-pointer border-0 text-left text-[13px] text-ink shadow-[inset_0_-1px_0_var(--color-line)] focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus ${
                  on
                    ? 'bg-[color-mix(in_srgb,var(--color-brand)_8%,var(--color-surface))]'
                    : 'bg-surface hover:bg-surface-sunken'
                }`}
              >
                <span className="flex min-w-0 items-center gap-1.5">
                  <strong className="font-mono text-[13px] font-extrabold">{cow.code}</strong>
                  {cow.isolation && (
                    <ShieldPlus
                      aria-label={t`Đang cách ly`}
                      className="h-3.5 w-3.5 shrink-0 text-danger"
                    />
                  )}
                  {goingTo.has(cow.id) && (
                    <span
                      title={t`Đã chuyển, chờ bạn duyệt`}
                      className="inline-flex min-w-0 items-center gap-0.5 truncate rounded-md bg-[#b45309]/12 px-1.5 text-[11px] font-bold leading-[18px] text-[#b45309] dark:text-[#fbbf24]"
                    >
                      <ArrowRight className="h-3 w-3 shrink-0" aria-hidden />
                      <span className="truncate">{goingTo.get(cow.id)}</span>
                    </span>
                  )}
                </span>
                <span className="flex min-w-0 items-center gap-1.5 overflow-hidden whitespace-nowrap">
                  <span
                    aria-hidden
                    className="h-2 w-2 shrink-0 rounded-sm bg-[var(--cl)] dark:bg-[var(--cd)]"
                  />
                  <span title={lot.name} className="truncate">
                    {lot.name.replace(/^Lô /, '')}
                  </span>
                </span>
                <span className="flex min-w-0 items-center gap-2">
                  <span className="h-1 max-w-[120px] flex-1 rounded-sm bg-surface-sunken">
                    <span
                      className="block h-1 rounded-sm bg-[var(--c)]"
                      style={{ width: `${score ?? 0}%` }}
                    />
                  </span>
                  <span className="w-9 text-right font-[650] tabular-nums">
                    {score != null ? `${score}%` : '—'}
                  </span>
                </span>
                <span className={`text-center tabular-nums ${waitKg != null ? kgGlow!.value : ''}`}>
                  {waitKg != null
                    ? `${waitKg.toLocaleString('vi-VN', { maximumFractionDigits: 1 })} kg`
                    : cow.latestWeightKg != null
                      ? `${cow.latestWeightKg.toLocaleString('vi-VN', { maximumFractionDigits: 0 })} kg`
                      : '—'}
                </span>
                <span
                  className={`text-center tabular-nums ${gain && gain.kgPerDay < GAIN_TARGET ? 'text-[#b45309]' : ''}`}
                >
                  {gain ? decimal(gain.kgPerDay) : '—'}
                </span>
                <span
                  className={`text-center tabular-nums ${waitTemp != null ? tempGlow!.value : temp && temp.celsius >= TEMP_HIGH ? 'text-danger' : ''}`}
                >
                  {waitTemp != null ? celsius(waitTemp) : temp ? celsius(temp.celsius) : '—'}
                </span>
                <span
                  title={STATUS_LABEL[tone]}
                  aria-label={STATUS_LABEL[tone]}
                  className="flex items-center justify-center"
                >
                  {(() => {
                    const isUrgent = cow.pending.length > 0 || awaiting;
                    const isHealthy = tone === 'ok' && !isUrgent;
                    return (
                      <span
                        className={`inline-flex rounded-full ${isHealthy && cow.held.length ? heldRipple : ''}`}
                      >
                        <MedicalStatusIcon
                          surface="plain"
                          status={isUrgent ? 'urgent' : isHealthy ? 'healthy' : 'sick'}
                          size={15}
                        />
                      </span>
                    );
                  })()}
                </span>
              </button>
            </li>
          );
        })}
        {shown.length === 0 && (
          <li className="m-6 text-[12.5px] text-ink-muted">
            <Trans>Không có con nào.</Trans>
          </li>
        )}
      </ul>
      <footer className="flex h-[52px] shrink-0 items-center gap-2 bg-surface pl-6 pr-5 text-[13px] text-ink-muted shadow-[inset_0_1px_0_var(--color-line)] tabular-nums">
        <strong className="text-ink">{barn.occupancy}</strong>/{barn.capacity} {t`con`}
        <span aria-hidden>·</span>
        {free ? t`còn ${free} chỗ` : t`đã đầy`}
        {shown.length !== cows.length && (
          <span className="ml-auto font-normal text-ink-muted">
            <Trans>Hiển thị</Trans> <strong className="text-ink">{shown.length}</strong>/
            {cows.length} {t`con`}
          </span>
        )}
      </footer>
    </section>
  );
};
