import { useLingui } from '@lingui/react/macro';
import { useQueryClient } from '@tanstack/react-query';
import React, { useEffect, useState } from 'react';
import { Layers, ScanLine, Sparkles, Users, Warehouse, type LucideIcon } from 'lucide-react';
import type { AccountMeter } from '@/api/tenant/account';
import { accountKeys } from '@/hooks/queries/tenant/useAccount';
import { formatNumber } from '@/utils/format';
import {
  isWindowMeter,
  meterIncluded,
  meterRatio,
  meterTone,
  nextMeterTick,
  orderedMeters,
  windowCountdown,
  windowHoursOf,
  type MeterTone,
} from '../accountModel';

const ICON: Record<AccountMeter['key'], LucideIcon> = {
  cows: Layers,
  staff: Users,
  scan: ScanLine,
  bot: Sparkles,
  farms: Warehouse,
};

const BAR: Record<MeterTone, string> = {
  ok: 'bg-brand',
  warn: 'bg-warning',
  full: 'bg-danger',
};

/** "Hạn mức đang dùng": one hairline row per allowance. Scan and bot stay two rows (separate pools). */
export const MeterRows: React.FC<{ meters: AccountMeter[]; onSeePlans: () => void }> = ({
  meters,
  onSeePlans,
}) => {
  const { t } = useLingui();
  const client = useQueryClient();
  const [nowMs, setNowMs] = useState(() => Date.now());
  useEffect(() => {
    const resets = meters.map((meter) => meter.resetsAt);
    const delay = nextMeterTick(resets, nowMs);
    if (delay == null) return;
    const timer = window.setTimeout(
      () => {
        const now = Date.now();
        setNowMs(now);
        if (resets.some((at) => at && Date.parse(at) > nowMs && Date.parse(at) <= now)) {
          void client.invalidateQueries({ queryKey: [...accountKeys.all, 'overview'] });
        }
      },
      Math.max(0, nowMs + delay - Date.now()),
    );
    return () => window.clearTimeout(timer);
  }, [client, meters, nowMs]);

  const label = (m: AccountMeter) =>
    m.key === 'cows'
      ? t`Bò`
      : m.key === 'staff'
        ? t`Nhân viên`
        : m.key === 'scan'
          ? t`Quét da AI`
          : m.key === 'bot'
            ? t`Trợ lý AI`
            : t`Trại`;
  const unit = (m: AccountMeter) => {
    if (m.key === 'cows') return t`con`;
    if (m.key === 'staff') return t`người`;
    if (m.key === 'farms') return t`trại`;
    if (isWindowMeter(m)) {
      const hours = windowHoursOf(m);
      return m.key === 'scan' ? t`ảnh / ${hours} giờ` : t`câu / ${hours} giờ`;
    }
    return m.key === 'scan' ? t`ảnh mỗi tháng` : t`câu mỗi tháng`;
  };
  const resetHint = (m: AccountMeter) => {
    const cd = windowCountdown(m.resetsAt, nowMs);
    if (!cd) return null;
    const h = cd.hours;
    const min = cd.minutes;
    return h > 0 ? t`Làm mới sau ${h}g ${min}p` : t`Làm mới sau ${min} phút`;
  };

  return (
    <ul className="m-0 flex list-none flex-col p-0 [&>li]:border-t [&>li]:border-line">
      {orderedMeters(meters).map((m) => {
        const Icon = ICON[m.key];
        const name = label(m);
        const hint = resetHint(m);
        const addonCount =
          m.addonRemaining && m.addonRemaining > 0 ? formatNumber(m.addonRemaining) : null;
        return (
          <li
            key={m.key}
            className="grid min-h-16 grid-cols-[36px_minmax(0,140px)_minmax(0,1fr)_minmax(0,250px)] items-center gap-4 px-6 py-2 max-md:grid-cols-[36px_minmax(0,1fr)_auto]"
          >
            <span
              aria-hidden
              className="flex h-9 w-9 items-center justify-center rounded-[10px] bg-surface-sunken text-brand"
            >
              <Icon className="h-[18px] w-[18px]" />
            </span>
            <span className="flex min-w-0 flex-col">
              <span className="text-[15px] font-semibold text-ink">{name}</span>
              {hint && <span className="text-[12px] text-ink-muted">{hint}</span>}
            </span>
            {meterIncluded(m) ? (
              <>
                {m.limit === null ? (
                  <span className="max-md:hidden" />
                ) : (
                  <span
                    role="progressbar"
                    aria-label={name}
                    aria-valuemin={0}
                    aria-valuemax={m.limit}
                    aria-valuenow={m.used}
                    className="h-2 overflow-hidden rounded bg-surface-sunken max-md:hidden"
                  >
                    <span
                      className={`block h-2 rounded ${BAR[meterTone(m)]}`}
                      style={{ width: `${Math.round(meterRatio(m) * 100)}%` }}
                    />
                  </span>
                )}
                <span className="flex flex-col items-end text-right text-[15px] font-bold tabular-nums text-ink">
                  <span>
                    {formatNumber(m.used)}{' '}
                    <span className="font-medium text-ink-muted">
                      {m.limit === null
                        ? t`không giới hạn`
                        : `/ ${formatNumber(m.limit)} ${unit(m)}`}
                    </span>
                  </span>
                  {addonCount && (
                    <span className="text-[12px] font-semibold text-brand">
                      {t`+${addonCount} lượt bổ sung`}
                    </span>
                  )}
                </span>
              </>
            ) : (
              <>
                <span className="h-2 rounded bg-[repeating-linear-gradient(90deg,var(--color-surface-sunken)_0_6px,transparent_6px_10px)] max-md:hidden" />
                <button
                  type="button"
                  onClick={onSeePlans}
                  className="cursor-pointer border-0 bg-transparent p-0 text-right text-sm font-semibold text-brand"
                >
                  {t`Xem gói có mục này`}
                </button>
              </>
            )}
          </li>
        );
      })}
    </ul>
  );
};
