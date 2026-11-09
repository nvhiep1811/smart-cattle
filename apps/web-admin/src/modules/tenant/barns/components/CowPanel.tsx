import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React from 'react';
import { StatusGlyph } from '@/components/ui/StatusGlyph';
import { brandHeaderClass, groupedListClass, panelClass } from '@/components/ui/classes';
import { ActionIcon, IosSection, actionRowClass } from '@/components/ui/IosPanel';
import {
  ArrowLeftRight,
  ChartLine,
  ChevronRight,
  ClipboardCheck,
  Grid2x2,
  Layers,
  ShieldAlert,
} from 'lucide-react';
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

type Index = SlotCattle['healthIndex'];
type Kind = Index['factors'][number]['kind'];

/** "2026-10-08" → "08-10"; a local date-time keeps its date part. */
const dayMonth = (date: string) => `${date.slice(8, 10)}-${date.slice(5, 7)}`;

const tempBand = (c: number) =>
  c < 38 ? t`thấp` : c <= TEMP_HIGH ? t`bình thường` : c <= 39.8 ? t`hơi cao` : t`sốt`;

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
    note: (i) => (i.skinScan ? `AI ${Math.round(i.skinScan.confidence * 100)}%` : t`trong 30 ngày`),
  },
];

/** iOS grouped list: a white rounded group, rows split by inset hairlines. */
const Group: React.FC<{ children: React.ReactNode }> = ({ children }) => (
  <div className={groupedListClass}>{children}</div>
);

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
  onMove?: () => void;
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
  onMove,
  onChangeSlot,
  onIsolate,
  onAssign,
  onHistory,
}) => {
  const { t } = useLingui();
  const { cow, lot, tone } = sheet;
  const index = cow.healthIndex;
  const meta = [lot.name, SEX_LABEL[cow.sex], ageMonths != null ? t`${ageMonths} tháng` : null]
    .filter(Boolean)
    .join(' · ');
  const deducted = index.factors.filter((f) => f.points != null && f.points < f.maxPoints).length;
  const gain = index.dailyGain;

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
          <span className="truncate text-[13px] text-white/80">{meta}</span>
        </span>
      </header>

      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto px-4 pb-5 pt-4">
        <Group>
          <Row label={t`Tình trạng`}>
            <span
              className={`inline-flex items-center gap-[7px] text-base ${tone === 'ok' ? 'text-ink-muted' : 'text-[var(--c)]'}`}
            >
              <StatusGlyph tone={tone} size={17} />
              {STATUS_LABEL[tone]}
            </span>
          </Row>
          <Row label={t`Cân nặng`}>
            <span className="flex flex-col items-end">
              <span className="text-base font-semibold text-ink tabular-nums">
                {cow.latestWeightKg != null
                  ? `${cow.latestWeightKg.toLocaleString('vi-VN', { maximumFractionDigits: 0 })} kg`
                  : '—'}
              </span>
              <span className="text-[12.5px] text-ink-muted">
                {gain
                  ? t`${gain.gainKg >= 0 ? '+' : ''}${gain.gainKg.toLocaleString('vi-VN', { maximumFractionDigits: 0 })} kg / ${gain.days} ngày`
                  : cow.lastWeighedAt
                    ? t`cân ${daysAgo(cow.lastWeighedAt)}`
                    : t`chưa cân`}
              </span>
            </span>
          </Row>
          <Row label={t`Vào trại`}>
            <span className="text-base text-ink-muted tabular-nums">
              {entryDate
                ? `${entryDate.slice(8, 10)}/${entryDate.slice(5, 7)}/${entryDate.slice(0, 4)}`
                : '—'}
            </span>
          </Row>
        </Group>

        <IosSection
          title={t`Sức khoẻ theo nhóm`}
          aside={
            <span className={deducted ? 'text-[#b45309]' : ''}>
              {deducted ? t`${deducted} nhóm bị trừ điểm` : t`Đủ điểm mọi nhóm`}
            </span>
          }
        >
          {GROUPS.map((g) => {
            const factor = index.factors.find((f) => f.kind === g.kind);
            const lost = factor?.points != null && factor.points < factor.maxPoints;
            const note = g.note(index);
            return (
              <div
                key={g.kind}
                className="grid min-h-[52px] grid-cols-[minmax(0,1fr)_auto] items-center gap-3 px-4 py-2"
              >
                <span className="flex min-w-0 flex-col gap-px">
                  <span className="text-base text-ink">{g.label}</span>
                  {note && <span className="truncate text-[13px] text-ink-muted">{note}</span>}
                </span>
                <span className="flex flex-col items-end gap-px">
                  <span
                    className={`text-right text-base ${lost ? 'text-[#b45309]' : 'text-ink-muted'}`}
                  >
                    {g.value(index)}
                  </span>
                  <span
                    className={`text-[12.5px] font-bold tabular-nums ${lost ? 'text-[#b45309]' : 'text-ink-placeholder'}`}
                  >
                    {factor?.points != null ? `${factor.points}/${factor.maxPoints}` : '—'}
                  </span>
                </span>
              </div>
            );
          })}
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
          {onMove && (
            <button type="button" onClick={onMove} className={actionRowClass}>
              <span className="inline-flex items-center gap-3">
                <ActionIcon color="#0284c7">
                  <ArrowLeftRight className="h-4 w-4" />
                </ActionIcon>

                <Trans>Chuyển chuồng</Trans>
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
