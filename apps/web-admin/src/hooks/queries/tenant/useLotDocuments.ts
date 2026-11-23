import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { newIdempotencyKey } from '@/api/http';
import {
  getIntakeDocuments,
  getLotDocuments,
  renameLotDocument,
  type LotDocument,
} from '@/api/tenant/taskAcceptance';
import { useFarmSession } from '@/hooks/useFarmSession';

const useFarmId = () => useFarmSession().currentFarmId ?? '';

const keys = {
  lot: (farmId: string, lotId: string) =>
    ['tenant', 'lot-documents', farmId, 'lot', lotId] as const,
  intake: (farmId: string, taskId: string) =>
    ['tenant', 'lot-documents', farmId, 'intake', taskId] as const,
};

/** Owner: a lot's papers (tủ hồ sơ). */
export const useLotDocuments = (lotId: string | null, enabled = true) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: keys.lot(farmId, lotId ?? ''),
    queryFn: () => getLotDocuments(farmId, lotId!),
    enabled: enabled && !!farmId && !!lotId,
  });
};

/** An intake's papers, as the owner checks the intake. */
export const useIntakeDocuments = (taskId: string | null) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: keys.intake(farmId, taskId ?? ''),
    queryFn: () => getIntakeDocuments(farmId, taskId!),
    enabled: !!farmId && !!taskId,
  });
};

/** Owner: a paper renamed; the lot's list shows the new name at once. */
export const useRenameLotDocument = () => {
  const farmId = useFarmId();
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, name }: { id: string; name: string }) =>
      renameLotDocument(farmId, id, name, newIdempotencyKey()),
    onSuccess: (doc: LotDocument) =>
      client.setQueriesData<LotDocument[]>(
        { queryKey: ['tenant', 'lot-documents', farmId] },
        (list) => list?.map((d) => (d.id === doc.id ? doc : d)),
      ),
  });
};
