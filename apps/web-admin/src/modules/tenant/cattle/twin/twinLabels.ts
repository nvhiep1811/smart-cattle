import { t } from '@lingui/core/macro';
import type { CattleTwin, LesionLocation } from '@/api/tenant/cattleTwin';
import { scoreTone, type Tone } from '../../barns/barnLabels';

export const REGION_LABEL: Record<LesionLocation['region'], string> = {
  get HEAD() {
    return t`Đầu`;
  },
  get NECK() {
    return t`Cổ`;
  },
  SHOULDER: 'Vai',
  get BACK() {
    return t`Lưng`;
  },
  get FLANK() {
    return t`Sườn`;
  },
  get BELLY() {
    return t`Bụng`;
  },
  get RUMP() {
    return t`Mông`;
  },
  get LEG() {
    return t`Chân`;
  },
  get TAIL() {
    return t`Đuôi`;
  },
};

export const SIDE_LABEL: Record<LesionLocation['side'], string> = {
  get LEFT() {
    return t`trái`;
  },
  get RIGHT() {
    return t`phải`;
  },
};

export const placeOf = (l: Pick<LesionLocation, 'side' | 'region'>) =>
  `${REGION_LABEL[l.region]} ${SIDE_LABEL[l.side]}`;

const RANK: Record<Tone, number> = { ok: 0, moderate: 1, severe: 2 };

/** The worse of the health index band and a case in the last 14 days. */
export const twinTone = (t: CattleTwin): Tone => {
  const byScore = scoreTone(t.healthIndex?.score);
  const worst = t.healthIndex?.cases.worst;
  const byCase: Tone = worst === 'SEVERE' ? 'severe' : worst === 'MODERATE' ? 'moderate' : 'ok';
  return RANK[byScore] >= RANK[byCase] ? byScore : byCase;
};

export const TWIN_TONE_LABEL: Record<Tone, string> = {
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

/** "LSD" → "Nghi LSD", healthy → "Bình thường". */
export const scanLabel = (label: string) =>
  label === 'HEALTHY' ? t`Bình thường` : `Nghi ${label}`;

export const pct = (n: number) => `${Math.round(n)}%`;

/** "27-09 · 06:55" in the farm's time. */
export const shortWhen = (iso: string) => {
  const d = new Date(iso);
  const p = (n: number) => String(n).padStart(2, '0');
  return `${p(d.getDate())}-${p(d.getMonth() + 1)} · ${p(d.getHours())}:${p(d.getMinutes())}`;
};

/** "12-08" for a date or date-time string. */
export const dayMonth = (iso: string) => `${iso.slice(8, 10)}-${iso.slice(5, 7)}`;

/** "12-03-2026" */
export const fullDay = (iso: string) => `${iso.slice(8, 10)}-${iso.slice(5, 7)}-${iso.slice(0, 4)}`;

export const num = (value: number, digits = 1) =>
  value.toLocaleString('vi-VN', { maximumFractionDigits: digits, minimumFractionDigits: 0 });

export const vnd = (value: number) => `${Math.round(value).toLocaleString('vi-VN')} ₫`;
