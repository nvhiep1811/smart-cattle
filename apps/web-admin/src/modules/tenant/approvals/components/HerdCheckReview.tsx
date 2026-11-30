import { useLingui } from '@lingui/react/macro';
import React from 'react';
import type { TaskTarget } from '@/api/tenant/taskAcceptance';
import { IosSection } from '@/components/ui/IosPanel';
import { useTaskTargets } from '@/hooks/queries/tenant/useTaskReviews';

/** What became of a cow, in its colour: fine, its readings sent (a ticket of its own in the queue), or not found. */
const useOutcome = () => {
  const { t } = useLingui();
  return (c: TaskTarget) =>
    c.ok
      ? { text: t`Ổn`, cls: 'text-brand-ink' }
      : c.readingsTaskId
        ? { text: t`Có dấu hiệu · phiếu riêng`, cls: 'text-[#1d4ed8] dark:text-[#93c5fd]' }
        : c.skipped
          ? { text: t`Không thấy`, cls: 'text-warning' }
          : { text: t`Chưa xem`, cls: 'text-ink-muted' };
};

/**
 * Kiểm tra đàn as the owner reviews it: every cow of the lot in order and what became of it, the ones not found first
 * with the worker's note (they are why the check waits for the owner).
 */
export const HerdCheckReview: React.FC<{ taskId: string }> = ({ taskId }) => {
  const { t } = useLingui();
  const outcome = useOutcome();
  const cows = useTaskTargets(taskId).data ?? [];
  if (cows.length === 0) return null;
  const missing = cows.filter((c) => c.skipped);
  const ordered = [...missing, ...cows.filter((c) => !c.skipped)];
  const seen = cows.filter((c) => c.doneAt).length;
  const total = cows.length;
  const gone = missing.length;
  return (
    <IosSection
      title={t`Từng con · ${seen}/${total}`}
      aside={
        gone ? (
          <span className="font-bold text-warning">{t`${gone} con không thấy`}</span>
        ) : undefined
      }
    >
      {ordered.map((c) => {
        const o = outcome(c);
        return (
          <div
            key={c.cattleId}
            className={`flex min-h-12 items-center gap-3 px-4 py-2.5 ${c.skipped ? 'bg-[color-mix(in_srgb,var(--color-warning)_8%,transparent)]' : ''}`}
          >
            <strong className="w-24 shrink-0 whitespace-nowrap text-[15px] text-ink tabular-nums">
              {c.code}
            </strong>
            <span className="min-w-0 flex-1 truncate text-[13.5px] text-ink-muted">
              {c.note ?? ''}
            </span>
            <span className={`shrink-0 text-[14px] font-semibold ${o.cls}`}>{o.text}</span>
          </div>
        );
      })}
    </IosSection>
  );
};
