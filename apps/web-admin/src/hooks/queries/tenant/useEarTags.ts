import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  addEarTags,
  listEarTags,
  reportFallenEarTag,
  retagEarTag,
  writeOffEarTag,
  type EarTagStatus,
} from '@/api/tenant/earTags';
import { useFarmSession } from '@/hooks/useFarmSession';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const earTagKeys = {
  all: (farmId: string) => ['tenant', 'ear-tags', farmId] as const,
  list: (farmId: string, status?: EarTagStatus) =>
    [...earTagKeys.all(farmId), status ?? 'all'] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

/** The ear-tag stock (all, or of one status) with the count of each status. */
export const useEarTags = (status?: EarTagStatus) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: earTagKeys.list(farmId, status),
    queryFn: () => listEarTags(farmId, status),
    enabled: !!farmId,
  });
};

export const useAddEarTags = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (codes: string[]) => addEarTags(farmId, codes),
    onSettled: () => queryClient.invalidateQueries({ queryKey: earTagKeys.all(farmId) }),
  });
};

export const useWriteOffEarTag = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ id, note }: { id: string; note: string | null }) =>
      writeOffEarTag(farmId, id, note),
    onSettled: () => queryClient.invalidateQueries({ queryKey: earTagKeys.all(farmId) }),
  });
};

export const useReportFallenEarTag = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ id, note }: { id: string; note: string | null }) =>
      reportFallenEarTag(farmId, id, note),
    onSettled: () => queryClient.invalidateQueries({ queryKey: earTagKeys.all(farmId) }),
  });
};

export const useRetagEarTag = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => retagEarTag(farmId, id),
    onSettled: () => queryClient.invalidateQueries({ queryKey: earTagKeys.all(farmId) }),
  });
};
