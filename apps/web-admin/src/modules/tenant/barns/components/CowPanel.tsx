import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React from 'react';
import { StatusGlyph } from '@/components/ui/StatusGlyph';
import { brandHeaderClass, panelClass } from '@/components/ui/classes';
import { ActionIcon, IosSection, actionRowClass } from '@/components/ui/IosPanel';
import {
  ChartLine,
  ChevronRight,
  ClipboardCheck,
  Grid2x2,
  Layers,
  ShieldAlert,
  ShieldPlus,
} from 'lucide-react';
import { ScanThumb } from '@/modules/tenant/intake/ScanThumb';
import { WorkPhotoSet } from '@/components/domain/WorkPhotoSet';
import { Link } from 'react-router-dom';
import type { SlotCattle } from '@/api/tenant/barns';
import {
  GAIN_TARGET,
  SEVERITY_LABEL,
  SEX_LABEL,
  STATUS_COLOR,
  STATUS_LABEL,
  TEMP_HIGH,
  celsius,
  daysAgo,
  decimal,
  type SheetCow,
} from '../barnLabels';
import { glowValue } from '@/components/ui/waitingGlow';
import { waitGlow } from '@/components/ui/waitGlow';

type Index = SlotCattle['healthIndex'];
type Kind = Index['factors'][number]['kind'];

/** "2026-10-08" → "08-10"; a local date-time keeps its date part. */
const dayMonth = (date: string) => `${date.slice(8, 10)}-${date.slice(5, 7)}`;

const tempBand = (c: number) =>
  c < 38 ? t`thấp` : c <= TEMP_HIGH ? t`bình thường` : c <= 39.8 ? t`hơi cao` : t`sốt`;

/** The readout the readings waiting touch, for each scored group (vaccination is never one). */
const WAITS: Partial<Record<Kind, SlotCattle['pending'][number]>> = {
  TEMPERATURE: 'TEMPERATURE',
  DAILY_GAIN: 'WEIGHT',
  HEALTH_CASES: 'SIGNS',
  SKIN_SCAN: 'SKIN',
};

/** Label, value and the line under the label for each scored group, in the order of the design. */
const GROUPS: {
  kind: Kind;
  label: string;
  value: (i: Index) => string;
  note: (i: Index) => string | null;
}[] = [
  {
    kind: 'TEMPERATURE',
    get label() {
      return t`Nhiệt độ`;
    },
    value: (i) => (i.temperature ? celsius(i.temperature.celsius) : t`Chưa đo`),
    note: (i) =>
      i.temperature
        ? `${i.temperature.observedAt.slice(11, 16)} ${daysAgo(i.temperature.observedAt)} · ${tempBand(i.temperature.celsius)}`
        : t`trong 14 ngày`,
  },
  {
    kind: 'DAILY_GAIN',
    get label() {
      return t`Tăng trọng 30 ngày`;
    },
    value: (i) =>
      i.dailyGain ? t`${decimal(i.dailyGain.kgPerDay)} kg/ngày` : t`Chưa đủ 2 lần cân`,
    note: () => t`mục tiêu từ ${decimal(GAIN_TARGET)}`,
  },
  {
    kind: 'HEALTH_CASES',
    get label() {
      return t`Bệnh đang theo dõi`;
    },
    value: (i) => (i.cases.worst ? SEVERITY_LABEL[i.cases.worst] : t`Không`),
    note: (i) => i.cases.symptoms,
  },
  {
    kind: 'VACCINATION',
    get label() {
      return t`Tiêm phòng`;
    },
    value: (i) =>
      i.vaccination == null
        ? t`Chưa có lịch`
        : i.vaccination.overdue > 0
          ? t`Trễ ${i.vaccination.overdue} mũi`
          : t`Đúng lịch`,
    note: (i) =>
      i.vaccination?.nextVaccine
        ? `${i.vaccination.nextVaccine}${i.vaccination.nextDate ? t` · hạn ${dayMonth(i.vaccination.nextDate)}` : ''}`
        : null,
  },
  {
    kind: 'SKIN_SCAN',
    get label() {
      return t`Da · quét AI`;
    },
    value: (i) =>
      i.skinScan
        ? `${i.skinScan.label === 'HEALTHY' ? t`Khoẻ` : t`Nghi ${i.skinScan.label}`} · ${daysAgo(i.skinScan.analyzedAt)}`
        : t`Chưa quét`,
    // The model's confidence is 0–100 (older reads gave 0–1).
    note: (i) =>
      i.skinScan
        ? `AI ${Math.round(i.skinScan.confidence <= 1 ? i.skinScan.confidence * 100 : i.skinScan.confidence)}%`
        : t`trong 30 ngày`,
  },
];

/** Thông số: the groups the cow measures now; Theo dõi: how it is going over time. */
const MEASURED: Kind[] = ['TEMPERATURE', 'SKIN_SCAN'];
const WATCHED: Kind[] = ['DAILY_GAIN', 'HEALTH_CASES', 'VACCINATION'];

const Row: React.FC<{ label: string; children: React.ReactNode }> = ({ label, children }) => (
  <div className="flex min-h-[50px] items-center justify-between gap-3 px-4">
    <span className="text-base text-ink">{label}</span>
    {children}
  </div>
);

interface CowPanelProps {
  sheet: SheetCow;
  ageMonths?: number | null;
  /** Farm intake date (yyyy-mm-dd). */
  entryDate?: string;
  onChangeSlot?: () => void;
  onIsolate?: () => void;
  /** Owners give a worker a task about this animal. */
  onAssign?: () => void;
  onHistory: () => void;
}

/** The selected animal (design: BarnDetail board): score, status, weight and each scored health group. */
export const CowPanel: React.FC<CowPanelProps> = ({
  sheet,
  ageMonths,
  entryDate,
  onChangeSlot,
  onIsolate,
  onAssign,
  onHistory,
}) => {
  const { t } = useLingui();
  const { cow, lot, tone } = sheet;
  const index = cow.healthIndex;
  const entered = entryDate
    ? `${entryDate.slice(8, 10)}/${entryDate.slice(5, 7)}/${entryDate.slice(0, 4)}`
    : null;
  const meta = [
    lot.name,
    SEX_LABEL[cow.sex],
    ageMonths != null ? t`${ageMonths} tháng` : null,
    entered ? t`vào trại ${entered}` : null,
  ]
    .filter(Boolean)
    .join(' · ');
  // The latest scan whatever its age, for its photo; the index scores one of the last 30 days only.
  const skin = cow.lastSkinScan;
  const byKind = (k: Kind) => GROUPS.find((g) => g.kind === k)!;
  const lostIn = (kinds: Kind[]) => {
    const n = index.factors.filter(
      (f) => kinds.includes(f.kind) && f.points != null && f.points < f.maxPoints,
    ).length;
    return (
      <span className={n ? 'text-[#b45309]' : ''}>{n ? t`${n} nhóm bị trừ điểm` : t`Đủ điểm`}</span>
    );
  };
  const w = cow.waiting;
  // When the readings waiting were taken: the line under each value they stand in for.
  const heldHour = w?.measuredAt.slice(11, 16) ?? '';
  const heldDay = w ? daysAgo(w.measuredAt) : '';
  const heldAt = w ? t`chờ duyệt · ${heldHour} ${heldDay}` : null;
  /** One scored group: its label and note, what the record (or the readings waiting) say, and its points. */
  const group = (g: (typeof GROUPS)[number]) => {
    const factor = index.factors.find((f) => f.kind === g.kind);
    const readout = WAITS[g.kind];
    // Thông số shows the whole of the latest readings waiting (red what they say is not well, green the rest); Theo dõi
    // only what they say is not well.
    const glow =
      readout == null
        ? null
        : MEASURED.includes(g.kind)
          ? waitGlow(cow, readout)
          : cow.pending.includes(readout)
            ? { value: glowValue }
            : null;
    const waits = glow != null;
    // What the waiting readings saw, in place of the record's value.
    const seen =
      !waits || !w
        ? null
        : g.kind === 'TEMPERATURE' && w.temperature != null
          ? celsius(w.temperature)
          : g.kind === 'SKIN_SCAN' && w.scanLabel
            ? `${w.scanLabel === 'LSD' ? t`Nghi LSD` : t`Khoẻ`} ${Math.round(w.scanConfidence ?? 0)}%`
            : g.kind === 'DAILY_GAIN' && w.weightKg != null && cow.latestWeightKg != null
              ? `${w.weightKg >= cow.latestWeightKg ? '+' : '−'}${Math.abs(w.weightKg - cow.latestWeightKg).toLocaleString('vi-VN', { maximumFractionDigits: 1 })} kg`
              : g.kind === 'HEALTH_CASES' && w.signs
                ? w.signs
                : null;
    const lost = factor?.points != null && factor.points < factor.maxPoints;
    const note =
      waits && seen && MEASURED.includes(g.kind)
        ? heldAt
        : g.kind === 'SKIN_SCAN' && !index.skinScan && skin
          ? t`ảnh gần nhất ${daysAgo(skin.analyzedAt)}`
          : g.note(index);
    return (
      <div
        key={g.kind}
        className="grid min-h-[52px] grid-cols-[minmax(0,1fr)_auto] items-center gap-3 px-4 py-2"
      >
        <span className="flex min-w-0 items-center gap-3">
          {g.kind === 'SKIN_SCAN' && waits && w?.scanLabel ? (
            // The skin set of the readings waiting.
            <WorkPhotoSet
              taskId={w.taskId}
              source="READINGS"
              cattleId={cow.id}
              code={cow.code}
              compact
              counted={false}
            />
          ) : (
            g.kind === 'SKIN_SCAN' &&
            skin &&
            (skin.workTaskId ? (
              // The latest scan's whole photo set: the Cập nhật thông số or the intake it was taken for.
              <WorkPhotoSet
                taskId={skin.workTaskId}
                source={skin.source === 'INTAKE' ? 'INTAKE' : 'READINGS'}
                cattleId={cow.id}
                code={cow.code}
                compact
                counted={false}
              />
            ) : (
              <ScanThumb
                scan={{ id: skin.id, label: skin.label, reasons: [] }}
                source={skin.source}
                size={44}
                radius={10}
              />
            ))
          )}
          <span className="flex min-w-0 flex-col gap-px">
            <span className="text-base text-ink">{g.label}</span>
            {note && <span className="truncate text-[13px] text-ink-muted">{note}</span>}
          </span>
        </span>
        <span className="flex flex-col items-end gap-px">
          <span
            className={`text-right text-base ${glow && seen ? glow.value : lost ? 'text-[#b45309]' : 'text-ink-muted'}`}
          >
            {seen ?? g.value(index)}
          </span>
          <span
            className={`text-[12.5px] font-bold tabular-nums ${lost ? 'text-[#b45309]' : 'text-ink-placeholder'}`}
          >
            {factor?.points != null ? `${factor.points}/${factor.maxPoints}` : '—'}
          </span>
        </span>
      </div>
    );
  };

  const condition = waitGlow(cow, 'SIGNS');
  const weight = waitGlow(cow, 'WEIGHT');

  return (
    <aside
      aria-label={t`Bò ${cow.code}`}
      className={`${STATUS_COLOR[tone]} ${panelClass} flex min-h-0 flex-col bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))]`}
    >
      <header
        className={`flex min-h-20 shrink-0 items-center gap-3 py-3 pl-[18px] pr-4 ${brandHeaderClass}`}
      >
        <span
          title={t`Điểm sức khoẻ`}
          className="flex h-[46px] w-[46px] shrink-0 items-center justify-center rounded-[13px] bg-white/18 text-[19px] font-extrabold tabular-nums"
        >
          {index.score ?? '—'}
        </span>
        <span className="flex min-w-0 flex-1 flex-col gap-0.5">
          <strong className="font-mono text-xl leading-6 font-extrabold">{cow.code}</strong>
          <span className="line-clamp-2 text-[13px] leading-[17px] text-white/80">{meta}</span>
        </span>
      </header>

      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto px-4 pb-5 pt-4 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
        {/* Thông số: what the cow measures now, each scored group with its points. */}
        <IosSection title={t`Thông số`} aside={lostIn(MEASURED)}>
          <Row label={t`Tình trạng`}>
            <span className="flex flex-col items-end gap-px">
              {/* The condition the readings waiting saw (Khoẻ, or the signs), until the owner decides. */}
              {condition && w ? (
                <>
                  <span
                    className={`max-w-[220px] truncate text-right text-base ${condition.value}`}
                  >
                    {w.healthy ? t`Khoẻ` : (w.signs ?? t`Không khoẻ`)}
                  </span>
                  <span className="text-[12.5px] text-ink-muted">{heldAt}</span>
                </>
              ) : (
                <span
                  className={`inline-flex items-center gap-[7px] text-base ${tone === 'ok' ? 'text-ink-muted' : 'text-[var(--c)]'}`}
                >
                  <StatusGlyph tone={tone} size={17} />
                  {STATUS_LABEL[tone]}
                </span>
              )}
              {/* Kept apart: the cow's state, whatever its barn is for. */}
              {cow.isolation && (
                <span className="inline-flex items-center gap-1 text-[13px] font-semibold text-danger">
                  <ShieldPlus className="h-3.5 w-3.5" aria-hidden />
                  {cow.isolation === 'IN_PLACE' ? t`Cách ly tại chỗ` : t`Đang cách ly`}
                </span>
              )}
            </span>
          </Row>
          {group(byKind('TEMPERATURE'))}
          <Row label={t`Cân nặng`}>
            <span className="flex flex-col items-end">
              <span
                className={`text-base tabular-nums ${weight && w?.weightKg != null ? weight.value : 'font-semibold text-ink'}`}
              >
                {/* Waiting readings are the cow's state until the owner decides. */}
                {weight && w?.weightKg != null
                  ? `${w.weightKg.toLocaleString('vi-VN', { maximumFractionDigits: 1 })} kg`
                  : cow.latestWeightKg != null
                    ? `${cow.latestWeightKg.toLocaleString('vi-VN', { maximumFractionDigits: 0 })} kg`
                    : '—'}
              </span>
              <span className="text-[12.5px] text-ink-muted">
                {weight && w?.weightKg != null
                  ? heldAt
                  : cow.lastWeighedAt
                    ? t`cân ${daysAgo(cow.lastWeighedAt)}`
                    : t`chưa cân`}
              </span>
            </span>
          </Row>
          {group(byKind('SKIN_SCAN'))}
        </IosSection>

        {/* Theo dõi: how the cow is going over time. */}
        <IosSection title={t`Theo dõi`} aside={lostIn(WATCHED)}>
          {WATCHED.map((k) => group(byKind(k)))}
        </IosSection>

        <IosSection title={t`Thao tác`}>
          {onAssign && (
            <button type="button" onClick={onAssign} className={actionRowClass}>
              <span className="inline-flex items-center gap-3">
                <ActionIcon color="var(--color-brand)">
                  <ClipboardCheck className="h-4 w-4" />
                </ActionIcon>

                <Trans>Giao việc cho con này</Trans>
              </span>
              <ChevronRight className="h-4 w-4 text-ink-placeholder" aria-hidden />
            </button>
          )}
          {onChangeSlot && (
            <button type="button" onClick={onChangeSlot} className={actionRowClass}>
              <span className="inline-flex items-center gap-3">
                <ActionIcon color="#0f766e">
                  <Grid2x2 className="h-4 w-4" />
                </ActionIcon>

                <Trans>Đổi ô</Trans>
              </span>
              <ChevronRight className="h-4 w-4 text-ink-placeholder" aria-hidden />
            </button>
          )}
          {onIsolate && (
            <button type="button" onClick={onIsolate} className={`${actionRowClass} text-danger`}>
              <span className="inline-flex items-center gap-3">
                <ActionIcon color="var(--color-danger)">
                  <ShieldAlert className="h-4 w-4" />
                </ActionIcon>

                <Trans>Đưa vào chuồng cách ly</Trans>
              </span>
              <ChevronRight className="h-4 w-4 text-ink-placeholder" aria-hidden />
            </button>
          )}
          <Link to={`/app/cattle/${cow.id}`} className={actionRowClass}>
            <span className="inline-flex items-center gap-3">
              <ActionIcon color="#7c3aed">
                <Layers className="h-4 w-4" />
              </ActionIcon>

              <Trans>Mở bản sao số</Trans>
            </span>
            <ChevronRight className="h-4 w-4 text-ink-placeholder" aria-hidden />
          </Link>
          <button type="button" onClick={onHistory} className={actionRowClass}>
            <span className="inline-flex items-center gap-3">
              <ActionIcon color="#64748b">
                <ChartLine className="h-4 w-4" />
              </ActionIcon>

              <Trans>Lịch sử con này</Trans>
            </span>
            <ChevronRight className="h-4 w-4 text-ink-placeholder" aria-hidden />
          </button>
        </IosSection>
      </div>
    </aside>
  );
};
