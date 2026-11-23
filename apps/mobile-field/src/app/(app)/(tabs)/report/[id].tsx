import { useLocalSearchParams } from 'expo-router';
import { ReportScreen } from '@/features/health';

export default function ReportRoute() {
  const { id, code, barn } = useLocalSearchParams<{ id: string; code: string; barn?: string }>();
  return <ReportScreen cattleId={id} code={code ?? ''} barn={barn || undefined} />;
}
