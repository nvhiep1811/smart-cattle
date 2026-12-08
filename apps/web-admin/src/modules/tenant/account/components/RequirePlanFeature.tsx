import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { Lock } from 'lucide-react';
import { Link } from 'react-router-dom';
import { EmptyState } from '@/components/ui/EmptyState';
import { buttonClasses } from '@/components/ui/classes';
import { useOwnerCapabilities } from '@/hooks/queries/tenant/useAccount';
import { useFarmSession } from '@/hooks/useFarmSession';
import { LotTabs } from '@/modules/tenant/lots/components/LotTabs';

type Feature = 'fcrReport' | 'lotProfit';

/**
 * Wraps a page that belongs to a paid feature. When the owner's plan does not include it the page is replaced by a
 * locked state with a way to upgrade (never hidden silently). While the plan is unknown the page stays open: the
 * server is the one that refuses, this only explains why.
 */
export const RequirePlanFeature: React.FC<{ feature: Feature; children: React.ReactNode }> = ({
  feature,
  children,
}) => {
  const { t } = useLingui();
  const { currentFarmId, role } = useFarmSession();
  const caps = useOwnerCapabilities(currentFarmId, role === 'FARM_OWNER');
  if (caps[feature] !== false) return <>{children}</>;
  const title = feature === 'fcrReport' ? t`Báo cáo tăng trọng & FCR` : t`Mô phỏng lãi theo lô`;
  return (
    <div className="flex h-full min-h-0 flex-col bg-ground">
      <LotTabs />
      <div className="flex min-h-0 flex-1 items-center justify-center">
        <EmptyState
          icon={<Lock strokeWidth={1.75} />}
          title={t`${title} chưa có trong gói của bạn`}
          description={t`Nâng gói để xem số liệu này. Dữ liệu của bạn vẫn được lưu đầy đủ.`}
          action={
            <Link
              to="/app/account?tab=plans"
              className={`${buttonClasses({ variant: 'brand', size: 'compact' })} no-underline`}
            >
              {t`Nâng gói`}
            </Link>
          }
        />
      </div>
    </div>
  );
};
