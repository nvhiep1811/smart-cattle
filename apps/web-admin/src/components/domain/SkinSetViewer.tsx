import { useLingui } from '@lingui/react/macro';
import React, { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { ShotImage } from './ShotParts';
import { angleOf, useShotUrl, type PileShot, type Side } from './skinShots';

// Design: "SmartCattle Bệ xoay bộ ảnh da" · E (bàn soi) — a cow's skin set opened in the photo viewer: its four sides
// down the left, the side picked large in the middle (a scan line passing over it as it comes), and its AI close-ups
// in a column on the right. A close-up the AI suspects is marked where it was taken, wired out to its card.

const SIDES: Side[] = ['LEFT', 'FRONT', 'RIGHT', 'REAR'];
/** The brand green on the viewer's dark ground (4.5:1 for its small text). */
const MINT = '#3ccf91';
const RED = '#f87171';

type AiShot = Extract<PileShot, { kind: 'ai' }>;

const still = () =>
  typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches;

type Wire = { key: string; d: string };

export const SkinSetViewer: React.FC<{ shots: PileShot[] }> = ({ shots }) => {
  const { t } = useLingui();
  const nameOf = (s: Side) => ({ LEFT: t`Trái`, FRONT: t`Trước`, RIGHT: t`Phải`, REAR: t`Sau` })[s];
  // The rail: the four sides in order, then any photo that went along outside the set (the cow where it was separated,
  // or plain photos of readings sent before sets).
  const sides: { id: string; side: Side | null; name: string; kicker: string; shot: PileShot }[] = [
    ...SIDES.flatMap((side) => {
      const shot = shots.find((s) => angleOf(s) === side);
      const name = nameOf(side);
      return shot ? [{ id: side, side, name, kicker: t`MẶT ${name}`.toUpperCase(), shot }] : [];
    }),
    ...shots
      .filter((s) => s.kind !== 'ai' && angleOf(s) == null)
      .map((shot) => {
        const name = shot.kind === 'proof' ? t`Tách bò` : t`Đính kèm`;
        return { id: shot.key, side: null, name, kicker: name.toUpperCase(), shot };
      }),
  ];
  const closeUps = shots.filter((s): s is AiShot => s.kind === 'ai');
  const placedOn = (side: Side | null) =>
    side ? closeUps.filter((c) => c.label === 'LSD' && c.side === side) : [];
  // It opens on the side of the first close-up the AI suspects (its mark and wire at once), else on the first side.
  const [at, setAt] = useState<string>(
    () =>
      closeUps.find((c) => c.label === 'LSD' && c.side && sides.some((x) => x.id === c.side))
        ?.side ??
      sides[0]?.id ??
      'LEFT',
  );
  const index = Math.max(
    0,
    sides.findIndex((s) => s.id === at),
  );
  const shown = sides[index];
  const side = shown?.side ?? null;

  const body = useRef<HTMLDivElement>(null);
  const stage = useRef<HTMLDivElement>(null);
  const scan = useRef<HTMLDivElement>(null);
  const cards = useRef(new Map<string, HTMLElement>());
  const [room, setRoom] = useState({ w: 0, h: 0 });
  const [ratio, setRatio] = useState<number | null>(null);
  const [wires, setWires] = useState<Wire[]>([]);

  // The stage's room: the photo is fitted whole into it.
  useLayoutEffect(() => {
    const el = stage.current;
    if (!el) return;
    const ro = new ResizeObserver(([e]) =>
      setRoom({ w: e.contentRect.width, h: e.contentRect.height }),
    );
    ro.observe(el);
    return () => ro.disconnect();
  }, []);

  const fit = (() => {
    if (!ratio || !room.w) return null;
    const maxW = room.w - 96,
      maxH = room.h - 132;
    let w = maxW,
      h = w / ratio;
    if (h > maxH) {
      h = maxH;
      w = h * ratio;
    }
    return { w, h, left: (room.w - w) / 2, top: 56 + (maxH - h) / 2 };
  })();

  // The wires of the side shown: from where a suspect was taken, out at 45°, then level to its card.
  useLayoutEffect(() => {
    const b = body.current?.getBoundingClientRect();
    const s = stage.current?.getBoundingClientRect();
    if (!b || !s || !fit) {
      setWires([]);
      return;
    }
    setWires(
      placedOn(side).flatMap((c) => {
        const card = cards.current.get(c.key)?.getBoundingClientRect();
        if (!card || c.pinX == null || c.pinY == null) return [];
        const px = s.left - b.left + fit.left + c.pinX * fit.w;
        const py = s.top - b.top + fit.top + c.pinY * fit.h;
        const lane = card.top - b.top + 90;
        const kneeX = Math.min(px + Math.abs(lane - py), s.right - b.left - 16);
        return [
          {
            key: c.key,
            d: `M ${px} ${py} L ${kneeX} ${lane} L ${card.left - b.left - 10} ${lane}`,
          },
        ];
      }),
    );
    // eslint-disable-next-line react-hooks/exhaustive-deps -- placedOn reads the props this effect depends on
  }, [at, fit?.w, fit?.h, fit?.left, fit?.top, room.w, room.h, shots]);

  // A side coming up: the scan line passes over it, then its marks and wires are drawn.
  useEffect(() => {
    if (still()) return;
    scan.current?.animate(
      [
        { top: '0%', opacity: 0 },
        { top: '8%', opacity: 1, offset: 0.08 },
        { top: '92%', opacity: 1, offset: 0.92 },
        { top: '100%', opacity: 0 },
      ],
      { duration: 700, delay: 150, easing: 'cubic-bezier(.4,0,.2,1)', fill: 'both' },
    );
    body.current?.querySelectorAll<SVGPathElement>('[data-wire]').forEach((p) =>
      p.animate([{ strokeDashoffset: 1600 }, { strokeDashoffset: 0 }], {
        duration: 500,
        delay: 850,
        easing: 'cubic-bezier(.7,0,.3,1)',
        fill: 'both',
      }),
    );
    body.current
      ?.querySelectorAll<HTMLElement>('[data-mark]')
      .forEach((m) =>
        m.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 160, delay: 780, fill: 'both' }),
      );
  }, [at, wires.length]);

  // ↑ ↓ (or ← →) go round the sides.
  useEffect(() => {
    const keys = (e: KeyboardEvent) => {
      const step =
        e.key === 'ArrowDown' || e.key === 'ArrowRight'
          ? 1
          : e.key === 'ArrowUp' || e.key === 'ArrowLeft'
            ? -1
            : 0;
      if (!step || !sides.length) return;
      e.preventDefault();
      setAt(sides[(index + step + sides.length) % sides.length].id);
    };
    window.addEventListener('keydown', keys);
    return () => window.removeEventListener('keydown', keys);
  });

  const suspects = closeUps.filter((c) => c.label === 'LSD').length;
  return (
    <div
      ref={body}
      className="relative flex min-h-0 flex-1 border-t border-white/10"
      onClick={(e) => e.stopPropagation()}
    >
      {/* The four sides, each with its name; the one shown framed in green. */}
      <div
        role="tablist"
        aria-label={t`Vị trí chụp`}
        aria-orientation="vertical"
        className="flex w-[184px] shrink-0 flex-col items-center justify-center gap-3.5 border-r border-white/10 py-4"
      >
        {sides.map(({ id, side: of, name, shot }) => {
          const on = id === at;
          const n = placedOn(of).length;
          return (
            <button
              key={id}
              type="button"
              role="tab"
              aria-selected={on}
              aria-label={n ? t`Mặt ${name}, ${n} chỗ nghi bệnh` : t`Mặt ${name}`}
              onClick={() => setAt(id)}
              className="group relative flex cursor-pointer flex-col gap-1.5 border-0 bg-transparent p-0 text-left focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-white"
            >
              <span
                aria-hidden
                className="absolute -left-2.5 top-2 h-[62px] w-0.5 transition-colors duration-300"
                style={{ background: on ? MINT : 'transparent' }}
              />
              <span
                className="block h-[78px] w-[136px] overflow-hidden rounded-[4px] border transition-transform duration-300 ease-[cubic-bezier(.2,.8,.2,1)]"
                style={{
                  borderColor: on ? MINT : 'rgba(255,255,255,.14)',
                  transform: on ? 'translateX(6px) scale(1.04)' : 'none',
                  boxShadow: on ? '0 14px 24px -14px rgba(0,0,0,.8)' : 'none',
                  filter: on ? 'none' : 'saturate(.75) brightness(.85)',
                }}
              >
                <ShotImage shot={shot} edge={160} dark />
              </span>
              <span className="flex w-[136px] items-center justify-between">
                <span
                  className={`text-xs tracking-[.3px] ${on ? 'font-bold text-white' : 'font-semibold text-white/65'}`}
                >
                  {name}
                </span>
                {n > 0 && (
                  <span
                    className="inline-flex items-center gap-1 text-[11px] font-bold"
                    style={{ color: RED }}
                  >
                    <svg
                      width="11"
                      height="11"
                      viewBox="0 0 24 24"
                      fill="none"
                      stroke="currentColor"
                      strokeWidth="2.4"
                      aria-hidden
                    >
                      <rect x="4" y="4" width="16" height="16" />
                      <path d="M12 8v8M8 12h8" />
                    </svg>
                    {n}
                  </span>
                )}
              </span>
            </button>
          );
        })}
      </div>

      {/* The stage: a perspective floor, the side picked whole, the scan line, the marks of its suspects. */}
      <div
        ref={stage}
        className="relative min-w-0 flex-1 overflow-hidden"
        style={{
          background:
            'radial-gradient(ellipse 70% 60% at 50% 38%, rgba(255,255,255,.07), transparent 70%)',
        }}
      >
        <div
          aria-hidden
          className="absolute -left-[40%] -right-[40%] -bottom-8 h-[300px]"
          style={{
            backgroundImage:
              'linear-gradient(rgba(60,207,145,.12) 1px, transparent 1px), linear-gradient(90deg, rgba(60,207,145,.12) 1px, transparent 1px)',
            backgroundSize: '44px 44px',
            transform: 'perspective(420px) rotateX(64deg)',
            transformOrigin: '50% 100%',
            maskImage: 'linear-gradient(to top, #000 10%, transparent 92%)',
            WebkitMaskImage: 'linear-gradient(to top, #000 10%, transparent 92%)',
          }}
        />
        {shown && (
          <div className="absolute left-6 top-4 flex items-baseline gap-2.5">
            <span className="text-xs font-bold tracking-[1.6px]" style={{ color: MINT }}>
              {shown.kicker}
            </span>
            <span className="text-xs tracking-[.6px] text-white/55 tabular-nums">
              {index + 1} / {sides.length}
            </span>
          </div>
        )}
        {shown && (
          <StagePhoto key={shown.id} shot={shown.shot} fit={fit} onRatio={setRatio} scan={scan} />
        )}
        {fit &&
          placedOn(side).map((c) => {
            const x = fit.left + (c.pinX ?? 0) * fit.w,
              y = fit.top + (c.pinY ?? 0) * fit.h;
            const no = closeUps.indexOf(c) + 1;
            return (
              <span
                key={c.key}
                data-mark
                className="pointer-events-none absolute"
                style={{ left: x, top: y }}
              >
                <span
                  className="absolute -left-3 -top-3 h-6 w-6 animate-ping border-[1.5px] motion-reduce:animate-none"
                  style={{ borderColor: RED }}
                />
                <svg
                  width="34"
                  height="34"
                  viewBox="-17 -17 34 34"
                  className="absolute -left-[17px] -top-[17px]"
                  aria-hidden
                >
                  <rect
                    x="-7"
                    y="-7"
                    width="14"
                    height="14"
                    fill="none"
                    stroke="#fff"
                    strokeWidth="3"
                  />
                  <rect
                    x="-7"
                    y="-7"
                    width="14"
                    height="14"
                    fill="rgba(248,113,113,.28)"
                    stroke={RED}
                    strokeWidth="1.5"
                  />
                  <path d="M0 -15 V-8 M0 8 V15 M-15 0 H-8 M8 0 H15" stroke="#fff" strokeWidth="3" />
                  <path
                    d="M0 -15 V-8 M0 8 V15 M-15 0 H-8 M8 0 H15"
                    stroke={RED}
                    strokeWidth="1.5"
                  />
                </svg>
                <span
                  className="absolute left-2.5 -top-[26px] flex h-[18px] min-w-[18px] items-center justify-center px-1 text-[11px] font-bold text-white"
                  style={{ background: RED }}
                >
                  {no}
                </span>
              </span>
            );
          })}
      </div>

      {/* The AI close-ups: what the AI read, how sure, and where it was taken when it suspects LSD. */}
      <div className="flex w-[340px] shrink-0 flex-col gap-4 overflow-y-auto border-l border-white/10 px-5 py-4 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
        <div className="flex items-baseline justify-between">
          <span className="text-xs font-bold tracking-[1.6px] text-white">{t`ẢNH AI CẬN DA`}</span>
          <span className="text-xs text-white/55">
            {suspects ? t`${suspects} nghi bệnh` : t`Đều khoẻ`}
          </span>
        </div>
        {closeUps.map((c, i) => {
          const bad = c.label === 'LSD';
          const pct = Math.round(c.confidence);
          const no = i + 1;
          const where = bad && c.side ? nameOf(c.side) : null;
          const px = (c.pinX ?? 0).toFixed(2);
          const py = (c.pinY ?? 0).toFixed(2);
          return (
            <button
              key={c.key}
              type="button"
              ref={(el) => {
                if (el) cards.current.set(c.key, el);
                else cards.current.delete(c.key);
              }}
              disabled={!where}
              onClick={() => c.side && setAt(c.side)}
              aria-label={
                bad
                  ? t`Ảnh AI ${no}: nghi viêm da nổi cục ${pct}%`
                  : t`Ảnh AI ${no}: không thấy nốt ${pct}%`
              }
              className="flex cursor-pointer flex-col gap-2.5 border-0 bg-transparent p-0 text-left disabled:cursor-default focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-white"
            >
              <span
                className="relative block h-[180px] w-[300px] overflow-hidden rounded-md border"
                style={{ borderColor: bad ? RED : 'rgba(60,207,145,.6)' }}
              >
                <ShotImage shot={c} edge={480} dark />
                <span
                  className="absolute left-2 top-2 flex h-[22px] min-w-[22px] items-center justify-center px-1.5 text-xs font-bold text-white"
                  style={{ background: bad ? RED : '#0a7a52' }}
                >
                  {no}
                </span>
              </span>
              <span className="flex items-center justify-between">
                <span className="text-[15px] font-bold" style={{ color: bad ? RED : MINT }}>
                  {bad ? t`Nghi viêm da nổi cục` : t`Không thấy nốt`}
                </span>
                <span className="text-[13px] font-semibold text-white tabular-nums">{pct}%</span>
              </span>
              <span className="block h-1 overflow-hidden rounded-sm bg-white/12">
                <span
                  className="block h-full"
                  style={{ width: `${pct}%`, background: bad ? RED : MINT }}
                />
              </span>
              <span className="text-xs text-white/60 tabular-nums">
                {!bad
                  ? t`Tín hiệu khoẻ`
                  : where
                    ? t`Mặt ${where} · X ${px} · Y ${py}`
                    : t`Chưa có vị trí`}
              </span>
            </button>
          );
        })}
      </div>

      {/* The wires, over everything, from each mark to its card. */}
      <svg
        aria-hidden
        className="pointer-events-none absolute inset-0 h-full w-full overflow-visible"
      >
        {wires.map((w) => (
          <path
            key={`${at}-${w.key}`}
            data-wire
            d={w.d}
            fill="none"
            stroke={RED}
            strokeWidth={1.5}
            strokeLinejoin="miter"
            strokeDasharray={1600}
          />
        ))}
      </svg>
    </div>
  );
};

/** The side photo, whole, framed thin with corner marks; the 480 thumbnail at once, the whole photo once read. */
const StagePhoto: React.FC<{
  shot: PileShot;
  fit: { w: number; h: number; left: number; top: number } | null;
  onRatio: (r: number) => void;
  scan: React.RefObject<HTMLDivElement | null>;
}> = ({ shot, fit, onRatio, scan }) => {
  const quick = useShotUrl(shot, 480);
  const whole = useShotUrl(shot, undefined);
  const url = whole.url ?? quick.url;
  const frame = fit ?? { w: 0, h: 0, left: 0, top: 0 };
  const T = 26;
  return (
    <>
      {url && (
        <img
          src={url}
          alt=""
          aria-hidden
          className="hidden"
          onLoad={(e) => {
            const img = e.currentTarget;
            if (img.naturalWidth && img.naturalHeight)
              onRatio(img.naturalWidth / img.naturalHeight);
          }}
        />
      )}
      {fit && (
        <>
          <div
            className="absolute overflow-hidden rounded-[4px] border bg-black"
            style={{
              left: frame.left,
              top: frame.top,
              width: frame.w,
              height: frame.h,
              borderColor: 'rgba(60,207,145,.75)',
              boxShadow: '0 2px 4px rgba(0,0,0,.3), 0 34px 60px -30px rgba(0,0,0,.9)',
            }}
          >
            {url && (
              <img src={url} alt="" draggable={false} className="h-full w-full object-fill" />
            )}
            <div
              ref={scan}
              aria-hidden
              className="absolute left-0 right-0 h-0.5 opacity-0"
              style={{ background: MINT, boxShadow: `0 0 14px 3px ${MINT}88` }}
            />
          </div>
          <svg
            aria-hidden
            className="pointer-events-none absolute overflow-visible"
            style={{ left: frame.left - 10, top: frame.top - 10 }}
            width={frame.w + 20}
            height={frame.h + 20}
          >
            <path
              d={`M 1 ${1 + T} V 1 H ${1 + T} M ${frame.w + 19 - T} 1 H ${frame.w + 19} V ${1 + T} M ${frame.w + 19} ${frame.h + 19 - T} V ${frame.h + 19} H ${frame.w + 19 - T} M ${1 + T} ${frame.h + 19} H 1 V ${frame.h + 19 - T}`}
              fill="none"
              stroke={MINT}
              strokeWidth={1.5}
            />
          </svg>
        </>
      )}
    </>
  );
};
