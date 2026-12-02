import { t } from '@lingui/core/macro';
import type {
  BarnAttention,
  BarnPurpose,
  BarnSlots,
  BarnSummary,
  SlotCattle,
} from '@/api/tenant/barns';
import type { Cattle, ProductionBatch } from '@/api/tenant/herd';

export const PURPOSES: { key: BarnPurpose; label: string }[] = [
  {
    key: 'FATTENING',
    get label() {
      return t`Vỗ béo`;
    },
  },
  {
    key: 'YOUNG_STOCK',
    get label() {
      return t`Bò tơ`;
    },
  },
  {
    key: 'WEANED_CALF',
    get label() {
      return t`Bê cai sữa`;
    },
  },
  {
    key: 'BREEDING',
    get label() {
      return t`Sinh sản`;
    },
  },
  {
    key: 'PRE_SALE',
    get label() {
      return t`Chờ xuất`;
    },
  },
  {
    key: 'ISOLATION',
    get label() {
      return t`Cách ly`;
    },
  },
  {
    key: 'OTHER',
    get label() {
      return t`Khác`;
    },
  },
];

export const purposeLabel = (purpose: BarnPurpose | null | undefined) =>
  PURPOSES.find((p) => p.key === purpose)?.label ?? null;

/** Health tone of an animal: its worst MODERATE / SEVERE record in the overview window, else healthy. */
export type Tone = 'ok' | 'moderate' | 'severe';

export const toneOf = (attention: BarnAttention | undefined): Tone =>
  attention == null ? 'ok' : attention.severity === 'SEVERE' ? 'severe' : 'moderate';

/** Sets --c to the tone colour; components mix it for fills and borders. */
export const TONE_COLOR: Record<Tone, string> = {
  ok: '[--c:var(--color-brand)]',
  moderate: '[--c:#d97706] dark:[--c:#fbbf24]',
  severe: '[--c:var(--color-danger)]',
};

export const TONE_LABEL: Record<Tone, string> = {
  get ok() {
    return t`Khoẻ`;
  },
  get moderate() {
    return t`Theo dõi`;
  },
  get severe() {
    return t`Nguy cơ`;
  },
};

export const SEVERITY_LABEL = {
  get MILD() {
    return t`Nhẹ`;
  },
  get MODERATE() {
    return t`Vừa`;
  },
  get SEVERE() {
    return t`Khẩn`;
  },
} as const;

export const SEX_LABEL = {
  get MALE() {
    return t`Đực`;
  },
  get FEMALE() {
    return t`Cái`;
  },
} as const;

export const kg = (value: number | null | undefined) =>
  value == null ? '—' : `${value.toLocaleString('vi-VN', { maximumFractionDigits: 1 })} kg`;

/** Health index bands from the design: healthy from 80, watch 60–79, risk below 60. */
export const scoreTone = (score: number | null | undefined): Tone =>
  score == null || score >= 80 ? 'ok' : score >= 60 ? 'moderate' : 'severe';

const TONE_RANK: Record<Tone, number> = { ok: 0, moderate: 1, severe: 2 };

/** The worse of the health index band and the overview's attention, so flagged cattle never read healthier. */
export const cowTone = (
  attention: BarnAttention | undefined,
  score: number | null | undefined,
): Tone => {
  const a = toneOf(attention);
  const s = scoreTone(score);
  return TONE_RANK[a] >= TONE_RANK[s] ? a : s;
};

/** Hologram ink by tone (teal, amber, rose), matching the hologram renders. */
export const HOLO_COLOR: Record<Tone, string> = {
  ok: '[--c:#0f766e] dark:[--c:#5eead4]',
  moderate: '[--c:#b45309] dark:[--c:#fcd34d]',
  severe: '[--c:#be123c] dark:[--c:#fda4af]',
};

const DAY = 86_400_000;

/** "hôm nay", "hôm qua" or "N ngày trước" for a local time or instant. */
export const daysAgo = (iso: string, now = new Date()) => {
  const d = new Date(iso);
  const days = Math.round(
    (new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime() -
      new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime()) /
      DAY,
  );
  return days <= 0 ? t`hôm nay` : days === 1 ? t`hôm qua` : t`${days} ngày trước`;
};

export const decimal = (value: number, digits = 2) =>
  value.toLocaleString('vi-VN', { minimumFractionDigits: digits, maximumFractionDigits: digits });

/** Lot colours from the design (earth tones), [light, dark]; lots take them in start-date order. */
const LOT_COLORS: [string, string][] = [
  ['#4b5d8a', '#93a4d8'],
  ['#b4532a', '#e48d62'],
  ['#6b7a2e', '#b1c261'],
  ['#a8741a', '#e3b358'],
  ['#7b4b94', '#bf93d8'],
  ['#2f7d76', '#68c4b9'],
  ['#8a5a44', '#d29b80'],
];
const NO_LOT_COLOR: [string, string] = ['#5c6b7a', '#a5b3c2'];

export interface PlanCow {
  tone: Tone;
  color: [string, string];
  tip: string;
  awaiting?: boolean;
}

export interface BarnLot {
  name: string;
  count: number;
  color: [string, string];
}

export interface LotInfo {
  name: string;
  color: [string, string];
}

/** Each lot's name and colour, the colours handed out in start-date order. */
export const lotPalette = (lots: ProductionBatch[]): Map<string | undefined, LotInfo> =>
  new Map(
    [...lots]
      .sort(
        (a, b) =>
          (a.startDate ?? '').localeCompare(b.startDate ?? '') ||
          (a.name ?? '').localeCompare(b.name ?? ''),
      )
      .map((lot, i) => [
        lot.id,
        { name: lot.name ?? t`Lô`, color: LOT_COLORS[i % LOT_COLORS.length] },
      ]),
  );

/** The lot of an animal, or "Chưa vào lô" in grey. */
export const lotOf = (palette: Map<string | undefined, LotInfo>, batchId: string | undefined) =>
  palette.get(batchId) ?? { name: t`Chưa vào lô`, color: NO_LOT_COLOR };

/**
 * A barn's cattle grouped by lot (largest lot first, then by code), each with its lot colour and health
 * tone, plus the legend of its lots.
 */
export const barnHerd = (
  barnId: string,
  herd: { cattle: Cattle[]; lots: ProductionBatch[] },
  attention: BarnAttention[],
): { cows: PlanCow[]; lots: BarnLot[] } => {
  const palette = lotPalette(herd.lots);
  const flagged = new Map(attention.map((a) => [a.cattleId, a]));
  const groups = new Map<string, { lot: LotInfo; cattle: Cattle[] }>();
  for (const cow of herd.cattle) {
    if (cow.barnId !== barnId) continue;
    const key = cow.productionBatchId ?? '';
    const group = groups.get(key) ?? { lot: lotOf(palette, cow.productionBatchId), cattle: [] };
    group.cattle.push(cow);
    groups.set(key, group);
  }
  const sorted = [...groups.values()].sort((a, b) => b.cattle.length - a.cattle.length);
  return {
    cows: sorted.flatMap((g) =>
      [...g.cattle]
        .sort((a, b) => a.code.localeCompare(b.code))
        .map((cow) => {
          const flag = flagged.get(cow.id);
          const tone = toneOf(flag);
          return {
            tone,
            color: g.lot.color,
            awaiting: flag?.awaiting ?? false,
            tip: `${cow.code} · ${g.lot.name}${tone === 'severe' ? t` · bệnh nặng` : tone === 'moderate' ? t` · cần theo dõi` : ''}`,
          };
        }),
    ),
    lots: sorted.map((g) => ({ name: g.lot.name, count: g.cattle.length, color: g.lot.color })),
  };
};

/** Barn detail (design: BarnDetail board): the status word and colour of each tone. */
export const STATUS_LABEL: Record<Tone, string> = {
  get ok() {
    return t`Khoẻ mạnh`;
  },
  get moderate() {
    return t`Cần theo dõi`;
  },
  get severe() {
    return t`Nguy cơ cao`;
  },
};

/** Sets --c to the status colour of the design (success, #d97706, danger). */
export const STATUS_COLOR: Record<Tone, string> = {
  ok: '[--c:var(--color-success)]',
  moderate: '[--c:#d97706]',
  severe: '[--c:var(--color-danger)]',
};

/** The target daily gain; less is shown in amber. */
export const GAIN_TARGET = 0.8;

/** Fever starts at 39.5 °C (normal is 38.0–39.4 °C). */
export const TEMP_HIGH = 39.5;

/** Whole days from a date (yyyy-mm-dd) to today; and today as dd/MM. */
export const daysSince = (date: string, now = new Date()) =>
  Math.max(
    0,
    Math.round(
      (new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime() -
        new Date(`${date}T00:00:00`).getTime()) /
        86_400_000,
    ),
  );
export const todayDayMonth = (now = new Date()) =>
  `${String(now.getDate()).padStart(2, '0')}/${String(now.getMonth() + 1).padStart(2, '0')}`;

export const celsius = (c: number) =>
  `${c.toLocaleString('vi-VN', { maximumFractionDigits: 1 })}°C`;

export interface SheetCow {
  cow: SlotCattle;
  lot: LotInfo;
  tone: Tone;
  awaiting: boolean;
}

const SHEET_RANK: Record<Tone, number> = { severe: 0, moderate: 1, ok: 2 };

/** Every animal of the barn with its lot and tone, the worst first, then by code. */
export const sheetCows = (
  barn: BarnSlots,
  summary: BarnSummary,
  lotOfCow: (cattleId: string) => LotInfo,
): SheetCow[] => {
  const flagged = new Map(summary.attention.map((a) => [a.cattleId, a]));
  return barn.cattle
    .map((cow) => {
      const flag = flagged.get(cow.id);
      return {
        cow,
        lot: lotOfCow(cow.id),
        tone: cowTone(flag, cow.healthIndex.score),
        awaiting: flag?.awaiting ?? false,
      };
    })
    .sort(
      (a, b) =>
        Number(b.awaiting) - Number(a.awaiting) ||
        SHEET_RANK[a.tone] - SHEET_RANK[b.tone] ||
        a.cow.code.localeCompare(b.cow.code),
    );
};
