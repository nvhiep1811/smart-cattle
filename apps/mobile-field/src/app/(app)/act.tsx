import { useLocalSearchParams } from 'expo-router';
import { PickWorkScreen } from '@/features/act';

export default function ActRoute() {
  const p = useLocalSearchParams<{
    cattleId?: string;
    code?: string;
    barnId?: string;
    barnName?: string;
    isolated?: string;
  }>();
  return (
    <PickWorkScreen
      cattleId={p.cattleId || undefined}
      code={p.code}
      barnId={p.barnId || undefined}
      barnName={p.barnName}
      isolated={p.isolated === '1'}
    />
  );
}
