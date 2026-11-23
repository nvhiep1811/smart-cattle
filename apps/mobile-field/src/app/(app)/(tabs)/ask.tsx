import { useLocalSearchParams } from 'expo-router';
import type { RequestType } from '@/api/requests.api';
import { AskScreen } from '@/features/requests';

const TYPES: RequestType[] = ['CATTLE_MOVE', 'ISOLATION', 'SUPPLY'];

export default function AskRoute() {
  const p = useLocalSearchParams<{
    type: string;
    cattleId?: string;
    code?: string;
    fromBarnId?: string;
    fromBarnName?: string;
  }>();
  const type = TYPES.find((t) => t === p.type) ?? 'SUPPLY';
  return (
    <AskScreen
      type={type}
      cattleId={p.cattleId || undefined}
      code={p.code}
      fromBarnId={p.fromBarnId || undefined}
      fromBarnName={p.fromBarnName}
    />
  );
}
