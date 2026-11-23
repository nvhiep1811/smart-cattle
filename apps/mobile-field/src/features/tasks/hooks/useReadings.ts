import { useQuery } from '@tanstack/react-query';
import { useProfile } from '@/features/auth';
import { taskReadings } from '@/api/readings.api';

/** The readings (and skin scan) a worker sent for review with this work; work holding none answers 404. */
export function useReadings(taskId: string, enabled: boolean) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: ['readings', farmId, taskId],
    queryFn: () => taskReadings(farmId, taskId),
    enabled: enabled && !!farmId,
    retry: false,
  });
}
