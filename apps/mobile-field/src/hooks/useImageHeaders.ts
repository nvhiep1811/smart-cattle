import { useQuery } from '@tanstack/react-query';
import { getStoredToken } from '@/lib/auth/token-storage';
import { useProfile } from './useAuth';

/** The headers a protected photo (a scan's image) is read with: its endpoint needs the person's token. */
export function useImageHeaders() {
  const { farmId } = useProfile();
  const token = useQuery({ queryKey: ['auth-token'], queryFn: getStoredToken, staleTime: 60_000 });
  return token.data ? { Authorization: `Bearer ${token.data}`, 'X-Farm-Id': farmId } : null;
}
