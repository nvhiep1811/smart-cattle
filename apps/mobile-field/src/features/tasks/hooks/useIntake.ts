import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useProfile } from '@/features/auth';
import {
  freeEarTags,
  getIntake,
  getIntakePapers,
  keepIntakePaper,
  setAsideIntakePaper,
  photographIntakeCow,
  placeIntakeCloseUp,
  recordIntakeLine,
  removeIntakeScan,
  scanIntakeCow,
  setIntakeTag,
  triageIntakeCow,
  type IntakeOrder,
  type IntakePaper,
  type IntakeTriageBody,
  type PaperKind,
  type LineRecord,
} from '@/api/intake.api';
import { scanKey } from '@/api/scan.api';

const intakeKey = (farmId: string, id: string) => ['work-tasks', farmId, 'intake', id] as const;
const papersKey = (farmId: string, id: string) =>
  ['work-tasks', farmId, 'intake', id, 'papers'] as const;

/** The intake of a task with its cows (lines), barns and scans. */
export function useIntake(taskId: string, enabled = true) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: intakeKey(farmId, taskId),
    queryFn: () => getIntake(farmId, taskId),
    enabled,
  });
}

/** Puts a changed line (or a new scan on it) into the cached intake, so the run moves on without a reload. */
function useLinePatch(taskId: string) {
  const { farmId } = useProfile();
  const client = useQueryClient();
  return (
    position: number,
    patch: (l: IntakeOrder['lines'][number]) => IntakeOrder['lines'][number],
  ) =>
    client.setQueryData<IntakeOrder>(intakeKey(farmId, taskId), (old) =>
      old ? { ...old, lines: old.lines.map((l) => (l.position === position ? patch(l) : l)) } : old,
    );
}

export function useRecordLine(taskId: string) {
  const { farmId } = useProfile();
  const patch = useLinePatch(taskId);
  return useMutation({
    mutationFn: ({ position, body }: { position: number; body: LineRecord }) =>
      recordIntakeLine(farmId, taskId, position, body),
    onSuccess: (line) => patch(line.position, () => line),
  });
}

export function useScanCow(taskId: string) {
  const { farmId } = useProfile();
  const patch = useLinePatch(taskId);
  const client = useQueryClient();
  return useMutation({
    // One key per photo sent: a retried request gives back the scan it made, counted once against the allowance.
    mutationFn: ({ position, uri }: { position: number; uri: string }) =>
      scanIntakeCow(farmId, taskId, position, { uri }, scanKey()),
    // An AI scan may change what the server sees in the cow (and so clear its condition): read the intake again.
    onSuccess: (scan, { position }) => {
      patch(position, (l) => ({ ...l, scans: [...l.scans, scan] }));
      void client.invalidateQueries({ queryKey: intakeKey(farmId, taskId) });
    },
  });
}

/** Where on the cow a close-up the AI suspects was taken; it may be placed again while the work is open. */
export function usePlaceCloseUp(taskId: string) {
  const { farmId } = useProfile();
  const patch = useLinePatch(taskId);
  return useMutation({
    mutationFn: ({
      position,
      scanId,
      side,
      pin,
    }: {
      position: number;
      scanId: string;
      side: string;
      pin: { x: number; y: number };
    }) => placeIntakeCloseUp(farmId, taskId, position, scanId, { side, pin }),
    onSuccess: (scan, { position }) =>
      patch(position, (l) => ({ ...l, scans: l.scans.map((s) => (s.id === scan.id ? scan : s)) })),
  });
}

export function useRemoveScan(taskId: string) {
  const { farmId } = useProfile();
  const patch = useLinePatch(taskId);
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ position, scanId }: { position: number; scanId: string }) =>
      removeIntakeScan(farmId, taskId, position, scanId),
    onSuccess: (_, { position, scanId }) => {
      patch(position, (l) => ({ ...l, scans: l.scans.filter((s) => s.id !== scanId) }));
      void client.invalidateQueries({ queryKey: intakeKey(farmId, taskId) });
    },
  });
}

/**
 * What the server sees in the cow being typed (fever or warm, its AI scans suspecting LSD, its signs), asked half a
 * second after the typing stops; the last answer stays while the next is asked. Nothing is saved.
 */
export function useIntakeTriage(
  taskId: string,
  position: number | null,
  body: IntakeTriageBody | null,
) {
  const { farmId } = useProfile();
  const json = position == null || !body ? null : JSON.stringify({ position, ...body });
  const [settled, setSettled] = useState(json);
  useEffect(() => {
    const t = setTimeout(() => setSettled(json), 500);
    return () => clearTimeout(t);
  }, [json]);
  const query = useQuery({
    queryKey: ['intake-triage', farmId, taskId, settled],
    queryFn: () => {
      const { position: at, ...asked } = JSON.parse(settled!) as IntakeTriageBody & {
        position: number;
      };
      return triageIntakeCow(farmId, taskId, at, asked);
    },
    enabled: !!settled,
    staleTime: 60_000,
    placeholderData: keepPreviousData,
  });
  return { ...query, pending: json !== settled || query.isFetching };
}

/** A photo of one side of the cow: not scanned, not metered; one key a photo, so a retry keeps it once. */
export function usePhotographCow(taskId: string) {
  const { farmId } = useProfile();
  const patch = useLinePatch(taskId);
  return useMutation({
    mutationFn: ({ position, uri, angle }: { position: number; uri: string; angle: string }) =>
      photographIntakeCow(farmId, taskId, position, { uri }, angle, scanKey()),
    onSuccess: (scan, { position }) =>
      patch(position, (l) => ({ ...l, scans: [...l.scans.filter((s) => s.id !== scan.id), scan] })),
  });
}

/** Sets the tag of a cow that arrived with its own: the number read off it, or a free stock tag. */
export function useSetTag(taskId: string) {
  const { farmId } = useProfile();
  const patch = useLinePatch(taskId);
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({
      position,
      source,
      code,
    }: {
      position: number;
      source: 'ON_COW' | 'STOCK';
      code: string;
    }) => setIntakeTag(farmId, taskId, position, { source, code }),
    onSuccess: (line) => {
      patch(line.position, () => line);
      void client.invalidateQueries({ queryKey: freeTagsKey(farmId) });
    },
  });
}

const freeTagsKey = (farmId: string) => ['ear-tags', farmId, 'FREE'] as const;

/** The farm's free ear tags, when a cow came without a tag. */
export function useFreeTags(enabled: boolean) {
  const { farmId } = useProfile();
  return useQuery({ queryKey: freeTagsKey(farmId), queryFn: () => freeEarTags(farmId), enabled });
}

/** The intake's purchase papers kept so far (tủ hồ sơ của lô). */
export function usePapers(taskId: string, enabled = true) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: papersKey(farmId, taskId),
    queryFn: () => getIntakePapers(farmId, taskId),
    enabled,
  });
}

/** A paper kept whole: its name, its kind, its pages uploaded in order. */
export function useKeepPaper(taskId: string) {
  const { farmId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    mutationFn: (v: { name: string; kind: PaperKind; attachmentIds: string[]; key: string }) =>
      keepIntakePaper(
        farmId,
        taskId,
        { name: v.name, kind: v.kind, attachmentIds: v.attachmentIds },
        v.key,
      ),
    onSuccess: (paper) =>
      client.setQueryData<IntakePaper[]>(papersKey(farmId, taskId), (old) => [
        ...(old ?? []),
        paper,
      ]),
  });
}

/** A paper set aside while the intake is open. */
export function useSetAsidePaper(taskId: string) {
  const { farmId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    mutationFn: (paperId: string) => setAsideIntakePaper(farmId, taskId, paperId),
    onSuccess: (papers) => client.setQueryData(papersKey(farmId, taskId), papers),
  });
}
