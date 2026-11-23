import { useLocalSearchParams } from 'expo-router';
import { SelfDoneScreen } from '@/features/act';

export default function SelfDoneRoute() {
  const p = useLocalSearchParams<{
    taskType: string;
    title: string;
    cattleId?: string;
    code?: string;
    barnName?: string;
  }>();
  return (
    <SelfDoneScreen
      taskType={p.taskType}
      title={p.title ?? ''}
      cattleId={p.cattleId || undefined}
      code={p.code || undefined}
      barnName={p.barnName || undefined}
    />
  );
}
