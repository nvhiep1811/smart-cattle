import { useLingui, Trans } from '@lingui/react/macro';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import { ArrowRight, Check, X } from 'lucide-react';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useUpgradeOffer } from '@/hooks/queries/tenant/useUpgradeOffer';
import { formatVnd } from '@/utils/format';

const DISMISS_KEY = 'sc_upsell_dismissed';

const readDismissed = () => {
  try {
    return localStorage.getItem(DISMISS_KEY);
  } catch {
    return null;
  }
};

/**
 * Upgrade suggestion above the user row; hidden per plan once dismissed, and when there is no higher plan.
 * Always a light card on the green column in both themes, so it uses fixed colours instead of theme tokens.
 */
export const UpgradeCard = () => {
  const { t } = useLingui();
  const { currentFarmId } = useFarmSession();
  const offer = useUpgradeOffer(currentFarmId);
  const [dismissed, setDismissed] = useState(readDismissed);

  if (!offer || dismissed === offer.plan.id) return null;
  const period = offer.plan.billingPeriodMonths;
  const currentPlan = offer.currentPlanName;

  const dismiss = () => {
    setDismissed(offer.plan.id);
    try {
      localStorage.setItem(DISMISS_KEY, offer.plan.id);
    } catch {
      // Hidden for this tab only.
    }
  };

  return (
    <div className="shrink-0 p-4">
      <section
        aria-labelledby="upsell-h"
        className="relative flex flex-col gap-3 rounded-2xl border-[1.5px] border-[#00875a] bg-white p-4 text-[#111827] shadow-[0_12px_28px_-14px_rgba(0,0,0,0.5)]"
      >
        <button
          type="button"
          onClick={dismiss}
          aria-label={t`Ẩn gợi ý nâng cấp`}
          title={t`Ẩn`}
          className="absolute right-2 top-2 flex h-6 w-6 items-center justify-center rounded-full bg-[#f3f4f6] text-[#6b7280] hover:text-[#111827]"
        >
          <X className="h-3.5 w-3.5" aria-hidden />
        </button>
        <div className="flex flex-col gap-0.5 pr-6">
          <h2
            id="upsell-h"
            className="m-0 text-base font-extrabold leading-[22px] tracking-[-0.01em] text-[#0b1f17]"
          >
            {offer.plan.name}
          </h2>
          <span className="text-[11px] leading-4 text-[#4b5563]">
            <Trans>Bạn đang dùng gói {currentPlan}</Trans>
          </span>
        </div>
        <div className="flex items-baseline gap-1">
          <span className="text-[22px] font-extrabold leading-[26px] tracking-[-0.02em] text-[#00704a] tabular-nums">
            {formatVnd(offer.plan.price)}
          </span>
          <span className="text-[11px] text-[#4b5563]">
            /{period === 1 ? t`tháng` : t`${period} tháng`}
          </span>
        </div>
        {offer.highlights.length > 0 && (
          <ul className="m-0 flex list-none flex-col gap-[7px] p-0">
            {offer.highlights.map((line) => (
              <li key={line} className="flex items-center gap-2 text-xs text-[#111827]">
                <span className="flex h-4 w-4 shrink-0 items-center justify-center rounded-full bg-[#e3f4ec] text-[#00704a]">
                  <Check className="h-3 w-3" strokeWidth={3} aria-hidden />
                </span>
                {line}
              </li>
            ))}
          </ul>
        )}
        <Link
          to="/app/billing"
          className="mt-0.5 flex h-[38px] items-center justify-center gap-1.5 rounded-full bg-[#0b0f0d] text-[13px] font-bold text-white no-underline shadow-[0_6px_14px_-6px_rgba(0,0,0,0.45)] hover:bg-black"
        >
          <Trans>Nâng cấp ngay</Trans>
          <ArrowRight className="h-3.5 w-3.5" aria-hidden />
        </Link>
      </section>
    </div>
  );
};
