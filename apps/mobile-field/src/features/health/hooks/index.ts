import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { bindStepPhotos, handInTask } from '@/api/acceptance.api';
import { useProfile } from '@/features/auth';
import { getBarnSlots, listBarns } from '@/api/farm.api';
import { addWeighIn, getCattleTwin, type WeighIn } from '@/api/cattle.api';
import { getCowStates, getHealthSigns, type HealthReport } from '@/api/health.api';
import {
  sendReadings,
  taskReadings,
  triageReadings,
  workerPoints,
  type ReadingsBody,
} from '@/api/readings.api';
import { previewDiagnosis, scanKey, type Photo } from '@/api/scan.api';
import { preparePhoto } from '@/features/scan';
import { uploadStepPhoto } from '@/features/evidence';
import { statesByCow } from '../utils/states';
import { queueObservation } from '../utils/submitObservation';

const keys = {
  signs: (farmId: string) => ['health-signs', farmId] as const,
  states: (farmId: string) => ['cow-health-states', farmId] as const,
  barns: (farmId: string) => ['barns', farmId] as const,
};

/** The signs to pick from; they only change with a server release. */
export function useHealthSigns() {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: keys.signs(farmId),
    queryFn: () => getHealthSigns(farmId),
    staleTime: Infinity,
  });
}

/** Each cow's health state, by cattle id; refreshed every minute so the owner's decisions show up. */
export function useCowStates() {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: keys.states(farmId),
    queryFn: async () => statesByCow(await getCowStates(farmId)),
    refetchInterval: 60_000,
  });
}

/** Isolation barns with room, to separate a cow into. */
export function useIsolationBarns() {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: keys.barns(farmId),
    queryFn: async () =>
      (await listBarns(farmId)).filter(
        (b) => b.layout?.purpose === 'ISOLATION' && b.status === 'ACTIVE',
      ),
  });
}

/** Sends a report; the herd's states and list refresh after it. */
export function useReportHealth() {
  const { farmId, userId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({
      body,
      key,
      weightKg,
      label,
      shots,
    }: {
      label: string;
      shots: Photo[];
      body: HealthReport;
      key: string;
      weightKg: number | null;
    }) => queueObservation({ farmId, userId, key, body, weightKg, label, shots }),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: keys.states(farmId) });
      void client.invalidateQueries({ queryKey: keys.barns(farmId) });
      void client.invalidateQueries({ queryKey: ['cattle-list', farmId] });
      void client.invalidateQueries({ queryKey: ['barn-slots', farmId] });
      void client.invalidateQueries({ queryKey: ['cattle-twin', farmId] });
    },
  });
}

/** Records a weigh-in; the barn's average and the cow's sheet refresh after it. */
export function useWeighIn() {
  const { farmId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ cattleId, body, key }: { cattleId: string; body: WeighIn; key: string }) =>
      addWeighIn(farmId, cattleId, body, key),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['barn-slots', farmId] });
      void client.invalidateQueries({ queryKey: ['cattle-twin', farmId] });
    },
  });
}

/**
 * Sends readings as the worker's work, its skin set with them (sent before: side photos and close-ups). The photo of
 * the cow where it was taken (sent at once) goes after, to the work's second photo step; then the work is handed in.
 */
export async function sendReadingsWork(
  farmId: string,
  body: ReadingsBody,
  key: string,
  proof: Photo | null = null,
) {
  const spec = await sendReadings(farmId, { ...body, photos: proof ? 1 : 0 }, key);
  return completeReading(farmId, spec, key, proof);
}

async function completeReading(
  farmId: string,
  spec: { workTaskId: string },
  key: string,
  proof: Photo | null,
) {
  if (!proof) return spec;
  await bindStepPhotos(
    farmId,
    spec.workTaskId,
    1,
    [await uploadStepPhoto(farmId, spec.workTaskId, proof)],
    `${key}:proof`,
  );
  await handInTask(farmId, spec.workTaskId, `${key}:hand-in`, null);
  return spec;
}

/** Sends a cow's readings to the owner; the worker's work list shows them, waiting for review. */
export function useSendReadings() {
  const { farmId, userId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({
      body,
      key,
      observedAt,
      proof,
      shots,
      label,
    }: {
      body: ReadingsBody;
      key: string;
      observedAt: string;
      proof: Photo | null;
      shots: Photo[];
      label: string;
    }) =>
      queueObservation({
        farmId,
        userId,
        key,
        label,
        weightKg: body.weightKg,
        body: { ...body, photos: proof ? 1 : 0 },
        readings: { observedAt, proof: !!proof },
        shots: proof ? [...shots, proof] : shots,
      }),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['work-tasks', farmId] });
      void client.invalidateQueries({ queryKey: ['readings', farmId] });
      // A cow sent at once may have moved.
      void client.invalidateQueries({ queryKey: keys.barns(farmId) });
      void client.invalidateQueries({ queryKey: ['cattle-twin', farmId] });
      void client.invalidateQueries({ queryKey: ['cattle-list', farmId] });
      void client.invalidateQueries({ queryKey: ['barn-slots', farmId] });
    },
  });
}

/** The cows standing in a barn, by tag, to pick one for its readings (shares the herd tab's read). */
export function useBarnCows(barnId: string) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: ['barn-slots', farmId, barnId],
    queryFn: () => getBarnSlots(farmId, barnId),
    enabled: !!barnId,
    select: (slots) => [...slots.cattle].sort((a, b) => a.code.localeCompare(b.code)),
  });
}

/** Every barn with its room, to take a cow with urgent readings to (see utils/separation). */
export function useSeparationBarns() {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: [...keys.barns(farmId), 'all'],
    queryFn: () => listBarns(farmId),
  });
}

/**
 * What the server makes of the readings being typed (urgent or not, and why), asked half a second after they stop
 * changing; the last answer stays while the next is asked. Nothing is saved.
 */
export function useTriage(body: ReadingsBody | null) {
  const { farmId } = useProfile();
  const json = body ? JSON.stringify(body) : null;
  const [settled, setSettled] = useState(json);
  useEffect(() => {
    const t = setTimeout(() => setSettled(json), 500);
    return () => clearTimeout(t);
  }, [json]);
  const query = useQuery({
    queryKey: ['triage', farmId, settled],
    queryFn: () => triageReadings(farmId, JSON.parse(settled!) as ReadingsBody),
    enabled: !!settled,
    staleTime: 60_000,
    placeholderData: keepPreviousData,
  });
  // Still asking about what is on screen now: the choice waits for the answer.
  return { ...query, pending: json !== settled || query.isFetching };
}

/** My points this month (yyyy-MM), for the profile. */
export function useMyPoints(month: string, membershipId: string | undefined) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: ['worker-points', farmId, month],
    queryFn: async () =>
      (await workerPoints(farmId, month)).find((m) => m.membershipId === membershipId) ?? null,
    enabled: !!membershipId,
  });
}

/** The readings a returned work held, to send them again corrected. */
export function useTaskReadings(taskId: string | undefined) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: ['readings', farmId, taskId],
    queryFn: () => taskReadings(farmId, taskId!),
    enabled: !!taskId,
    retry: false,
  });
}

/** One AI look at a skin photo of the cow; each look uses one AI scan of the farm. */
export function useSkinPreview(cattleId: string) {
  const { farmId } = useProfile();
  return useMutation({
    mutationFn: async (photo: Photo) =>
      previewDiagnosis(farmId, cattleId, await preparePhoto(photo), scanKey()),
  });
}

/** The cow's last weight and temperature, shown beside new ones (the cow sheet's read, shared in the cache). */
export function useCowLast(cattleId: string) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: ['cattle-twin', farmId, cattleId],
    queryFn: () => getCattleTwin(farmId, cattleId),
  });
}
