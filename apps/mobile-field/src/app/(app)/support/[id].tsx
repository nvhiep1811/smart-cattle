import { useLocalSearchParams } from 'expo-router';
import { SupportTicketScreen } from '@/features/support';

export default function SupportTicketRoute() {
  const { id } = useLocalSearchParams<{ id: string }>();
  return <SupportTicketScreen id={id} />;
}
