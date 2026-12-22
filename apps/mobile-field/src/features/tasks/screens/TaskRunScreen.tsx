import { useLingui } from '@lingui/react/macro';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import {
  Check,
  CircleAlert,
  ClipboardX,
  Clock,
  CloudOff,
  ListChecks,
  Play,
  RotateCcw,
  Tag,
  type LucideIcon,
} from 'lucide-react-native';
import { useEffect, useState } from 'react';
import { ActivityIndicator, Platform, Pressable, ScrollView, Text, View } from 'react-native';
import type { TaskReview } from '@/api/acceptance.api';
import {
  EmptyState,
  GroupTitle,
  IconTile,
  KeyboardAwareView,
  PrimaryButton,
  Rows,
  ScreenHeader,
  ValueRow,
  type TileTone,
} from '@/components/ui';
import { colors } from '@/theme/colors';
import { formatClock } from '@/utils/formatClock';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { useProfile } from '@/features/auth';
import { ReadingsSent } from '@/features/health';
import { useOutbox } from '@/sync';
import { BLOCKED_TEXT, BlockedSheet } from '../components/BlockedSheet';
import { ProgressEditor } from '../components/ProgressEditor';
import { WorkDataNotice } from '../components/WorkDataNotice';
import { TaskHistory } from '../components/TaskHistory';
import { useTaskRun } from '../hooks';
import { useIntake } from '../hooks/useIntake';
import { useReadings } from '../hooks/useReadings';
import { useTargets } from '../hooks/useTargets';
import { useTaskHistory } from '../hooks/useTaskHistory';
import { progress as intakeProgress } from '../utils/intakeRun';
import { CHECK_KINDS, vaccByCow } from '../utils/checkRun';
import { runStep } from '../utils/cowRun';
import { taskFacts } from '../utils/taskFacts';
import { pageCount, taskSteps } from '../utils/taskSteps';

/** Starting opens this long before the planned time. */
const EARLY_START_MIN = 30;

const clockOf = (local?: string | null) => (local ? formatClock(local) : null);

/**
 * One task as the worker reads it (design: App hiện trường · Nộp việc, màn việc — "Mọi việc · cùng một khuôn"): where
 * it stands in one line (only once it is under way), its facts one a line (Giờ, Vị trí, Lô, Số con, what it takes and
 * how much), the work as one row (Các con or Các bước, how many done), and Lịch sử — every hand-in and decision. The
 * work itself is done on its run screen; the one button says Bắt đầu làm, Làm tiếp, or when it opens.
 */
export function TaskRunScreen({ id }: { id: string }) {
  const { u } = useDesign();
  const { t } = useLingui();
  const {
    task,
    isLoading,
    isReadPaused,
    refetchRunData,
    spec,
    look,
    start,
    progress,
    complete,
    blocked,
  } = useTaskRun(id);
  const cows = useTargets(id);
  const history = useTaskHistory(id, !!spec);
  const { farmId } = useProfile();
  // A hand-in kept on the phone until there is a signal.
  const [editing, setEditing] = useState<NonNullable<typeof task>>();
  const { items } = useOutbox(farmId);
  const pending = items.find(
    (i) => i.taskId === id && (i.kind === 'task-progress' || i.kind === 'task-start'),
  );
  const queued = items.some(
    (i) => i.taskId === id && i.kind === 'hand-in' && i.state === 'waiting',
  );
  // Nhập bò is done on its own screen, cow by cow; this screen leads there.
  const intake = useIntake(id, spec?.taskType === 'intake');
  // Kiểm tra đàn, Cập nhật thông số given for some cows or a lot, Tắm and Cắt móng: done cow by cow on the run screen.
  // …and Tiêm phòng as the catalogue gives it (the vial's label, then every cow): its cows are its work's progress.
  const byCow =
    (CHECK_KINDS.includes(spec?.taskType ?? '') || (!!spec && vaccByCow(spec))) &&
    (cows.data?.length ?? 0) > 0;
  // Cập nhật thông số the worker sent for one cow: the readings are its evidence; returned, they are sent again.
  const held = useReadings(id, spec?.taskType === 'readings' && cows.isSuccess && !byCow);
  const feeding = spec?.taskType === 'feed' && spec.evidence.some((e) => e.kind === 'trough');
  const [blocking, setBlocking] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // The clock the start button reads: it runs while the screen is open, and is read again when another task is shown on
  // the same screen (a task that opens while it is on screen gets its button without leaving).
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const tick = () => setNow(Date.now());
    const first = setTimeout(tick, 0);
    const timer = setInterval(tick, 15_000);
    return () => {
      clearTimeout(first);
      clearInterval(timer);
    };
  }, [id]);
  const back = () => (router.canGoBack() ? router.back() : router.replace('/home'));

  if (isLoading) {
    return (
      <View style={{ flex: 1, backgroundColor: colors.ground }}>
        <ScreenHeader compact title={t`Công việc`} back={back} />
        <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center' }}>
          <ActivityIndicator color={colors.brand} />
        </View>
      </View>
    );
  }
  if (!task) {
    return (
      <View style={{ flex: 1, backgroundColor: colors.ground }}>
        <ScreenHeader compact title={t`Công việc`} back={back} />
        <View style={{ height: u(16) }} />
        {pending || queued ? (
          <Text accessibilityLiveRegion="polite" style={{ color: colors.ink, padding: u(16) }}>
            {pending?.state === 'failed'
              ? t`Chưa gửi được. Mở mục Chờ gửi để kiểm tra.`
              : t`Đã lưu trên máy. Chưa có xác nhận từ máy chủ.`}
          </Text>
        ) : isReadPaused ? (
          <WorkDataNotice status="offline" onRetry={() => void refetchRunData()} />
        ) : (
          <EmptyState
            icon={ClipboardX}
            title={t`Không thấy việc này`}
            body={t`Việc có thể đã được đổi người hoặc không thuộc hôm nay.`}
          />
        )}
      </View>
    );
  }

  const review = spec?.review?.state ?? 'OPEN';
  const open =
    (task.status === 'PLANNED' || task.status === 'IN_PROGRESS') &&
    review !== 'SUBMITTED' &&
    review !== 'ACCEPTED';
  const started = task.status === 'IN_PROGRESS';
  const isIntake = spec?.taskType === 'intake';
  const readings = held.data ?? null;
  // A re-check the owner handed out: measured straight away in the readings form (it starts as it is sent).
  const recheck = !!readings?.recheckOf;
  // Urgent readings the owner refused or disagreed with are settled by a re-check, never sent again.
  const settled = !!readings?.choice && review === 'RETURNED';
  const steps = spec && !isIntake && !readings && !byCow && !feeding ? taskSteps(spec) : null;
  // Counted as the run shows them: a còn / hết choice is on its photo's screen, not a step of its own.
  const pages = steps ? pageCount(steps.steps) : null;
  const cowCount = cows.data?.length ?? 0;
  const cowRun = !!spec && !!runStep(spec.evidence) && cowCount > 0;
  const redo = () =>
    readings &&
    router.push({
      pathname: '/readings/[id]',
      params: { id: readings.cattleId, code: readings.cattleCode, taskId: id },
    });
  const intakeDone = intake.data ? intakeProgress(intake.data.lines) : null;
  const toIntake = () => router.push({ pathname: '/intake/[id]', params: { id } });
  const toRun = () => router.push({ pathname: '/run/[id]', params: { id } });
  const cowsDone = cows.data?.filter((c) => c.doneAt).length ?? 0;
  // A feeding's three steps: the trough (photo and Còn/Hết), the bags poured, the bags' photos.
  const feedDone = (() => {
    if (!feeding || !spec) return 0;
    const has = new Set(spec.submitted.map((x) => x.index));
    const at = (kind: string, nth = 0) =>
      spec.evidence.map((e, i) => (e.kind === kind ? i : -1)).filter((i) => i >= 0)[nth];
    return [
      has.has(at('cam')) && has.has(at('trough')),
      has.has(at('num')),
      has.has(at('cam', 1)),
    ].filter(Boolean).length;
  })();
  const time = formatClock(task.scheduledAt);
  const due = task.dueAt ? formatClock(task.dueAt) : undefined;
  const opensAt = new Date(task.scheduledAt).getTime() - EARLY_START_MIN * 60_000;
  const openingTime = new Date(opensAt).toTimeString().slice(0, 5);
  const canStart = now >= opensAt;
  const { place, facts } = taskFacts(
    task.description,
    task.title,
    spec?.taskType,
    (cows.data ?? []).map((c) => c.code),
  );
  // An iOS large title stays one line: the work's name leads ("Cân & giao bò"), the rest of its title ("9 con")
  // goes to the small line under it with its type.
  const [head, ...more] = (task.title || t`Công việc`).split(' · ').map((x) => x.trim());

  // The work as one row: the cows it is done for, or its steps; how many are done.
  const work: { icon: LucideIcon; label: string; value: string; go?: () => void } | null = isIntake
    ? intakeDone
      ? {
          icon: Tag,
          label: t`Các con`,
          value: `${intakeDone.done}/${intakeDone.total}`,
          go: toIntake,
        }
      : null
    : byCow || cowRun
      ? { icon: Tag, label: t`Các con`, value: `${cowsDone}/${cowCount}`, go: toRun }
      : feeding
        ? { icon: ListChecks, label: t`Các bước`, value: `${feedDone}/3`, go: toRun }
        : steps && steps.totalRequired > 0
          ? {
              icon: ListChecks,
              label: t`Các bước`,
              value: `${pages!.done}/${pages!.total}`,
              go: toRun,
            }
          : cowCount > 0
            ? // Nothing to do cow by cow (a catch-up vaccine): the cows it is for.
              { icon: Tag, label: t`Các con`, value: t`${cowCount} con` }
            : null;

  const act = async () => {
    setError(null);
    setBusy(true);
    try {
      if (recheck) redo();
      else if (task.status === 'PLANNED') {
        await start(task);
        if (isIntake) toIntake();
        else if (spec && !readings) toRun();
      } else if (isIntake) toIntake();
      else if (readings) redo();
      else if (spec) toRun();
      else {
        await complete({ task });
        back();
      }
    } catch {
      setError(
        task.status === 'PLANNED' ? t`Chưa bắt đầu được. Thử lại.` : t`Chưa lưu được. Thử lại.`,
      );
    } finally {
      setBusy(false);
    }
  };

  // One button for every kind of work: start it, go on with it, or when it opens.
  const cta = settled
    ? t`Chờ kiểm tra lại`
    : recheck || task.status === 'PLANNED'
      ? canStart || recheck
        ? t`Bắt đầu làm`
        : t`Mở lúc ${openingTime}`
      : spec
        ? t`Làm tiếp`
        : t`Xong`;
  const ctaDisabled =
    queued ||
    !!editing ||
    pending?.kind === 'task-progress' ||
    (!recheck && (settled || (task.status === 'PLANNED' && !canStart)));

  return (
    <KeyboardAwareView style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <ScreenHeader
        compact
        title={head}
        titleLines={1}
        subtitle={
          readings
            ? readings.cattleCode
            : [...more, look?.typeName && look.typeName !== head ? look.typeName : null]
                .filter(Boolean)
                .join(' · ') || undefined
        }
        back={back}
        actions={
          // Readings the worker sent on their own are done already: they are sent again, never reported as blocked.
          open && spec && !readings ? (
            <Pressable
              accessibilityRole="button"
              onPress={() => setBlocking(true)}
              hitSlop={8}
              style={{
                paddingHorizontal: u(12),
                height: u(32),
                borderRadius: u(10),
                justifyContent: 'center',
                backgroundColor: colors.fill,
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(15), fontWeight: '400', color: colors.ink }}
              >
                {t`Không làm được`}
              </Text>
            </Pressable>
          ) : undefined
        }
      />

      <ScrollView
        contentContainerStyle={{
          paddingHorizontal: u(16),
          paddingTop: u(12),
          paddingBottom: u(140),
          gap: u(22),
        }}
        keyboardShouldPersistTaps="handled"
        keyboardDismissMode={Platform.OS === 'ios' ? 'interactive' : 'on-drag'}
      >
        <StatusLine task={task} review={spec?.review} due={due} queued={queued} />
        {pending ? (
          <Text accessibilityLiveRegion="polite" style={{ color: colors.warning }}>
            {pending.state === 'failed'
              ? t`Chưa gửi được. Mở mục Chờ gửi để kiểm tra.`
              : t`Đã lưu trên máy. Chưa có xác nhận từ máy chủ.`}
          </Text>
        ) : null}
        {editing && editing.id === id && editing.farmId === farmId ? (
          <View style={{ gap: u(10) }}>
            <ProgressEditor
              initial={{
                progressPercent: editing.progressPercent,
                progressNote: editing.progressNote ?? '',
              }}
              minimum={editing.progressPercent}
              label={t`Lưu tiến độ`}
              save={async (v) => {
                await progress({
                  task: editing,
                  progressPercent: v.progressPercent,
                  note: v.progressNote,
                });
                setEditing(undefined);
              }}
            />
            <Pressable
              accessibilityRole="button"
              onPress={() => setEditing(undefined)}
              style={{ padding: u(12) }}
            >
              <Text style={{ color: colors.brandInk }}>{t`Hủy`}</Text>
            </Pressable>
          </View>
        ) : open && started && !spec && !queued && !pending && task.sourceType === 'STANDALONE' ? (
          <Pressable
            accessibilityRole="button"
            onPress={() => setEditing(task)}
            style={{ paddingVertical: u(14) }}
          >
            <Text style={{ color: colors.brandInk, fontWeight: '600' }}>{t`Cập nhật tiến độ`}</Text>
          </Pressable>
        ) : null}

        {/* Readings sent on their own have no time, place or brief to show: the status line says when. */}
        {!readings && (
          <View>
            <GroupTitle>{t`THÔNG TIN`}</GroupTitle>
            <Rows>
              <ValueRow label={t`Giờ`} value={due ? `${time} – ${due}` : time} />
              <ValueRow label={t`Vị trí`} value={place} />
              {facts.map((f) => (
                <ValueRow key={f.label} label={f.label} value={f.value} />
              ))}
            </Rows>
          </View>
        )}

        {/* Cập nhật thông số as it was sent: every part, laid out like the form. */}
        {readings ? <ReadingsSent readings={readings} taskId={id} /> : null}

        {work ? (
          <View>
            <GroupTitle>{t`CÔNG VIỆC`}</GroupTitle>
            <Rows>
              <ValueRow
                icon={work.icon}
                label={work.label}
                value={work.value}
                // Open once it is under way (or to see work handed in); before, Bắt đầu làm leads there.
                onPress={work.go && (started || !open) ? work.go : undefined}
                slot
              />
            </Rows>
          </View>
        ) : null}

        <TaskHistory entries={history.data ?? []} spec={spec} taskId={id} />

        {error ? (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(15), fontWeight: '400', color: colors.danger }}
          >
            {error}
          </Text>
        ) : null}
      </ScrollView>

      {open ? (
        <View
          style={{
            position: 'absolute',
            left: 0,
            right: 0,
            bottom: 0,
            paddingHorizontal: u(16),
            paddingTop: u(12),
            paddingBottom: u(12),
            backgroundColor: colors.ground,
            borderTopWidth: 1,
            borderTopColor: colors.line,
          }}
        >
          <PrimaryButton
            label={cta}
            loading={busy}
            disabled={ctaDisabled}
            onPress={() => void act()}
          />
        </View>
      ) : null}

      <BlockedSheet
        open={blocking}
        sending={blocked.isPending}
        error={blocked.isError ? t`Chưa gửi được. Thử lại.` : null}
        onClose={() => setBlocking(false)}
        onSend={(reason, note) =>
          blocked.mutate({ reason, note: note || null }, { onSuccess: () => setBlocking(false) })
        }
      />
    </KeyboardAwareView>
  );
}

/**
 * Where the task stands, as one line with its time — once something has happened: under way, handed in, sent back,
 * reported as not doable, or done. Work not started has none (Giờ says when; the button says when it opens). The
 * owner's words on a return are in Lịch sử; a report's own words stay under it.
 */
function StatusLine({
  task,
  review,
  due,
  queued,
}: {
  task: { status: string };
  review?: TaskReview;
  due?: string | null;
  /** Handed in with no signal: kept on the phone, sent by itself. */
  queued?: boolean;
}) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const state = review?.state ?? 'OPEN';
  const blockedOpen = !!review?.blockedReason && state !== 'SUBMITTED' && state !== 'ACCEPTED';
  const look: {
    icon: LucideIcon;
    tone: TileTone;
    title: string;
    time?: string | null;
    note?: string | null;
  } | null = queued
    ? { icon: CloudOff, tone: 'warning', title: tr`Đã lưu trên máy. Chưa có xác nhận từ máy chủ.` }
    : state === 'SUBMITTED'
      ? {
          icon: Clock,
          tone: 'brand',
          title: tr`Đã nộp · chờ duyệt`,
          time: clockOf(review?.handedInAt),
        }
      : state === 'ACCEPTED' || task.status === 'COMPLETED'
        ? { icon: Check, tone: 'brand', title: tr`Đạt` }
        : state === 'RETURNED'
          ? {
              icon: RotateCcw,
              tone: 'danger',
              title: tr`Không đạt · cần làm lại`,
              time: clockOf(review?.redoDueAt),
            }
          : blockedOpen
            ? {
                icon: CircleAlert,
                tone: 'danger',
                title: tr`Đã báo: ${BLOCKED_TEXT[review!.blockedReason!]}`,
                note: review?.blockedNote,
              }
            : task.status === 'IN_PROGRESS'
              ? { icon: Play, tone: 'brand', title: tr`Đang làm`, time: due }
              : null;
  if (!look) return null;
  return (
    <Rows>
      <View
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          gap: u(12),
          minHeight: u(56),
          paddingHorizontal: u(14),
        }}
      >
        <IconTile icon={look.icon} tone={look.tone} size={28} />
        <Text
          numberOfLines={1}
          maxFontSizeMultiplier={MAX_SCALE}
          style={[iosText(u, 'body'), { flex: 1, color: colors.ink }]}
        >
          {look.title}
        </Text>
        {look.time ? (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[
              iosText(u, 'subheadline'),
              { color: colors.inkMuted, fontVariant: ['tabular-nums'] },
            ]}
          >
            {look.time}
          </Text>
        ) : null}
      </View>
      {look.note ? (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[
            iosText(u, 'subheadline'),
            { paddingHorizontal: u(14), paddingVertical: u(12), color: colors.ink },
          ]}
        >
          “{look.note}”
        </Text>
      ) : null}
    </Rows>
  );
}
