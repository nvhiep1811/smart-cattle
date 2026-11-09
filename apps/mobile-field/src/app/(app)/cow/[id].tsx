import { useLocalSearchParams } from 'expo-router';
import { CowScreen } from '@/features/cattle';

export default function CowRoute() {
  const { id } = useLocalSearchParams<{ id: string }>();
  return <CowScreen id={id} />;
}
