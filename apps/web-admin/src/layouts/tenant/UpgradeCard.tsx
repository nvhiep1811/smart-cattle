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
 * Plan suggestion above the user row: "continue paying" while an order is open, otherwise the next plan on sale
 * priced for the owner's herd; hidden once dismissed (per plan or order) and on the top plan.
 * Always a light card on the green column in both themes, so it uses fixed colours instead of theme tokens.
 */
export const UpgradeCard = () => {
  const { t } = useLingui();
  const { currentFarmId } = useFarmSession();
  const offer = useUpgradeOffer(currentFarmId);
  const [dismissed, setDismissed] = useState(readDismissed);

  if (!offer || dismissed === offer.key) return null;
  const pending = offer.kind === 'pending';
  const name = pending ? offer.planName : offer.plan.name;
  const highlights = pending ? [] : offer.highlights;
  const currentPlan = pending ? '' : offer.currentPlanName;
  // An open order reopens its own checkout on Tài khoản; an upgrade opens the plan list there.
  const href = pending
    ? `/app/account?farm=${offer.farmId}&resume=${offer.key}`
    : '/app/account?tab=plans';

  const dismiss = () => {
    setDismissed(offer.key);
    try {
      localStorage.setItem(DISMISS_KEY, offer.key);
    } catch {
      // Hidden for this tab only.
    }
  };

  return (
    <div className="shrink-0 p-4">
      <section
        aria-labelledby="upsell-h"
        className="relative flex flex-col gap-3 rounded-2xl border-[1.5px] border-brand-header bg-surface p-4 text-ink shadow-[0_12px_28px_-14px_rgba(0,0,0,0.5)]"
      >
        <button
          type="button"
          onClick={dismiss}
          aria-label={t`Ẩn gợi ý nâng cấp`}
          title={t`Ẩn`}
          className="absolute right-2 top-2 flex h-6 w-6 items-center justify-center rounded-full bg-surface-sunken text-ink-muted hover:text-ink"
        >
          <X className="h-3.5 w-3.5" aria-hidden />
        </button>
        <div className="flex flex-col gap-0.5 pr-6">
          <h2
            id="upsell-h"
            className="m-0 text-base font-extrabold leading-[22px] tracking-[-0.01em] text-ink"
          >
            {name}
          </h2>
          <span className="text-[11px] leading-4 text-ink-muted">
            {pending ? (
              <Trans>Đang chờ thanh toán</Trans>
            ) : (
              <Trans>Bạn đang dùng gói {currentPlan}</Trans>
            )}
          </span>
        </div>
        <div className="flex items-baseline gap-1">
          <span className="text-[22px] font-extrabold leading-[26px] tracking-[-0.02em] text-brand-ink tabular-nums">
            {formatVnd(offer.price)}
          </span>
          {!pending && <span className="text-[11px] text-ink-muted">{t`/năm`}</span>}
        </div>
        {highlights.length > 0 && (
          <ul className="m-0 flex list-none flex-col gap-[7px] p-0">
            {highlights.map((line) => (
              <li key={line} className="flex items-center gap-2 text-xs text-ink">
                <span className="flex h-4 w-4 shrink-0 items-center justify-center rounded-full bg-brand-soft text-brand-ink">
                  <Check className="h-3 w-3" strokeWidth={3} aria-hidden />
                </span>
                {line}
              </li>
            ))}
          </ul>
        )}
        <Link
          to={href}
          className="mt-0.5 flex h-[38px] items-center justify-center gap-1.5 rounded-full bg-action text-[13px] font-bold text-on-action no-underline shadow-[0_6px_14px_-6px_rgba(0,0,0,0.45)] hover:bg-action-hover"
        >
          {pending ? <Trans>Tiếp tục thanh toán</Trans> : <Trans>Nâng cấp ngay</Trans>}
          <ArrowRight className="h-3.5 w-3.5" aria-hidden />
        </Link>
      </section>
    </div>
  );
};
