import { useLingui, Trans } from '@lingui/react/macro';
import { t as tr } from '@lingui/core/macro';
import React from 'react';
import { Link } from 'react-router-dom';
import {
  Activity,
  CalendarClock,
  Camera,
  CheckCircle2,
  Circle,
  ClipboardCheck,
  ScanLine,
  Scale,
  Syringe,
  Thermometer,
  TrendingUp,
  Wheat,
} from 'lucide-react';
import type { CattleTwin } from '@/api/tenant/cattleTwin';
import { daysAgo } from '../../barns/barnLabels';
import { Reading, TwinPanel } from './TwinPanel';
import { dayMonth, num, pct, placeOf, scanLabel, shortWhen, vnd } from './twinLabels';

const SEVERITY = {
  get MILD() {
    return tr`nhẹ`;
  },
  get MODERATE() {
    return tr`vừa`;
  },
  get SEVERE() {
    return tr`khẩn`;
  },
} as const;

// ---------------------------------------------------------------- left column

const TEMP_MIN = 37;
const TEMP_MAX = 41;
const tempWord = (c: number) =>
  c < 38 ? tr`Thấp` : c < 39.5 ? tr`Bình thường` : c < 40 ? tr`Sốt` : tr`Sốt cao`;
const tempX = (c: number) =>
  `${Math.min(100, Math.max(0, ((c - TEMP_MIN) / (TEMP_MAX - TEMP_MIN)) * 100))}%`;

export const TemperaturePanel: React.FC<{ twin: CattleTwin }> = ({ twin }) => {
  const { t: tr } = useLingui();
  const [latest, ...before] = twin.temperatures;
  return (
    <TwinPanel icon={Thermometer} title={tr`Nhiệt độ cơ thể`}>
      {latest ? (
        <>
          <Reading value={num(latest.celsius)} unit="°C" />
          <span className="text-xs text-ink-muted">
            {tempWord(latest.celsius)} <Trans>· đo</Trans>{' '}
            {shortWhen(latest.observedAt).split(' · ')[1]} {daysAgo(latest.observedAt)}
          </span>
          <div className="relative mt-2 h-2">
            <div className="absolute inset-0 flex overflow-hidden rounded-full">
              <span className="h-full w-[25%] bg-[#bfdbfe] dark:bg-[#1e3a5f]" />
              <span className="h-full w-[37.5%] bg-[#99f6e4] dark:bg-[#134e4a]" />
              <span className="h-full w-[12.5%] bg-[#fde68a] dark:bg-[#713f12]" />
              <span className="h-full flex-1 bg-[#fecdd3] dark:bg-[#7f1d1d]" />
            </div>
            {before.map((r) => (
              <span
                key={r.observedAt}
                aria-hidden
                className="absolute top-1/2 h-2 w-2 -translate-x-1/2 -translate-y-1/2 rounded-full bg-ink/45"
                style={{ left: tempX(r.celsius) }}
              />
            ))}
            <span
              aria-hidden
              className="absolute top-1/2 h-3.5 w-3.5 -translate-x-1/2 -translate-y-1/2 rounded-full border-2 border-surface bg-ink shadow"
              style={{ left: tempX(latest.celsius) }}
            />
          </div>
          <div className="relative h-4 font-mono text-[10px] text-ink-muted">
            {[37, 38, 39.5, 41].map((t, idx, arr) => (
              <span
                key={t}
                className={`absolute ${idx === 0 ? 'translate-x-0' : idx === arr.length - 1 ? '-translate-x-full' : '-translate-x-1/2'}`}
                style={{ left: tempX(t) }}
              >
                {num(t)}°
              </span>
            ))}
          </div>
          {before.length > 0 && (
            <span className="text-[11px] text-ink-muted">
              {before.length} <Trans>lần đo trước:</Trans>{' '}
              {before.map((r) => `${num(r.celsius)}°`).join(' · ')}
            </span>
          )}
        </>
      ) : (
        <span className="text-sm text-ink-muted">
          <Trans>Chưa đo nhiệt độ</Trans>
        </span>
      )}
    </TwinPanel>
  );
};

/** Weigh-ins as an area sparkline, intake first. */
const Sparkline: React.FC<{ weights: CattleTwin['weights'] }> = ({ weights }) => {
  if (weights.length < 2) return null;
  const w = 260;
  const h = 70;
  const values = weights.map((p) => p.weightKg);
  const min = Math.min(...values);
  const span = Math.max(1, Math.max(...values) - min);
  const pts = weights.map((p, i) => [
    (i / (weights.length - 1)) * w,
    h - 6 - ((p.weightKg - min) / span) * (h - 14),
  ]);
  const line = pts.map(([x, y]) => `${x.toFixed(1)},${y.toFixed(1)}`).join(' ');
  return (
    <div>
      <svg
        viewBox={`0 0 ${w} ${h}`}
        className="h-[70px] w-full"
        preserveAspectRatio="none"
        aria-hidden
      >
        <polygon points={`0,${h} ${line} ${w},${h}`} className="fill-[var(--c)] opacity-15" />
        <polyline
          points={line}
          fill="none"
          strokeWidth="1.5"
          className="stroke-[var(--c)]"
          vectorEffect="non-scaling-stroke"
        />
        {pts.map(([x, y], i) => (
          <circle
            key={i}
            cx={x}
            cy={y}
            r={i === pts.length - 1 ? 3 : 2}
            className="fill-[var(--c)]"
          />
        ))}
      </svg>
      <div className="flex justify-between font-mono text-[10px] text-ink-muted">
        <span>{dayMonth(weights[0].measuredAt)}</span>
        <span>{dayMonth(weights[weights.length - 1].measuredAt)}</span>
      </div>
    </div>
  );
};

export const WeightPanel: React.FC<{ twin: CattleTwin }> = ({ twin }) => {
  const { t: tr } = useLingui();
  const last = twin.weights[twin.weights.length - 1];
  const gained = last && twin.intake.weightKg != null ? last.weightKg - twin.intake.weightKg : null;
  return (
    <TwinPanel icon={Scale} title={tr`Cân nặng`}>
      <div className="flex items-baseline justify-between gap-2">
        <Reading value={last ? num(last.weightKg, 0) : '—'} unit="kg" />
        <span className="text-xs text-ink-muted">
          {twin.weighIns} <Trans>lần cân</Trans>
        </span>
      </div>
      {gained != null && (
        <span className="text-xs text-ink-muted">
          {gained >= 0 ? '+' : ''}
          {num(gained, 0)} <Trans>kg từ khi nhập trại</Trans>
        </span>
      )}
      <Sparkline weights={twin.weights} />
    </TwinPanel>
  );
};

const GAIN_SCALE = 1.2;

export const GainPanel: React.FC<{ twin: CattleTwin }> = ({ twin }) => {
  const { t: tr } = useLingui();
  const g = twin.gain;
  const below = g.kgPerDay != null && g.kgPerDay < g.targetKgPerDay;
  return (
    <TwinPanel
      icon={TrendingUp}
      title={tr`Tăng trọng 30 ngày`}
      aside={
        <Link
          to={`/app/reports?cow=${twin.id}`}
          className="shrink-0 text-[11px] font-bold text-brand-ink no-underline hover:underline"
        >
          {tr`So với lô`}
        </Link>
      }
    >
      <Reading value={g.kgPerDay != null ? num(g.kgPerDay, 2) : '—'} unit={tr`kg/ngày`} />
      <div className="relative mt-1 h-2 rounded-full bg-surface-sunken">
        {g.kgPerDay != null && (
          <span
            className={`absolute inset-y-0 left-0 rounded-full ${below ? 'bg-[#fb7185]' : 'bg-[var(--c)] opacity-70'}`}
            style={{ width: `${Math.min(100, (Math.max(0, g.kgPerDay) / GAIN_SCALE) * 100)}%` }}
          />
        )}
        <span
          aria-hidden
          className="absolute -top-1 h-4 w-0.5 bg-ink"
          style={{ left: `${(g.targetKgPerDay / GAIN_SCALE) * 100}%` }}
        />
      </div>
      <span className="text-xs text-ink-muted">
        {g.kgPerDay == null
          ? tr`Chưa đủ 2 lần cân trong 30 ngày · `
          : below
            ? tr`Dưới mục tiêu `
            : tr`Mục tiêu `}
        {num(g.targetKgPerDay, 2)}
        {g.barnAverageKgPerDay != null && tr` · trung bình chuồng ${num(g.barnAverageKgPerDay, 2)}`}
      </span>
    </TwinPanel>
  );
};

export const FeedPanel: React.FC<{ twin: CattleTwin }> = ({ twin }) => {
  const { t: tr } = useLingui();
  const f = twin.feed;
  const top = f ? Math.max(0.01, ...f.days.map((d) => d.kgPerHead)) : 1;
  return (
    <TwinPanel icon={Wheat} title={twin.barn ? tr`Khẩu phần · ${twin.barn.name}` : tr`Khẩu phần`}>
      {f ? (
        <>
          <div className="flex flex-wrap items-end justify-between gap-x-3 gap-y-2">
            <Reading value={num(f.averageKgPerHead)} unit={tr`kg/con/ngày`} className="min-w-0" />
            <span className="flex h-9 shrink-0 items-end gap-[3px]" aria-hidden>
              {f.days.map((d) => (
                <span
                  key={d.date}
                  className="w-2 rounded-sm bg-[var(--c)] opacity-75 @[1160px]:w-2.5"
                  style={{ height: `${Math.max(8, (d.kgPerHead / top) * 100)}%` }}
                />
              ))}
            </span>
          </div>
          <span className="text-xs text-ink-muted">
            <Trans>Nhật ký cho ăn 7 ngày của chuồng ÷</Trans> {f.headcount} {tr`con`}
          </span>
        </>
      ) : (
        <span className="text-sm text-ink-muted">
          <Trans>Chưa ở chuồng nào</Trans>
        </span>
      )}
    </TwinPanel>
  );
};

// ---------------------------------------------------------------- right column

const Ring: React.FC<{ value: number }> = ({ value }) => {
  const r = 22;
  const c = 2 * Math.PI * r;
  return (
    <svg viewBox="0 0 56 56" className="h-14 w-14 shrink-0 -rotate-90" aria-hidden>
      <circle cx="28" cy="28" r={r} fill="none" strokeWidth="5" className="stroke-line" />
      <circle
        cx="28"
        cy="28"
        r={r}
        fill="none"
        strokeWidth="5"
        strokeLinecap="round"
        strokeDasharray={`${(c * Math.min(100, value)) / 100} ${c}`}
        className="stroke-[var(--c)]"
      />
    </svg>
  );
};

export const SkinScanPanel: React.FC<{ twin: CattleTwin }> = ({ twin }) => {
  const { t: tr } = useLingui();
  const [latest, ...older] = twin.scans;
  return (
    <TwinPanel icon={ScanLine} title={tr`Quét da bằng AI`}>
      {latest ? (
        <>
          <div className="flex items-center gap-3">
            <Ring value={latest.confidence} />
            <span className="flex min-w-0 flex-col">
              <strong className="font-mono text-xl font-extrabold leading-7 text-ink">
                {scanLabel(latest.label)}
              </strong>
              <span className="text-[11px] leading-4 text-ink-muted">
                <Trans>Độ tin cậy</Trans> {pct(latest.confidence)} · {daysAgo(latest.analyzedAt)}
                {latest.location && ` · ${placeOf(latest.location).toLowerCase()}`}
              </span>
            </span>
          </div>
          {older.slice(0, 2).map((s) => (
            <div key={s.id} className="flex justify-between text-[11px] text-ink-muted">
              <span className="font-mono">{dayMonth(s.analyzedAt)}</span>
              <span>
                {scanLabel(s.label)} · {pct(s.confidence)}
              </span>
            </div>
          ))}
          <span className="text-[11px] italic text-ink-muted">
            <Trans>AI chỉ nhận LSD hoặc bình thường · để tham khảo</Trans>
          </span>
        </>
      ) : (
        <div className="flex flex-wrap items-center justify-between gap-2">
          <span className="text-sm text-ink-muted">
            <Trans>Chưa quét</Trans>
          </span>
          {twin.status === 'ACTIVE' && (
            <Link
              to={`/app/tasks?cow=${twin.id}`}
              className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-line-strong bg-surface px-2.5 text-xs font-bold text-brand-ink no-underline hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus"
            >
              <ClipboardCheck className="h-3.5 w-3.5" aria-hidden />
              <Trans>Giao quét da</Trans>
            </Link>
          )}
        </div>
      )}
    </TwinPanel>
  );
};

export const HealthPanel: React.FC<{ twin: CattleTwin; onPhotos: () => void }> = ({
  twin,
  onPhotos,
}) => {
  const { t: tr } = useLingui();
  const latest = twin.cases[0];
  const rows: { at: string; text: string }[] = [];
  for (const c of twin.cases.slice(0, 2)) {
    rows.push({ at: c.observedAt, text: tr`${c.symptoms} · mức ${SEVERITY[c.severity]}` });
    for (const t of c.treatments)
      rows.push({
        at: t.startedAt,
        text: tr`Điều trị: ${t.medicationName}${t.costAmount != null ? ` · ${vnd(t.costAmount)}` : ''}`,
      });
  }
  return (
    <TwinPanel icon={Activity} title={tr`Bệnh & điều trị`}>
      <strong
        className={`text-[15px] leading-5 ${twin.following ? 'text-[var(--c)]' : 'text-ink'}`}
      >
        {twin.following && latest
          ? tr`Đang theo dõi · mức ${SEVERITY[latest.severity]}`
          : tr`Không có bệnh đang theo dõi`}
      </strong>
      <ul className="m-0 flex list-none flex-col gap-1.5 p-0">
        {rows.slice(0, 4).map((r, i) => (
          <li
            key={i}
            className="grid grid-cols-[40px_minmax(0,1fr)_auto] items-start gap-2 text-xs"
          >
            <span className="font-mono text-ink-muted">{dayMonth(r.at)}</span>
            <span className="line-clamp-2 text-ink">{r.text}</span>
            {i === 0 && twin.scans.length > 0 && (
              <button
                type="button"
                onClick={onPhotos}
                aria-label={tr`Xem ${twin.scans.length} ảnh hiện trường`}
                className="inline-flex cursor-pointer items-center gap-1 rounded-md px-1 font-mono text-xs font-bold text-[var(--c)] hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus"
              >
                <Camera className="h-3.5 w-3.5" aria-hidden />
                {twin.scans.length}
              </button>
            )}
          </li>
        ))}
      </ul>
    </TwinPanel>
  );
};

const daysFromToday = (date: string) => {
  const t = new Date();
  const today = Date.UTC(t.getFullYear(), t.getMonth(), t.getDate());
  return Math.round((Date.parse(`${date.slice(0, 10)}T00:00:00Z`) - today) / 86_400_000);
};

export const VaccinePanel: React.FC<{ twin: CattleTwin }> = ({ twin }) => {
  const { t: tr } = useLingui();
  const { given, due } = twin.vaccinations;
  return (
    <TwinPanel icon={Syringe} title={tr`Tiêm phòng`}>
      {given.length === 0 && due.length === 0 ? (
        <span className="text-sm text-ink-muted">
          <Trans>Chưa có lịch tiêm</Trans>
        </span>
      ) : (
        <ul className="m-0 flex list-none flex-col gap-1.5 p-0">
          {given.slice(0, 3).map((v) => (
            <li key={`g-${v.vaccinatedAt}`} className="flex items-center gap-2 text-[13px]">
              <CheckCircle2 className="h-4 w-4 shrink-0 text-[var(--c)]" aria-hidden />
              <span className="flex-1 truncate text-ink">{v.vaccineName}</span>
              <span className="font-mono text-[11px] text-ink-muted">
                {dayMonth(v.vaccinatedAt)}
              </span>
            </li>
          ))}
          {due.slice(0, 2).map((v) => {
            const days = daysFromToday(v.scheduledDate);
            return (
              <li
                key={`d-${v.scheduledDate}-${v.vaccineName}`}
                className="flex items-center gap-2 text-[13px]"
              >
                <Circle
                  className="h-4 w-4 shrink-0 text-ink-muted [stroke-dasharray:3_3]"
                  aria-hidden
                />
                <span className="flex-1 truncate text-ink">{v.vaccineName}</span>
                <span
                  className={`shrink-0 whitespace-nowrap text-[11px] ${days < 0 ? 'font-bold text-danger' : 'text-ink-muted'}`}
                >
                  <Trans>hạn</Trans> {dayMonth(v.scheduledDate)} ·{' '}
                  {days < 0 ? tr`trễ ${-days} ngày` : tr`còn ${days} ngày`}
                </span>
              </li>
            );
          })}
        </ul>
      )}
    </TwinPanel>
  );
};

const PRIORITY: Record<string, string> = {
  get URGENT() {
    return tr`Khẩn`;
  },
  HIGH: 'Cao',
  get NORMAL() {
    return tr`Bình thường`;
  },
  get LOW() {
    return tr`Thấp`;
  },
};

export const UpcomingPanel: React.FC<{ twin: CattleTwin }> = ({ twin }) => {
  const { t: tr } = useLingui();
  return (
    <TwinPanel icon={CalendarClock} title={tr`Sắp tới`}>
      {twin.upcoming.length === 0 ? (
        <span className="text-sm text-ink-muted">
          <Trans>Chưa có việc sắp tới</Trans>
        </span>
      ) : (
        <ul className="m-0 flex list-none flex-col gap-2 p-0">
          {twin.upcoming.slice(0, 3).map((u) => {
            const urgent = u.priority === 'URGENT' || u.priority === 'HIGH';
            return (
              <li
                key={`${u.kind}-${u.at}-${u.title}`}
                className={`flex flex-col gap-0.5 rounded-r-md border-l-2 bg-surface-sunken px-2.5 py-1.5 ${urgent ? 'border-[var(--c)]' : 'border-line-strong'}`}
              >
                <span className="flex items-start justify-between gap-2">
                  <strong className="truncate text-[13px] text-ink">{u.title}</strong>
                  <span
                    className={`shrink-0 font-mono text-[9px] font-bold uppercase tracking-[0.12em] ${urgent ? 'text-[var(--c)]' : 'text-ink-muted'}`}
                  >
                    {u.kind === 'SALE' ? tr`Kế hoạch` : PRIORITY[u.priority ?? 'NORMAL']}
                  </span>
                </span>
                <span className="text-[11px] text-ink-muted">
                  {u.kind === 'SALE'
                    ? `${dayMonth(u.at)}${u.expectedWeightKg != null ? tr` · dự kiến ${num(u.expectedWeightKg, 0)} kg` : ''}`
                    : shortWhen(u.at)}
                </span>
              </li>
            );
          })}
        </ul>
      )}
    </TwinPanel>
  );
};
