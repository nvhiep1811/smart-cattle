import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React from 'react';
import goodDark from '@/assets/cow-hologram/good-dark.webp';
import goodLight from '@/assets/cow-hologram/good-light.webp';
import riskDark from '@/assets/cow-hologram/risk-dark.webp';
import riskLight from '@/assets/cow-hologram/risk-light.webp';
import watchDark from '@/assets/cow-hologram/watch-dark.webp';
import watchLight from '@/assets/cow-hologram/watch-light.webp';
import type { CattleTwin } from '@/api/tenant/cattleTwin';
import type { Tone } from '../../barns/barnLabels';

const HOLOGRAM: Record<Tone, { light: string; dark: string }> = {
  ok: { light: goodLight, dark: goodDark },
  moderate: { light: watchLight, dark: watchDark },
  severe: { light: riskLight, dark: riskDark },
};

/**
 * The cow's hologram on its platform. Children are positioned in the render's own frame (0..1 × 0..1 of the
 * picture, head to the right), so labels and lesion marks stay on the animal at any size. `mirrored` shows
 * the right side.
 */
export const TwinStage: React.FC<{
  tone: Tone;
  label: string;
  mirrored?: boolean;
  children?: React.ReactNode;
}> = ({ tone, label, mirrored = false, children }) => (
  <div className="relative flex h-full min-h-[250px] items-center justify-center overflow-hidden px-1 py-4 @[620px]:min-h-[330px] @[960px]:min-h-[340px]">
    <div role="img" aria-label={label} className="relative aspect-[3/2] w-[min(100%,620px)]">
      {/* Platform and halo sized by the render, so they stay under the animal at any stage size. */}
      <div
        aria-hidden
        className="pointer-events-none absolute left-1/2 top-1/2 aspect-square w-[92%] -translate-x-1/2 -translate-y-1/2 rounded-full border border-dashed border-[color-mix(in_srgb,var(--c)_22%,transparent)]"
      />
      <div
        aria-hidden
        className="pointer-events-none absolute -bottom-[8%] left-[2%] right-[2%] h-[30%] rounded-[50%] border border-[color-mix(in_srgb,var(--c)_35%,transparent)] bg-[radial-gradient(ellipse_at_center,color-mix(in_srgb,var(--c)_18%,transparent),transparent_70%)]"
      />
      <div
        aria-hidden
        className="pointer-events-none absolute -bottom-[3%] left-[14%] right-[14%] h-[18%] rounded-[50%] border-2 border-[color-mix(in_srgb,var(--c)_45%,transparent)]"
      />
      <img
        src={HOLOGRAM[tone].light}
        alt=""
        draggable={false}
        className={`block h-full w-full select-none dark:hidden ${mirrored ? '-scale-x-100' : ''}`}
      />
      <img
        src={HOLOGRAM[tone].dark}
        alt=""
        draggable={false}
        className={`hidden h-full w-full select-none dark:block ${mirrored ? '-scale-x-100' : ''}`}
      />
      {children}
    </div>
  </div>
);

/** A reading pinned to a point of the render: dot plus a mono label chip. */
/**
 * A readout pinned on the cow. `glow`: the latest readings waiting for the owner hold it (waitGlow); its dot and value
 * blink, slowly, until the owner decides: red when they say it is not well, green otherwise.
 */
export const StageTag: React.FC<{
  x: number;
  y: number;
  label: string;
  value: string;
  glow?: { value: string; dot: string } | null;
}> = ({ x, y, label, value, glow = null }) => (
  <span
    className="absolute flex -translate-y-1/2 items-center gap-1 @[480px]:gap-1.5"
    style={{ left: `${x * 100}%`, top: `${y * 100}%` }}
  >
    <span
      aria-hidden
      className={`-ml-1 h-2 w-2 shrink-0 rounded-full border-2 border-surface shadow ${glow ? glow.dot : 'bg-ink'}`}
    />
    <span className="whitespace-nowrap rounded border border-line bg-surface px-1 py-px font-mono text-[9px] font-bold uppercase tracking-[0.06em] text-ink-muted shadow-sm @[480px]:px-1.5 @[480px]:py-0.5 @[480px]:text-[10px] @[480px]:tracking-[0.08em]">
      {label}{' '}
      <span
        className={`text-[10px] normal-case tracking-normal @[480px]:text-[12px] ${glow ? glow.value : 'text-ink'}`}
      >
        {value}
      </span>
    </span>
  </span>
);

const SEGMENTS = 25;

const FACTOR: Record<string, string> = {
  get TEMPERATURE() {
    return t`Nhiệt độ`;
  },
  get DAILY_GAIN() {
    return t`Tăng trọng`;
  },
  get HEALTH_CASES() {
    return t`Bệnh`;
  },
  get VACCINATION() {
    return t`Tiêm phòng`;
  },
  get SKIN_SCAN() {
    return t`Quét da`;
  },
};

/** The health index: score, a 25-segment bar and each group's points, as on the barn page. */
export const IndexStrip: React.FC<{ index: CattleTwin['healthIndex'] }> = ({ index }) => {
  const { t } = useLingui();
  const score = index?.score ?? null;
  const lit = score == null ? 0 : Math.round((score / 100) * SEGMENTS);
  return (
    <section
      aria-label={t`Chỉ số sức khoẻ`}
      className="grid shrink-0 items-center gap-x-6 gap-y-3 rounded-xl border border-line bg-surface px-4 py-3.5 @[620px]:grid-cols-[140px_minmax(0,1fr)] @[620px]:px-5 @[960px]:grid-cols-[140px_minmax(180px,1fr)_auto] @[1160px]:gap-x-8"
    >
      <div className="flex flex-col">
        <span className="font-mono text-[10px] font-bold uppercase tracking-[0.14em] text-ink-muted">
          <Trans>Chỉ số sức khoẻ</Trans>
        </span>
        <strong className="font-mono text-[34px] font-extrabold leading-[38px] text-[var(--c)] tabular-nums @[620px]:text-[40px] @[620px]:leading-[44px]">
          {score == null ? '—' : `${score}%`}
        </strong>
      </div>
      <div className="flex h-3 min-w-0 gap-[3px]" aria-hidden>
        {Array.from({ length: SEGMENTS }, (_, i) => (
          <span
            key={i}
            className={`flex-1 skew-x-[-18deg] ${i < lit ? 'bg-[var(--c)]' : 'bg-surface-sunken'}`}
          />
        ))}
      </div>
      <dl className="m-0 grid min-w-0 grid-cols-2 gap-3 @[360px]:grid-cols-3 @[620px]:col-span-2 @[620px]:grid-cols-5 @[620px]:gap-4 @[960px]:col-span-1">
        {(index?.factors ?? []).map((f) => (
          <div key={f.kind} className="flex min-w-0 flex-col gap-1 @[960px]:min-w-[58px]">
            <dt className="truncate text-[11px] text-ink-muted">{FACTOR[f.kind]}</dt>
            <dd className="m-0 font-mono text-xs font-bold text-[var(--c)] tabular-nums">
              {f.points == null ? '—' : `${f.points}/${f.maxPoints}`}
            </dd>
            <span aria-hidden className="h-0.5 rounded bg-surface-sunken">
              <span
                className="block h-full rounded bg-[var(--c)]"
                style={{ width: `${f.points == null ? 0 : (f.points / f.maxPoints) * 100}%` }}
              />
            </span>
          </div>
        ))}
      </dl>
    </section>
  );
};
