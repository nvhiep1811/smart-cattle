import { useLocalSearchParams } from 'expo-router';
import { IntakeRunScreen } from '@/features/tasks';

export default function IntakeRunRoute() {
  const { id } = useLocalSearchParams<{ id: string }>();
  return <IntakeRunScreen id={id} />;
}
