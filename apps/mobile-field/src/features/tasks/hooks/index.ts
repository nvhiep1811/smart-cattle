import { t as ui } from '@lingui/core/macro';
import { ApiError } from '@/api/errors';
import { useLingui } from '@lingui/react/macro';
import { formatClock } from '@/utils/formatClock';
import { onlineManager, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import * as Crypto from 'expo-crypto';
import { useCallback, useEffect, useMemo } from 'react';
import { useProfile } from '@/features/auth';
import { useI18n } from '@/i18n';
import {
  completeWorkTask,
  getWorkTask,
  startWorkTask,
  updateTaskProgress,
  type WorkTask,
} from '@/api/tasks.api';
import { getFarm, getWorkSchedule } from '@/api/farm.api';
import {
  CARRY_DAYS,
  fetchCarryTasksBundle,
  fetchDayTasksBundle,
  listAllTaskSpecs,
  toLocalDayKey,
  toLocalDayString,
  workTaskKeys as keys,
} from '@/lib/homePrefetch';
import type { TimelineShiftItem } from '../components/SolarShiftArc';
import {
  bindStepPhotos,
  unbindStepPhoto,
  getTaskTypes,
  handInTask,
  listTaskSpecs,
  reportBlocked,
  type BlockedReason,
  submitEvidence,
  type EvidenceValue,
  type TaskSpec,
} from '@/api/acceptance.api';
import type { SendPhoto } from '../utils/evidencePhotos';
import { PhotoUploadPaused, uploadStepPhoto } from '@/features/evidence';
import { lateDays as lateDaysOf } from '../utils/carry';
import { prefetchTargets } from './useTargets';
import { lateness } from '../utils/lateness';
import { phaseView } from '../utils/phaseView';
import { pruneStepDrafts } from './useStepDraft';
import { useTaskPhases } from './useTaskPhases';
import { describeTask } from '../utils/taxonomy';
import { indexTaskSpecs } from '../utils/taskSpecs';
import { provinceCentre, sunTimes, type SunTimes } from '../utils/sunTimes';
import { toWorkSchedule, type WorkSchedule } from '../utils/workClock';
import type { ActiveShiftTask, DailyTaskItem } from '../types';
import { isOffline, localStamp, outbox, retryRead, sendOrQueue } from '@/sync';
import type { QueryClient } from '@tanstack/react-query';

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

/**
 * Keeps list-level spec caches (`specs` on Home, `month-specs` on Month/History) aligned with a freshly fetched
 * single-task spec, so a returned or accepted review never stays stuck as "Đã nộp" when navigating back.
 */
function syncSpecIntoLists(client: QueryClient, farmId: string, updated: TaskSpec) {
  let reviewChanged = false;
  const patch = (data: unknown) => {
    if (!Array.isArray(data)) return data;
    const idx = data.findIndex(
      (item): item is TaskSpec =>
        !!item && typeof item === 'object' && (item as TaskSpec).workTaskId === updated.workTaskId,
    );
    if (idx < 0) return data;
    const prev = data[idx];
    if (prev.review?.state !== updated.review?.state) reviewChanged = true;
    const next = data.slice();
    next[idx] = updated;
    return next;
  };
  client.setQueriesData({ queryKey: ['work-tasks', farmId, 'day-specs'] }, patch);
  client.setQueriesData({ queryKey: ['work-tasks', farmId, 'carry-specs'] }, patch);
  client.setQueriesData({ queryKey: ['work-tasks', farmId, 'month-specs'] }, patch);
  if (reviewChanged) {
    void client.invalidateQueries({ queryKey: ['work-tasks', farmId, 'phases'] });
  }
}

/** A hand-in kept with no signal: the task shows as handed in (waiting for the owner) until it is sent. */
function markHandedIn(client: QueryClient, farmId: string, taskId: string) {
  const apply = (spec: TaskSpecLike | null | undefined) =>
    spec
      ? {
          ...spec,
          review: { ...spec.review, state: 'SUBMITTED', handedInAt: localStamp() },
        }
      : spec;
  const next = client.setQueryData(keys.spec(farmId, taskId), apply) as TaskSpec | null | undefined;
  if (next) syncSpecIntoLists(client, farmId, next);
}
type TaskSpecLike = { review?: Record<string, unknown> } & Record<string, unknown>;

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
      return ui`Cho ăn theo khẩu phần`;
    case 'CARE':
      return ui`Chăm sóc & vệ sinh chuồng`;
    case 'VACCINATION':
      return ui`Tiêm vắc xin theo lịch`;
    default:
      return ui`Công việc hiện trường`;
  }
}

/** The shared task taxonomy (GET /task-types); it only changes with a server release. */
export function useTaskTypes() {
  const { farmId } = useProfile();
  const { locale } = useI18n();
  return useQuery({
    queryKey: keys.types(farmId, locale),
    queryFn: () => getTaskTypes(farmId),
    staleTime: Infinity,
  });
}

/** One of my tasks with its spec, for the task screen. */
export function useTaskRun(id: string) {
  const { farmId, userId } = useProfile();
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
    queryFn: async () => {
      const fresh = (await listTaskSpecs(farmId, [id]))[0] ?? null;
      if (fresh) syncSpecIntoLists(queryClient, farmId, fresh);
      return fresh;
    },
    staleTime: 0,
  });
  const submit = useMutation({
    mutationFn: async (items: { index: number; value: EvidenceValue }[]) => {
      const key = Crypto.randomUUID();
      const sent = await sendOrQueue(
        outbox,
        {
          id: key,
          farmId,
          kind: 'step-evidence',
          label: task?.title ?? '',
          taskId: id,
          request: {
            method: 'POST',
            path: `/work-tasks/${id}/evidence`,
            body: { items },
          },
        },
        () => submitEvidence(farmId, id, items, key),
      );
      return sent.queued ? null : sent.value;
    },
    onSuccess: (next) => {
      if (next) queryClient.setQueryData(keys.spec(farmId, id), next);
      void queryClient.invalidateQueries({ queryKey: keys.all(farmId) });
    },
  });
  // A task with a spec is handed in for the owner's review; one without is completed as before.
  const handIn = useMutation({
    // With no signal the hand-in is kept and sent later under the same key (sync/outbox).
    mutationFn: async (note?: string | null) => {
      const key = Crypto.randomUUID();
      // When the work was done: sent as is even if the hand-in waits for signal in the outbox.
      const doneAt = new Date().toISOString();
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
            body: { note: note || null, doneAt },
          },
        },
        () => handInTask(farmId, id, key, note, doneAt),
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
  // A photo of a step: uploaded and scanned once, then bound to the step; offline photos queue in Outbox (FIFO).
  const sendPhoto = useCallback<SendPhoto>(
    async (step, photo, uploaded) => {
      const key = Crypto.randomUUID();
      const worker = outbox.forWorker(userId, farmId);
      let scanId: string | undefined;
      const enqueue = async (attachmentId?: string): Promise<'queued'> => {
        await outbox.add({
          id: key,
          owner: worker.owner,
          farmId,
          kind: 'step-photo',
          label: task?.title ?? '',
          taskId: id,
          request: {
            method: 'POST',
            path: `/work-tasks/${id}/evidence-files`,
            body: {},
          },
          photo: {
            localUri: photo.uri,
            step,
            width: photo.width,
            height: photo.height,
            takenAt: photo.takenAt,
            scanId,
            attachmentId,
          },
        });
        return 'queued';
      };

      await outbox.load();
      if (!worker.isCurrent() || !onlineManager.isOnline() || outbox.waiting(farmId)) {
        return enqueue(photo.attachmentId);
      }

      let attachmentId = photo.attachmentId;
      try {
        if (!attachmentId) {
          attachmentId = await uploadStepPhoto(farmId, id, photo, {
            isCurrent: worker.isCurrent,
            onUploaded: (pending) => {
              scanId = pending;
            },
          });
          scanId = undefined;
          uploaded(attachmentId);
        }
        if (!worker.isCurrent()) return enqueue(attachmentId);
        const next = await bindStepPhotos(farmId, id, step, [attachmentId], key, photo.takenAt);
        if (!worker.isCurrent()) return 'sent';
        queryClient.setQueryData(keys.spec(farmId, id), next);
        void queryClient.invalidateQueries({ queryKey: ['work-tasks', farmId, 'step-files', id] });
        return 'sent';
      } catch (err) {
        if (
          err instanceof PhotoUploadPaused ||
          isOffline(err) ||
          (err instanceof ApiError && err.code === 'PHOTO_SCAN_TIMEOUT')
        ) {
          return enqueue(attachmentId);
        }
        throw err;
      }
    },
    [farmId, id, queryClient, task?.title, userId],
  );
  const unsendPhoto = useCallback(
    async (attachmentId: string) => {
      const next = await unbindStepPhoto(farmId, id, attachmentId);
      queryClient.setQueryData(keys.spec(farmId, id), next);
      void queryClient.invalidateQueries({ queryKey: ['work-tasks', farmId, 'step-files', id] });
    },
    [farmId, id, queryClient],
  );
  return {
    task,
    isLoading: isLoading || spec.isLoading || (!listed && byId.isLoading),
    isReadPaused:
      (!spec.data && spec.fetchStatus === 'paused') || (!task && byId.fetchStatus === 'paused'),
    refetchRunData: () => Promise.all([spec.refetch(), listed ? undefined : byId.refetch()]),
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
  const { t: tr } = useLingui();
  const { userId, farmId, membershipId } = useProfile();
  const queryClient = useQueryClient();

  const target = targetDate ?? new Date();
  const dayKey = toLocalDayKey(target);
  const dayStart = toLocalDayString(target, false);
  const dayEnd = toLocalDayString(target, true);

  const now = new Date();
  const todayKey = toLocalDayKey(now);
  const isToday = dayKey === todayKey;
  const isPastDay = dayKey < todayKey;

  const query = useQuery({
    queryKey: keys.today(farmId, membershipId, dayKey),
    queryFn: () => fetchDayTasksBundle(queryClient, farmId, membershipId, dayKey, dayStart, dayEnd),
    enabled: !!farmId && !!membershipId,
    staleTime: 20_000,
    retry: retryRead,
    refetchInterval: isToday ? 30_000 : false,
  });

  const rawTasks = useMemo(() => query.data ?? [], [query.data]);
  const rawTaskIds = useMemo(() => rawTasks.map((t) => t.id), [rawTasks]);

  // Work of the last days still open stays on its own day; the week strip marks those days (lateDays).
  const since = new Date(now);
  since.setDate(since.getDate() - CARRY_DAYS);
  const carryFrom = toLocalDayString(since, false);
  const carryTo = toLocalDayString(now, false);
  const carryQuery = useQuery({
    queryKey: keys.carry(farmId, membershipId, todayKey),
    queryFn: () =>
      fetchCarryTasksBundle(queryClient, farmId, membershipId, todayKey, carryFrom, carryTo),
    enabled: !!farmId && !!membershipId,
    staleTime: 30_000,
    refetchInterval: 60_000,
  });
  const carried = useMemo(() => carryQuery.data ?? [], [carryQuery.data]);
  const carriedIds = useMemo(() => carried.map((t) => t.id), [carried]);
  // Quantized to the current minute so render-time Date ticks don't bust memoized timelines/lists.
  const nowAt = Math.floor(now.getTime() / 60_000) * 60_000;
  // One phase and one lateness per task of the selected day (already seeded atomically by `query`).
  const phases = useTaskPhases(rawTaskIds);

  // The shared taxonomy and each task's spec (seeded atomically by `query` and `carryQuery`; offline-cached too).
  const catalog = useTaskTypes();
  const daySpecs = useQuery({
    queryKey: keys.daySpecs(farmId, dayKey),
    queryFn: () => listAllTaskSpecs(farmId, rawTaskIds),
    enabled: rawTaskIds.length > 0,
    staleTime: 30_000,
  });
  const carrySpecs = useQuery({
    queryKey: keys.carrySpecs(farmId, membershipId, todayKey),
    queryFn: () => listAllTaskSpecs(farmId, carriedIds),
    enabled: carriedIds.length > 0,
    staleTime: 60_000,
  });
  const specOf = useMemo(
    () => indexTaskSpecs(carrySpecs.data ?? [], daySpecs.data ?? []),
    [carrySpecs.data, daySpecs.data],
  );
  const allSpecs = useMemo(() => [...specOf.values()], [specOf]);

  // The owner's review of each task: handed in (waiting) or sent back (to redo).
  const reviewOf = useMemo(() => {
    const map = new Map<string, 'SUBMITTED' | 'RETURNED'>();
    for (const sp of allSpecs)
      if (sp.review?.state === 'SUBMITTED' || sp.review?.state === 'RETURNED')
        map.set(sp.workTaskId, sp.review.state);
    return map;
  }, [allSpecs]);
  const noteOf = useMemo(
    () => new Map(allSpecs.map((sp) => [sp.workTaskId, sp.review?.decisionNote ?? null])),
    [allSpecs],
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

  // Open work read ahead after the Home transition settles, so offline work is ready without mount jank.
  useEffect(() => {
    if (allSpecs.length === 0) return;
    const ids = [
      ...new Set(
        [...remainingTasks, ...carried]
          .filter((t) => reviewOf.get(t.id) !== 'SUBMITTED')
          .map((t) => t.id),
      ),
    ];
    if (ids.length === 0) return;
    const timer = setTimeout(() => prefetchTargets(queryClient, farmId, ids), 700);
    return () => clearTimeout(timer);
  }, [queryClient, farmId, allSpecs.length, remainingTasks, carried, reviewOf]);

  // Prune orphaned/expired step drafts once today's task list, carry-over, and review states have all loaded.
  const specsReady =
    (rawTaskIds.length === 0 || daySpecs.isSuccess) &&
    (carriedIds.length === 0 || carrySpecs.isSuccess);
  useEffect(() => {
    if (!isToday || !userId || !query.isSuccess || !carryQuery.isSuccess || !specsReady) return;
    const openIds = new Set(
      [...remainingTasks, ...carried]
        .filter((t) => reviewOf.get(t.id) !== 'SUBMITTED')
        .map((t) => t.id),
    );
    pruneStepDrafts(userId, openIds);
  }, [
    isToday,
    userId,
    query.isSuccess,
    carryQuery.isSuccess,
    specsReady,
    remainingTasks,
    carried,
    reviewOf,
  ]);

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
        ? tr`Chuồng ${barn}`
        : tr`Theo kế hoạch trang trại`;

    const timeStr = formatClock(target.scheduledAt, '08:00');
    const dueStr = formatClock(target.dueAt, '10:00');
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
  }, [rawTasks, reviewOf, tr]);

  // Convert real database tasks to SolarShiftArc timeline dots
  const timelineItems: TimelineShiftItem[] = useMemo(() => {
    if (rawTasks.length === 0) return [];

    // A cancelled task is no longer work of the day: as an arc it would stay grey and the ring
    // would never close, while the "còn lại" count already leaves it out.
    return rawTasks
      .filter((t) => t.status !== 'CANCELLED')
      .map((t) => {
        const timeStr = formatClock(t.scheduledAt, '08:00');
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
            t.description ||
            (t.status === 'COMPLETED' ? tr`Đã hoàn thành` : tr`Đang chờ thực hiện`),
          progressStr: t.status === 'COMPLETED' ? '100%' : `${t.progressPercent}%`,
          statusLabel:
            phaseView(phases.byId.get(t.id), phases.offset, nowAt)?.label ??
            (t.status === 'COMPLETED'
              ? 'ĐÃ XONG'
              : reviewOf.get(t.id) === 'SUBMITTED'
                ? 'CHỜ DUYỆT'
                : reviewOf.get(t.id) === 'RETURNED'
                  ? 'CẦN LÀM LẠI'
                  : t.status === 'IN_PROGRESS'
                    ? 'ĐANG LÀM'
                    : 'TIẾP THEO'),
          isCompleted: t.status === 'COMPLETED',
          isUrgent: t.priority === 'URGENT' || t.priority === 'HIGH',
          barnBadge: barn,
          review: reviewOf.get(t.id),
        };
      });
  }, [rawTasks, reviewOf, phases, nowAt, tr]);

  // Convert real database tasks to UpcomingTaskList items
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
        const view = phaseView(phases.byId.get(t.id), phases.offset, nowAt);
        const guessed = lateness(t, nowAt)?.text ?? (isPastDay ? tr`Trễ hạn` : null);
        // The server's word when it has answered; the old reading meanwhile (compared while both run, in development).
        const late = view ? view.late : guessed;
        if (__DEV__ && view && view.late !== guessed)
          console.info('[phase-shadow]', t.title, { guessed, server: view.late });
        const timeStr = formatClock(t.scheduledAt, '08:00');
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
              ? tr`Cần làm lại · ${noteOf.get(t.id) ?? tr`chủ trại trả lại`}`
              : late
                ? `${late} · ${t.description || tr`chưa xong`}`
                : t.description || tr`Nhiệm vụ trong ngày`,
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
  }, [rawTasks, isPastDay, nowAt, specOf, catalog.data, reviewOf, noteOf, phases, tr]);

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
          const timeStr = formatClock(at);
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
        new Map(allSpecs.map((sp) => [sp.workTaskId, sp.planDate ?? null])),
      ),
    [carried, reviewOf, allSpecs],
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
    // Handed to the lot's new keeper, who started it already (bàn giao lô): the list drops it; the error says so.
    onError: (e) => {
      if (e instanceof ApiError && e.code === 'TASK_REASSIGNED')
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

  // Both queries seed their specs & phases atomically inside queryFn, so two parallel refetches refresh everything.
  const refetchAll = useCallback(async () => {
    await Promise.all([query.refetch(), carryQuery.refetch()]);
  }, [query, carryQuery]);

  return {
    ...query,
    /** True before the first server/cache answer arrives (even if paused), preventing false "0 tasks" flashes. */
    isInitialLoading: query.isPending && !query.isError && rawTasks.length === 0,
    isRefetching: query.isRefetching || carryQuery.isRefetching,
    refetch: refetchAll,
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
