import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  listNotifications,
  markNotificationRead,
  type AppNotification,
} from '@/api/tenant/notifications';
import type { PageResponse } from '@/api/http';
import { useFarmSession } from '@/hooks/useFarmSession';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const notificationKeys = {
  all: (farmId: string) => ['tenant', 'notifications', farmId] as const,
  list: (farmId: string) => [...notificationKeys.all(farmId), 'list'] as const,
  unread: (farmId: string) => [...notificationKeys.all(farmId), 'unread'] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

/** The bell's count: unread notifications, checked every 30 s and when the tab comes back. */
export const useUnreadCount = () => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: notificationKeys.unread(farmId),
    queryFn: async () => (await listNotifications(farmId, true, 1)).page.totalElements,
    enabled: !!farmId,
    refetchInterval: 30_000,
    refetchOnWindowFocus: true,
  });
};

/** The latest 30 notifications, loaded when the panel opens. */
export const useNotificationList = (open: boolean) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: notificationKeys.list(farmId),
    queryFn: () => listNotifications(farmId),
    enabled: !!farmId && open,
    refetchInterval: open ? 30_000 : false,
  });
};

/** Marks one or several as read; the list shows it at once, the count follows from the server. */
export const useMarkRead = () => {
  const farmId = useFarmId();
  const client = useQueryClient();
  return useMutation({
    mutationFn: (ids: string[]) => Promise.all(ids.map((id) => markNotificationRead(farmId, id))),
    onMutate: (ids) => {
      const now = new Date().toISOString();
      client.setQueryData<PageResponse<AppNotification>>(notificationKeys.list(farmId), (page) =>
        page
          ? {
              ...page,
              items: page.items.map((n) =>
                ids.includes(n.id) ? { ...n, readAt: n.readAt ?? now } : n,
              ),
            }
          : page,
      );
    },
    onSettled: () => client.invalidateQueries({ queryKey: notificationKeys.all(farmId) }),
  });
};
