import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React from 'react';
import type { SlotCattle } from '@/api/tenant/barns';
import { formatShortDateTime } from '@/utils/format';
import { HOLO_COLOR, SEVERITY_LABEL, daysAgo, decimal, kg, type Tone } from '../barnLabels';

type Index = SlotCattle['healthIndex'];
type Factor = Index['factors'][number];

const SEGMENTS = 25;
/** Gain bar runs 0 – 1.2 kg/day; the 0.80 target sits at two thirds. */
const GAIN_SCALE = 1.2;
const GAIN_TARGET = 0.8;
/** Temperature bar runs 37 – 41 °C: low (<38), normal (38–39.4), fever (39.5–39.9), high fever (>=40). */
const TEMP_MIN = 37;
const TEMP_SPAN = 4;

const FACTOR_LABEL: Record<Factor['kind'], string> = {
  get TEMPERATURE() {
    return t`Nhiệt độ cơ thể`;
  },
  get DAILY_GAIN() {
    return t`Tăng trọng 30 ngày`;
  },
  get HEALTH_CASES() {
    return t`Bệnh đang theo dõi`;
  },
  get VACCINATION() {
    return t`Tiêm phòng`;
  },
  get SKIN_SCAN() {
    return t`Quét da bằng AI`;
  },
};

/** "2026-10-08" → "08/10" */
const dayMonth = (date: string) => `${date.slice(8, 10)}/${date.slice(5, 7)}`;

const celsius = (c: number) => `${c.toLocaleString('vi-VN', { maximumFractionDigits: 1 })}°C`;

const vaccinationText = (v: Index['vaccination']) =>
  v == null ? t`Chưa có lịch tiêm` : v.overdue > 0 ? t`Trễ ${v.overdue} mũi` : t`Đúng lịch`;

const skinText = (s: Index['skinScan']) =>
  s == null
    ? t`Chưa quét trong 30 ngày`
    : `${s.label === 'HEALTHY' ? t`Khoẻ` : t`Nghi ${s.label}`} · ${daysAgo(s.analyzedAt)}`;

/** What each group was scored on, in words. */
const factorValue = (kind: Factor['kind'], index: Index) => {
  switch (kind) {
    case 'TEMPERATURE':
      return index.temperature ? celsius(index.temperature.celsius) : t`Chưa đo trong 14 ngày`;
    case 'DAILY_GAIN':
      return index.dailyGain
        ? t`${decimal(index.dailyGain.kgPerDay)} kg/ngày`
        : t`Chưa đủ 2 lần cân trong 30 ngày`;
    case 'HEALTH_CASES':
      return index.cases.worst
        ? `${SEVERITY_LABEL[index.cases.worst]} · ${index.cases.symptoms ?? ''}`
        : t`Không`;
    case 'VACCINATION':
      return vaccinationText(index.vaccination);
    case 'SKIN_SCAN':
      return skinText(index.skinScan);
  }
};

/** Same four rows in every tile (label, value, bar, note) so tiles side by side line up. */
const Tile: React.FC<{
  label: string;
  value: string;
  note: string;
  bar?: React.ReactNode;
}> = ({ label, value, note, bar }) => (
  <div className="grid min-w-0 grid-rows-[14px_22px_6px_15px] gap-1.5 rounded-xl border border-line bg-surface-sunken px-3 py-2.5">
    <span className="font-mono text-[9px] font-bold uppercase leading-[14px] tracking-[0.14em] text-ink-muted">
      {label}
    </span>
    <strong
      title={value}
      className="truncate font-mono text-base font-extrabold leading-[22px] text-ink tabular-nums"
    >
      {value}
    </strong>
    <span aria-hidden className="relative block">
      {bar}
    </span>
    <span title={note} className="truncate text-[11px] leading-[15px] text-ink-muted">
      {note}
    </span>
  </div>
);

/**
 * Health index under the hologram: the score as a 25-segment bar, the five groups with their points, and tiles
 * for weight, daily gain, temperature and vaccination. Groups without data show "—" and stay out of the score.
 */
export const HealthIndexPanel: React.FC<{ cow: SlotCattle; tone: Tone }> = ({ cow, tone }) => {
  const { t } = useLingui();
  const index = cow.healthIndex;
  const scored = index.factors.filter((f) => f.points != null).length;
  const lit = index.score == null ? 0 : Math.round((index.score / 100) * SEGMENTS);
  const gain = index.dailyGain;
  const temp = index.temperature;
  const vacc = index.vaccination;

  return (
    <div
      className={`${HOLO_COLOR[tone]} grid gap-5 border-t border-line px-[18px] pb-4 pt-3.5 xl:grid-cols-[minmax(0,1fr)_300px]`}
    >
      <div className="flex min-w-0 flex-col gap-2.5">
        <div className="flex items-end justify-between gap-3">
          <span className="flex flex-col gap-0.5">
            <span className="font-mono text-[10px] font-bold uppercase leading-[14px] tracking-[0.14em] text-ink-muted">
              <Trans>Chỉ số sức khoẻ</Trans>
            </span>
            <strong className="font-mono text-[40px] font-extrabold leading-[44px] text-[var(--c)] tabular-nums">
              {index.score != null ? `${index.score}%` : '—'}
            </strong>
          </span>
          <span className="text-right text-xs leading-4 text-ink-muted">
            <Trans>
              Chấm từ {scored}/5 nhóm dữ liệu
              <br />
              đã ghi nhận trên trang trại
            </Trans>
          </span>
        </div>
        <div
          role="img"
          aria-label={t`Thanh sức khoẻ ${index.score ?? 0}%`}
          className="flex gap-[3px] px-1"
        >
          {Array.from({ length: SEGMENTS }, (_, i) => (
            <span
              key={i}
              className={`h-3.5 flex-1 rounded-[3px] ${
                i < lit
                  ? 'bg-[var(--c)] shadow-[0_0_8px_color-mix(in_srgb,var(--c)_45%,transparent)]'
                  : 'bg-[color-mix(in_srgb,var(--color-ink)_10%,transparent)]'
              }`}
            />
          ))}
        </div>
        <ul className="m-0 mt-1 flex list-none flex-col gap-[7px] p-0">
          {index.factors.map((f) => (
            <li
              key={f.kind}
              className="grid grid-cols-[128px_minmax(0,1fr)_44px] gap-x-2.5 gap-y-1"
            >
              <span className="text-xs leading-4 text-ink-muted">{FACTOR_LABEL[f.kind]}</span>
              <span
                className={`truncate text-xs leading-4 ${f.points == null ? 'text-ink-placeholder' : 'text-ink'}`}
              >
                {factorValue(f.kind, index)}
              </span>
              <span className="text-right font-mono text-xs font-bold leading-4 text-[var(--c)] tabular-nums">
                {f.points != null ? `${f.points}/${f.maxPoints}` : '—'}
              </span>
              <span className="col-start-2 block h-[3px] rounded-full bg-[color-mix(in_srgb,var(--color-ink)_10%,transparent)]">
                {f.points != null && (
                  <span
                    className="block h-[3px] rounded-full bg-[var(--c)]"
                    style={{ width: `${(f.points / f.maxPoints) * 100}%` }}
                  />
                )}
              </span>
            </li>
          ))}
        </ul>
      </div>

      <div className="grid content-start gap-2.5 sm:grid-cols-2">
        <Tile
          label={t`Cân nặng`}
          value={kg(cow.latestWeightKg)}
          note={
            gain
              ? t`${gain.gainKg >= 0 ? '+' : ''}${decimal(gain.gainKg, 0)} kg trong ${gain.days} ngày`
              : cow.lastWeighedAt
                ? t`Cân ${daysAgo(cow.lastWeighedAt)}`
                : t`Cân lúc nhập trại`
          }
        />
        <Tile
          label={t`Tăng trọng`}
          value={gain ? t`${decimal(gain.kgPerDay)} kg/ngày` : '—'}
          note={t`Mục tiêu từ ${decimal(GAIN_TARGET)}`}
          bar={
            <span className="relative block h-1.5 rounded-full bg-[color-mix(in_srgb,var(--color-ink)_10%,transparent)]">
              {gain && (
                <span
                  className="block h-1.5 rounded-full bg-[var(--c)]"
                  style={{
                    width: `${Math.max(0, Math.min(1, gain.kgPerDay / GAIN_SCALE)) * 100}%`,
                  }}
                />
              )}
              <span
                className="absolute -top-[3px] h-3 w-0.5 bg-ink opacity-50"
                style={{ left: `${(GAIN_TARGET / GAIN_SCALE) * 100}%` }}
              />
            </span>
          }
        />
        <Tile
          label={t`Nhiệt độ`}
          value={temp ? celsius(temp.celsius) : '—'}
          note={temp ? t`Đo ${formatShortDateTime(temp.observedAt)}` : t`Chưa đo trong 14 ngày`}
          bar={
            <span className="relative block h-1.5 rounded-full bg-[linear-gradient(90deg,rgba(96,165,250,0.45)_0_25%,rgba(20,184,166,0.5)_25%_62.5%,rgba(245,158,11,0.5)_62.5%_75%,rgba(244,63,94,0.55)_75%_100%)]">
              {temp && (
                <span
                  className="absolute -top-[3px] h-3 w-0.5 -translate-x-1/2 rounded-sm bg-ink"
                  style={{
                    left: `${Math.max(0, Math.min(1, (temp.celsius - TEMP_MIN) / TEMP_SPAN)) * 100}%`,
                  }}
                />
              )}
            </span>
          }
        />
        <Tile
          label={t`Tiêm phòng`}
          value={vacc == null ? '—' : vaccinationText(vacc)}
          note={
            vacc == null
              ? t`Chưa có lịch tiêm`
              : vacc.overdue > 0
                ? t`Cần tiêm bù sớm`
                : vacc.nextVaccine && vacc.nextDate
                  ? t`Hạn ${dayMonth(vacc.nextDate)} · ${vacc.nextVaccine}`
                  : vacc.lastVaccine && vacc.lastVaccinatedAt
                    ? `${vacc.lastVaccine} · ${daysAgo(vacc.lastVaccinatedAt)}`
                    : t`Chưa có mũi nào`
          }
        />
      </div>
    </div>
  );
};
