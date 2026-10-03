import type { BarnAttention, BarnPurpose } from '@/api/tenant/barns';

export const PURPOSES: { key: BarnPurpose; label: string }[] = [
  { key: 'FATTENING', label: 'Vỗ béo' },
  { key: 'YOUNG_STOCK', label: 'Bò tơ' },
  { key: 'WEANED_CALF', label: 'Bê cai sữa' },
  { key: 'BREEDING', label: 'Sinh sản' },
  { key: 'PRE_SALE', label: 'Chờ xuất' },
  { key: 'ISOLATION', label: 'Cách ly' },
  { key: 'OTHER', label: 'Khác' },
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
  ok: 'Khoẻ',
  moderate: 'Theo dõi',
  severe: 'Nguy cơ',
};

export const SEVERITY_LABEL = { MILD: 'Nhẹ', MODERATE: 'Vừa', SEVERE: 'Nặng' } as const;

export const SEX_LABEL = { MALE: 'Đực', FEMALE: 'Cái' } as const;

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
  return days <= 0 ? 'hôm nay' : days === 1 ? 'hôm qua' : `${days} ngày trước`;
};

export const decimal = (value: number, digits = 2) =>
  value.toLocaleString('vi-VN', { minimumFractionDigits: digits, maximumFractionDigits: digits });
