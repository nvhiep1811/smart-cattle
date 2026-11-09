import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { Link } from 'react-router-dom';
import { ArrowRightLeft, Box, Grid3x3, TriangleAlert } from 'lucide-react';
import goodDark from '@/assets/cow-hologram/good-dark.webp';
import goodLight from '@/assets/cow-hologram/good-light.webp';
import riskDark from '@/assets/cow-hologram/risk-dark.webp';
import riskLight from '@/assets/cow-hologram/risk-light.webp';
import watchDark from '@/assets/cow-hologram/watch-dark.webp';
import watchLight from '@/assets/cow-hologram/watch-light.webp';
import type { BarnAttention, SlotCattle } from '@/api/tenant/barns';
import { formatShortDateTime } from '@/utils/format';
import {
  HOLO_COLOR,
  SEVERITY_LABEL,
  SEX_LABEL,
  TONE_COLOR,
  TONE_LABEL,
  cowTone,
  daysAgo,
  decimal,
  kg,
  type Tone,
} from '../barnLabels';
import { HealthIndexPanel } from './HealthIndexPanel';

interface CowStageProps {
  cow: SlotCattle;
  barnName: string;
  attention: BarnAttention | undefined;
  /** Owner actions; omitted for field workers. */
  onMove?: () => void;
  onChangeSlot?: () => void;
  /** Shown on flagged cattle when the farm has an isolation barn with room. */
  onIsolate?: () => void;
}

const Readout: React.FC<{ label: string; value: string; note: string; className?: string }> = ({
  label,
  value,
  note,
  className = '',
}) => (
  <div
    className={`absolute flex w-[156px] flex-col gap-0.5 rounded-xl border border-line bg-surface px-3 py-2 text-left shadow-[0_10px_24px_-14px_rgba(15,23,42,0.35)] ${className}`}
  >
    <span className="flex items-center gap-1.5">
      <span aria-hidden className="h-1.5 w-1.5 rounded-full bg-brand" />
      <span className="font-mono text-[9px] font-bold uppercase leading-[14px] tracking-[0.14em] text-ink-muted">
        {label}
      </span>
    </span>
    <strong className="font-mono text-[17px] font-extrabold leading-[22px] text-ink tabular-nums">
      {value}
    </strong>
    <span className="truncate text-[11px] leading-[15px] text-ink-muted">{note}</span>
  </div>
);

/** Hologram renders of the cow by health tone, from the design canvas; transparent PNGs re-encoded as WebP. */
const HOLOGRAM: Record<Tone, { light: string; dark: string }> = {
  ok: { light: goodLight, dark: goodDark },
  moderate: { light: watchLight, dark: watchDark },
  severe: { light: riskLight, dark: riskDark },
};

/** Sensor points on the 480 × 320 render: head, shoulder, flank. */
const HOTSPOTS: [number, number][] = [
  [314, 87],
  [205, 121],
  [253, 157],
];

const actionClass =
  'inline-flex h-8 shrink-0 cursor-pointer items-center gap-1.5 whitespace-nowrap rounded-[9px] border border-line bg-surface px-3 text-xs font-bold text-ink hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus';

/**
 * The selected animal: ear tag, health tone, owner actions, its hologram on a stage with live readouts around
 * it, and the health index below. The render follows the tone; a live 3D model can later replace the image.
 */
export const CowStage: React.FC<CowStageProps> = ({
  cow,
  barnName,
  attention,
  onMove,
  onChangeSlot,
  onIsolate,
}) => {
  const { t } = useLingui();
  const index = cow.healthIndex;
  const tone = cowTone(attention, index.score);
  const cases = index.cases;
  const flagged = cases.worst === 'MODERATE' || cases.worst === 'SEVERE';
  const place = cow.slotNo != null ? t`Ô ${cow.slotNo}` : t`Nhốt chung`;

  return (
    <section
      aria-label={t`Bò ${cow.code}`}
      className="flex min-h-0 flex-col overflow-hidden rounded-[18px] border border-line bg-surface"
    >
      <header className="flex flex-wrap items-start justify-between gap-4 border-b border-line px-[18px] pb-3 pt-3.5">
        <div className="flex min-w-0 flex-col gap-1">
          <span className="font-mono text-[10px] font-bold uppercase leading-[14px] tracking-[0.14em] text-ink-muted">
            {place} · {barnName}
          </span>
          <div className="flex items-center gap-3">
            <span
              aria-label={t`Thẻ tai ${cow.code}`}
              className="relative inline-flex h-[34px] items-center rounded-[16px_16px_10px_10px] bg-[linear-gradient(180deg,#fde047,#facc15)] pl-6 pr-3 font-mono text-xl font-extrabold leading-none tracking-[0.04em] text-[#1c1917] shadow-[inset_0_-2px_0_rgba(0,0,0,0.18),0_4px_10px_-6px_rgba(161,98,7,0.6)]"
            >
              <span
                aria-hidden
                className="absolute left-2 top-1/2 -mt-[4.5px] h-[9px] w-[9px] rounded-full bg-surface shadow-[inset_0_1px_2px_rgba(0,0,0,0.45)]"
              />
              {cow.code}
            </span>
            <span
              className={`${TONE_COLOR[tone]} inline-flex items-center gap-1.5 rounded-full border border-[color-mix(in_srgb,var(--c)_40%,transparent)] bg-[color-mix(in_srgb,var(--c)_12%,transparent)] py-0.5 pl-2 pr-2.5 text-xs font-bold leading-4 text-ink`}
            >
              <span aria-hidden className="h-1.5 w-1.5 rounded-full bg-[var(--c)]" />
              {TONE_LABEL[tone]}
            </span>
          </div>
          <span className="text-xs leading-4 text-ink-muted">
            {cow.breed} · {SEX_LABEL[cow.sex]}
          </span>
        </div>
        <div className="flex flex-wrap gap-2">
          {onChangeSlot && (
            <button type="button" onClick={onChangeSlot} className={actionClass}>
              <Grid3x3 className="h-3.5 w-3.5" aria-hidden />

              <Trans>Đổi ô</Trans>
            </button>
          )}
          {onMove && (
            <button type="button" onClick={onMove} className={actionClass}>
              <ArrowRightLeft className="h-3.5 w-3.5" aria-hidden />

              <Trans>Chuyển chuồng</Trans>
            </button>
          )}
          <Link
            to={`/app/cattle/${cow.id}`}
            className={`${HOLO_COLOR[tone]} inline-flex h-8 shrink-0 cursor-pointer items-center gap-1.5 whitespace-nowrap rounded-[9px] border border-[var(--c)] bg-[var(--c)] px-3 text-xs font-bold text-white no-underline hover:brightness-110 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus dark:text-[#04201c]`}
          >
            <Box className="h-3.5 w-3.5" aria-hidden />

            <Trans>Mở bản sao số</Trans>
          </Link>
        </div>
      </header>

      {flagged && cases.worst && (
        <div
          className={`flex flex-wrap items-center justify-between gap-3 border-b px-[18px] py-2.5 ${
            cases.worst === 'SEVERE'
              ? 'border-[color-mix(in_srgb,#fb7185_35%,transparent)] bg-[color-mix(in_srgb,#fb7185_12%,transparent)]'
              : 'border-[color-mix(in_srgb,#fbbf24_35%,transparent)] bg-[color-mix(in_srgb,#fbbf24_12%,transparent)]'
          }`}
        >
          <span className="flex min-w-0 items-center gap-2.5">
            <TriangleAlert
              className={`h-4 w-4 shrink-0 ${cases.worst === 'SEVERE' ? 'text-danger' : 'text-warning'}`}
              aria-hidden
            />
            <span className="flex min-w-0 flex-col">
              <strong className="truncate text-[13px] leading-[18px] text-ink">
                {cases.symptoms}
              </strong>
              <span className="text-xs leading-4 text-ink-muted">
                Ca {SEVERITY_LABEL[cases.worst].toLowerCase()} <Trans>· ghi nhận</Trans>{' '}
                {formatShortDateTime(cases.observedAt)}
              </span>
            </span>
          </span>
          {onIsolate && (
            <button type="button" onClick={onIsolate} className={actionClass}>
              <Trans>Chuyển sang cách ly</Trans>
            </button>
          )}
        </div>
      )}

      <div className="relative h-[300px] shrink-0 overflow-hidden bg-[radial-gradient(ellipse_42%_62%_at_50%_42%,rgba(255,255,255,0.95),transparent_72%),linear-gradient(180deg,#fbfcfc_0%,#fbfcfc_52%,#eef1f0_78%,#eef1f0_100%)] dark:bg-[radial-gradient(ellipse_42%_62%_at_50%_42%,rgba(255,255,255,0.05),transparent_72%),linear-gradient(180deg,#1b2421_0%,#1b2421_52%,#111714_78%,#111714_100%)]">
        <div
          role="img"
          aria-label={t`Mô hình hologram của bò ${cow.code}, ${TONE_LABEL[tone].toLowerCase()}`}
          className="absolute -top-10 left-1/2 h-[320px] w-[480px] -translate-x-1/2"
        >
          <img
            src={HOLOGRAM[tone].light}
            alt=""
            draggable={false}
            className="block h-full w-full select-none dark:hidden"
          />
          <img
            src={HOLOGRAM[tone].dark}
            alt=""
            draggable={false}
            className="hidden h-full w-full select-none dark:block"
          />
          {HOTSPOTS.map(([x, y]) => (
            <span
              key={`${x}-${y}`}
              aria-hidden
              className={`${HOLO_COLOR[tone]} absolute h-[22px] w-[22px]`}
              style={{ left: x - 11, top: y - 11 }}
            >
              <span className="absolute inset-0 rounded-full border-[1.5px] border-[var(--c)] motion-safe:animate-ping" />
              <span className="absolute left-[5px] top-[5px] h-3 w-3 rounded-full border-2 border-surface bg-[var(--c)] shadow-[0_1px_3px_rgba(0,0,0,0.25)]" />
            </span>
          ))}
        </div>
        <Readout
          label={t`Cân nặng`}
          value={kg(cow.latestWeightKg)}
          note={
            index.dailyGain
              ? t`${index.dailyGain.gainKg >= 0 ? '+' : ''}${decimal(index.dailyGain.gainKg, 0)} kg trong ${index.dailyGain.days} ngày`
              : cow.lastWeighedAt
                ? t`Cân lúc ${formatShortDateTime(cow.lastWeighedAt)}`
                : t`Cân lúc nhập trại`
          }
          className="left-5 top-6 max-md:hidden"
        />
        <Readout
          label={t`Nhiệt độ`}
          value={
            index.temperature
              ? `${index.temperature.celsius.toLocaleString('vi-VN', { maximumFractionDigits: 1 })}°C`
              : '—'
          }
          note={
            index.temperature
              ? t`Đo ${formatShortDateTime(index.temperature.observedAt)}`
              : t`Chưa đo trong 14 ngày`
          }
          className="right-5 top-6 max-md:hidden"
        />
        <Readout
          label={t`Da · quét AI`}
          value={
            index.skinScan
              ? index.skinScan.label === 'HEALTHY'
                ? t`Bình thường`
                : `Nghi ${index.skinScan.label}`
              : '—'
          }
          note={
            index.skinScan
              ? `AI ${Math.round(index.skinScan.confidence)}% · ${daysAgo(index.skinScan.analyzedAt)}`
              : t`Chưa quét 30 ngày qua`
          }
          className="left-5 top-[136px] max-md:hidden"
        />
        <span className="absolute bottom-3 left-5 font-mono text-[10px] font-bold uppercase tracking-[0.14em] text-ink-muted">
          <Trans>
            {place} · {barnName} · mô hình 3D
          </Trans>
        </span>
      </div>
      <HealthIndexPanel cow={cow} tone={tone} />
    </section>
  );
};
