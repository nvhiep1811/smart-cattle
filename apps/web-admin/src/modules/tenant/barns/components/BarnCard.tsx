import { t } from '@lingui/core/macro';
import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { StatusGlyph } from '@/components/ui/StatusGlyph';
import { CardStat } from '@/components/ui/CardStat';
import { brandHeaderClass, panelClass } from '@/components/ui/classes';
import { Check, Settings } from 'lucide-react';
import { Link } from 'react-router-dom';
import type { BarnSummary } from '@/api/tenant/barns';
import type { BarnLot, PlanCow } from '../barnLabels';
import { BarnPlan } from './BarnPlan';

// Drawing-sheet corner marks around the plan, as in the design.
const CORNERS = [
  'left-1.5 top-1.5 border-l-[1.5px] border-t-[1.5px]',
  'right-1.5 top-1.5 border-r-[1.5px] border-t-[1.5px]',
  'bottom-1.5 left-1.5 border-b-[1.5px] border-l-[1.5px]',
  'bottom-1.5 right-1.5 border-b-[1.5px] border-r-[1.5px]',
];

interface BarnCardProps {
  barn: BarnSummary;
  /** The barn's cattle by lot; until it loads the plan shows the herd without lot colours. */
  herd?: { cows: PlanCow[]; lots: BarnLot[] };
  /** Owners get a settings button that opens the barn setup. */
  onSetup?: () => void;
  /**
   * While the owner picks barns to pause or delete, the whole card becomes one toggle (the settings button stays
   * usable above it); a picked card turns into tinted glass. `blocked` says why this barn cannot be picked.
   */
  pick?: {
    action: 'pause' | 'delete';
    picked: boolean;
    blocked: string | null;
    onToggle: () => void;
  };
}

// iOS red / orange glass over a picked card, with the matching check circle.
const PICKED: Record<'pause' | 'delete', { veil: string; mark: string }> = {
  delete: {
    veil: 'bg-[rgba(255,59,48,.13)] shadow-[inset_0_0_0_2px_#ff3b30] backdrop-blur-[0.6px] backdrop-saturate-[1.3]',
    mark: 'bg-[#ff3b30]',
  },
  pause: {
    veil: 'bg-[rgba(255,149,0,.13)] shadow-[inset_0_0_0_2px_#ff9500] backdrop-blur-[0.6px] backdrop-saturate-[1.3]',
    mark: 'bg-[#ff9500]',
  },
};

/** The picking layer of a card: a full-card toggle that tints the card when picked. */
const PickLayer: React.FC<{ name: string; pick: NonNullable<BarnCardProps['pick']> }> = ({
  name,
  pick,
}) => (
  <button
    type="button"
    aria-pressed={pick.picked}
    disabled={pick.blocked != null}
    onClick={pick.onToggle}
    aria-label={`${pick.picked ? t`Bỏ chọn ${name}` : t`Chọn ${name}`}${pick.blocked ? `, ${pick.blocked}` : ''}`}
    className={`absolute inset-0 z-30 cursor-pointer rounded-2xl border-0 transition-[background-color,box-shadow] focus-visible:outline-2 focus-visible:-outline-offset-4 focus-visible:outline-focus disabled:cursor-not-allowed ${
      pick.blocked != null
        ? 'bg-white/55 backdrop-blur-[1.5px] backdrop-grayscale dark:bg-black/45'
        : pick.picked
          ? PICKED[pick.action].veil
          : 'bg-transparent hover:bg-white/10'
    }`}
  />
);

/** The iOS selection circle, or why the barn cannot be picked; sits beside the settings button. */
const PickMark: React.FC<{ pick: NonNullable<BarnCardProps['pick']> }> = ({ pick }) =>
  pick.blocked != null ? (
    <span className="relative z-40 inline-flex h-7 items-center rounded-full bg-white/90 px-3 text-xs font-semibold text-ink-muted ring-1 ring-black/5 dark:bg-white/15 dark:text-white/80">
      {pick.blocked}
    </span>
  ) : (
    <span
      aria-hidden
      className={`flex h-7 w-7 shrink-0 items-center justify-center rounded-full text-white shadow-[0_1px_3px_rgba(0,0,0,.25)] ${
        pick.picked ? PICKED[pick.action].mark : 'bg-white/20 ring-2 ring-inset ring-white'
      }`}
    >
      {pick.picked && <Check className="h-4 w-4" strokeWidth={3} />}
    </span>
  );

export const BarnCard: React.FC<BarnCardProps> = ({ barn, herd, onSetup, pick }) => {
  const { t } = useLingui();
  const inactive = barn.status === 'INACTIVE';
  const severe = barn.attention.filter((a) => a.severity === 'SEVERE').length;
  const slotted = barn.layout.layoutType !== 'GROUP';
  // On the green head band every chip is a white glass tile (like the sidebar's tiles); its iOS status symbol carries
  // the health tone, and a barn with a severe case gets the solid white badge so it stands out.
  const chip = inactive
    ? {
        text: t`Ngừng dùng`,
        className: 'bg-white/10 text-white/75 border-white/20',
        glyph: 'off' as const,
      }
    : barn.attention.length > 0
      ? severe > 0
        ? {
            text: t`${barn.attention.length} cần chú ý`,
            className: 'bg-white text-[#be123c] border-white',
            glyph: 'severe' as const,
          }
        : {
            text: t`${barn.attention.length} cần chú ý`,
            className: 'bg-white/15 text-white border-white/25',
            glyph: 'moderate' as const,
          }
      : {
          text: t`Không có ca bệnh`,
          className: 'bg-white/15 text-white border-white/25',
          glyph: 'ok' as const,
        };

  return (
    <article
      aria-label={barn.name}
      className={`${panelClass} relative isolate flex min-w-0 flex-col bg-surface transition-shadow hover:shadow-[0_0_0_1px_var(--color-line-strong),0_14px_30px_-20px_rgba(15,23,42,.45)] ${inactive ? 'opacity-70' : ''}`}
    >
      {/* Signature brand green head band with crisp white type */}
      <header
        className={`flex items-center justify-between gap-3 py-3.5 pb-3 pl-8 pr-6 ${brandHeaderClass}`}
      >
        <h3 className="m-0 min-w-0 truncate text-[15px] font-extrabold leading-5 text-white">
          <Link
            to={`/app/barns/${barn.id}`}
            className="text-inherit no-underline outline-none after:absolute after:inset-0 after:content-[''] focus-visible:after:outline-2 focus-visible:after:-outline-offset-2 focus-visible:after:outline-white"
          >
            {barn.name}
          </Link>
        </h3>
        <span className="flex shrink-0 items-center gap-2.5">
          <span
            className={`inline-flex items-center gap-1.5 rounded-full border py-0.5 pl-[7px] pr-[9px] text-[11px] font-bold leading-4 ${chip.className}`}
          >
            <StatusGlyph tone={chip.glyph} size={14} />
            {chip.text}
          </span>
          {pick && <PickMark pick={pick} />}
          {/* Above the picking layer too, so setup stays one click away while barns are picked. */}
          {onSetup && (
            <button
              type="button"
              onClick={onSetup}
              aria-label={t`Thiết lập ${barn.name}`}
              title={t`Thiết lập chuồng`}
              className="relative z-40 flex h-7 w-7 items-center justify-center rounded-lg text-white/85 cursor-pointer hover:bg-white/15 hover:text-white focus-visible:outline-2 focus-visible:outline-white"
            >
              <Settings className="h-4 w-4" aria-hidden />
            </button>
          )}
        </span>
      </header>

      <div
        role="img"
        aria-label={
          t`${barn.occupancy} trên ${barn.capacity} chỗ, ${barn.attention.length} con cần chú ý` +
          (herd ? `, ${herd.lots.map((l) => `${l.name} ${t`${l.count} con`}`).join(', ')}` : '')
        }
        className="relative flex flex-1 flex-col justify-center border-y border-line bg-white bg-[linear-gradient(rgba(15,23,42,0.045)_1px,transparent_1px),linear-gradient(90deg,rgba(15,23,42,0.045)_1px,transparent_1px)] bg-[size:24px_24px] py-3.5 pl-8 pr-6 dark:bg-[#04100b] dark:bg-[linear-gradient(rgba(52,211,153,0.07)_1px,transparent_1px),linear-gradient(90deg,rgba(52,211,153,0.07)_1px,transparent_1px)]"
      >
        {CORNERS.map((c) => (
          <span
            key={c}
            aria-hidden
            className={`absolute h-2.5 w-2.5 border-[rgba(15,23,42,0.22)] dark:border-[rgba(167,243,208,0.35)] ${c}`}
          />
        ))}
        <BarnPlan
          capacity={barn.capacity}
          occupancy={barn.occupancy}
          attention={barn.attention}
          slotsPerRow={slotted ? barn.layout.slotsPerRow : null}
          occupiedSlots={slotted ? barn.occupiedSlots : undefined}
          cows={herd?.cows}
        />
        <div className="mt-2.5 flex flex-wrap items-center gap-x-3.5 gap-y-1.5">
          {herd?.lots.map((lot) => (
            <span
              key={lot.name}
              style={{ '--cl': lot.color[0], '--cd': lot.color[1] } as React.CSSProperties}
              className="inline-flex items-center gap-1.5 whitespace-nowrap text-xs text-ink-muted"
            >
              <span
                aria-hidden
                className="h-2.5 w-2.5 shrink-0 rounded-[3px] bg-[var(--cl)] dark:bg-[var(--cd)]"
              />
              <strong className="font-[650] text-ink">{lot.name}</strong>
              {lot.count} {t`con`}
            </span>
          ))}
          <span className="ml-auto inline-flex items-center gap-2.5 text-[11.5px] text-ink-muted">
            <span className="inline-flex items-center gap-1">
              <Trans>
                <span aria-hidden className="h-[7px] w-[7px] rounded-full bg-[#e11d48]" />
                Nặng
              </Trans>
            </span>
            <span className="inline-flex items-center gap-1">
              <Trans>
                <span aria-hidden className="h-[7px] w-[7px] rounded-full bg-[#f59e0b]" />
                Theo dõi
              </Trans>
            </span>
          </span>
        </div>
      </div>

      <dl className="m-0 grid grid-cols-4">
        <CardStat label={t`Lấp đầy`} first>
          {barn.occupancy}/{barn.capacity}
        </CardStat>
        <CardStat label={t`Cân TB`}>
          {barn.averageWeightKg != null
            ? `${barn.averageWeightKg.toLocaleString('vi-VN', { maximumFractionDigits: 0 })} kg`
            : '—'}
        </CardStat>
        <CardStat label={t`Ca bệnh 14 ngày`}>
          {barn.caseCount}
          {barn.severeCaseCount > 0 && (
            <span className="text-danger">
              {' '}
              · {barn.severeCaseCount} <Trans>nặng</Trans>
            </span>
          )}
        </CardStat>
        <CardStat label={t`Việc hôm nay`}>{barn.careDueToday}</CardStat>
      </dl>
      {pick && <PickLayer name={barn.name} pick={pick} />}
    </article>
  );
};
