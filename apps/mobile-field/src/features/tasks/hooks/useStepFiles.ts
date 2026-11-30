import { useQuery } from '@tanstack/react-query';
import { stepPhotos } from '@/api/acceptance.api';
import { useProfile } from '@/features/auth';

export interface StepFile {
  id: string;
  downloadPath: string;
}

/**
 * The photos the server holds of each step (id for unbinding on retake + downloadPath read with the person's token),
 * for leafing back through work handed in on another phone or before the app was opened again.
 */
export function useStepFiles(taskId: string, enabled = true) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: ['work-tasks', farmId, 'step-files', taskId] as const,
    enabled: enabled && !!farmId && !!taskId,
    queryFn: async () => {
      const byStep = new Map<number, StepFile[]>();
      for (const step of await stepPhotos(farmId, taskId))
        byStep.set(
          step.index,
          step.files.map((f) => ({ id: f.id, downloadPath: f.downloadPath })),
        );
      return byStep;
    },
  });
}
