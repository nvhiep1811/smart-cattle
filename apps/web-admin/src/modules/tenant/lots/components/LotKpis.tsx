import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { CalendarRange, Coins, TrendingUp, Wallet } from 'lucide-react';
import { GlassStat, StatValue } from '@/components/ui/GlassStat';
import { decimal } from '@/modules/tenant/barns/barnLabels';
import { money, type LotTotals } from '../lotLabels';

const Note: React.FC<{ children: React.ReactNode }> = ({ children }) => (
  <span className="truncate text-xs text-ink-muted">{children}</span>
);

/** The lots' numbers as glass widgets (same build as the barns overview); money ones only for the owner. */
export const LotKpis: React.FC<{ totals: LotTotals; owner: boolean }> = ({ totals, owner }) => {
  const { t } = useLingui();
  return (
    <div className="grid shrink-0 grid-cols-2 gap-3 px-4 pb-0 pt-4 xl:grid-cols-4">
      <GlassStat label={t`Đang nuôi`} tone="green" icon={<CalendarRange />}>
        <div className="flex flex-col gap-0.5">
          <StatValue value={totals.activeLots} unit={t`lô`} />
          <Note>
            <strong className="font-bold text-ink tabular-nums">{totals.heads}</strong>{' '}
            <Trans>con trong các lô đang nuôi</Trans>
          </Note>
        </div>
      </GlassStat>
      <GlassStat label={t`Tăng trọng TB`} tone="green" icon={<TrendingUp />}>
        <div className="flex flex-col gap-0.5">
          <StatValue
            value={totals.adg != null ? decimal(totals.adg) : '—'}
            unit={totals.adg != null ? t`kg/ngày` : undefined}
          />
          <Note>{totals.adg != null ? t`tính theo số con mỗi lô` : t`chưa đủ lần cân`}</Note>
        </div>
      </GlassStat>
      {owner && (
        <>
          <GlassStat label={t`Đã chi cho lô đang nuôi`} tone="orange" icon={<Wallet />}>
            <div className="flex flex-col gap-0.5">
              <StatValue value={totals.spent != null ? money(totals.spent) : '…'} />
              <Note>
                <Trans>chi phí đã ghi cho các lô</Trans>
              </Note>
            </div>
          </GlassStat>
          <GlassStat label={t`Thu − chi các lô đã xong`} tone="blue" icon={<Coins />}>
            <div className="flex flex-col gap-0.5">
              <StatValue value={totals.finished != null ? money(totals.finished, true) : '—'} />
              <Note>
                {totals.finishedNames.length > 0
                  ? t`${totals.finishedNames.join(', ')} · đã ghi nhận`
                  : t`chưa có lô nào kết thúc`}
              </Note>
            </div>
          </GlassStat>
        </>
      )}
    </div>
  );
};
