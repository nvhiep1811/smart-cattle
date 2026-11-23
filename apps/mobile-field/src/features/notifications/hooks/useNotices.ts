import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useProfile } from '@/hooks/useAuth';
import { listNotices, markNoticeRead } from '@/api/notifications.api';

const keys = {
  all: (farmId: string) => ['notices', farmId] as const,
  unread: (farmId: string) => ['notices', farmId, 'unread'] as const,
};

/** The inbox, newest first (one page of 50). */
export function useNotices() {
  const { farmId } = useProfile();
  return useQuery({ queryKey: keys.all(farmId), queryFn: () => listNotices(farmId) });
}

/** Unread notices for the bell's badge; polled so an owner's decision shows up within a minute. */
export function useUnreadCount() {
  const { farmId } = useProfile();
  const q = useQuery({
    queryKey: keys.unread(farmId),
    queryFn: () => listNotices(farmId, true),
    refetchInterval: 60_000,
  });
  return q.data?.page.totalElements ?? 0;
}

export function useMarkRead() {
  const { farmId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => markNoticeRead(farmId, id),
    onSuccess: () => void client.invalidateQueries({ queryKey: keys.all(farmId) }),
  });
}
