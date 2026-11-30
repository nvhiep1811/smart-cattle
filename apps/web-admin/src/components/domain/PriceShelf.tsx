import { useLingui } from '@lingui/react/macro';
import React, { useEffect, useRef, useState } from 'react';
import { ChevronLeft, ChevronRight } from 'lucide-react';
import { formatVnd } from '@/utils/format';
import { PriceCard, type CardAction, type CardLimits, type PriceItem } from './PriceCard';

// Design: "SmartCattle Super Admin" · A1 (Bảng giá công khai) — a 3D coverflow of the price list, shared by the Super
// Admin's Gói dịch vụ and the farm owner's Bảng giá: the picked plan
// faces the viewer, the others turn away on both sides and recede. Drag, swipe sideways, use ‹ › or the price
// ladder underneath; the centre card tilts towards the pointer.

const CARD_W = 320;
const CARD_H = 476;
/** Distance between the centre card and its neighbours, in px. */
const STEP = 250;
/** Card plus the reflection and air above the ladder; the stage scales down when the panel is shorter. */
const STAGE_H = 560;
const EASE = 'transform .65s cubic-bezier(.2,.8,.2,1), opacity .5s ease, filter .5s ease';

const roundButton =
  'absolute top-1/2 z-20 -mt-16 flex h-11 w-11 cursor-pointer items-center justify-center rounded-full border-0 bg-surface/86 text-ink shadow-[0_0_0_1px_var(--color-line),0_8px_20px_-10px_rgba(15,23,42,.4)] backdrop-blur-md focus-visible:outline-2 focus-visible:outline-focus disabled:cursor-default disabled:opacity-40';

type PriceShelfProps<T extends PriceItem> = {
  items: T[];
  selectedId: string | undefined;
  onPick: (item: T) => void;
  /** The call to action of a card; only the centre card's is live. */
  actionOf: (item: T) => CardAction;
  /** Limits being edited for the picked plan; its card shows them live. */
  editing?: CardLimits | null;
  label: string;
  /** Lets a caller keep its own card content while sharing the same carousel motion. */
  renderCard?: (item: T, hot: boolean, action: CardAction) => React.ReactNode;
  /** Optional text for the price ladder when a plan uses a non-numeric label. */
  priceLabelOf?: (item: T) => string;
  cardHeight?: number;
  /** Optional canvas surface for callers that need to blend the shelf into their page. */
  surfaceClassName?: string;
  /** The lighter floor band under the cards; off when the shelf sits straight on a page background. */
  floor?: boolean;
  /**
   * Entrance when first scrolled into view (landing page): the centre card rises from the back, the others fan out
   * from behind it one beat later, a light sweeps the centre card, then the ladder and arrows come in.
   */
  intro?: boolean;
};

const INTRO_EASE = 'cubic-bezier(.16,1,.3,1)';

export function PriceShelf<T extends PriceItem>({
  items: plans,
  selectedId,
  onPick,
  actionOf,
  editing,
  label,
  renderCard,
  priceLabelOf,
  cardHeight = CARD_H,
  surfaceClassName,
  floor = true,
  intro = false,
}: PriceShelfProps<T>) {
  const { t } = useLingui();
  const n = plans.length;
  const sel = Math.max(
    0,
    plans.findIndex((p) => p.id === selectedId),
  );
  const [drag, setDrag] = useState<number | null>(null);
  const [tilt, setTilt] = useState({ x: 0, y: 0 });
  const [scale, setScale] = useState(1);
  const [moving, setMoving] = useState(false);
  const start = useRef({ x: 0, moved: false, id: 0 });
  const wheel = useRef({ acc: 0, lock: 0 });
  const stage = useRef<HTMLDivElement>(null);
  const root = useRef<HTMLDivElement>(null);
  // 'wait' until seen, 'play' while the entrance runs (its own delays), 'done' back to the normal motion.
  const [entry, setEntry] = useState<'wait' | 'play' | 'done'>(intro ? 'wait' : 'done');
  useEffect(() => {
    if (entry !== 'wait') return;
    const el = root.current;
    if (!el || window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
      setEntry('done');
      return;
    }
    const io = new IntersectionObserver(
      ([e]) => {
        if (!e.isIntersecting) return;
        io.disconnect();
        setEntry('play');
      },
      { threshold: 0.35 },
    );
    io.observe(el);
    return () => io.disconnect();
  }, [entry]);
  useEffect(() => {
    if (entry !== 'play') return;
    const id = window.setTimeout(() => setEntry('done'), 2200);
    return () => window.clearTimeout(id);
  }, [entry]);

  // A short window shrinks the cards instead of cutting them off.
  useEffect(() => {
    const el = stage.current;
    if (!el) return;
    const ro = new ResizeObserver(([e]) =>
      setScale(Math.min(1, Math.max(0.55, e.contentRect.height / STAGE_H))),
    );
    ro.observe(el);
    return () => ro.disconnect();
  }, []);

  const go = (i: number) => {
    const to = Math.min(Math.max(i, 0), n - 1);
    setTilt({ x: 0, y: 0 });
    if (plans[to]) onPick(plans[to]);
  };

  const pos = sel + (drag ?? 0) / -(STEP * scale);
  const near = Math.min(Math.max(Math.round(pos), 0), n - 1);

  const onPointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (e.button !== 0) return;
    // A press on the card's button or link is a click, never a drag: starting one would swap the live button for its preview
    // under the pointer, and the click would land nowhere.
    if ((e.target as HTMLElement).closest('button, a')) return;
    // Capture only once it is a real drag, so a plain click still reaches the card under it.
    start.current = { x: e.clientX, moved: false, id: e.pointerId };
    setDrag(0);
  };
  const onPointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (drag === null) return;
    const dx = e.clientX - start.current.x;
    if (!start.current.moved && Math.abs(dx) > 6) {
      start.current.moved = true;
      setMoving(true);
      e.currentTarget.setPointerCapture(start.current.id);
    }
    setDrag(dx);
  };
  const onPointerEnd = () => {
    if (drag === null) return;
    if (start.current.moved) go(Math.round(pos));
    setDrag(null);
    setMoving(false);
    // The click that ends a drag must not pick the card under the pointer.
    setTimeout(() => (start.current.moved = false), 0);
  };
  const onWheel = (e: React.WheelEvent) => {
    if (Math.abs(e.deltaX) <= Math.abs(e.deltaY)) return;
    const now = Date.now();
    if (now < wheel.current.lock) return;
    wheel.current.acc += e.deltaX;
    if (Math.abs(wheel.current.acc) > 40) {
      go(sel + (wheel.current.acc > 0 ? 1 : -1));
      wheel.current = { acc: 0, lock: now + 420 };
    }
  };
  const onKeyDown = (e: React.KeyboardEvent) => {
    if (e.key === 'ArrowLeft') go(sel - 1);
    else if (e.key === 'ArrowRight') go(sel + 1);
    else return;
    e.preventDefault();
  };

  const late = (delay: number): React.CSSProperties =>
    entry === 'done'
      ? {}
      : {
          opacity: entry === 'wait' ? 0 : 1,
          transform: entry === 'wait' ? 'translateY(14px)' : 'none',
          transition: `opacity .7s ease ${delay}ms, transform .9s ${INTRO_EASE} ${delay}ms`,
        };

  return (
    <div
      ref={root}
      className={`relative flex min-h-0 flex-1 flex-col overflow-hidden ${
        surfaceClassName ??
        'bg-[radial-gradient(700px_300px_at_50%_92%,rgba(0,135,90,.10),transparent_70%),linear-gradient(180deg,var(--color-surface),var(--color-surface-sunken))]'
      }`}
    >
      {intro && (
        <style>{`
          .sc-shelf-sheen { transform: translateX(-120%) skewX(-8deg); animation: sc-shelf-sheen 1.1s cubic-bezier(.4,0,.2,1) .75s both; }
          @keyframes sc-shelf-sheen { to { transform: translateX(260%) skewX(-8deg); } }
        `}</style>
      )}
      {floor && (
        <div
          aria-hidden
          className="pointer-events-none absolute inset-x-0 bottom-0 h-[34%] border-t border-black/[.04] bg-[linear-gradient(180deg,transparent,color-mix(in_srgb,var(--color-surface)_55%,transparent))]"
        />
      )}
      <div
        ref={stage}
        role="listbox"
        aria-label={label}
        tabIndex={0}
        onKeyDown={onKeyDown}
        onPointerDown={onPointerDown}
        onPointerMove={onPointerMove}
        onPointerUp={onPointerEnd}
        onPointerCancel={onPointerEnd}
        onWheel={onWheel}
        className={`relative min-h-0 flex-1 touch-pan-y select-none outline-none [mask-image:linear-gradient(90deg,transparent_0,#000_9%,#000_91%,transparent_100%)] focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-focus ${moving ? 'cursor-grabbing' : 'cursor-grab'}`}
        style={{ perspective: 1500, perspectiveOrigin: '50% 40%' }}
      >
        <div
          className="absolute left-1/2 top-1/2"
          style={{ transform: `scale(${scale})`, transformStyle: 'preserve-3d' }}
        >
          {plans.map((p, i) => {
            const d = i - pos;
            const a = Math.abs(d);
            const side = d < 0 ? -1 : 1;
            const x = side * (a <= 1 ? a * STEP : STEP + (a - 1) * 150);
            const z = a <= 1 ? 60 - a * 240 : -180 - (a - 1) * 140;
            const turn = -side * Math.min(a <= 1 ? a * 38 : 38 + (a - 1) * 10, 55);
            const centre = i === sel && drag === null;
            const lean = centre
              ? ` rotateX(${(-tilt.y * 7).toFixed(2)}deg) rotateY(${(tilt.x * 9).toFixed(2)}deg)`
              : '';
            const on = i === near;
            // Entrance: every card starts gathered behind the centre one, low and soft, then takes its place.
            const delay = Math.round(a * 190);
            const waiting = entry === 'wait';
            const transform = waiting
              ? `translateX(${(side * a * 40).toFixed(1)}px) translateY(90px) translateZ(-420px) rotateX(${a ? 6 : 16}deg) scale(.9)`
              : `translateX(${x.toFixed(1)}px) translateZ(${z.toFixed(1)}px) rotateY(${turn.toFixed(2)}deg)${lean}`;
            const restOpacity =
              a > 2.6
                ? 0
                : a > 2
                  ? Math.max(0, 0.55 - (a - 2) * 0.9)
                  : a > 1
                    ? 1 - (a - 1) * 0.45
                    : 1;
            const restFilter = on ? 'none' : 'saturate(.85) brightness(.97)';
            return (
              <div
                key={p.id}
                role="option"
                aria-selected={on}
                aria-label={p.name}
                onClick={() => !start.current.moved && go(i)}
                onPointerMove={(e) => {
                  if (!centre) return;
                  const r = e.currentTarget.getBoundingClientRect();
                  setTilt({
                    x: (e.clientX - r.left) / r.width - 0.5,
                    y: (e.clientY - r.top) / r.height - 0.5,
                  });
                }}
                onPointerLeave={() => centre && setTilt({ x: 0, y: 0 })}
                className="absolute cursor-pointer rounded-3xl [-webkit-box-reflect:below_12px_linear-gradient(transparent_76%,rgba(255,255,255,.2))]"
                style={{
                  width: CARD_W,
                  height: cardHeight,
                  margin: `${-cardHeight / 2 - 40}px 0 0 ${-CARD_W / 2}px`,
                  transformStyle: 'preserve-3d',
                  transform,
                  transition:
                    entry === 'play'
                      ? `transform 1.25s ${INTRO_EASE} ${delay}ms, opacity .8s ease ${delay}ms, filter 1s ease ${delay}ms`
                      : drag !== null || waiting
                        ? 'none'
                        : centre && (tilt.x || tilt.y)
                          ? 'transform .12s linear'
                          : EASE,
                  opacity: waiting ? 0 : restOpacity,
                  filter: waiting ? 'blur(10px)' : restFilter,
                  zIndex: Math.round(100 - a * 10),
                  pointerEvents: a > 2.4 ? 'none' : 'auto',
                }}
              >
                {intro && entry === 'play' && i === sel && (
                  <span
                    aria-hidden
                    className="pointer-events-none absolute inset-0 z-10 overflow-hidden rounded-3xl"
                  >
                    <span className="sc-shelf-sheen absolute inset-y-[-20%] left-0 w-1/2 bg-[linear-gradient(105deg,transparent_0%,rgba(255,255,255,.55)_45%,rgba(255,255,255,.85)_50%,rgba(255,255,255,.55)_55%,transparent_100%)] mix-blend-soft-light" />
                  </span>
                )}
                {renderCard ? (
                  renderCard(p, on && drag === null, actionOf(p))
                ) : (
                  <PriceCard
                    item={p}
                    hot={on && drag === null}
                    limits={i === sel ? editing : undefined}
                    action={actionOf(p)}
                  />
                )}
              </div>
            );
          })}
        </div>
      </div>

      <button
        type="button"
        aria-label={t`Gói trước`}
        disabled={sel === 0}
        onClick={() => go(sel - 1)}
        className={`${roundButton} left-5`}
        style={late(900)}
      >
        <ChevronLeft className="h-5 w-5" aria-hidden />
      </button>
      <button
        type="button"
        aria-label={t`Gói sau`}
        disabled={sel >= n - 1}
        onClick={() => go(sel + 1)}
        className={`${roundButton} right-5`}
        style={late(900)}
      >
        <ChevronRight className="h-5 w-5" aria-hidden />
      </button>

      {/* The price ladder: every plan by name, low to high; the picked one marked. */}
      <div
        className="flex shrink-0 justify-center overflow-x-auto px-6 pb-5 [scrollbar-width:none]"
        style={late(750)}
      >
        <span
          role="tablist"
          aria-label={t`Thứ tự giá`}
          className="relative flex rounded-xl bg-surface/80 p-[3px] shadow-[0_0_0_1px_var(--color-line)] backdrop-blur-md"
        >
          <span
            aria-hidden
            className="absolute left-[3px] top-[3px] h-[46px] w-28 rounded-[9px] bg-surface shadow-[0_0_0_1px_var(--color-line),0_2px_6px_rgba(0,0,0,.08)] transition-transform duration-500 ease-[cubic-bezier(.2,.8,.2,1)]"
            style={{ transform: `translateX(${near * 112}px)` }}
          />
          {plans.map((p, i) => (
            <button
              key={p.id}
              type="button"
              role="tab"
              aria-selected={i === near}
              onClick={() => go(i)}
              className="relative flex h-[46px] w-28 cursor-pointer flex-col items-center justify-center gap-px rounded-[9px] border-0 bg-transparent px-2 focus-visible:outline-2 focus-visible:outline-focus"
            >
              <b
                className={`max-w-full truncate text-[13px] font-bold transition-colors ${i === near ? 'text-brand-ink' : 'text-ink'}`}
              >
                {p.name}
              </b>
              <span className="whitespace-nowrap text-[11.5px] text-ink-muted tabular-nums">
                {priceLabelOf?.(p) ?? (p.price > 0 ? formatVnd(p.price) : t`Miễn phí`)}
              </span>
            </button>
          ))}
        </span>
      </div>
    </div>
  );
}
