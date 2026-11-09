import { useLocalSearchParams } from 'expo-router';
import { SelfDoneScreen } from '@/features/act';

export default function SelfDoneRoute() {
  const p = useLocalSearchParams<{
    taskType: string;
    title: string;
    herd?: string;
    cattleId?: string;
    code?: string;
    barnId?: string;
    barnName?: string;
  }>();
  return (
    <SelfDoneScreen
      taskType={p.taskType}
      title={p.title ?? ''}
      herd={p.herd === '1'}
      cattleId={p.cattleId || undefined}
      code={p.code || undefined}
      barnId={p.barnId || undefined}
      barnName={p.barnName || undefined}
    />
  );
}
