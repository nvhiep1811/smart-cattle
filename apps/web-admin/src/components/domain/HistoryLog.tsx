import { Trans, useLingui } from '@lingui/react/macro';
import React from 'react';
import {
  ArrowRightLeft,
  BadgeDollarSign,
  Ban,
  CircleAlert,
  ClipboardCheck,
  Loader2,
  LogIn,
  LogOut,
  Pill,
  Scale,
  Stethoscope,
  Syringe,
  Thermometer,
  Truck,
  type LucideIcon,
} from 'lucide-react';
import type { HistoryEvent } from '@/api/tenant/history';
import { WorkPhotoSet } from './WorkPhotoSet';

// A cow's or a lot's history as the owner audits it: newest first, each record with its time, a tinted icon for its
// kind, what happened, its detail and who recorded it. Shared by Đàn bò (lot and cow logs) and Chuồng trại.

const HISTORY_LOOK: Record<HistoryEvent['kind'], { icon: LucideIcon; color: string }> = {
  INTAKE: { icon: Truck, color: '#4b5d8a' },
  JOIN: { icon: LogIn, color: '#4b5d8a' },
  LEAVE: { icon: LogOut, color: '#71717a' },
  WEIGH: { icon: Scale, color: '#0f766e' },
  TEMP: { icon: Thermometer, color: '#0369a1' },
  READINGS: { icon: ClipboardCheck, color: '#00875a' },
  REPORT: { icon: CircleAlert, color: '#dc2626' },
  CASE: { icon: Stethoscope, color: '#ea580c' },
  TREAT: { icon: Pill, color: '#ea580c' },
  VACCINE: { icon: Syringe, color: '#7c3aed' },
  MOVE: { icon: ArrowRightLeft, color: '#0369a1' },
  SALE: { icon: BadgeDollarSign, color: '#15803d' },
  EXIT: { icon: Ban, color: '#475569' },
};

const dmy = (d: string) => `${d.slice(8, 10)}/${d.slice(5, 7)}/${d.slice(0, 4)}`;

/** "Tháng 11/2026" for a month caption. */
const monthOf = (at: string) => `${at.slice(5, 7)}/${at.slice(0, 4)}`;

/** A history, flat on its sheet: the time, the kind's tinted icon, what happened, its detail and who recorded it. */
export const HistoryLog: React.FC<{
  events: HistoryEvent[] | undefined;
  loading: boolean;
  failed: boolean;
  onCow?: (id: string) => void;
  /** Captions each month (Tháng 11/2026), for long single-cow logs. */
  byMonth?: boolean;
}> = ({ events, loading, failed, onCow, byMonth = false }) => {
  const { t } = useLingui();
  if (loading)
    return (
      <div className="flex min-h-24 items-center justify-center">
        <Loader2 className="h-5 w-5 animate-spin text-ink-muted" aria-hidden />
      </div>
    );
  if (failed)
    return (
      <p className="m-0 px-5 py-4 text-[14px] text-danger">
        <Trans>Chưa tải được lịch sử.</Trans>
      </p>
    );
  if (!events?.length)
    return (
      <p className="m-0 px-5 py-4 text-[14px] text-ink-muted">
        <Trans>Chưa có ghi nhận nào.</Trans>
      </p>
    );
  return (
    <ol className="m-0 list-none p-0">
      {events.map((e, i) => {
        const look = HISTORY_LOOK[e.kind] ?? HISTORY_LOOK.CASE;
        const Icon = look.icon;
        const month = monthOf(e.at);
        const caption = byMonth && (i === 0 || monthOf(events[i - 1].at) !== month);
        return (
          <React.Fragment key={`${e.at}-${i}`}>
            {caption && (
              <li className="sticky top-0 z-10 border-b border-line bg-[color-mix(in_srgb,var(--color-surface-sunken)_80%,var(--color-surface))] px-5 py-2 text-[13px] font-semibold text-ink-muted backdrop-blur">
                {t`Tháng ${month}`}
              </li>
            )}
            <li className="flex gap-3.5 border-b border-line px-5 py-3 last:border-b-0">
              <span className="flex w-[76px] shrink-0 flex-col pt-0.5 text-[13px] font-semibold tabular-nums text-ink">
                {e.at.slice(11, 16)}
                <span className="text-[11.5px] font-medium text-ink-muted">{dmy(e.at)}</span>
              </span>
              <span
                aria-hidden
                className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-[9px]"
                style={{
                  color: look.color,
                  background: `color-mix(in srgb, ${look.color} 12%, var(--color-surface))`,
                }}
              >
                <Icon className="h-4 w-4" />
              </span>
              <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                {e.cattleId && onCow ? (
                  <button
                    type="button"
                    onClick={() => onCow(e.cattleId!)}
                    className="cursor-pointer border-0 bg-transparent p-0 text-left text-[14.5px] font-semibold text-ink hover:underline"
                  >
                    {e.title}
                  </button>
                ) : (
                  <span className="text-[14.5px] font-semibold text-ink">{e.title}</span>
                )}
                {e.detail && (
                  <span className="text-[13px] leading-[18px] text-ink-muted">{e.detail}</span>
                )}
                {/* The photos of a check or of the intake, as one set: AI scans and plain photos. */}
                {(e.kind === 'READINGS' || e.kind === 'INTAKE') && e.taskId && (
                  <span className="mt-1.5 mb-0.5">
                    <WorkPhotoSet
                      taskId={e.taskId}
                      source={e.kind === 'INTAKE' ? 'INTAKE' : 'READINGS'}
                      cattleId={e.cattleId ?? undefined}
                      code={e.cattleCode ?? ''}
                      compact
                    />
                  </span>
                )}
                {e.by && <span className="text-[12.5px] text-ink-muted">{e.by}</span>}
              </span>
            </li>
          </React.Fragment>
        );
      })}
    </ol>
  );
};
