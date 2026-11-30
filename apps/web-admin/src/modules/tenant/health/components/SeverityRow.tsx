import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { SquareCheck, Thermometer } from 'lucide-react';
import { useQueries } from '@tanstack/react-query';
import { getTaskReadings } from '@/api/tenant/taskAcceptance';
import { PlainRow, RowPopover } from '@/components/ui/RowPopover';
import { useHealthSigns } from '@/hooks/queries/tenant/useHealthCases';
import { reviewKeys } from '@/hooks/queries/tenant/useTaskReviews';
import { useFarmSession } from '@/hooks/useFarmSession';
import { decimal } from '@/modules/tenant/barns/barnLabels';
import { SEVERITY } from '../healthLabels';
import {
  SEVERITY_FEVER,
  SEVERITY_HIGH_FEVER,
  SEVERITY_POINTS,
  scoreReadings,
  type Severity,
  type SeverityBreakdown,
} from '../severity';

/** A severity as a dot and its word. */
export const SeverityDot: React.FC<{ severity: Severity; children?: React.ReactNode }> = ({
  severity,
  children,
}) => (
  <span className={`inline-flex items-center gap-1.5 font-semibold ${SEVERITY[severity].tone}`}>
    <span
      aria-hidden
      className="h-2 w-2 shrink-0 rounded-full"
      style={{ background: SEVERITY[severity].color }}
    />
    {SEVERITY[severity].label}
    {children}
  </span>
);

const LEVELS: Severity[] = ['MILD', 'MODERATE', 'SEVERE'];

/** The panel: each ticked sign and its points, the temperature, the total, and the scale with the level reached. */
const Breakdown: React.FC<{ b: SeverityBreakdown; when: string | null }> = ({ b, when }) => {
  const { t } = useLingui();
  const plus = (n: number) => (n > 0 ? `+${n}` : '0');
  const midPoints = SEVERITY_POINTS.MODERATE;
  const topPoints = SEVERITY_POINTS.SEVERE;
  const feverAt = decimal(SEVERITY_FEVER, 1);
  const highAt = SEVERITY_HIGH_FEVER;
  const total = b.total;
  const rule: Record<Severity, string> = {
    MILD: t`1 điểm`,
    MODERATE: t`${midPoints} điểm · từ ${feverAt} °C`,
    SEVERE: t`${topPoints} điểm · từ ${highAt} °C · dấu hiệu khẩn`,
  };

  return (
    <div className="flex flex-col">
      <p className="m-0 flex items-baseline justify-between gap-3 px-3 pb-1 pt-1.5 text-[12px] font-semibold text-ink-muted">
        <span>{t`Cách tính`}</span>
        {when && <span className="font-normal tabular-nums">{when}</span>}
      </p>
      <ul className="m-0 flex list-none flex-col p-0">
        {b.lines.map((l) => (
          <li
            key={l.label}
            className="flex min-h-9 items-center gap-2.5 px-3 py-1.5 text-[14px] text-ink"
          >
            <SquareCheck className="h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
            <span className="min-w-0 flex-1">{l.label}</span>
            <span
              className={`shrink-0 font-semibold tabular-nums ${l.points == null ? 'text-danger' : ''}`}
            >
              {l.points == null ? t`khẩn` : plus(l.points)}
            </span>
          </li>
        ))}
        {b.others.map((o) => (
          <li
            key={o}
            className="flex min-h-9 items-center gap-2.5 px-3 py-1.5 text-[14px] text-ink-muted"
          >
            <SquareCheck className="h-4 w-4 shrink-0" aria-hidden />
            <span className="min-w-0 flex-1">{t`Khác: “${o}”`}</span>
            <span className="shrink-0 tabular-nums">0</span>
          </li>
        ))}
        {b.temperature != null && (
          <li className="flex min-h-9 items-center gap-2.5 px-3 py-1.5 text-[14px] text-ink">
            <Thermometer className="h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
            <span className="min-w-0 flex-1 tabular-nums">
              {t`Nhiệt`} {decimal(b.temperature, 1)} °C
            </span>
            <span
              className={`shrink-0 font-semibold tabular-nums ${b.fever === 'high' ? 'text-danger' : ''}`}
            >
              {b.fever === 'high' ? t`khẩn` : plus(b.fever)}
            </span>
          </li>
        )}
      </ul>
      <div className="mx-3 my-1 h-px bg-line" />
      <p className="m-0 flex items-center justify-between px-3 py-1.5 text-[14px] font-semibold text-ink">
        <span>{t`Tổng`}</span>
        <span className="tabular-nums">{t`${total} điểm`}</span>
      </p>
      {b.byUrgency && (
        <p className="m-0 px-3 pb-1 text-[12.5px] text-ink-muted">
          {t`Chưa đủ 2 điểm, nhưng số đo khẩn nên tính Vừa.`}
        </p>
      )}
      <ul className="m-0 mt-1 flex list-none flex-col gap-0.5 rounded-[12px] bg-surface-sunken p-1.5">
        {LEVELS.map((lv) => (
          <li
            key={lv}
            className={`flex items-center gap-3 rounded-[8px] px-2 py-1.5 text-[13px] ${lv === b.result ? 'bg-surface shadow-[0_0_0_1px_var(--color-line)]' : 'opacity-70'}`}
          >
            <span className="w-[64px] shrink-0">
              <SeverityDot severity={lv} />
            </span>
            <span className="text-ink-muted">{rule[lv]}</span>
          </li>
        ))}
      </ul>
    </div>
  );
};

/**
 * Mức độ nghiêm trọng with how it was counted: the row says the level (and the points that made it); opened, a panel
 * over what is below shows each sign's points, the temperature, the total and the scale. The breakdown is of the
 * readings that gave the level (the case keeps its worst); with none, the row says the level only.
 */
export const SeverityRow: React.FC<{
  label: string;
  severity: Severity | null | undefined;
  /** The readings that may have given it, newest first. */
  readingIds: readonly string[];
  /** When nothing is followed. */
  empty?: React.ReactNode;
}> = ({ label, severity, readingIds, empty }) => {
  const { t } = useLingui();
  const farmId = useFarmSession().currentFarmId ?? '';
  const book = useHealthSigns().data;
  const readings = useQueries({
    queries: readingIds.map((id) => ({
      queryKey: reviewKeys.readings(farmId, id),
      queryFn: () => getTaskReadings(farmId, id),
      enabled: !!farmId,
      retry: false,
    })),
  });
  if (!severity)
    return (
      <PlainRow label={label}>
        {empty ?? <span className="font-normal text-ink-muted">—</span>}
      </PlainRow>
    );

  const scored = book
    ? readings.flatMap((q) => (q.data ? [{ r: q.data, b: scoreReadings(q.data, book) }] : []))
    : [];
  // The readings that gave the case its level; else the newest.
  const pick = scored.find((x) => x.b.result === severity) ?? scored[0];
  const pickTotal = pick?.b.total ?? 0;
  const value = (
    <span className="flex min-w-0 items-center gap-1.5">
      <SeverityDot severity={severity}>
        {pick && pick.b.result === severity && (
          <span className="font-normal text-ink-muted tabular-nums"> · {t`${pickTotal} điểm`}</span>
        )}
      </SeverityDot>
    </span>
  );
  if (!pick) return <PlainRow label={label}>{value}</PlainRow>;
  const m = pick.r.measuredAt;
  const when =
    readingIds.length > 1 && m ? `${m.slice(11, 16)} ${m.slice(8, 10)}/${m.slice(5, 7)}` : null;
  return (
    <RowPopover label={label} value={value} panelLabel={t`Cách tính mức độ nghiêm trọng`}>
      <Breakdown b={pick.b} when={when} />
      {pick.b.result !== severity && (
        <p className="m-0 px-3 pt-2 text-[12.5px] text-ink-muted">
          {t`Mức của ca được ghi khác với phiếu này.`}
        </p>
      )}
    </RowPopover>
  );
};
