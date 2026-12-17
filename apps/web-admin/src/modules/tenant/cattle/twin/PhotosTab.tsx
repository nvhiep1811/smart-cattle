import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { Activity, Camera, ChevronLeft, ChevronRight, ImageOff, ScanLine } from 'lucide-react';
import type { CattleTwin, TwinScan } from '@/api/tenant/cattleTwin';
import { useScanImage } from '@/hooks/queries/tenant/useCattleTwin';
import { TwinPanel } from './TwinPanel';
import { fullDay, num, pct, placeOf, scanLabel, shortWhen, vnd } from './twinLabels';

const SEVERITY = {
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

/** AI verdict chip: rose for a suspected disease, the tone colour for healthy skin. */
export const ScanChip: React.FC<{
  scan: Pick<TwinScan, 'label' | 'confidence'>;
  small?: boolean;
}> = ({ scan, small }) => {
  const sick = scan.label !== 'HEALTHY';
  return (
    <span
      className={`inline-flex w-fit items-center gap-1 rounded-full font-bold ${small ? 'px-2 py-px text-[10px]' : 'px-2.5 py-1 text-xs'} ${
        sick
          ? 'bg-[color-mix(in_srgb,#e11d48_12%,var(--color-surface))] text-[#be123c] ring-1 ring-[color-mix(in_srgb,#e11d48_35%,transparent)] dark:text-[#fda4af]'
          : 'bg-[color-mix(in_srgb,var(--c)_12%,var(--color-surface))] text-[var(--c)] ring-1 ring-[color-mix(in_srgb,var(--c)_35%,transparent)]'
      }`}
    >
      {!small && <ScanLine className="h-3.5 w-3.5" aria-hidden />}
      {!small && 'AI · '}
      {scanLabel(scan.label)} · {pct(scan.confidence)}
    </span>
  );
};

/** A scan photo fetched privately; a hatched box while loading or when storage is unreachable. */
export const ScanPhoto: React.FC<{
  scanId: string;
  alt: string;
  className?: string;
  big?: boolean;
}> = ({ scanId, alt, className = '', big }) => {
  // Small: a 160 thumbnail. Big: the 480 thumbnail at once, the whole photo as soon as it is read.
  const quick = useScanImage(scanId, big ? 480 : 160);
  const whole = useScanImage(big ? scanId : null);
  const image = whole.url ? whole : quick;
  if (image.url)
    return (
      <img src={image.url} alt={alt} decoding="async" className={`object-cover ${className}`} />
    );
  return (
    <span
      role="img"
      aria-label={alt}
      className={`flex flex-col items-center justify-center gap-2 bg-surface-sunken text-ink-muted ${image.loading ? 'motion-safe:animate-pulse' : ''} ${className}`}
    >
      {image.loading ? null : image.failed ? (
        <ImageOff className={big ? 'h-7 w-7' : 'h-4 w-4'} aria-hidden />
      ) : (
        <Camera className={big ? 'h-7 w-7' : 'h-4 w-4'} aria-hidden />
      )}
      {big && image.failed && (
        <span className="text-xs">
          <Trans>Không tải được ảnh</Trans>
        </span>
      )}
    </span>
  );
};

const Fact: React.FC<{ label: string; value: React.ReactNode }> = ({ label, value }) => (
  <div className="grid grid-cols-[104px_minmax(0,1fr)] gap-2.5 border-b border-line py-2 last:border-b-0">
    <dt className="text-[11px] leading-4 text-ink-muted">{label}</dt>
    <dd className="m-0 text-xs font-semibold leading-[17px] text-ink">{value}</dd>
  </div>
);

export const PhotosTab: React.FC<{ twin: CattleTwin; initial?: string | null }> = ({
  twin,
  initial,
}) => {
  const { t } = useLingui();
  const scans = twin.scans;
  const [index, setIndex] = useState(() =>
    Math.max(
      0,
      scans.findIndex((s) => s.id === initial),
    ),
  );
  const current = scans[Math.min(index, scans.length - 1)];
  const episode = twin.cases[0];

  return (
    <div className="grid flex-[1_0_auto] gap-3.5 @[620px]:grid-cols-2 @[960px]:grid-cols-[260px_minmax(0,1fr)_260px] @[1160px]:grid-cols-[292px_minmax(0,1fr)_292px]">
      <TwinPanel
        icon={Activity}
        title={episode ? t`Đợt bệnh ${{ observedDate: fullDay(episode.observedAt) }}` : t`Đợt bệnh`}
        className="order-2 @[960px]:order-1"
      >
        {episode ? (
          <dl className="m-0">
            <Fact label={t`Triệu chứng`} value={episode.symptoms} />
            <Fact label={t`Mức độ`} value={SEVERITY[episode.severity]} />
            {episode.temperature != null && (
              <Fact label={t`Nhiệt độ khi ghi`} value={`${num(episode.temperature)}°C`} />
            )}
            {episode.followUp && <Fact label={t`Theo dõi`} value={episode.followUp} />}
            <Fact
              label={t`Người ghi`}
              value={`${episode.recordedBy} · ${shortWhen(episode.observedAt)}`}
            />
            {episode.treatments.map((rx, i) => (
              <Fact
                key={i}
                label={t`Điều trị`}
                value={`${rx.medicationName} ${rx.dosage}${rx.costAmount != null ? ` · ${vnd(rx.costAmount)}` : ''}`}
              />
            ))}
            {episode.treatments.some((rx) => rx.result) && (
              <Fact
                label={t`Kết quả`}
                value={episode.treatments
                  .map((rx) => rx.result)
                  .filter(Boolean)
                  .join(' · ')}
              />
            )}
          </dl>
        ) : (
          <span className="text-sm text-ink-muted">
            <Trans>Chưa ghi đợt bệnh nào</Trans>
          </span>
        )}
      </TwinPanel>

      <section
        aria-label={t`Ảnh đang xem`}
        className="order-1 flex min-h-[300px] min-w-0 flex-col overflow-hidden rounded-lg border border-line bg-surface @[620px]:col-span-2 @[620px]:min-h-[380px] @[960px]:order-2 @[960px]:col-span-1 @[960px]:min-h-[420px]"
      >
        {current ? (
          <>
            <div className="relative min-h-0 flex-1">
              <ScanPhoto
                key={current.id}
                scanId={current.id}
                alt={t`Ảnh quét da ${{ analyzedAt: shortWhen(current.analyzedAt) }}${{ noteSuffix: current.note ? `, ${{ note: current.note }}` : '' }}`}
                className="absolute inset-0 h-full w-full"
                big
              />
              <span className="absolute left-3 top-3">
                <ScanChip scan={current} />
              </span>
              <span className="absolute right-3 top-3 rounded bg-surface/90 px-1.5 font-mono text-[11px] font-bold text-ink tabular-nums">
                {index + 1}/{scans.length}
              </span>
            </div>
            <div className="flex flex-wrap items-center justify-between gap-3 border-t border-line px-3.5 py-3">
              <div className="flex min-w-0 flex-col gap-0.5">
                <strong className="truncate text-[13px] text-ink">
                  {current.note ?? (current.location ? placeOf(current.location) : t`Ảnh quét da`)}
                </strong>
                <span className="text-[11px] text-ink-muted tabular-nums">
                  <Trans>Chụp</Trans> {shortWhen(current.analyzedAt)} · {current.recordedBy}{' '}
                  <Trans>· app hiện trường</Trans>
                </span>
              </div>
              <div className="flex shrink-0 gap-1.5">
                <button
                  type="button"
                  aria-label={t`Ảnh trước`}
                  disabled={index === 0}
                  onClick={() => setIndex((i) => i - 1)}
                  className="flex h-8 w-8 cursor-pointer items-center justify-center rounded-[9px] border border-line text-ink hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus disabled:cursor-not-allowed disabled:opacity-40"
                >
                  <ChevronLeft className="h-4 w-4" aria-hidden />
                </button>
                <button
                  type="button"
                  aria-label={t`Ảnh tiếp theo`}
                  disabled={index >= scans.length - 1}
                  onClick={() => setIndex((i) => i + 1)}
                  className="flex h-8 w-8 cursor-pointer items-center justify-center rounded-[9px] border border-line text-ink hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus disabled:cursor-not-allowed disabled:opacity-40"
                >
                  <ChevronRight className="h-4 w-4" aria-hidden />
                </button>
              </div>
            </div>
          </>
        ) : (
          <div className="flex flex-1 flex-col items-center justify-center gap-2 text-center text-ink-muted">
            <Camera className="h-8 w-8" aria-hidden />
            <strong className="text-sm text-ink">
              <Trans>Chưa có ảnh hiện trường</Trans>
            </strong>
            <span className="text-xs">
              <Trans>Nhân viên quét da bằng app hiện trường</Trans>
            </span>
          </div>
        )}
      </section>

      <TwinPanel
        icon={Camera}
        title={t`Ảnh hiện trường · ${{ scanCount: scans.length }}`}
        className="order-3"
      >
        <ul className="m-0 flex min-h-0 list-none flex-col gap-2 overflow-y-auto p-0">
          {scans.slice(0, 12).map((s, i) => (
            <li key={s.id}>
              <button
                type="button"
                aria-pressed={i === index}
                onClick={() => setIndex(i)}
                className={`flex w-full cursor-pointer items-center gap-3 rounded-lg border bg-surface p-1.5 text-left focus-visible:outline-2 focus-visible:outline-focus ${
                  i === index ? 'border-2 border-[var(--c)]' : 'border-line hover:bg-surface-sunken'
                }`}
              >
                <ScanPhoto scanId={s.id} alt="" className="h-[54px] w-[72px] shrink-0 rounded-md" />
                <span className="flex min-w-0 flex-col gap-0.5">
                  <span className="font-mono text-xs font-bold text-ink tabular-nums">
                    {shortWhen(s.analyzedAt)}
                  </span>
                  <span className="truncate text-[11px] text-ink-muted">{s.recordedBy}</span>
                  <ScanChip scan={s} small />
                </span>
              </button>
            </li>
          ))}
        </ul>
      </TwinPanel>
    </div>
  );
};
