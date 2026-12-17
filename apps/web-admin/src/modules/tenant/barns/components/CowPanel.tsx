import { useLingui } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React from 'react';
import { brandHeaderClass, panelClass } from '@/components/ui/classes';
import { ActionFooter } from '@/components/ui/ActionFooter';
import { IosSection } from '@/components/ui/IosPanel';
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
import { ConditionRow } from '@/components/domain/ConditionRow';
import { splitSigns } from '@/components/domain/conditionSigns';
import {
  useHealthCase,
  useHealthCases,
  useHealthSigns,
} from '@/hooks/queries/tenant/useHealthCases';
import { SeverityRow } from '@/modules/tenant/health/components/SeverityRow';
import { useCareTemplates } from '@/hooks/queries/tenant/useCareTemplates';
import { WorkPhotoSet } from '@/components/domain/WorkPhotoSet';
import { Link } from 'react-router-dom';
import type { SlotCattle } from '@/api/tenant/barns';
import {
  GAIN_TARGET,
  SEX_LABEL,
  STATUS_COLOR,
  STATUS_LABEL,
  daysAgo,
  decimal,
  type SheetCow,
} from '../barnLabels';
import { waitGlow } from '@/components/ui/waitGlow';

type Index = SlotCattle['healthIndex'];
type Kind = Index['factors'][number]['kind'];

/** "2026-10-08" → "08-10"; a local date-time keeps its date part. */
const dayMonth = (date: string) => `${date.slice(8, 10)}-${date.slice(5, 7)}`;

/** Unified cattle temperature bands: normal 38.0–39.4 °C, fever 39.5–39.9 °C (amber), high fever >= 40.0 °C (red). */
const TEMP_FEVER = 39.5;
const TEMP_HIGH_FEVER = 40;
const amber = 'text-[#b45309] dark:text-[#fbbf24]';
const tempTone = (c: number) =>
  c >= TEMP_HIGH_FEVER ? 'text-danger' : c >= TEMP_FEVER ? amber : '';

/** The health index's groups, short, in the order of the score section. */
const FACTOR_LABEL: Record<Kind, string> = {
  get TEMPERATURE() {
    return t`Nhiệt`;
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
    return t`Da`;
  },
};
const FACTOR_ORDER: Kind[] = [
  'TEMPERATURE',
  'DAILY_GAIN',
  'HEALTH_CASES',
  'SKIN_SCAN',
  'VACCINATION',
];

/** A label and its value on one row (the review panels' row): value right-aligned, bold, coloured only when not well. */
const Row: React.FC<{ label: string; children: React.ReactNode }> = ({ label, children }) => (
  <div className="flex min-h-12 items-center justify-between gap-4 px-4 py-2.5 text-[14.5px]">
    <span className="shrink-0 text-ink-muted">{label}</span>
    <span className="flex min-w-0 items-center justify-end gap-2 text-right font-semibold text-ink">
      {children}
    </span>
  </div>
);

/** When a value was taken, quiet beside it: "2 ngày trước". */
const Ago: React.FC<{ children: React.ReactNode }> = ({ children }) => (
  <span className="shrink-0 text-[12.5px] font-normal text-ink-muted">{children}</span>
);

/** A status said as a coloured dot and word (never a tinted box). */
const Dot: React.FC<{ color: string; children: React.ReactNode }> = ({ color, children }) => (
  <span className="inline-flex items-center gap-1.5" style={{ color }}>
    <span aria-hidden className="h-2 w-2 rounded-full" style={{ background: color }} />
    {children}
  </span>
);

const RANK: Record<string, number> = { SEVERE: 0, MODERATE: 1, MILD: 2 };

interface CowPanelProps {
  sheet: SheetCow;
  /** The barn the cow stands in: where it is kept apart when isolated. */
  barnName?: string;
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
  barnName,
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
  const w = cow.waiting;
  // Readings the owner has not decided yet are the cow's state until then: their values stand in, glowing.
  const heldHour = w?.measuredAt.slice(11, 16) ?? '';
  const heldDay = w ? daysAgo(w.measuredAt) : '';
  const heldAt = w ? t`Chờ duyệt · ${heldHour} ${heldDay}` : null;
  const tempGlow = w?.temperature != null ? waitGlow(cow, 'TEMPERATURE') : null;
  const weightGlow = w?.weightKg != null ? waitGlow(cow, 'WEIGHT') : null;
  const signsGlow = w ? waitGlow(cow, 'SIGNS') : null;
  const skinGlow = w?.scanLabel ? waitGlow(cow, 'SKIN') : null;
  const temp = tempGlow ? w!.temperature : (index.temperature?.celsius ?? null);
  const weightKg = weightGlow ? w!.weightKg : cow.latestWeightKg;
  const gain = index.dailyGain?.kgPerDay ?? null;
  const vac = index.vaccination;
  const nextShot = vac?.nextDate ? dayMonth(vac.nextDate) : null;
  const scanLabel = skinGlow ? w!.scanLabel : (index.skinScan?.label ?? skin?.label ?? null);
  const rawConf = skinGlow
    ? w!.scanConfidence
    : (index.skinScan?.confidence ?? skin?.confidence ?? null);
  // The model's confidence is 0–100 (older reads gave 0–1).
  const conf = rawConf == null ? null : Math.round(rawConf <= 1 ? rawConf * 100 : rawConf);
  const signs = signsGlow
    ? w!.healthy
      ? null
      : (w!.signs ?? null)
    : // The case keeps where its signs came from in front ("Cập nhật thông số khẩn: …"); the row says only the signs.
      (index.cases.symptoms?.replace(/^[^:]{1,40}:\s*/, '') ?? null);
  // The signs as the picker ticked them, read back from the record's text against the farm's sign list.
  const signBook = useHealthSigns().data;
  // The cow's open case in the book (the worst if several): its name, level and readings.
  const openCase = (useHealthCases('OPEN').data ?? [])
    .filter((x) => x.cattleId === cow.id)
    .sort((a, b) => RANK[a.severity ?? 'MILD'] - RANK[b.severity ?? 'MILD'])[0];
  const caseDetail = useHealthCase(openCase?.id).data;
  // The illness is the one the applied treatment plan treats; before any plan, the owner's diagnosis if written.
  const plans = useCareTemplates('CATTLE').data;
  const illness =
    (openCase?.planName
      ? plans?.find((p) => p.name === openCase.planName)?.protocol?.disease
      : null) ??
    openCase?.diagnosis ??
    null;
  // Until the list comes, each part stands whole rather than split at a comma that may be inside a label.
  const ticked = signBook
    ? splitSigns(
        signs,
        signBook.map((x) => x.label),
      )
    : { signs: signs ? [signs] : [], others: [] };
  const lost = index.factors.some((f) => f.points != null && f.points < f.maxPoints);

  return (
    <aside
      aria-label={t`Bò ${{ cattleCode: cow.code }}`}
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
        {/* Thông tin: where the cow stands — its state, where it is kept apart, the illness being followed. */}
        <IosSection title={t`Thông tin`}>
          <Row label={t`Sức khoẻ`}>
            <Dot color="var(--c)">{STATUS_LABEL[tone]}</Dot>
          </Row>
          {cow.isolation && (
            <Row label={t`Vị trí cách ly`}>
              <span className="inline-flex items-center gap-1.5 text-danger">
                <ShieldPlus className="h-4 w-4" aria-hidden />
                {barnName ?? t`Chuồng cách ly`}
              </span>
            </Row>
          )}
          {/* The illness followed: the one its applied plan treats (or no plan yet), opening its case in the book. */}
          {openCase ? (
            <Link
              to={`/app/health?id=${openCase.id}`}
              className="flex min-h-12 items-center justify-between gap-4 px-4 py-2.5 text-[14.5px] no-underline hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus"
            >
              <span className="shrink-0 text-ink-muted">{t`Bệnh đang theo dõi`}</span>
              <span className="flex min-w-0 items-center gap-1.5">
                {illness ? (
                  <span className="min-w-0 truncate font-semibold text-ink">{illness}</span>
                ) : (
                  <span className="text-ink-muted">{t`Chưa áp phác đồ`}</span>
                )}
                <ChevronRight className="h-4 w-4 shrink-0 text-ink-placeholder" aria-hidden />
              </span>
            </Link>
          ) : (
            <Row label={t`Bệnh đang theo dõi`}>
              <span className="font-normal text-ink-muted">{t`Không có`}</span>
            </Row>
          )}
          {/* How serious, with the points that made it. */}
          {openCase && (
            <SeverityRow
              label={t`Mức độ nghiêm trọng`}
              severity={openCase.severity ?? index.cases.worst}
              readingIds={caseDetail?.readings ?? []}
            />
          )}
        </IosSection>

        {/* Số đo: the cow's readings in the review queue's order; undecided ones stand in, glowing. */}
        <IosSection
          title={t`Số đo`}
          aside={heldAt ? <span className="text-brand-ink">{heldAt}</span> : undefined}
        >
          <Row label={t`Nhiệt`}>
            {temp != null ? (
              <>
                <span className={`tabular-nums ${tempGlow ? tempGlow.value : tempTone(temp)}`}>
                  {decimal(temp, 1)} °C
                </span>
                {!tempGlow && index.temperature && (
                  <Ago>{daysAgo(index.temperature.observedAt)}</Ago>
                )}
              </>
            ) : (
              <span className="font-normal text-ink-muted">{t`Chưa đo`}</span>
            )}
          </Row>
          <Row label={t`Cân`}>
            {weightKg != null ? (
              <>
                <span className={`tabular-nums ${weightGlow ? weightGlow.value : ''}`}>
                  {weightKg.toLocaleString('vi-VN', { maximumFractionDigits: 1 })} kg
                </span>
                {!weightGlow && cow.lastWeighedAt && <Ago>{daysAgo(cow.lastWeighedAt)}</Ago>}
              </>
            ) : (
              <span className="font-normal text-ink-muted">{t`Chưa cân`}</span>
            )}
          </Row>
          <Row label={t`Tăng trọng 30 ngày`}>
            {gain != null ? (
              <span className={`tabular-nums ${gain < GAIN_TARGET ? amber : ''}`}>
                {t`${{ gain: decimal(gain) }} kg/ngày`}
              </span>
            ) : (
              <span className="font-normal text-ink-muted">{t`Chưa đủ 2 lần cân`}</span>
            )}
          </Row>
          <ConditionRow
            signs={ticked.signs}
            others={ticked.others}
            healthy={!!signsGlow && !!w?.healthy}
            tone={signsGlow ? signsGlow.value : 'text-danger'}
            empty={
              signsGlow && w?.healthy === false ? (
                <span className={`font-semibold ${signsGlow.value}`}>{t`Không khoẻ`}</span>
              ) : (
                <span className="font-normal text-ink-muted">{t`Không ghi nhận`}</span>
              )
            }
          />
          {/* The skin: what the AI read, then the photo set it came from. */}
          <Row label={t`Ảnh da`}>
            {scanLabel ? (
              <span
                className={
                  skinGlow ? skinGlow.value : scanLabel === 'LSD' ? 'text-danger' : 'text-brand-ink'
                }
              >
                {scanLabel === 'LSD' ? t`Nghi LSD` : t`Khoẻ`}
                {conf != null && <span className="font-normal"> · {conf}%</span>}
              </span>
            ) : (
              <span className="font-normal text-ink-muted">{t`Chưa quét`}</span>
            )}
            {skinGlow ? (
              <WorkPhotoSet
                taskId={w!.taskId}
                source="READINGS"
                cattleId={cow.id}
                code={cow.code}
                compact
                counted={false}
              />
            ) : skin?.workTaskId ? (
              <WorkPhotoSet
                taskId={skin.workTaskId}
                source={skin.source === 'INTAKE' ? 'INTAKE' : 'READINGS'}
                cattleId={cow.id}
                code={cow.code}
                compact
                counted={false}
              />
            ) : (
              skin && (
                <ScanThumb
                  scan={{ id: skin.id, label: skin.label, reasons: [] }}
                  source={skin.source}
                  size={32}
                  radius={8}
                />
              )
            )}
          </Row>
          <Row label={t`Tiêm phòng`}>
            {vac == null ? (
              <span className="font-normal text-ink-muted">{t`Chưa có lịch`}</span>
            ) : vac.overdue > 0 ? (
              <span className="text-danger">{t`Trễ ${{ overdue: vac.overdue }} mũi`}</span>
            ) : (
              <>
                <span>{t`Đúng lịch`}</span>
                {nextShot && <Ago>{t`mũi tới ${nextShot}`}</Ago>}
              </>
            )}
          </Row>
        </IosSection>

        {/* Điểm sức khoẻ: each group's points as a short bar; amber where points were lost. */}
        <IosSection
          title={t`Điểm sức khoẻ`}
          aside={
            <span className={lost ? amber : ''}>
              {index.score != null ? `${index.score}/100` : '—'}
            </span>
          }
        >
          {FACTOR_ORDER.map((kind) => {
            const f = index.factors.find((x) => x.kind === kind);
            if (!f) return null;
            const short = f.points != null && f.points < f.maxPoints;
            const share = f.points != null ? Math.max(0, Math.min(1, f.points / f.maxPoints)) : 0;
            return (
              <div key={kind} className="flex min-h-11 items-center gap-3 px-4 py-2 text-[14.5px]">
                <span className="w-[84px] shrink-0 text-ink-muted">{FACTOR_LABEL[kind]}</span>
                <span
                  aria-hidden
                  className="h-1.5 flex-1 overflow-hidden rounded-full bg-surface-sunken"
                >
                  <span
                    className={`block h-full rounded-full ${short ? 'bg-[#d97706]' : 'bg-brand'}`}
                    style={{ width: `${share * 100}%` }}
                  />
                </span>
                <span
                  className={`w-12 shrink-0 text-right text-[13px] font-semibold tabular-nums ${short ? amber : f.points == null ? 'text-ink-placeholder' : 'text-ink'}`}
                >
                  {f.points != null ? `${f.points}/${f.maxPoints}` : '—'}
                </span>
              </div>
            );
          })}
        </IosSection>
      </div>

      {/* Thao tác: pinned under the body, opening upward. */}
      <ActionFooter
        actions={[
          ...(onAssign
            ? [
                {
                  key: 'assign',
                  icon: ClipboardCheck,
                  color: 'var(--color-brand)',
                  label: t`Giao việc cho con này`,
                  onSelect: onAssign,
                },
              ]
            : []),
          ...(onChangeSlot
            ? [
                {
                  key: 'slot',
                  icon: Grid2x2,
                  color: '#0f766e',
                  label: t`Đổi ô`,
                  onSelect: onChangeSlot,
                },
              ]
            : []),
          {
            key: 'twin',
            icon: Layers,
            color: '#7c3aed',
            label: t`Mở bản sao số`,
            to: `/app/cattle/${cow.id}`,
          },
          {
            key: 'history',
            icon: ChartLine,
            color: '#64748b',
            label: t`Lịch sử con này`,
            onSelect: onHistory,
          },
          ...(onIsolate
            ? [
                {
                  key: 'isolate',
                  icon: ShieldAlert,
                  color: 'var(--color-danger)',
                  label: t`Đưa vào chuồng cách ly`,
                  danger: true,
                  onSelect: onIsolate,
                },
              ]
            : []),
        ]}
      />
    </aside>
  );
};
