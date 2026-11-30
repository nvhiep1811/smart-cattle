import { useQuery } from '@tanstack/react-query';
import { getTaskHistory } from '@/api/acceptance.api';
import { useProfile } from '@/features/auth';

/**
 * A task's hand-ins and decisions, newest first (Lịch sử on the task screen). Kept under the work tasks' key, so a
 * hand-in or a decision that refreshes them refreshes this too.
 */
export function useTaskHistory(id: string, enabled = true) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: ['work-tasks', farmId, 'history', id] as const,
    queryFn: () => getTaskHistory(farmId, id),
    enabled: enabled && !!farmId && !!id,
  });
}
