import { useLocalSearchParams } from 'expo-router';
import { ReadingsPickScreen } from '@/features/health';

/** Cập nhật thông số from a barn's +: the cow is picked from the barn first. */
export default function ReadingsPickRoute() {
  const { barnId, barn } = useLocalSearchParams<{ barnId: string; barn?: string }>();
  return <ReadingsPickScreen barnId={barnId} barn={barn || undefined} />;
}
