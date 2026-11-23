import { useLocalSearchParams } from 'expo-router';
import { ReadingsScreen } from '@/features/health';

export default function ReadingsRoute() {
  const { id, code, barn, taskId, forTaskId, sale } = useLocalSearchParams<{
    id: string;
    code: string;
    barn?: string;
    taskId?: string;
    forTaskId?: string;
    sale?: string;
  }>();
  return (
    <ReadingsScreen
      key={`${id}:${taskId ?? ''}:${forTaskId ?? ''}`}
      cattleId={id}
      code={code ?? ''}
      barn={barn || undefined}
      taskId={taskId || undefined}
      forTaskId={forTaskId || undefined}
      sale={sale === '1'}
    />
  );
}
