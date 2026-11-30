import { useQuery } from '@tanstack/react-query';

/** Projected map of Vietnam's 34 provinces (public/geo/vn-provinces.json). */
export interface VnMap {
  width: number;
  height: number;
  neighbours: string;
  nation: string;
  provinces: { code: string; name: string; d: string; x: number; y: number }[];
  islands: Record<'hoangSa' | 'truongSa', { label: [number, number]; points: [number, number][] }>;
}

/** Fetched once per session; a static file, so it never goes stale. */
export const useVnMap = () =>
  useQuery({
    queryKey: ['static', 'vn-provinces'],
    queryFn: async (): Promise<VnMap> => {
      const res = await fetch('/geo/vn-provinces.json');
      if (!res.ok) throw new Error(`map ${res.status}`);
      return res.json();
    },
    staleTime: Infinity,
    gcTime: Infinity,
  });

export interface MapView {
  /** Map point (in the 1112×932 projection) shown at the centre, and the zoom (1 = whole country fits). */
  cx: number;
  cy: number;
  k: number;
}

export const WHOLE: MapView = { cx: 556, cy: 466, k: 1 };
export const REGIONS: { key: string; view: MapView }[] = [
  { key: 'all', view: WHOLE },
  { key: 'north', view: { cx: 400, cy: 160, k: 3.2 } },
  { key: 'centre', view: { cx: 500, cy: 440, k: 2.4 } },
  { key: 'south', view: { cx: 460, cy: 760, k: 3.4 } },
];

/** The chosen person as the map needs them: where they work. */
export interface MapPerson {
  id: string;
  places: { farmId: string; provinceCode: string | null }[];
}

/** "2026-03" of an ISO instant, on the Vietnam calendar. */
export const monthOf = (iso: string) =>
  new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Ho_Chi_Minh',
    year: 'numeric',
    month: '2-digit',
  })
    .format(new Date(iso))
    .slice(0, 7);

/** The business date to ask the network "as of" for a replay month: its last day, or nothing for the current month. */
export const asOfMonth = (month: string | null, now = new Date()) => {
  if (!month || month >= monthOf(now.toISOString())) return undefined;
  const [y, m] = month.split('-').map(Number);
  const last = new Date(Date.UTC(y, m, 0)).getUTCDate();
  return `${month}-${String(last).padStart(2, '0')}`;
};
