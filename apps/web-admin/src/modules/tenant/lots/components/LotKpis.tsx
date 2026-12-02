import { useLingui } from '@lingui/react/macro';
import React from 'react';
import {
  Activity,
  BadgeDollarSign,
  CalendarOff,
  ClockAlert,
  Coins,
  Layers,
  LoaderCircle,
  Scale,
  TrendingDown,
  TrendingUp,
  Wallet,
  WalletMinimal,
} from 'lucide-react';
import { GlassStat, StatValue } from '@/components/ui/GlassStat';
import { GAIN_TARGET, decimal } from '@/modules/tenant/barns/barnLabels';
import {
  resolveLotKpiStates,
  type ActiveLotIconKind,
  type FinishedIconKind,
  type GainIconKind,
  type SpentIconKind,
} from '../lotKpiState';
import { moneyParts, type LotTotals } from '../lotLabels';

const ACTIVE_ICON: Record<ActiveLotIconKind, React.ReactNode> = {
  active: <Layers />,
  overdue: <ClockAlert />,
  empty: <CalendarOff />,
};

const GAIN_ICON: Record<GainIconKind, React.ReactNode> = {
  up: <TrendingUp />,
  slow: <Activity />,
  down: <TrendingDown />,
  none: <Activity />,
};

const SPENT_ICON: Record<SpentIconKind, React.ReactNode> = {
  active: <Wallet />,
  empty: <WalletMinimal />,
  loading: <LoaderCircle />,
};

const FINISHED_ICON: Record<FinishedIconKind, React.ReactNode> = {
  profit: <BadgeDollarSign />,
  loss: <TrendingDown />,
  even: <Scale />,
  none: <Coins />,
};

/** The lots' numbers as glass widgets (icon, title and primary metric only); money ones only for the owner. */
export const LotKpis: React.FC<{ totals: LotTotals; owner: boolean }> = ({ totals, owner }) => {
  const { t } = useLingui();
  const kpi = resolveLotKpiStates(totals, GAIN_TARGET);
  const { overdueLots } = totals;
  const targetText = decimal(GAIN_TARGET);

  const activeTip =
    kpi.active.icon === 'empty'
      ? t`Chưa có lô nào đang nuôi`
      : kpi.active.icon === 'overdue'
        ? t`${overdueLots} lô quá hạn xuất`
        : t`Các lô đang nuôi đúng tiến độ`;

  const adgTip =
    kpi.adg.icon === 'none'
      ? t`Chưa đủ lần cân`
      : kpi.adg.icon === 'down'
        ? t`Đứng cân hoặc giảm cân`
        : kpi.adg.icon === 'slow'
          ? t`Thấp hơn mục tiêu ${targetText} kg/ngày`
          : t`Đạt mục tiêu ≥ ${targetText} kg/ngày`;

  const spentTip =
    kpi.spent.icon === 'loading'
      ? t`Đang tải chi phí`
      : kpi.spent.icon === 'active'
        ? t`Đang ghi nhận chi phí`
        : totals.activeLots > 0
          ? t`Chưa ghi chi phí cho lô đang nuôi`
          : t`Chưa có lô nào đang nuôi`;

  const finishedTip =
    kpi.finished.icon === 'none'
      ? t`Chưa có lô nào kết thúc`
      : kpi.finished.icon === 'profit'
        ? t`Các lô đã xong đang có lãi`
        : kpi.finished.icon === 'loss'
          ? t`Các lô đã xong đang lỗ`
          : t`Các lô đã xong hoà vốn`;

  const spentParts = totals.spent != null ? moneyParts(totals.spent) : null;
  const finishedParts =
    totals.finished != null ? moneyParts(totals.finished, true) : moneyParts(0);

  return (
    <div className="grid shrink-0 grid-cols-2 gap-3 px-4 pb-0 pt-4 xl:grid-cols-4">
      <GlassStat
        label={t`Đang nuôi`}
        state={kpi.active.state}
        statusLabel={activeTip}
        icon={ACTIVE_ICON[kpi.active.icon]}
      >
        <StatValue value={totals.activeLots} unit={t`lô`} />
      </GlassStat>
      <GlassStat
        label={t`Tăng trọng TB`}
        state={kpi.adg.state}
        statusLabel={adgTip}
        icon={GAIN_ICON[kpi.adg.icon]}
      >
        <StatValue value={totals.adg != null ? decimal(totals.adg) : '0'} unit={t`kg/ngày`} />
      </GlassStat>
      {owner && (
        <>
          <GlassStat
            label={t`Đã chi cho lô đang nuôi`}
            state={kpi.spent.state}
            statusLabel={spentTip}
            icon={SPENT_ICON[kpi.spent.icon]}
          >
            <StatValue
              value={spentParts ? spentParts.value : '…'}
              unit={spentParts?.unit}
            />
          </GlassStat>
          <GlassStat
            label={t`Thu − chi các lô đã xong`}
            state={kpi.finished.state}
            statusLabel={finishedTip}
            icon={FINISHED_ICON[kpi.finished.icon]}
          >
            <StatValue value={finishedParts.value} unit={finishedParts.unit} />
          </GlassStat>
        </>
      )}
    </div>
  );
};
