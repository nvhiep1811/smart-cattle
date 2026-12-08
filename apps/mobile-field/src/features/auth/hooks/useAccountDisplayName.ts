import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { getMe, saveMyDisplayName } from '@/api/auth.api';
import { accountDisplayName, normalizeDisplayName, type Profile } from './profile';

const displayNameKey = (userId?: string) => ['account-display-name', userId] as const;

export function useAccountDisplayName(profile?: Pick<Profile, 'userId' | 'displayName'>) {
  const userId = profile?.userId;
  const { data } = useQuery({
    queryKey: displayNameKey(userId),
    queryFn: async () => {
      if (!userId) throw new Error('No signed-in account');
      return accountDisplayName(userId, await getMe());
    },
    enabled: !!userId,
    staleTime: 5 * 60_000,
  });
  return data ?? profile?.displayName;
}

export function useSaveAccountDisplayName(userId: string) {
  const client = useQueryClient();
  const key = displayNameKey(userId);
  return useMutation({
    mutationFn: async (value: string) => {
      const name = normalizeDisplayName(value);
      if (name === null) throw new Error('Invalid display name');
      return accountDisplayName(userId, await saveMyDisplayName(name));
    },
    onSuccess: async (name) => {
      // A GET started before this PATCH must not replace the newly confirmed name.
      await client.cancelQueries({ queryKey: key, exact: true });
      if (client.getQueryState(key)) client.setQueryData(key, name);
    },
  });
}
