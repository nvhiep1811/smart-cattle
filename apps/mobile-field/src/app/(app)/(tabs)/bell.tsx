import { useLocalSearchParams } from 'expo-router';
import { BellScreen } from '@/features/notifications';

export default function BellRoute() {
  const { tab } = useLocalSearchParams<{ tab?: string }>();
  return <BellScreen tab={tab === 'requests' ? 'requests' : undefined} />;
}
