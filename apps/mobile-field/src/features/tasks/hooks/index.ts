import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import * as Crypto from 'expo-crypto';
import { useCallback, useMemo } from 'react';
import { useProfile } from '@/features/auth';
import {
  completeWorkTask,
  listWorkTasks,
  startWorkTask,
  updateTaskProgress,
  type WorkTask,
} from '@/api/tasks.api';
import { getFarm, getWorkSchedule } from '@/api/farm.api';
import type { TimelineShiftItem } from '../components/SolarShiftArc';
import {
  bindStepPhotos,
  getTaskTypes,
  handInTask,
  listTaskSpecs,
  reportBlocked,
  type BlockedReason,
  submitEvidence,
  type EvidenceValue,
} from '@/api/acceptance.api';
import type { SendPhoto } from '../utils/evidencePhotos';
import { uploadStepPhoto } from '../utils/stepPhotoUpload';
import { carryLabel, isCarried } from '../utils/carry';
import { describeTask } from '../utils/taxonomy';
import { provinceCentre, sunTimes, type SunTimes } from '../utils/sunTimes';
import { toWorkSchedule, type WorkSchedule } from '../utils/workClock';
import type { ActiveShiftTask, DailyTaskItem } from '../types';

const keys = {
  all: (farmId: string) => ['work-tasks', farmId] as const,
  types: (farmId: string) => ['task-types', farmId] as const,
  specs: (farmId: string, ids: string) => ['work-tasks', farmId, 'specs', ids] as const,
  spec: (farmId: string, id: string) => ['work-tasks', farmId, 'spec', id] as const,
  today: (farmId: string, memberId?: string, dayKey?: string) =>
    ['work-tasks', farmId, 'today', memberId, dayKey ?? 'current'] as const,
  carry: (farmId: string, memberId?: string, dayKey?: string) =>
    ['work-tasks', farmId, 'carry', memberId, dayKey] as const,
};

/** How far back work left undone is still brought to today. */
const CARRY_DAYS = 7;

/** Format date as local ISO string without timezone (e.g. 2026-10-27T00:00:00) */
function toLocalDayString(date: Date, isEnd = false): string {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, '0');
  const d = String(date.getDate()).padStart(2, '0');
  return isEnd ? `${y}-${m}-${d}T23:59:59` : `${y}-${m}-${d}T00:00:00`;
}

/** Extract barn badge from task title or description (e.g. "Chuồng A" -> "A") */
function extractBarn(text?: string | null): string | undefined {
  if (!text) return undefined;
  const match = text.match(/Chuồng\s+([A-Za-z0-9]+)/i);
  return match ? match[1].toUpperCase() : undefined;
}

/** Map source type to Vietnamese human readable title */
function getSourceTitle(sourceType: WorkTask['sourceType']): string {
  switch (sourceType) {
    case 'FEEDING':
      return 'Cho ăn theo khẩu phần';
    case 'CARE':
      return 'Chăm sóc & vệ sinh chuồng';
    case 'VACCINATION':
      return 'Tiêm vắc xin theo lịch';
    default:
      return 'Công việc hiện trường';
  }
}

/** The shared task taxonomy (GET /task-types); it only changes with a server release. */
export function useTaskTypes() {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: keys.types(farmId),
    queryFn: () => getTaskTypes(farmId),
    staleTime: Infinity,
  });
}

/** One of my tasks with its spec, for the task screen. */
export function useTaskRun(id: string) {
  const { farmId } = useProfile();
  const queryClient = useQueryClient();
  const { tasks, isLoading, startTaskAsync, completeTaskAsync } = useWorkTasks();
  const task = tasks.find((t) => t.id === id);
  const catalog = useTaskTypes();
  const spec = useQuery({
    queryKey: keys.spec(farmId, id),
    queryFn: async () => (await listTaskSpecs(farmId, [id]))[0] ?? null,
  });
  const submit = useMutation({
    mutationFn: (items: { index: number; value: EvidenceValue }[]) =>
      submitEvidence(farmId, id, items, Crypto.randomUUID()),
    onSuccess: (next) => {
      queryClient.setQueryData(keys.spec(farmId, id), next);
      void queryClient.invalidateQueries({ queryKey: keys.all(farmId) });
    },
  });
  // A task with a spec is handed in for the owner's review; one without is completed as before.
  const handIn = useMutation({
    mutationFn: (note?: string | null) => handInTask(farmId, id, Crypto.randomUUID(), note),
    onSuccess: (next) => {
      queryClient.setQueryData(keys.spec(farmId, id), next);
      void queryClient.invalidateQueries({ queryKey: keys.all(farmId) });
    },
  });
  const blocked = useMutation({
    mutationFn: (body: { reason: BlockedReason; note?: string | null }) =>
      reportBlocked(farmId, id, body, Crypto.randomUUID()),
    onSuccess: (next) => {
      queryClient.setQueryData(keys.spec(farmId, id), next);
      void queryClient.invalidateQueries({ queryKey: keys.all(farmId) });
    },
  });
  // A photo of a step: uploaded and scanned once, then bound to the step (sending again after a failure only binds).
  const sendPhoto = useCallback<SendPhoto>(
    async (step, photo, uploaded) => {
      const attachmentId = photo.attachmentId ?? (await uploadStepPhoto(farmId, id, photo));
      uploaded(attachmentId);
      const next = await bindStepPhotos(farmId, id, step, [attachmentId], Crypto.randomUUID());
      queryClient.setQueryData(keys.spec(farmId, id), next);
    },
    [farmId, id, queryClient],
  );
  return {
    task,
    isLoading: isLoading || spec.isLoading,
    spec: spec.data ?? undefined,
    look: task ? describeTask(task.sourceType, spec.data ?? undefined, catalog.data) : null,
    submit,
    start: startTaskAsync,
    complete: completeTaskAsync,
    handIn: handIn.mutateAsync,
    blocked,
    sendPhoto,
  };
}

/** The farm's working day in minutes; null until the owner sets one (then no work/break status). */
export function useWorkSchedule(): WorkSchedule | null {
  const { farmId } = useProfile();
  const query = useQuery({
    queryKey: ['work-schedule', farmId],
    queryFn: () => getWorkSchedule(farmId),
    staleTime: 10 * 60_000,
  });
  return useMemo(() => (query.data ? toWorkSchedule(query.data) : null), [query.data]);
}

/**
 * Today's sunrise and sunset at the farm's province (the middle of Vietnam when it has none), so the
 * day arc swaps moon and sun when the real sky does.
 */
export function useSunTimes(): SunTimes {
  const { farmId } = useProfile();
  const farm = useQuery({
    queryKey: ['farm', farmId],
    queryFn: () => getFarm(farmId),
    staleTime: 60 * 60_000,
  });
  const provinceCode = farm.data?.provinceCode;
  const day = new Date().toDateString();
  return useMemo(() => {
    const [lat, lon] = provinceCentre(provinceCode);
    return sunTimes(new Date(day), lat, lon);
  }, [provinceCode, day]);
}

export function useWorkTasks(targetDate?: Date) {
  const { farmId, membershipId } = useProfile();
  const queryClient = useQueryClient();

  const target = targetDate ?? new Date();
  const y = target.getFullYear();
  const m = String(target.getMonth() + 1).padStart(2, '0');
  const d = String(target.getDate()).padStart(2, '0');
  const dayKey = `${y}-${m}-${d}`;
  const dayStart = toLocalDayString(target, false);
  const dayEnd = toLocalDayString(target, true);

  const query = useQuery({
    queryKey: keys.today(farmId, membershipId, dayKey),
    queryFn: async () => {
      const page = await listWorkTasks(farmId, {
        assignedMembershipId: membershipId,
        from: dayStart,
        to: dayEnd,
        size: 50,
      });
      return page.items;
    },
    refetchInterval: 30_000,
  });

  const rawTasks = useMemo(() => query.data ?? [], [query.data]);

  // Today also brings the work of the last days still open (Việc tồn), oldest first.
  const now = new Date();
  const isToday =
    target.getFullYear() === now.getFullYear() &&
    target.getMonth() === now.getMonth() &&
    target.getDate() === now.getDate();
  const carryQuery = useQuery({
    queryKey: keys.carry(farmId, membershipId, dayKey),
    queryFn: async () => {
      const since = new Date(target);
      since.setDate(since.getDate() - CARRY_DAYS);
      const pages = await Promise.all(
        (['PLANNED', 'IN_PROGRESS'] as const).map((status) =>
          listWorkTasks(farmId, {
            assignedMembershipId: membershipId,
            status,
            from: toLocalDayString(since, false),
            to: dayStart,
            size: 50,
          }),
        ),
      );
      return pages
        .flatMap((p) => p.items)
        .sort((a, b) => a.scheduledAt.localeCompare(b.scheduledAt));
    },
    enabled: isToday && !!membershipId,
    refetchInterval: 60_000,
  });
  const carried = useMemo(
    () => (isToday ? (carryQuery.data ?? []) : []),
    [isToday, carryQuery.data],
  );

  // The shared taxonomy and each of today's tasks' spec (type, evidence, review), from the server.
  const catalog = useTaskTypes();
  const ids = useMemo(
    () =>
      [...rawTasks, ...carried]
        .map((t) => t.id)
        .sort()
        .join(','),
    [rawTasks, carried],
  );
  const specs = useQuery({
    queryKey: keys.specs(farmId, ids),
    queryFn: () => listTaskSpecs(farmId, ids.split(',')),
    enabled: ids.length > 0,
  });
  const specOf = useMemo(
    () => new Map((specs.data ?? []).map((sp) => [sp.workTaskId, sp])),
    [specs.data],
  );

  // The owner's review of each task: handed in (waiting) or sent back (to redo).
  const reviewOf = useMemo(() => {
    const map = new Map<string, 'SUBMITTED' | 'RETURNED'>();
    for (const sp of specs.data ?? [])
      if (sp.review?.state === 'SUBMITTED' || sp.review?.state === 'RETURNED')
        map.set(sp.workTaskId, sp.review.state);
    return map;
  }, [specs.data]);
  const noteOf = useMemo(
    () => new Map((specs.data ?? []).map((sp) => [sp.workTaskId, sp.review?.decisionNote ?? null])),
    [specs.data],
  );

  // Remaining tasks: planned or in progress, not handed in (a returned task is work again).
  const remainingTasks = useMemo(
    () =>
      rawTasks.filter(
        (t) =>
          (t.status === 'PLANNED' || t.status === 'IN_PROGRESS') &&
          reviewOf.get(t.id) !== 'SUBMITTED',
      ),
    [rawTasks, reviewOf],
  );

  // Active task: IN_PROGRESS task, or first PLANNED task
  const activeTask: ActiveShiftTask | null = useMemo(() => {
    if (rawTasks.length === 0) return null;

    // A returned task comes first; handed-in work waits for the owner and is not the worker's to do.
    const returned = rawTasks.find((t) => reviewOf.get(t.id) === 'RETURNED');
    const inProgress = rawTasks.find(
      (t) => t.status === 'IN_PROGRESS' && reviewOf.get(t.id) !== 'SUBMITTED',
    );
    const target = returned || inProgress || rawTasks.find((t) => t.status === 'PLANNED');

    if (!target) return null;

    const barn = extractBarn(target.description) || extractBarn(target.title);
    const targetInfo = target.description
      ? target.description
      : barn
        ? `Chuồng ${barn}`
        : 'Theo kế hoạch trang trại';

    const timeStr = target.scheduledAt ? target.scheduledAt.slice(11, 16) : '08:00';
    const dueStr = target.dueAt ? target.dueAt.slice(11, 16) : '10:00';
    // Nothing started yet: the card shows the next task and its time, not "ĐANG LÀM 0%".
    const notStarted = target.status === 'PLANNED';

    return {
      id: target.id,
      title: target.title || getSourceTitle(target.sourceType),
      targetInfo,
      completedCount: target.status === 'COMPLETED' ? 1 : 0,
      totalCount: 1,
      progressPercent: target.progressPercent,
      startTimeStr: timeStr,
      endTimeStr: dueStr,
      badgeText:
        target === returned
          ? 'CẦN LÀM LẠI'
          : target.status === 'COMPLETED'
            ? 'ĐÃ XONG'
            : notStarted
              ? 'TIẾP THEO'
              : 'ĐANG LÀM',
      // A returned task shows its time like the next one; the owner's note is on its row below.
      ratioText:
        notStarted || target === returned
          ? timeStr
          : target.progressNote || `${target.progressPercent}%`,
      isUrgent: target.priority === 'URGENT' || target.priority === 'HIGH',
    };
  }, [rawTasks, reviewOf]);

  // Convert real database tasks to SolarShiftArc timeline dots
  const timelineItems: TimelineShiftItem[] = useMemo(() => {
    if (rawTasks.length === 0) return [];

    // A cancelled task is no longer work of the day: as an arc it would stay grey and the ring
    // would never close, while the "còn lại" count already leaves it out.
    return rawTasks
      .filter((t) => t.status !== 'CANCELLED')
      .map((t) => {
        const timeStr = t.scheduledAt ? t.scheduledAt.slice(11, 16) : '08:00';
        const parts = timeStr.split(':');
        const h = parseInt(parts[0], 10) || 8;
        const m = parseInt(parts[1], 10) || 0;
        const taskMinutes = h * 60 + m;

        // Position along Day shift (06:00 to 18:00 = 720 minutes)
        const tNorm = Math.max(0.06, Math.min(0.94, (taskMinutes - 360) / 720));
        const barn = extractBarn(t.description) || extractBarn(t.title);

        return {
          id: t.id,
          t: tNorm,
          timeStr,
          title: t.title || getSourceTitle(t.sourceType),
          subtitle:
            t.description || (t.status === 'COMPLETED' ? 'Đã hoàn thành' : 'Đang chờ thực hiện'),
          progressStr: t.status === 'COMPLETED' ? '100%' : `${t.progressPercent}%`,
          statusLabel:
            t.status === 'COMPLETED'
              ? 'ĐÃ XONG'
              : reviewOf.get(t.id) === 'SUBMITTED'
                ? 'CHỜ DUYỆT'
                : reviewOf.get(t.id) === 'RETURNED'
                  ? 'CẦN LÀM LẠI'
                  : t.status === 'IN_PROGRESS'
                    ? 'ĐANG LÀM'
                    : 'TIẾP THEO',
          isCompleted: t.status === 'COMPLETED',
          isUrgent: t.priority === 'URGENT' || t.priority === 'HIGH',
          barnBadge: barn,
          review: reviewOf.get(t.id),
        };
      });
  }, [rawTasks, reviewOf]);

  // Convert real database tasks to UpcomingTaskList items
  const upcomingDailyTasks: DailyTaskItem[] = useMemo(() => {
    // Work left from the days before first (already late), then returned work (due again), then what is still to start.
    const left = carried.filter((t) =>
      isCarried(t, reviewOf.get(t.id), specOf.get(t.id)?.planDate),
    );
    return [
      ...left,
      ...rawTasks.filter((t) => reviewOf.get(t.id) === 'RETURNED'),
      ...rawTasks.filter((t) => t.status === 'PLANNED'),
    ].map((t) => {
      const fromBefore = left.includes(t);
      const timeStr = t.scheduledAt ? t.scheduledAt.slice(11, 16) : '08:00';
      const parts = timeStr.split(':');
      const h = parseInt(parts[0], 10) || 8;
      const m = parseInt(parts[1], 10) || 0;
      const barn = extractBarn(t.description) || extractBarn(t.title);
      const look = describeTask(t.sourceType, specOf.get(t.id), catalog.data);

      return {
        id: t.id,
        timeStr,
        timeMinutes: h * 60 + m,
        title: t.title || getSourceTitle(t.sourceType),
        description: fromBefore
          ? `${carryLabel(t.scheduledAt, dayKey)} · ${t.description || 'chưa xong'}`
          : reviewOf.get(t.id) === 'RETURNED'
            ? `Cần làm lại · ${noteOf.get(t.id) ?? 'chủ trại trả lại'}`
            : t.description || 'Nhiệm vụ trong ngày',
        groupKey: look.groupKey,
        taskTypeKey: look.taskTypeKey,
        typeName: look.typeName,
        barnBadge: barn,
        priority: t.priority || 'NORMAL',
        isUrgent: t.priority === 'URGENT' || t.priority === 'HIGH',
        status: t.status,
        progressPercent: t.progressPercent,
        progressNote: t.progressNote || undefined,
        evidenceActions: look.evidenceActions,
      };
    });
  }, [rawTasks, carried, dayKey, specOf, catalog.data, reviewOf, noteOf]);

  const startMutation = useMutation({
    mutationFn: (task: WorkTask) =>
      startWorkTask(farmId, task.id, task.version, Crypto.randomUUID()),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: keys.all(farmId) });
    },
  });

  const progressMutation = useMutation({
    mutationFn: (data: { task: WorkTask; progressPercent: number; note?: string }) =>
      updateTaskProgress(
        farmId,
        data.task.id,
        {
          expectedVersion: data.task.version,
          progressPercent: data.progressPercent,
          progressNote: data.note,
        },
        Crypto.randomUUID(),
      ),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: keys.all(farmId) });
    },
  });

  const completeMutation = useMutation({
    mutationFn: (data: { task: WorkTask; result?: string }) =>
      completeWorkTask(
        farmId,
        data.task.id,
        {
          expectedVersion: data.task.version,
          result: data.result,
        },
        Crypto.randomUUID(),
      ),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: keys.all(farmId) });
    },
  });

  return {
    ...query,
    tasks: rawTasks,
    remainingTasksCount: remainingTasks.length,
    activeTask,
    timelineItems,
    upcomingDailyTasks,
    startTask: startMutation.mutate,
    updateProgress: progressMutation.mutate,
    completeTask: completeMutation.mutate,
    startTaskAsync: startMutation.mutateAsync,
    completeTaskAsync: completeMutation.mutateAsync,
  };
}
