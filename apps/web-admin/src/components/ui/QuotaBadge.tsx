import { Trans } from '@lingui/react/macro';
import React from 'react';
import { Users } from 'lucide-react';
import { useTenantQuota } from '../../hooks/useTenantQuota';
import { Link } from 'react-router-dom';

export const QuotaBadge: React.FC<{ showUpgradeLink?: boolean }> = ({ showUpgradeLink = true }) => {
  const { usedUsers, maxUsers, userPercentage, isUserQuotaFull, isUserQuotaNearLimit, planName } =
    useTenantQuota();

  return (
    <div className="flex items-center gap-3 bg-emerald-950/40 border border-emerald-800/40 rounded-xl px-3.5 py-2 text-xs">
      <div className="flex items-center gap-2">
        <div
          className={`p-1.5 rounded-lg ${isUserQuotaFull ? 'bg-rose-500/20 text-rose-400' : 'bg-emerald-500/20 text-emerald-400'}`}
        >
          <Users className="w-3.5 h-3.5" />
        </div>
        <div>
          <div className="flex items-center gap-1.5 text-zinc-300 font-medium">
            <span>
              <Trans>Tài khoản:</Trans>
            </span>
            <span
              className={`font-bold ${isUserQuotaFull ? 'text-rose-400' : isUserQuotaNearLimit ? 'text-amber-400' : 'text-emerald-400'}`}
            >
              {usedUsers}/{maxUsers}
            </span>
            <span className="text-[10px] text-zinc-400 font-normal">
              ({planName.split('(')[0].trim()})
            </span>
          </div>
          <div className="w-24 bg-zinc-800 h-1.5 rounded-full overflow-hidden mt-1">
            <div
              className={`h-full rounded-full transition-all duration-300 ${
                isUserQuotaFull
                  ? 'bg-rose-500'
                  : isUserQuotaNearLimit
                    ? 'bg-amber-500'
                    : 'bg-emerald-500'
              }`}
              style={{ width: `${userPercentage}%` }}
            />
          </div>
        </div>
      </div>

      {showUpgradeLink && (
        <Link
          to="/app/billing"
          className="ml-1 text-[11px] font-semibold text-emerald-400 hover:text-emerald-300 bg-emerald-500/10 hover:bg-emerald-500/20 border border-emerald-500/30 px-2.5 py-1 rounded-lg transition-colors whitespace-nowrap"
        >
          <Trans>Nâng gói</Trans>
        </Link>
      )}
    </div>
  );
};
