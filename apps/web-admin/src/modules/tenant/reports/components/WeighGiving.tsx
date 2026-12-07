import React, { useMemo } from 'react';
import { usePlanDay } from '@/hooks/queries/tenant/useTaskPlan';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { NewTaskSheet } from '@/modules/tenant/tasks/components/NewTaskSheet';
import { peopleOf } from '@/modules/tenant/tasks/dayModel';

/**
 * Opens Việc hôm nay's standard task sheet prefilled as a weighing/readings task for a lot's
 * missing (or all active) cattle today, instead of dropping the owner onto an empty /app/tasks page.
 */
export const WeighGiving: React.FC<{
  cattleIds: string[];
  today: string;
  onClose: () => void;
}> = ({ cattleIds, today, onClose }) => {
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
      type="readings"
      cattleIds={cattleIds}
      onClose={onClose}
    />
  );
};
