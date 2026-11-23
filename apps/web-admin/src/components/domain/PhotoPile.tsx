import { useLingui } from '@lingui/react/macro';
import React, { useEffect, useRef, useState } from 'react';
import {
  ChevronLeft,
  ChevronRight,
  Layers,
  LayoutGrid,
  Paperclip,
  ShieldPlus,
  Sparkles,
  X,
} from 'lucide-react';
import { useFarmSession } from '@/hooks/useFarmSession';
import { photo } from '@/api/imageLine';
import { isSkinSet, readShot, shotKey, type PileShot } from './skinShots';
import { ShotChip, ShotImage } from './ShotParts';
import { SkinSetViewer } from './SkinSetViewer';

export type { PileShot } from './skinShots';

const TILT = ['rotate-0', '-rotate-[3deg]', 'rotate-[2.5deg]'];

/**
 * The photos of one sending as a pile, as the worker made it on the phone: the first on top, two more peeking behind,
 * a count and what kinds are in it. Clicking opens the viewer; "Tất cả" opens it on the whole set.
 */
/** A square icon button of the pile (Lật xem, Tất cả). */
const PILE_BUTTON =
  'inline-flex h-9 w-9 shrink-0 cursor-pointer items-center justify-center rounded-lg border-0 bg-surface-sunken text-ink hover:bg-[color-mix(in_srgb,var(--color-ink)_8%,var(--color-surface-sunken))] focus-visible:outline-2 focus-visible:outline-focus';

export const PhotoPile: React.FC<{
  shots: PileShot[];
  title: string;
  /** A small pile with its count, inside a list row or a log line; clicking opens the same viewer. */
  compact?: boolean;
  /** The compact pile's "n ảnh" beside it (left out where the row says it). */
  counted?: boolean;
}> = ({ shots, title, compact = false, counted = true }) => {
  const { t } = useLingui();
  const [open, setOpen] = useState<{ at: number; all: boolean } | null>(null);
  if (!shots.length) return null;
  const viewer = open && (
    <PhotoViewer
      shots={shots}
      start={open.at}
      all={open.all}
      title={title}
      onClose={() => setOpen(null)}
    />
  );
  if (compact) {
    const top = shots.slice(0, 2).reverse();
    const n = shots.length;
    return (
      <>
        <button
          type="button"
          onClick={(e) => {
            e.stopPropagation();
            setOpen({ at: 0, all: shots.length > 1 });
          }}
          aria-label={t`Mở tệp ${n} ảnh`}
          className="group inline-flex cursor-zoom-in items-center gap-2.5 rounded-[10px] border-0 bg-transparent p-0 text-left focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
        >
          <span className="relative h-11 w-11 shrink-0">
            {top.map((shot, i) => {
              const depth = top.length - 1 - i;
              return (
                <span
                  key={shot.key}
                  className={`absolute inset-0 overflow-hidden rounded-[10px] bg-surface-sunken shadow-[0_3px_10px_rgba(0,0,0,0.14)] ring-2 ring-white transition-transform duration-300 dark:ring-[#1c1f1d] ${depth ? '-rotate-[6deg] group-hover:-rotate-[10deg]' : 'group-hover:-translate-y-0.5'}`}
                  style={{ zIndex: 2 - depth }}
                >
                  <ShotImage shot={shot} edge={160} />
                </span>
              );
            })}
          </span>
          {counted && (
            <span className="text-[13px] font-semibold text-ink tabular-nums group-hover:underline">
              {t`${n} ảnh`}
            </span>
          )}
        </button>
        {viewer}
      </>
    );
  }
  const count = (kind: PileShot['kind']) => shots.filter((s) => s.kind === kind).length;
  const kinds = [
    { kind: 'ai' as const, icon: Sparkles, n: count('ai') },
    { kind: 'proof' as const, icon: ShieldPlus, n: count('proof') },
    { kind: 'plain' as const, icon: Paperclip, n: count('plain') },
  ].filter((k) => k.n > 0);
  const back = shots.slice(0, 3).reverse();
  const total = shots.length;
  return (
    <div className="flex items-center gap-5 px-4 py-4">
      <button
        type="button"
        onClick={() => setOpen({ at: 0, all: false })}
        aria-label={t`Mở tệp ${total} ảnh`}
        className="group relative h-[118px] w-[150px] shrink-0 cursor-zoom-in rounded-[14px] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
      >
        {back.map((shot, i) => {
          const depth = back.length - 1 - i;
          return (
            <span
              key={shot.key}
              className={`absolute inset-0 overflow-hidden rounded-[14px] bg-surface-sunken shadow-[0_6px_18px_rgba(0,0,0,0.14)] ring-2 ring-white transition-transform duration-300 dark:ring-[#1c1f1d] ${TILT[depth]} ${depth === 0 ? 'group-hover:-translate-y-1' : depth === 1 ? 'group-hover:-translate-x-2 group-hover:-rotate-[6deg]' : 'group-hover:translate-x-2 group-hover:rotate-[5deg]'}`}
              style={{ zIndex: 3 - depth }}
            >
              <ShotImage shot={shot} edge={480} />
              {depth === 0 && (
                <span className="absolute bottom-1.5 left-1.5">
                  <ShotChip shot={shot} />
                </span>
              )}
            </span>
          );
        })}
      </button>
      <span className="flex min-w-0 flex-1 flex-col gap-2">
        <span className="truncate text-base font-semibold text-ink" title={title}>
          {title}
        </span>
        <span className="flex flex-wrap items-center gap-3 text-[13px] text-ink-muted">
          {kinds.map(({ kind, icon: Icon, n }) => (
            <span key={kind} className="inline-flex items-center gap-1 tabular-nums">
              <Icon className="h-3.5 w-3.5" aria-hidden />
              {n}
            </span>
          ))}
        </span>
        {/* Two square icon buttons (their names in the tooltip): they never wrap, however narrow the panel. */}
        <span className="flex shrink-0 gap-2">
          <button
            type="button"
            onClick={() => setOpen({ at: 0, all: false })}
            aria-label={t`Lật xem`}
            title={t`Lật xem`}
            className={PILE_BUTTON}
          >
            <Layers className="h-4 w-4" aria-hidden />
          </button>
          {shots.length > 1 && (
            <button
              type="button"
              onClick={() => setOpen({ at: 0, all: true })}
              aria-label={t`Tất cả`}
              title={t`Tất cả`}
              className={PILE_BUTTON}
            >
              <LayoutGrid className="h-4 w-4" aria-hidden />
            </button>
          )}
        </span>
      </span>
      {viewer}
    </div>
  );
};

const still = () =>
  typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches;

/**
 * The pile opened: one photo large, turned over like a card to the next or the one before (arrows, ← →, or the strip
 * below), or every photo at once as a grid. Escape closes.
 */
export const PhotoViewer: React.FC<{
  shots: PileShot[];
  start: number;
  all: boolean;
  title: string;
  onClose: () => void;
}> = ({ shots, start, all, title, onClose }) => {
  const { t } = useLingui();
  const [at, setAt] = useState(start);
  const [grid, setGrid] = useState(all);
  const card = useRef<HTMLDivElement>(null);
  const turned = useRef<{ from: number; dir: 1 | -1 } | null>(null);
  const box = useRef<HTMLDivElement>(null);
  const n = shots.length;
  // A skin set opens on its sides (SkinSetViewer), not turned over photo by photo.
  const set = isSkinSet(shots);

  const go = (to: number) => {
    const next = (to + n) % n;
    if (next === at) return;
    turned.current = { from: at, dir: to > at ? 1 : -1 };
    setAt(next);
  };

  // Each turn flips the card in from the side it was turned towards.
  useEffect(() => {
    const turn = turned.current;
    turned.current = null;
    if (!turn || !card.current || still()) return;
    card.current.animate(
      [
        { transform: `perspective(1400px) rotateY(${turn.dir * 75}deg) scale(0.92)`, opacity: 0.2 },
        { transform: 'perspective(1400px) rotateY(0deg) scale(1)', opacity: 1 },
      ],
      { duration: 380, easing: 'cubic-bezier(.2,.8,.2,1)' },
    );
  }, [at]);

  useEffect(() => {
    box.current?.focus();
    const keys = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
      else if (!grid && !set && e.key === 'ArrowRight') go(at + 1);
      else if (!grid && !set && e.key === 'ArrowLeft') go(at - 1);
    };
    window.addEventListener('keydown', keys);
    return () => window.removeEventListener('keydown', keys);
  });

  const shot = shots[at];
  // The photos either side are read ahead, whole, so turning to them shows them at once.
  const farmId = useFarmSession().currentFarmId ?? '';
  useEffect(() => {
    if (!farmId || n < 2) return;
    for (const next of [shots[(at + 1) % n], shots[(at - 1 + n) % n]])
      void photo(shotKey(farmId, next, undefined), () => readShot(farmId, next, undefined)).catch(
        () => undefined,
      );
  }, [farmId, shots, at, n]);
  const roundButton =
    'inline-flex h-10 w-10 cursor-pointer items-center justify-center rounded-full bg-white/12 text-white hover:bg-white/22 focus-visible:outline-2 focus-visible:outline-white';
  return (
    <div
      ref={box}
      tabIndex={-1}
      role="dialog"
      aria-modal="true"
      aria-label={title}
      onClick={onClose}
      className="fixed inset-0 z-[80] flex flex-col bg-black/85 outline-none backdrop-blur-sm"
    >
      <header
        className="flex h-16 shrink-0 items-center gap-3 px-5 text-white"
        onClick={(e) => e.stopPropagation()}
      >
        <span className="text-base font-semibold">{title}</span>
        {!grid && !set && (
          <span className="text-sm text-white/60 tabular-nums">
            {at + 1} / {n}
          </span>
        )}
        <span className="flex-1" />
        {n > 1 && !set && (
          <span className="inline-flex rounded-lg bg-white/10 p-0.5">
            {[
              { on: !grid, icon: Layers, label: t`Lật xem`, pick: () => setGrid(false) },
              { on: grid, icon: LayoutGrid, label: t`Tất cả`, pick: () => setGrid(true) },
            ].map(({ on, icon: Icon, label, pick }) => (
              <button
                key={label}
                type="button"
                aria-pressed={on}
                onClick={pick}
                className={`inline-flex h-8 cursor-pointer items-center gap-1.5 rounded-md px-3 text-[13px] font-semibold focus-visible:outline-2 focus-visible:outline-white ${on ? 'bg-white text-ink' : 'text-white/80 hover:text-white'}`}
              >
                <Icon className="h-3.5 w-3.5" aria-hidden />
                {label}
              </button>
            ))}
          </span>
        )}
        <button type="button" aria-label={t`Đóng`} onClick={onClose} className={roundButton}>
          <X className="h-5 w-5" aria-hidden />
        </button>
      </header>

      {set ? (
        <SkinSetViewer shots={shots} />
      ) : grid ? (
        <div
          className="grid min-h-0 flex-1 auto-rows-[220px] grid-cols-[repeat(auto-fill,minmax(240px,1fr))] gap-4 overflow-y-auto px-6 pb-8 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden"
          onClick={(e) => e.stopPropagation()}
        >
          {shots.map((s, i) => {
            const no = i + 1;
            return (
              <button
                key={s.key}
                type="button"
                onClick={() => {
                  setAt(i);
                  setGrid(false);
                }}
                aria-label={t`Xem ảnh ${no}`}
                className="relative cursor-zoom-in overflow-hidden rounded-xl bg-white/5 focus-visible:outline-2 focus-visible:outline-white"
              >
                <ShotImage shot={s} edge={480} dark />
                <span className="absolute bottom-2 left-2">
                  <ShotChip shot={s} />
                </span>
              </button>
            );
          })}
        </div>
      ) : (
        <>
          <div className="flex min-h-0 flex-1 items-center gap-4 px-5">
            {n > 1 && (
              <button
                type="button"
                aria-label={t`Ảnh trước`}
                onClick={(e) => {
                  e.stopPropagation();
                  go(at - 1);
                }}
                className={roundButton}
              >
                <ChevronLeft className="h-5 w-5" aria-hidden />
              </button>
            )}
            <div className="relative flex h-full min-w-0 flex-1 items-center justify-center py-2">
              {/* The rest of the pile, just showing behind the photo turned up. */}
              {n > 1 && (
                <span
                  aria-hidden
                  className="absolute h-[78%] w-[min(78%,900px)] -rotate-[2.5deg] rounded-2xl bg-white/8"
                />
              )}
              <div
                ref={card}
                key={shot.key}
                onClick={(e) => e.stopPropagation()}
                className="relative h-[86%] w-[min(86%,980px)] overflow-hidden rounded-2xl bg-black shadow-[0_24px_60px_rgba(0,0,0,0.5)]"
              >
                <ShotImage shot={shot} fit="contain" progressive dark />
                <span className="absolute bottom-3 left-3">
                  <ShotChip shot={shot} large />
                </span>
              </div>
            </div>
            {n > 1 && (
              <button
                type="button"
                aria-label={t`Ảnh sau`}
                onClick={(e) => {
                  e.stopPropagation();
                  go(at + 1);
                }}
                className={roundButton}
              >
                <ChevronRight className="h-5 w-5" aria-hidden />
              </button>
            )}
          </div>
          {n > 1 && (
            <div
              className="flex shrink-0 justify-center gap-2 px-5 pb-5 pt-2"
              onClick={(e) => e.stopPropagation()}
            >
              {shots.map((s, i) => {
                const no = i + 1;
                return (
                  <button
                    key={s.key}
                    type="button"
                    aria-label={t`Xem ảnh ${no}`}
                    aria-current={i === at}
                    onClick={() => go(i)}
                    className={`h-14 w-[72px] cursor-pointer overflow-hidden rounded-lg transition-opacity focus-visible:outline-2 focus-visible:outline-white ${i === at ? 'opacity-100 ring-2 ring-white' : 'opacity-50 hover:opacity-80'}`}
                  >
                    <ShotImage shot={s} edge={160} dark />
                  </button>
                );
              })}
            </div>
          )}
        </>
      )}
    </div>
  );
};
