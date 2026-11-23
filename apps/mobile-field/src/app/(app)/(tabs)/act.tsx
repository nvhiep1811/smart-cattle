import { useLocalSearchParams } from 'expo-router';
import { PickWorkScreen } from '@/features/act';

export default function ActRoute() {
  const p = useLocalSearchParams<{
    cattleId?: string;
    code?: string;
    barnName?: string;
  }>();
  return (
    <PickWorkScreen
      cattleId={p.cattleId || undefined}
      code={p.code}
      barnName={p.barnName}
    />
  );
}
