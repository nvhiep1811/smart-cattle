import { useEffect, useRef } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useLocation } from 'react-router-dom';
import { getNotices, readAllNotices, readNotice, readSubject } from '@/api/admin/notices';
import { usePlatformSession } from '@/hooks/usePlatformSession';

const useInboxKey = () => {
  const { user } = usePlatformSession();
  return ['admin', 'notifications', user?.id] as const;
};

// The header polls once. Both sidebar variants observe the same cache entry.
export const usePlatformNotices = (poll = false) => {
  const queryKey = useInboxKey();
  return useQuery({
    queryKey,
    queryFn: ({ signal }) => getNotices(signal),
    enabled: Boolean(queryKey[2]),
    refetchInterval: poll ? 30_000 : false,
    refetchOnWindowFocus: true,
    staleTime: 15_000,
  });
};

export const useReadNotices = () => {
  const client = useQueryClient();
  const queryKey = useInboxKey();
  return useMutation({
    mutationFn: async (action: { id: string } | { all: true }) => {
      if ('id' in action) await readNotice(action.id);
      else await readAllNotices();
    },
    onSuccess: () => client.invalidateQueries({ queryKey }),
  });
};

/** A direct link or a selection from the list also opens the thread. Wait for its messages to load. */
export const useReadNoticeSubject = (id: string | null) => {
  const client = useQueryClient();
  const queryKey = useInboxKey();
  // Clicking a new notice for the open thread navigates to the same URL again.
  const { key } = useLocation();
  const last = useRef<string | null>(null);
  const { mutate } = useMutation({
    mutationFn: readSubject,
    onSuccess: ({ read }) => {
      if (read) return client.invalidateQueries({ queryKey });
    },
  });
  useEffect(() => {
    if (!id) return;
    const visit = `${key}:${id}`;
    if (visit === last.current) return;
    last.current = visit;
    mutate(id);
  }, [id, key, mutate]);
};
