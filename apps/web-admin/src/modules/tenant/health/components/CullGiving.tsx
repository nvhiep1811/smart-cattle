import React, { useMemo } from 'react';
import type { CaseSummary } from '@/api/tenant/healthCases';
import { usePlanDay } from '@/hooks/queries/tenant/useTaskPlan';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { NewTaskSheet } from '@/modules/tenant/tasks/components/NewTaskSheet';
import { peopleOf } from '@/modules/tenant/tasks/dayModel';

/**
 * Tiêu huỷ from a case opens Việc hôm nay's giao-việc sheet (NewTaskSheet) as a culling of the case's cow, today,
 * with the farm's people and their day, so handing out a culling looks and works like any other work.
 */
export const CullGiving: React.FC<{
  item: CaseSummary;
  today: string;
  /** The reason picked on the decision; null when the case is closed as culled already. */
  reason: string | null;
  onClose: () => void;
  onDone?: (now: CaseSummary) => void;
}> = ({ item, today, reason, onClose, onDone }) => {
  const { work } = usePlanDay(today);
  const workers = useWorkers();
  const people = useMemo(
    () => peopleOf(workers.data?.items ?? [], work.data ?? []),
    [workers.data, work.data],
  );
  const now = new Date();
  return (
    <NewTaskSheet
      date={today}
      nowMin={now.getHours() * 60 + now.getMinutes()}
      people={people}
      type="cull"
      cattleIds={[item.cattleId]}
      cull={{ item, reason, onDone }}
      onClose={onClose}
    />
  );
};
