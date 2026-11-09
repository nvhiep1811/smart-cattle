import { useLocalSearchParams } from 'expo-router';
import { CowRunScreen } from '@/features/tasks';

export default function CowRunRoute() {
  const { id } = useLocalSearchParams<{ id: string }>();
  return <CowRunScreen id={id} />;
}
