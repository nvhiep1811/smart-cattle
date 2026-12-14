import { useLingui } from '@lingui/react/macro';
import { Link } from 'react-router-dom';
import { useServicePlans } from '@/hooks/queries/tenant/useFarmsBilling';
import { buttonClasses } from '@/components/ui/classes';
import { hasAgentUpgrade } from '../assistantQuota';
import type { AssistantQuota } from '../useAssistantQuota';

function UpgradeLink({ planId, limit }: { planId: string; limit: number }) {
  const { t } = useLingui();
  const { data } = useServicePlans();
  if (!data || !hasAgentUpgrade(data, planId, limit)) return null;
  return (
    <Link
      to="/app/account?tab=plans"
      className={`${buttonClasses({ variant: 'brand', size: 'compact' })} no-underline`}
    >
      {t`Nâng gói`}
    </Link>
  );
}

export function QuotaNotice({
  quota,
  owner,
  onDismiss,
}: {
  quota: AssistantQuota;
  owner: boolean;
  onDismiss: () => void;
}) {
  const { t } = useLingui();
  const { agent, resetLabel, unit, planId } = quota;
  const botCount = agent?.remaining ?? 0;
  const available = botCount > 0;
  return (
    <div className="flex max-w-[620px] flex-col items-start gap-2 text-left">
      <div
        role="alert"
        className="rounded-[18px] rounded-tl-[6px] bg-surface px-4 py-3 text-[15px] leading-6 text-ink shadow-[0_0_0_1px_var(--color-line)]"
      >
        <strong>
          {t`Trợ lý AI`} · {t`Còn lại`} {t`${botCount} câu`}
        </strong>
        {agent?.limit != null && (
          <div className="tabular-nums text-ink-muted">
            {agent.used} / {agent.limit} {unit}
          </div>
        )}
        {resetLabel && <div className="font-semibold text-brand-ink">{resetLabel}</div>}
      </div>
      <div className="flex flex-wrap gap-2">
        {owner && planId && agent?.remaining === 0 && agent.limit != null && (
          <UpgradeLink planId={planId} limit={agent.limit} />
        )}
        <button
          type="button"
          onClick={onDismiss}
          className={buttonClasses({ variant: 'secondary', size: 'compact' })}
        >
          {available ? t`Sửa câu` : t`Để sau`}
        </button>
      </div>
    </div>
  );
}
