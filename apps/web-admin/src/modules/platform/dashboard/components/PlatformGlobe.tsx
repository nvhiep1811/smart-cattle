import React, { useEffect, useImperativeHandle, useRef } from 'react';
import type { GlobeInstance } from 'globe.gl';

// Design: "SmartCattle Super Admin" · D1 Tổng quan — the whole board is space: a night Earth (globe.gl, three.js)
// under a star sky fills it, and every block floats over it. The globe sits centred in the open slot the page leaves,
// still until dragged (two axes, scroll to zoom); picking a country flies to it. Launched countries glow green,
// planned ones amber; the picked one rises with a ring and its one label.

export interface GlobeCountry {
  /** ISO 3166-1 alpha-2 */
  iso: string;
  name: string;
  live: boolean;
  /** Under the name on the picked country's label: "1.084 trại", "Q2/2027". */
  tag: string;
}

export interface GlobeHandle {
  zoom: (factor: number) => void;
  /** Back to the overview, centred on the first country. */
  home: () => void;
}

interface Feature {
  properties: { iso: string; name: string };
  geometry: { type: 'Polygon' | 'MultiPolygon'; coordinates: number[][][] | number[][][][] };
}

const BASE = '/globe/';
const LIVE = '#86efac';
const PLANNED = '#fcd34d';
const FOV_HALF = (25 * Math.PI) / 180;

/** The middle of a country's largest ring, close enough to fly to. */
const centreOf = (f: Feature) => {
  const rings =
    f.geometry.type === 'Polygon'
      ? [(f.geometry.coordinates as number[][][])[0]]
      : (f.geometry.coordinates as number[][][][]).map((p) => p[0]);
  const ring = rings.reduce((a, b) => (b.length > a.length ? b : a));
  const lngs = ring.map((p) => p[0]);
  const lats = ring.map((p) => p[1]);
  return {
    lat: (Math.min(...lats) + Math.max(...lats)) / 2,
    lng: (Math.min(...lngs) + Math.max(...lngs)) / 2,
  };
};

const reducedMotion = () =>
  window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false;

export const PlatformGlobe = React.forwardRef<
  GlobeHandle,
  {
    countries: GlobeCountry[];
    selected: string | undefined;
    onPick: (iso: string) => void;
    /** The open part of the board the globe is centred in and sized to. */
    slot: React.RefObject<HTMLElement | null>;
    label: string;
  }
>(({ countries, selected, onPick, slot, label }, ref) => {
  const host = useRef<HTMLDivElement>(null);
  const world = useRef<GlobeInstance | null>(null);
  const centres = useRef(new Map<string, { lat: number; lng: number }>());
  const base = useRef(2.6);
  // Callbacks read the latest props without rebuilding the globe.
  const latest = useRef({ countries, selected, onPick });
  latest.current = { countries, selected, onPick };

  const fly = (iso: string | undefined, altitude: number) => {
    const at = iso ? centres.current.get(iso) : undefined;
    if (world.current && at)
      world.current.pointOfView({ ...at, altitude }, reducedMotion() ? 0 : 1200);
  };

  useImperativeHandle(ref, () => ({
    zoom: (factor) => {
      const w = world.current;
      if (!w) return;
      const p = w.pointOfView();
      const altitude = Math.max(0.35, Math.min(base.current * 1.8, p.altitude * factor));
      w.pointOfView({ lat: p.lat, lng: p.lng, altitude }, reducedMotion() ? 0 : 450);
    },
    home: () => fly(latest.current.countries[0]?.iso, base.current),
  }));

  // Build the globe once; globe.gl (three.js, ~2 MB) is fetched only when this board opens.
  useEffect(() => {
    let dead = false;
    let observer: ResizeObserver | undefined;
    const el = host.current;
    if (!el) return;
    void (async () => {
      const [{ default: Globe }, geo] = await Promise.all([
        import('globe.gl'),
        fetch(`${BASE}countries.json`).then((r) => r.json() as Promise<{ features: Feature[] }>),
      ]);
      if (dead || !host.current) return;
      geo.features.forEach((f) => centres.current.set(f.properties.iso, centreOf(f)));
      const w = new Globe(el)
        .backgroundColor('#02060a')
        .backgroundImageUrl(`${BASE}night-sky.jpg`)
        .globeImageUrl(`${BASE}earth-night.jpg`)
        .bumpImageUrl(`${BASE}earth-topology.png`)
        .showAtmosphere(true)
        .atmosphereColor('#34d399')
        .atmosphereAltitude(0.18)
        .polygonsData(geo.features)
        .polygonsTransitionDuration(400)
        .onPolygonClick((f) => {
          const iso = (f as Feature).properties.iso;
          if (latest.current.countries.some((c) => c.iso === iso)) latest.current.onPick(iso);
        })
        .ringLat('lat')
        .ringLng('lng')
        .ringMaxRadius(6)
        .ringPropagationSpeed(2.5)
        .ringRepeatPeriod(1100)
        .htmlLat('lat')
        .htmlLng('lng')
        .htmlAltitude(0.04)
        .htmlElement((d) => {
          const c = d as GlobeCountry;
          const tag = document.createElement('div');
          tag.textContent = `${c.name} · ${c.tag}`;
          tag.style.cssText = `transform:translate(-50%,-150%);padding:4px 10px;border-radius:999px;background:rgba(2,6,10,.82);color:#fff;font:700 12px -apple-system,BlinkMacSystemFont,sans-serif;white-space:nowrap;pointer-events:none;box-shadow:inset 0 0 0 1px ${c.live ? 'rgba(74,222,128,.55)' : 'rgba(251,191,36,.55)'}`;
          return tag;
        });
      const controls = w.controls() as {
        autoRotate: boolean;
        enableDamping: boolean;
        dampingFactor: number;
        rotateSpeed: number;
        zoomSpeed: number;
      };
      controls.autoRotate = false;
      controls.enableDamping = true;
      controls.dampingFactor = 0.08;
      controls.rotateSpeed = 0.6;
      controls.zoomSpeed = 0.8;
      world.current = w;

      // Centre the globe in the open slot and size it to fit: on-screen radius for altitude a is
      // (H/2)·tan(asin(1/(1+a)))/tan(fov/2), fov = 50°.
      const fit = () => {
        const box = host.current?.getBoundingClientRect();
        const open = slot.current?.getBoundingClientRect();
        if (!box || !open || !box.width) return;
        w.width(box.width).height(box.height);
        w.globeOffset([
          open.left + open.width / 2 - (box.left + box.width / 2),
          open.top + open.height / 2 - (box.top + box.height / 2),
        ]);
        const want = Math.min(open.width - 40, open.height) / 2;
        const angle = Math.atan((want * Math.tan(FOV_HALF)) / (box.height / 2));
        base.current = Math.max(1.2, 1 / Math.sin(angle) - 1);
      };
      fit();
      const first = latest.current.countries[0]?.iso;
      w.pointOfView(
        { ...(centres.current.get(first ?? '') ?? { lat: 12, lng: 108 }), altitude: base.current },
        0,
      );
      paint();
      observer = new ResizeObserver(fit);
      observer.observe(el);
      if (slot.current) observer.observe(slot.current);
    })();
    return () => {
      dead = true;
      observer?.disconnect();
      (world.current as unknown as { _destructor?: () => void } | null)?._destructor?.();
      world.current = null;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- built once; paint() follows the props below
  }, []);

  // Colours, heights, the ring and the label follow the countries and the pick.
  const paint = () => {
    const w = world.current;
    if (!w) return;
    const { countries: list, selected: pickedIso } = latest.current;
    const byIso = new Map(list.map((c) => [c.iso, c]));
    const picked = pickedIso ? byIso.get(pickedIso) : undefined;
    const at = picked ? centres.current.get(picked.iso) : undefined;
    w.polygonCapColor((f) => {
      const c = byIso.get((f as Feature).properties.iso);
      if (!c) return 'rgba(255,255,255,0.015)';
      const on = c === picked;
      return c.live
        ? `rgba(74,222,128,${on ? 0.72 : 0.4})`
        : `rgba(251,191,36,${on ? 0.68 : 0.32})`;
    })
      .polygonSideColor((f) =>
        byIso.has((f as Feature).properties.iso) ? 'rgba(16,80,60,0.35)' : 'rgba(0,0,0,0)',
      )
      .polygonStrokeColor((f) => {
        const c = byIso.get((f as Feature).properties.iso);
        return c ? (c.live ? LIVE : PLANNED) : 'rgba(255,255,255,0.14)';
      })
      .polygonAltitude((f) => {
        const c = byIso.get((f as Feature).properties.iso);
        return c === picked ? 0.03 : c ? 0.012 : 0.003;
      })
      .polygonLabel((f) => {
        const p = (f as Feature).properties;
        const c = byIso.get(p.iso);
        const line = c
          ? `<div style="font-weight:500;color:#9fb8ae;margin-top:2px">${c.tag}</div>`
          : '';
        return `<div style="padding:6px 10px;border-radius:10px;background:rgba(2,6,10,.9);color:#fff;font:600 12px -apple-system,sans-serif;box-shadow:inset 0 0 0 1px rgba(255,255,255,.14)">${c?.name ?? p.name}${line}</div>`;
      })
      .ringsData(picked && at ? [{ ...at, live: picked.live }] : [])
      .ringColor((d: object) => {
        const live = (d as { live: boolean }).live;
        return (t: number) => (live ? `rgba(74,222,128,${1 - t})` : `rgba(251,191,36,${1 - t})`);
      })
      .htmlElementsData(picked && at ? [{ ...picked, ...at }] : []);
  };

  useEffect(() => {
    paint();
    if (selected)
      fly(selected, selected === countries[0]?.iso ? base.current : base.current * 0.75);
  }, [countries, selected]);

  return <div ref={host} role="img" aria-label={label} className="absolute inset-0" />;
});

PlatformGlobe.displayName = 'PlatformGlobe';
