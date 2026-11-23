import { useLocalSearchParams } from 'expo-router';
import { TaskRunScreen } from '@/features/tasks';

export default function TaskRunRoute() {
  const { id } = useLocalSearchParams<{ id: string }>();
  return <TaskRunScreen id={id} />;
}
