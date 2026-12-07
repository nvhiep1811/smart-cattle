import { useLingui } from '@lingui/react/macro';
import { Minus, Plus } from 'lucide-react';
import React, { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import type { NetworkFarm } from '@/api/admin/activity';
import { Tooltip } from '@/components/ui/Tooltip';
import { WHOLE, type MapPerson, type MapView, type VnMap } from './networkModel';

const MIN_K = 1;
const MAX_K = 14;
/** At this zoom and closer, farms show as bubbles with their people; further out, provinces gather into pins. */
const DETAIL_K = 4;
/** A province with more farms than this stays one numbered pin even close up; its farms are listed in the panel. */
export const RING_MAX = 8;
/** Room kept free under the map for the replay bar. */
const BOTTOM = 80;
const clampK = (k: number) => Math.min(MAX_K, Math.max(MIN_K, k));
const initials = (name: string) =>
  name
    .split(/\s+/)
    .filter(Boolean)
    .slice(-2)
    .map((w) => w[0])
    .join('')
    .toUpperCase();

type Pin = {
  key: string;
  x: number;
  y: number;
  count: number;
  provinces: string[];
};

type Bubble = { farm: NetworkFarm; x: number; y: number };

/**
 * The farm map: Vietnam's 34 provinces shaded by how many farms each has, zoomed with the wheel, a pinch, a double
 * click or the +/− buttons and dragged to pan. Far out, nearby provinces gather into one numbered pin; close up every
 * farm is a bubble with its owner in the middle and its people around, farms of one province spread on a ring. A
 * province with too many farms to spread stays a numbered pin and lists them in the panel. The chosen person's farms
 * are ringed in amber and joined by arcs. Counts come from the network summary; the farms (with their people) only for
 * the provinces in view close up, which the map reports through onVisible so the board loads just those.
 */
export const FarmMap: React.FC<{
  map: VnMap;
  /** Farms per province code (the summary). */
  counts: Map<string, number>;
  /** Farms loaded for the provinces in view (close up only). */
  farms: NetworkFarm[];
  onVisible: (codes: string[]) => void;
  view: MapView;
  onView: (view: MapView) => void;
  selectedFarm?: string;
  person?: MapPerson;
  province?: string;
  onFarm: (id: string) => void;
  onPerson: (id: string) => void;
  onProvince: (code: string) => void;
  overlay?: React.ReactNode;
}> = ({
  map,
  counts,
  farms,
  onVisible,
  view,
  onView,
  selectedFarm,
  person,
  province,
  onFarm,
  onPerson,
  onProvince,
  overlay,
}) => {
  const { t } = useLingui();
  const box = useRef<HTMLDivElement>(null);
  const [size, setSize] = useState({ w: 0, h: 0 });
  const [hover, setHover] = useState<string | null>(null);
  const [still, setStill] = useState(false);
  const calm = useMemo(
    () => window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false,
    [],
  );
  const viewRef = useRef(view);
  useLayoutEffect(() => {
    viewRef.current = view;
  });

  useLayoutEffect(() => {
    const el = box.current;
    if (!el) return;
    const measure = () => setSize({ w: el.clientWidth, h: el.clientHeight });
    measure();
    const ro = new ResizeObserver(measure);
    ro.observe(el);
    return () => ro.disconnect();
  }, []);

  // The replay bar sits along the bottom: the map is fitted and centred in the space above it.
  const usableH = Math.max(1, size.h - BOTTOM);
  const midY = usableH / 2;
  const s0 = size.w && size.h ? Math.min(size.w / map.width, usableH / map.height) * 0.96 : 1;
  const sx = (x: number) => (x - view.cx) * view.k * s0 + size.w / 2;
  const sy = (y: number) => (y - view.cy) * view.k * s0 + midY;

  // Wheel and trackpad pinch zoom about the pointer; a passive listener could not stop the page from scrolling.
  useEffect(() => {
    const el = box.current;
    if (!el) return;
    let timer = 0;
    const onWheel = (e: WheelEvent) => {
      e.preventDefault();
      const v = viewRef.current;
      const r = el.getBoundingClientRect();
      const mx = e.clientX - r.left - r.width / 2;
      const my = e.clientY - r.top - (r.height - BOTTOM) / 2;
      const scale = Math.min(r.width / map.width, (r.height - BOTTOM) / map.height) * 0.96;
      const delta = Math.max(-60, Math.min(60, e.ctrlKey ? e.deltaY * 3 : e.deltaY));
      const k = clampK(v.k * Math.exp(-delta * 0.006));
      const wx = v.cx + mx / (v.k * scale);
      const wy = v.cy + my / (v.k * scale);
      setStill(true);
      window.clearTimeout(timer);
      timer = window.setTimeout(() => setStill(false), 180);
      onView(k === 1 ? WHOLE : { cx: wx - mx / (k * scale), cy: wy - my / (k * scale), k });
    };
    el.addEventListener('wheel', onWheel, { passive: false });
    return () => {
      el.removeEventListener('wheel', onWheel);
      window.clearTimeout(timer);
    };
  }, [map.width, map.height, onView]);

  const drag = useRef<{ x: number; y: number; cx: number; cy: number; moved: boolean } | null>(
    null,
  );
  const onPointerDown = (e: React.PointerEvent) => {
    if (e.button !== 0 || (e.target as HTMLElement).closest('button,a,input')) return;
    drag.current = { x: e.clientX, y: e.clientY, cx: view.cx, cy: view.cy, moved: false };
    (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId);
  };
  const onPointerMove = (e: React.PointerEvent) => {
    const d = drag.current;
    if (!d) return;
    const dx = e.clientX - d.x;
    const dy = e.clientY - d.y;
    if (!d.moved && Math.hypot(dx, dy) < 4) return;
    d.moved = true;
    setStill(true);
    onView({
      ...viewRef.current,
      cx: d.cx - dx / (viewRef.current.k * s0),
      cy: d.cy - dy / (viewRef.current.k * s0),
    });
  };
  const onPointerUp = () => {
    drag.current = null;
    setStill(false);
  };
  const zoomBy = (f: number) => {
    const k = clampK(view.k * f);
    onView(k === 1 ? WHOLE : { ...view, k });
  };

  const centroid = useMemo(() => new Map(map.provinces.map((p) => [p.code, p])), [map.provinces]);
  const loaded = useMemo(() => {
    const out = new Map<string, NetworkFarm[]>();
    for (const f of farms) {
      if (!f.provinceCode || !centroid.has(f.provinceCode)) continue;
      out.set(f.provinceCode, [...(out.get(f.provinceCode) ?? []), f]);
    }
    return out;
  }, [farms, centroid]);
  const placed = useMemo(
    () => [...counts].filter(([code, n]) => n > 0 && centroid.has(code)),
    [counts, centroid],
  );

  // The base map only changes with the farm counts, never while panning: memoised so a drag only moves one box.
  const shade = useMemo(() => {
    const max = Math.max(1, ...placed.map(([, n]) => n));
    return (code: string) => {
      const n = counts.get(code) ?? 0;
      if (!n) return 'var(--color-surface)';
      return `color-mix(in srgb, var(--color-brand) ${Math.round(16 + (n / max) * 44)}%, var(--color-surface))`;
    };
  }, [placed, counts]);
  const base = useMemo(
    () => (
      <>
        <path
          d={map.neighbours}
          fill="var(--color-surface-sunken)"
          stroke="var(--color-line-strong)"
          strokeWidth={0.8}
          vectorEffect="non-scaling-stroke"
        />
        <path
          d={map.nation}
          fill="none"
          stroke="var(--color-brand)"
          strokeOpacity={0.18}
          strokeWidth={8}
          strokeLinejoin="round"
          vectorEffect="non-scaling-stroke"
        />
        {map.provinces.map((p) => (
          <path
            key={p.code}
            d={p.d}
            fill={shade(p.code)}
            stroke="color-mix(in srgb, var(--color-brand) 35%, var(--color-line))"
            strokeWidth={0.8}
            strokeLinejoin="round"
            vectorEffect="non-scaling-stroke"
            onMouseEnter={() => setHover(p.code)}
            onMouseLeave={() => setHover((h) => (h === p.code ? null : h))}
          />
        ))}
        <path
          d={map.nation}
          fill="none"
          stroke="var(--color-brand)"
          strokeWidth={1.3}
          strokeLinejoin="round"
          vectorEffect="non-scaling-stroke"
        />
        {[...map.islands.hoangSa.points, ...map.islands.truongSa.points].map(([x, y], i) => (
          <circle key={i} cx={x} cy={y} r={2.4} fill="var(--color-brand)" />
        ))}
      </>
    ),
    [map, shade],
  );

  const detail = view.k >= DETAIL_K;

  // Close up, tell the board which provinces in (or near) the window have few enough farms to draw, so it loads them.
  const visibleKey = useMemo(() => {
    if (!detail || !size.w) return '';
    return placed
      .filter(([code, n]) => {
        if (n > RING_MAX) return false;
        const c = centroid.get(code)!;
        const x = sx(c.x);
        const y = sy(c.y);
        return x > -200 && x < size.w + 200 && y > -200 && y < size.h + 200;
      })
      .map(([code]) => code)
      .sort()
      .join(',');
    // sx/sy depend on view and size, listed here.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [detail, placed, centroid, view.cx, view.cy, view.k, size.w, size.h, s0, midY]);
  useEffect(() => {
    const timer = window.setTimeout(() => onVisible(visibleKey ? visibleKey.split(',') : []), 200);
    return () => window.clearTimeout(timer);
  }, [visibleKey, onVisible]);

  const { pins, bubbles } = useMemo(() => {
    const pins: Pin[] = [];
    const bubbles: Bubble[] = [];
    if (!size.w) return { pins, bubbles };
    for (const [code, n] of placed) {
      const c = centroid.get(code)!;
      const x = sx(c.x);
      const y = sy(c.y);
      const list = loaded.get(code);
      if (detail && n <= RING_MAX && list?.length) {
        const r = list.length === 1 ? 0 : 60 + list.length * 9;
        list.forEach((farm, i) => {
          const a = -Math.PI / 2 + (i / list.length) * Math.PI * 2;
          bubbles.push({ farm, x: x + Math.cos(a) * r, y: y + Math.sin(a) * r });
        });
        continue;
      }
      // Far out, gather provinces whose pins would touch; close up a pin stays alone (crowded or still loading).
      const near = detail ? undefined : pins.find((p) => Math.hypot(p.x - x, p.y - y) < 58);
      if (near) {
        near.x = (near.x * near.count + x * n) / (near.count + n);
        near.y = (near.y * near.count + y * n) / (near.count + n);
        near.count += n;
        near.provinces.push(code);
      } else pins.push({ key: code, x, y, count: n, provinces: [code] });
    }
    return { pins, bubbles };
    // sx/sy depend on view and size, listed here.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [placed, loaded, centroid, detail, view.cx, view.cy, view.k, size.w, size.h, s0, midY]);

  const mine = useMemo(() => new Set(person?.places.map((p) => p.farmId) ?? []), [person]);
  const mineProvinces = useMemo(
    () => new Set(person?.places.map((p) => p.provinceCode).filter(Boolean) ?? []),
    [person],
  );
  const arcs = useMemo(() => {
    if (!person || person.places.length < 2) return '';
    const points: [number, number][] = [];
    for (const place of person.places) {
      const b = bubbles.find((x) => x.farm.id === place.farmId);
      const pin = b ? undefined : pins.find((x) => x.provinces.includes(place.provinceCode ?? ''));
      const p: [number, number] | null = b ? [b.x, b.y] : pin ? [pin.x, pin.y] : null;
      if (p && !points.some((q) => Math.hypot(q[0] - p[0], q[1] - p[1]) < 2)) points.push(p);
    }
    let d = '';
    for (let i = 1; i < points.length; i++) {
      const [x1, y1] = points[i - 1];
      const [x2, y2] = points[i];
      const len = Math.hypot(x2 - x1, y2 - y1) || 1;
      let nx = -(y2 - y1) / len;
      let ny = (x2 - x1) / len;
      if (nx < 0) {
        nx = -nx;
        ny = -ny;
      }
      const bend = Math.min(160, len * 0.3);
      d += `M${x1} ${y1}Q${(x1 + x2) / 2 + nx * bend} ${(y1 + y2) / 2 + ny * bend} ${x2} ${y2}`;
    }
    return d;
  }, [person, bubbles, pins]);

  const openPin = (pin: Pin) => {
    const pts = pin.provinces.map((c) => centroid.get(c)!);
    const xs = pts.map((p) => p.x);
    const ys = pts.map((p) => p.y);
    const w = Math.max(...xs) - Math.min(...xs);
    const h = Math.max(...ys) - Math.min(...ys);
    const cx = (Math.max(...xs) + Math.min(...xs)) / 2;
    const cy = (Math.max(...ys) + Math.min(...ys)) / 2;
    if (pin.provinces.length === 1 && (detail || pin.count > RING_MAX)) {
      onProvince(pin.provinces[0]);
      if (!detail) onView({ cx, cy, k: DETAIL_K });
      return;
    }
    const fit = Math.min(
      (size.w * 0.5) / Math.max(w * s0, 1),
      (size.h * 0.5) / Math.max(h * s0, 1),
    );
    onView({ cx, cy, k: clampK(Math.max(DETAIL_K, Math.min(fit, 7))) });
  };

  const glide = still
    ? ''
    : 'transition-[left,top,width,height] duration-500 ease-out motion-reduce:transition-none';
  const hoverName = hover ? centroid.get(hover)?.name : null;
  const hoverCount = hover ? (counts.get(hover) ?? 0) : 0;
  const isl = (key: 'hoangSa' | 'truongSa') => map.islands[key].label;

  return (
    <div
      ref={box}
      onPointerDown={onPointerDown}
      onPointerMove={onPointerMove}
      onPointerUp={onPointerUp}
      onPointerCancel={onPointerUp}
      onDoubleClick={(e) => {
        if ((e.target as HTMLElement).closest('button,a,input')) return;
        const r = e.currentTarget.getBoundingClientRect();
        const mx = e.clientX - r.left - r.width / 2;
        const my = e.clientY - r.top - (r.height - BOTTOM) / 2;
        const k = clampK(view.k * 1.8);
        const wx = view.cx + mx / (view.k * s0);
        const wy = view.cy + my / (view.k * s0);
        onView({ cx: wx - mx / (k * s0), cy: wy - my / (k * s0), k });
      }}
      className="relative h-full w-full cursor-grab touch-none select-none overflow-hidden overscroll-contain bg-[#e7f0f1] active:cursor-grabbing dark:bg-[#0b1513]"
    >
      {size.w > 0 && (
        <svg
          aria-hidden
          viewBox={`0 0 ${map.width} ${map.height}`}
          preserveAspectRatio="none"
          className={`absolute max-w-none ${glide}`}
          style={{
            left: size.w / 2 - view.cx * view.k * s0,
            top: midY - view.cy * view.k * s0,
            width: map.width * view.k * s0,
            height: map.height * view.k * s0,
          }}
        >
          {base}
          {province && centroid.get(province) && (
            <path
              d={centroid.get(province)!.d}
              fill="none"
              stroke="var(--color-ink)"
              strokeWidth={2}
              vectorEffect="non-scaling-stroke"
            />
          )}
        </svg>
      )}

      {size.w > 0 &&
        (['hoangSa', 'truongSa'] as const).map((key) => (
          <span
            key={key}
            className={`pointer-events-none absolute -translate-x-1/2 whitespace-nowrap text-[11.5px] font-semibold text-ink-muted ${glide}`}
            style={{ left: sx(isl(key)[0]), top: sy(isl(key)[1]) + 22 * Math.min(view.k, 3) }}
          >
            {key === 'hoangSa' ? t`Quần đảo Hoàng Sa` : t`Quần đảo Trường Sa`}
          </span>
        ))}

      <svg
        aria-hidden
        className="pointer-events-none absolute inset-0 h-full w-full overflow-visible"
      >
        {arcs && (
          <>
            <path
              d={arcs}
              fill="none"
              stroke="var(--color-surface)"
              strokeWidth={7}
              strokeLinecap="round"
            />
            <path
              d={arcs}
              fill="none"
              stroke="#c2410c"
              strokeWidth={2.5}
              strokeLinecap="round"
              strokeDasharray="3 8"
            >
              {!calm && (
                <animate
                  attributeName="stroke-dashoffset"
                  from="0"
                  to="-22"
                  dur="1s"
                  repeatCount="indefinite"
                />
              )}
            </path>
          </>
        )}
      </svg>

      {pins.map((pin) => {
        const n = pin.count;
        const d = Math.min(64, 38 + Math.sqrt(n) * 6);
        const here = pin.provinces.some((c) => mineProvinces.has(c));
        const provinceCount = pin.provinces.length;
        const one =
          provinceCount === 1 ? centroid.get(pin.provinces[0])!.name : t`${provinceCount} tỉnh`;
        return (
          <button
            key={pin.key}
            type="button"
            onClick={() => openPin(pin)}
            aria-label={t`${one}: ${n} trại`}
            className={`absolute flex -translate-x-1/2 -translate-y-1/2 cursor-pointer flex-col items-center border-0 bg-transparent p-0 focus-visible:outline-none ${glide}`}
            style={{ left: pin.x, top: pin.y }}
          >
            <span
              className={`flex items-center justify-center rounded-full text-[16px] font-extrabold tabular-nums text-white shadow-[0_0_0_4px_var(--color-surface),0_10px_22px_-8px_rgba(0,60,40,.6)] transition-transform hover:scale-110 ${here ? 'bg-[#c2410c]' : 'bg-brand'} ${pin.provinces.includes(province ?? '') ? 'outline-3 outline-offset-4 outline-ink' : ''}`}
              style={{ width: d, height: d }}
            >
              {n}
            </span>
            <span className="mt-1.5 whitespace-nowrap text-[12px] font-bold text-ink [text-shadow:0_0_3px_var(--color-surface),0_0_6px_var(--color-surface)]">
              {one}
            </span>
          </button>
        );
      })}

      {bubbles.map(({ farm, x, y }) => {
        const owner = farm.members.find((m) => m.role === 'FARM_OWNER');
        const crew = farm.members.filter((m) => m !== owner);
        const ownerName = owner?.name ?? '';
        const headcount = farm.members.length;
        const shown = crew.slice(0, 7);
        const ring =
          farm.id === selectedFarm
            ? 'shadow-[0_0_0_3px_var(--color-ink),0_18px_34px_-14px_rgba(15,23,42,.45)]'
            : mine.has(farm.id)
              ? 'shadow-[0_0_0_3px_#c2410c,0_14px_30px_-14px_rgba(194,65,12,.5)]'
              : 'shadow-[0_0_0_1.5px_var(--color-brand),0_14px_30px_-18px_rgba(0,60,40,.55)]';
        const face = (id: string, owner: boolean, enabled: boolean) =>
          id === person?.id
            ? 'bg-[#c2410c] text-white'
            : !enabled
              ? 'bg-[color-mix(in_srgb,var(--color-danger)_16%,var(--color-surface))] text-danger'
              : owner
                ? 'bg-brand text-on-brand'
                : 'bg-brand-soft text-brand-ink';
        return (
          <div
            key={farm.id}
            className={`absolute h-[132px] w-[150px] -translate-x-1/2 -translate-y-[50px] ${glide}`}
            style={{ left: x, top: y }}
          >
            <button
              type="button"
              aria-label={farm.name}
              onClick={() => onFarm(farm.id)}
              className={`absolute left-[29px] top-[4px] h-[92px] w-[92px] cursor-pointer rounded-full border-0 bg-surface/95 ${ring}`}
            />
            {owner && (
              <button
                type="button"
                onClick={() => onPerson(owner.userId)}
                aria-label={t`${ownerName}, chủ trại`}
                className={`absolute left-[56px] top-[31px] flex h-[38px] w-[38px] cursor-pointer items-center justify-center rounded-full border-0 text-[12.5px] font-bold shadow-[0_0_0_2px_var(--color-surface)] transition-transform hover:scale-110 ${face(owner.userId, true, owner.enabled)}`}
              >
                {initials(owner.name)}
              </button>
            )}
            {shown.map((m, i) => {
              const a = -Math.PI / 2 + (i / Math.max(shown.length, 1)) * Math.PI * 2;
              const name = m.name;
              return (
                <button
                  key={m.userId}
                  type="button"
                  onClick={() => onPerson(m.userId)}
                  aria-label={t`${name}, nhân viên`}
                  className={`absolute flex h-[26px] w-[26px] cursor-pointer items-center justify-center rounded-full border-0 text-[10px] font-bold shadow-[0_0_0_2px_var(--color-surface)] transition-transform hover:scale-115 ${face(m.userId, false, m.enabled)}`}
                  style={{ left: 75 + Math.cos(a) * 34 - 13, top: 50 + Math.sin(a) * 34 - 13 }}
                >
                  {initials(m.name)}
                </button>
              );
            })}
            {crew.length > shown.length && (
              <span className="absolute left-[106px] top-[80px] rounded-full bg-ink px-1.5 text-[10px] font-bold leading-[18px] text-surface">
                +{crew.length - shown.length}
              </span>
            )}
            <button
              type="button"
              onClick={() => onFarm(farm.id)}
              className="absolute inset-x-[-16px] top-[100px] flex cursor-pointer flex-col items-center border-0 bg-transparent p-0 [text-shadow:0_0_3px_var(--color-surface),0_0_6px_var(--color-surface)]"
            >
              <span className="max-w-full truncate text-[13px] font-bold text-ink">
                {farm.name}
              </span>
              <span className="text-[11.5px] text-ink-muted">{t`${headcount} người`}</span>
            </button>
          </div>
        );
      })}

      {hoverName && !still && (
        <div className="pointer-events-none absolute right-16 top-4 rounded-lg bg-ink/90 px-3 py-1.5 text-[12.5px] font-semibold text-surface">
          {hoverName} · {t`${hoverCount} trại`}
        </div>
      )}

      <div className="absolute right-4 top-4 flex flex-col overflow-hidden rounded-xl bg-surface shadow-[0_0_0_1px_var(--color-line),0_10px_26px_-18px_rgba(15,23,42,.4)]">
        <Tooltip label={t`Phóng to`} align="end">
          <button
            type="button"
            aria-label={t`Phóng to`}
            onClick={() => zoomBy(1.6)}
            className="flex h-10 w-10 cursor-pointer items-center justify-center border-0 border-b border-line bg-surface text-ink hover:bg-surface-sunken"
          >
            <Plus className="h-4 w-4" aria-hidden />
          </button>
        </Tooltip>
        <Tooltip label={t`Thu nhỏ`} align="end">
          <button
            type="button"
            aria-label={t`Thu nhỏ`}
            onClick={() => zoomBy(1 / 1.6)}
            className="flex h-10 w-10 cursor-pointer items-center justify-center border-0 bg-surface text-ink hover:bg-surface-sunken"
          >
            <Minus className="h-4 w-4" aria-hidden />
          </button>
        </Tooltip>
      </div>
      {overlay}
    </div>
  );
};
