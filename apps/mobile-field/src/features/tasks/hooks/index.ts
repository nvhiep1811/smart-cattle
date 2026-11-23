import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import * as Crypto from 'expo-crypto';
import { useCallback, useEffect, useMemo } from 'react';
import { useProfile } from '@/features/auth';
import {
  completeWorkTask,
  getWorkTask,
  listWorkTasks,
  startWorkTask,
  updateTaskProgress,
  type WorkTask,
} from '@/api/tasks.api';
import { getFarm, getWorkSchedule } from '@/api/farm.api';
import type { TimelineShiftItem } from '../components/SolarShiftArc';
import {
  bindStepPhotos,
  unbindStepPhoto,
  getTaskTypes,
  handInTask,
  listTaskSpecs,
  reportBlocked,
  withoutRunParts,
  type BlockedReason,
  submitEvidence,
  type EvidenceValue,
} from '@/api/acceptance.api';
import type { SendPhoto } from '../utils/evidencePhotos';
import { uploadStepPhoto } from '../utils/stepPhotoUpload';
import { lateDays as lateDaysOf } from '../utils/carry';
import { prefetchTargets } from './useTargets';
import { lateness } from '../utils/lateness';
import { describeTask } from '../utils/taxonomy';
import { provinceCentre, sunTimes, type SunTimes } from '../utils/sunTimes';
import { toWorkSchedule, type WorkSchedule } from '../utils/workClock';
import type { ActiveShiftTask, DailyTaskItem } from '../types';
import { localStamp, outbox, sendOrQueue } from '@/sync';
import type { QueryClient } from '@tanstack/react-query';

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

/**
 * Work started with no signal: every cached copy of the task shows it under way until the start reaches the server
 * (sync/outbox) and the lists are read again.
 */
function markStarted(client: QueryClient, farmId: string, taskId: string) {
  const started = (t: unknown) =>
    t && typeof t === 'object' && (t as WorkTask).id === taskId && 'scheduledAt' in t
      ? { ...(t as WorkTask), status: 'IN_PROGRESS' as const }
      : t;
  client.setQueriesData({ queryKey: keys.all(farmId) }, (data: unknown) =>
    Array.isArray(data) ? data.map(started) : started(data),
  );
}

/** A hand-in kept with no signal: the task shows as handed in (waiting for the owner) until it is sent. */
function markHandedIn(client: QueryClient, farmId: string, taskId: string) {
  client.setQueryData(keys.spec(farmId, taskId), (spec: TaskSpecLike | null | undefined) =>
    spec
      ? {
          ...spec,
          review: { ...spec.review, state: 'SUBMITTED', handedInAt: localStamp() },
        }
      : spec,
  );
}
type TaskSpecLike = { review?: Record<string, unknown> } & Record<string, unknown>;

/** How far back the week strip marks days with work still open. */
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
  // Today's list first; a task of another day (late work opened from its own day) is read by id.
  const listed = tasks.find((t) => t.id === id);
  const byId = useQuery({
    queryKey: [...keys.all(farmId), 'one', id],
    queryFn: () => getWorkTask(farmId, id),
    enabled: !isLoading && !listed,
  });
  const task = listed ?? byId.data;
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
    // With no signal the hand-in is kept and sent later under the same key (sync/outbox).
    mutationFn: async (note?: string | null) => {
      const key = Crypto.randomUUID();
      const sent = await sendOrQueue(
        outbox,
        {
          id: key,
          farmId,
          kind: 'hand-in',
          label: task?.title ?? '',
          taskId: id,
          request: {
            method: 'POST',
            path: `/work-tasks/${id}/hand-in`,
            body: { note: note || null },
          },
        },
        () => handInTask(farmId, id, key, note),
      );
      if (sent.queued) {
        markHandedIn(queryClient, farmId, id);
        return null;
      }
      return sent.value;
    },
    onSuccess: (next) => {
      if (next) queryClient.setQueryData(keys.spec(farmId, id), next);
      void queryClient.invalidateQueries({ queryKey: keys.all(farmId) });
      // A handed-in move shows the cow in its new barn at once.
      void queryClient.invalidateQueries({ queryKey: ['pending-moves', farmId] });
      void queryClient.invalidateQueries({ queryKey: ['barn-slots', farmId] });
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
  const unsendPhoto = useCallback(
    async (attachmentId: string) => {
      const next = await unbindStepPhoto(farmId, id, attachmentId);
      queryClient.setQueryData(keys.spec(farmId, id), next);
    },
    [farmId, id, queryClient],
  );
  return {
    task,
    isLoading: isLoading || spec.isLoading || (!listed && byId.isLoading),
    spec: spec.data ?? undefined,
    look: task ? describeTask(task.sourceType, spec.data ?? undefined, catalog.data) : null,
    submit,
    start: startTaskAsync,
    complete: completeTaskAsync,
    handIn: handIn.mutateAsync,
    blocked,
    sendPhoto,
    unsendPhoto,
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
      return withoutRunParts(farmId, page.items);
    },
    refetchInterval: 30_000,
  });

  const rawTasks = useMemo(() => query.data ?? [], [query.data]);

  // Work of the last days still open stays on its own day; the week strip marks those days (lateDays).
  const now = new Date();
  const todayKey = toLocalDayString(now, false).slice(0, 10);
  const isPastDay = dayKey < todayKey;
  const carryQuery = useQuery({
    queryKey: keys.carry(farmId, membershipId, todayKey),
    queryFn: async () => {
      const since = new Date(now);
      since.setDate(since.getDate() - CARRY_DAYS);
      const pages = await Promise.all(
        (['PLANNED', 'IN_PROGRESS'] as const).map((status) =>
          listWorkTasks(farmId, {
            assignedMembershipId: membershipId,
            status,
            from: toLocalDayString(since, false),
            to: toLocalDayString(now, false),
            size: 50,
          }),
        ),
      );
      const open = pages.flatMap((p) => p.items);
      return (await withoutRunParts(farmId, open)).sort((a, b) =>
        a.scheduledAt.localeCompare(b.scheduledAt),
      );
    },
    enabled: !!membershipId,
    refetchInterval: 60_000,
  });
  const carried = useMemo(() => carryQuery.data ?? [], [carryQuery.data]);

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

  // Open work read ahead while online (each task's spec and cows), so it opens and can be done with no signal.
  useEffect(() => {
    if (!specs.data) return;
    for (const sp of specs.data)
      if (queryClient.getQueryData(keys.spec(farmId, sp.workTaskId)) === undefined)
        queryClient.setQueryData(keys.spec(farmId, sp.workTaskId), sp);
    const open = [...remainingTasks, ...carried].filter((t) => reviewOf.get(t.id) !== 'SUBMITTED');
    prefetchTargets(queryClient, farmId, [...new Set(open.map((t) => t.id))]);
  }, [queryClient, farmId, specs.data, remainingTasks, carried, reviewOf]);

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
  const nowAt = now.getTime();
  const upcomingDailyTasks: DailyTaskItem[] = useMemo(() => {
    // Returned work first (due again), then what is still to start by its time; on a past day, or past its deadline
    // today, that is late work.
    const returned = (t: WorkTask) => reviewOf.get(t.id) === 'RETURNED';
    return [
      ...rawTasks.filter(returned),
      ...rawTasks.filter((t) => t.status === 'PLANNED' && !returned(t)),
    ]
      .sort(
        (a, b) =>
          Number(returned(b)) - Number(returned(a)) || a.scheduledAt.localeCompare(b.scheduledAt),
      )
      .map((t) => {
        // "Trễ 15 phút" not started past its time, "Quá hạn 40 phút" not done past its end; a day before is late.
        const late = lateness(t, nowAt)?.text ?? (isPastDay ? 'Trễ hạn' : null);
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
          description:
            reviewOf.get(t.id) === 'RETURNED'
              ? `Cần làm lại · ${noteOf.get(t.id) ?? 'chủ trại trả lại'}`
              : late
                ? `${late} · ${t.description || 'chưa xong'}`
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
  }, [rawTasks, isPastDay, nowAt, specOf, catalog.data, reviewOf, noteOf]);

  // The day's work taken up and still open: being done, or handed in and waiting for the owner. What is still to do (or
  // sent back) is in upcomingDailyTasks; work done or accepted is in Lịch sử (HistoryScreen).
  const pendingDailyTasks: DailyTaskItem[] = useMemo(
    () =>
      rawTasks
        .filter(
          (t) =>
            reviewOf.get(t.id) === 'SUBMITTED' ||
            (t.status === 'IN_PROGRESS' && reviewOf.get(t.id) !== 'RETURNED'),
        )
        .map((t) => {
          const at = t.completedAt ?? t.startedAt ?? t.scheduledAt;
          const timeStr = at ? at.slice(11, 16) : '';
          const look = describeTask(t.sourceType, specOf.get(t.id), catalog.data);
          return {
            id: t.id,
            timeStr,
            timeMinutes:
              (parseInt(timeStr.slice(0, 2), 10) || 0) * 60 +
              (parseInt(timeStr.slice(3, 5), 10) || 0),
            title: t.title || getSourceTitle(t.sourceType),
            description: t.description || look.typeName,
            groupKey: look.groupKey,
            taskTypeKey: look.taskTypeKey,
            typeName: look.typeName,
            barnBadge: extractBarn(t.description) || extractBarn(t.title),
            priority: t.priority || 'NORMAL',
            isUrgent: false,
            status: t.status,
            progressPercent: t.progressPercent,
            evidenceActions: [],
            state: reviewOf.get(t.id) === 'SUBMITTED' ? ('WAITING' as const) : ('DOING' as const),
          };
        })
        .sort((a, b) => a.timeMinutes - b.timeMinutes),
    [rawTasks, specOf, catalog.data, reviewOf],
  );

  // Days of the last week whose own work is still open (not today: today's open work is just today's).
  const lateDays = useMemo(
    () =>
      lateDaysOf(
        carried,
        reviewOf,
        new Map((specs.data ?? []).map((sp) => [sp.workTaskId, sp.planDate ?? null])),
      ),
    [carried, reviewOf, specs.data],
  );

  const startMutation = useMutation({
    // With no signal the start is kept and sent later under the same key (sync/outbox); the task shows under way.
    mutationFn: async (task: WorkTask) => {
      const key = Crypto.randomUUID();
      const sent = await sendOrQueue(
        outbox,
        {
          id: key,
          farmId,
          kind: 'task-start',
          label: task.title ?? '',
          taskId: task.id,
          request: {
            method: 'POST',
            path: `/work-tasks/${task.id}/start`,
            body: { expectedVersion: task.version },
          },
        },
        () => startWorkTask(farmId, task.id, task.version, key),
      );
      if (sent.queued) {
        markStarted(queryClient, farmId, task.id);
        return { ...task, status: 'IN_PROGRESS' as const };
      }
      return sent.value;
    },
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
    pendingDailyTasks,
    lateDays,
    startTask: startMutation.mutate,
    updateProgress: progressMutation.mutate,
    completeTask: completeMutation.mutate,
    startTaskAsync: startMutation.mutateAsync,
    completeTaskAsync: completeMutation.mutateAsync,
  };
}
