import { useLocalSearchParams } from 'expo-router';
import { ReportScreen } from '@/features/health';

export default function ReportRoute() {
  const { id, code, barn, mode } = useLocalSearchParams<{
    id: string;
    code: string;
    barn?: string;
    mode?: 'report' | 'measure';
  }>();
  return <ReportScreen cattleId={id} code={code ?? ''} barn={barn} mode={mode === 'measure' ? 'measure' : 'report'} />;
}
