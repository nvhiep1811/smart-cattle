import React, { useCallback, useMemo, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useAuth } from '../hooks/useAuth';
import { useMyFarms } from '../hooks/queries/tenant/useMyFarms';
import { FarmSessionContext } from './farm-session-context';

const STORAGE_KEY = 'sc_farm_id';

const readStored = () => {
  try {
    return localStorage.getItem(STORAGE_KEY);
  } catch {
    return null;
  }
};

// The selected farm for tenant API calls. It only selects scope: the server re-checks membership on every request.
export const FarmSessionProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const { apiUser, isLoading: authLoading } = useAuth();
  const queryClient = useQueryClient();
  const memberships = useMemo(
    () =>
      // Only the farms this account owns: a farm it works on as a worker is worked from the field app.
      (apiUser?.memberships ?? []).filter((m) => m.status === 'ACTIVE' && m.role === 'FARM_OWNER'),
    [apiUser],
  );
  const [picked, setPicked] = useState<string | null>(readStored);
  const userId = apiUser?.id ?? null;
  const [seenUserId, setSeenUserId] = useState<string | null>(userId);
  if (userId !== seenUserId) {
    setSeenUserId(userId);
    setPicked(readStored());
  }

  // Work happens on a farm that is running: a farm still waiting for its first payment has every operation locked
  // (the server answers 403), so it is never the working farm while a running one exists. It still lists in the
  // switcher and on Gói cước, where it gets paid for.
  const running = memberships.filter((m) => m.farmStatus !== 'PENDING_ACTIVATION');
  const choosable = running.length ? running : memberships;
  const currentFarmId =
    choosable.find((m) => m.farmId === picked)?.farmId ?? choosable[0]?.farmId ?? null;
  const { farms, isLoading } = useMyFarms(memberships.map((m) => m.farmId));

  const selectFarm = useCallback(
    (farmId: string) => {
      setPicked(farmId);
      try {
        localStorage.setItem(STORAGE_KEY, farmId);
      } catch {
        // Private mode: the choice lasts for this tab only.
      }
      // Every tenant query is farm-scoped; drop the previous farm's cache.
      queryClient.removeQueries({
        predicate: (q) => q.queryKey[0] === 'tenant' && q.queryKey[1] !== 'farms',
      });
    },
    [queryClient],
  );

  const value = useMemo(
    () => ({
      farms,
      currentFarmId,
      currentFarm: farms.find((f) => f.id === currentFarmId) ?? null,
      role: memberships.find((m) => m.farmId === currentFarmId)?.role ?? null,
      isLoading: authLoading || isLoading,
      selectFarm,
    }),
    [farms, currentFarmId, memberships, authLoading, isLoading, selectFarm],
  );

  return <FarmSessionContext.Provider value={value}>{children}</FarmSessionContext.Provider>;
};
