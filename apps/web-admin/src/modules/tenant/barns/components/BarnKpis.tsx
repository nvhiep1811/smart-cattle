import { useLingui } from '@lingui/react/macro';
import React from 'react';
import {
  Activity,
  CheckCircle2,
  Inbox,
  ShieldCheck,
  TrendingDown,
  TrendingUp,
  TriangleAlert,
  Warehouse,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import type { BarnOverviewFarm } from '@/api/tenant/barns';
import { GlassStat, StatValue } from '@/components/ui/GlassStat';
import { GAIN_TARGET, decimal } from '../barnLabels';
import {
  resolveBarnKpiStates,
  type AttentionIconKind,
  type BarnGainIconKind,
  type UnassignedIconKind,
} from '../barnKpiState';

const ATTENTION_ICON: Record<AttentionIconKind, React.ReactNode> = {
  healthy: <ShieldCheck />,
  alert: <TriangleAlert />,
};

const BARN_GAIN_ICON: Record<BarnGainIconKind, React.ReactNode> = {
  up: <TrendingUp />,
  slow: <Activity />,
  down: <TrendingDown />,
  none: <Activity />,
};

const UNASSIGNED_ICON: Record<UnassignedIconKind, React.ReactNode> = {
  clear: <CheckCircle2 />,
  pending: <Inbox />,
};

const kg = (n: number) => n.toLocaleString('vi-VN', { maximumFractionDigits: 2 });

/**
 * Farm numbers above the barn cards (occupancy, cattle needing attention, daily gain, cattle without a barn):
 * icon, title and primary metric only.
 */
export const BarnKpis: React.FC<{ farm: BarnOverviewFarm; awaitingCount?: number }> = ({
  farm,
  awaitingCount = 0,
}) => {
  const { t } = useLingui();
  const fillPct = farm.capacity > 0 ? Math.round((farm.occupancy / farm.capacity) * 100) : 0;
  const attention = farm.attentionSevere + farm.attentionModerate;
  const kpi = resolveBarnKpiStates(farm, GAIN_TARGET);
  const { unassignedCount } = farm;
  const targetText = decimal(GAIN_TARGET);

  const occupancyTip =
    farm.occupancy === 0
      ? t`Chuồng đang trống`
      : kpi.occupancy.state === 'warn'
        ? t`Chuồng sắp đầy (${fillPct}%)`
        : t`Đang nuôi ổn định (${fillPct}%)`;

  const attentionTip =
    attention === 0
      ? t`Đàn bò khoẻ mạnh`
      : awaitingCount > 0
        ? t`${awaitingCount} ca chờ duyệt`
        : t`${attention} con đang có ca bệnh`;

  const gainTip =
    kpi.gain.icon === 'none'
      ? t`Chưa đủ lần cân`
      : kpi.gain.icon === 'down'
        ? t`Đứng cân hoặc giảm cân`
        : kpi.gain.icon === 'slow'
          ? t`Thấp hơn mục tiêu ${targetText} kg/ngày`
          : t`Đạt mục tiêu ≥ ${targetText} kg/ngày`;

  const unassignedTip =
    kpi.unassigned.icon === 'clear'
      ? t`Toàn bộ bò đã xếp chuồng`
      : t`${unassignedCount} con chưa xếp chuồng`;

  return (
    <div className="grid shrink-0 grid-cols-2 gap-3 px-4 pb-0 pt-4 xl:grid-cols-4">
      <GlassStat
        label={t`Đang nuôi`}
        state={kpi.occupancy.state}
        statusLabel={occupancyTip}
        icon={<Warehouse />}
      >
        <StatValue value={farm.occupancy} unit={`/ ${farm.capacity}`} />
      </GlassStat>

      <GlassStat
        label={t`Cần chú ý`}
        state={attention === 0 ? 'ok' : 'danger'}
        statusLabel={attentionTip}
        icon={ATTENTION_ICON[kpi.attention.icon]}
      >
        <StatValue value={attention} unit={t`con`} />
      </GlassStat>

      <GlassStat
        label={t`Tăng trọng 30 ngày`}
        state={kpi.gain.state}
        statusLabel={gainTip}
        icon={BARN_GAIN_ICON[kpi.gain.icon]}
      >
        <Link
          to="/app/reports"
          title={t`Xem tăng trọng từng lô`}
          className="self-start text-inherit no-underline hover:underline focus-visible:outline-2 focus-visible:outline-focus"
        >
          <StatValue value={kg(farm.dailyGainKg ?? 0)} unit={t`kg/ngày`} />
        </Link>
      </GlassStat>

      <GlassStat
        label={t`Chưa xếp chuồng`}
        state={kpi.unassigned.state}
        statusLabel={unassignedTip}
        icon={UNASSIGNED_ICON[kpi.unassigned.icon]}
      >
        <StatValue value={farm.unassignedCount} unit={t`con`} />
      </GlassStat>
    </div>
  );
};
