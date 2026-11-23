import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import {
  Check,
  CircleAlert,
  ClipboardX,
  Clock,
  Play,
  RotateCcw,
  Tag,
  type LucideIcon,
} from 'lucide-react-native';
import { useState } from 'react';
import {
  ActivityIndicator,
  KeyboardAvoidingView,
  Platform,
  Pressable,
  ScrollView,
  Text,
  View,
} from 'react-native';
import type { EvidenceValue, TaskReview } from '@/api/acceptance.api';
import {
  EmptyState,
  Group,
  GroupRow,
  GroupTitle,
  PrimaryButton,
  ScreenHeader,
  type TileTone,
} from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { ReadingsSent } from '@/features/health';
import { BLOCKED_TEXT, BlockedSheet } from '../components/BlockedSheet';
import { EvidenceCamera } from '../components/EvidenceCamera';
import { StepCard } from '../components/StepCard';
import { useTaskRun } from '../hooks';
import { useIntake } from '../hooks/useIntake';
import { useReadings } from '../hooks/useReadings';
import { useTargets } from '../hooks/useTargets';
import { progress as intakeProgress } from '../utils/intakeRun';
import { CHECK_KINDS, PHOTO_KINDS, unbroken, withoutCowList } from '../utils/checkRun';
import { runStep } from '../utils/cowRun';
import { useStepPhotos } from '../utils/evidencePhotos';
import { barnName } from '../utils/month';
import { taskSteps } from '../utils/taskSteps';

/** Starting opens this long before the planned time. */
const EARLY_START_MIN = 30;

/** The barn named in the task's text, else the farm. */
const placeOf = (text?: string | null) => barnName(text) ?? 'Tại trại';

/**
 * One task as the worker does it (design: luồng làm việc được giao). The head says what, when and how the owner checks
 * it; the owner's word (returned, or the worker's own "không làm được") sits under it; then the task's steps as a
 * line — each one's input while it is the step being done, photos only from the camera here. The bar at the bottom
 * follows the work: opens 30 minutes before, start, how many steps are left, hand it in.
 */
export function TaskRunScreen({ id }: { id: string }) {
  const { u } = useDesign();
  const {
    task,
    isLoading,
    spec,
    look,
    submit,
    start,
    complete,
    handIn,
    blocked,
    sendPhoto,
    unsendPhoto,
  } = useTaskRun(id);
  const { photos, add, retry, remove } = useStepPhotos(id, sendPhoto, unsendPhoto);
  const cows = useTargets(id);
  // Nhập bò is done on its own screen, cow by cow; this screen leads there.
  const intake = useIntake(id, spec?.taskType === 'intake');
  // Kiểm tra đàn, Cập nhật thông số given for some cows or a lot, Tắm and Cắt móng (a photo of each cow): done cow by
  // cow on the run screen.
  const byCow = CHECK_KINDS.includes(spec?.taskType ?? '') && (cows.data?.length ?? 0) > 0;
  const byCowTitle =
    spec?.taskType === 'herdcheck'
      ? 'Kiểm tra từng con'
      : spec?.taskType === 'sell'
        ? 'Cân & giao từng con'
        : PHOTO_KINDS.includes(spec?.taskType ?? '')
          ? 'Chụp từng con'
          : 'Làm từng con';
  // Cập nhật thông số the worker sent for one cow: the readings are its evidence; returned, they are sent again.
  const held = useReadings(id, spec?.taskType === 'readings' && cows.isSuccess && !byCow);
  // A feeding (Còn / Hết, bags, the bags' photos) goes step by step on its own screen.
  const feeding = spec?.taskType === 'feed' && spec.evidence.some((e) => e.kind === 'trough');
  const [shooting, setShooting] = useState<number | null>(null);
  const [blocking, setBlocking] = useState(false);
  const [savingStep, setSavingStep] = useState<number | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [openedAt] = useState(() => Date.now());
  // Why a feeding was poured off its ration; sent with the hand-in.
  const back = () => (router.canGoBack() ? router.back() : router.replace('/home'));

  if (isLoading) {
    return (
      <View style={{ flex: 1, backgroundColor: colors.ground }}>
        <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center' }}>
          <ActivityIndicator color={colors.brand} />
        </View>
      </View>
    );
  }
  if (!task) {
    return (
      <View style={{ flex: 1, backgroundColor: colors.ground }}>
        <View style={{ height: u(16) }} />
        <EmptyState
          icon={ClipboardX}
          title="Không thấy việc này"
          body="Việc có thể đã được đổi người hoặc không thuộc hôm nay."
        />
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
  // An open feeding is done on its own screen (FeedRunScreen); its steps show here once it is handed in.
  const run =
    spec && !isIntake && !readings && !byCow && !(feeding && open) ? taskSteps(spec) : null;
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
  const time = task.scheduledAt.slice(11, 16);
  const due = task.dueAt?.slice(11, 16);
  const opensAt = new Date(task.scheduledAt).getTime() - EARLY_START_MIN * 60_000;
  const canStart = openedAt >= opensAt;
  const place =
    placeOf(task.description) !== 'Tại trại' ? placeOf(task.description) : placeOf(task.title);
  // An iOS large title stays one line: the work's name leads ("Cân & giao bò"), the rest of its title ("9 con")
  // goes to the small line under it with its type.
  const [head, ...more] = (task.title || 'Công việc').split(' · ').map((x) => x.trim());
  const shootingStep = shooting != null ? run?.steps[shooting] : undefined;
  // The task's text without the place, which has its own row.
  // The cows' tags are not repeated here when the cows are listed on their own below.
  const details = withoutCowList(
    (task.description ?? '')
      .split(' · ')
      .map((x) => x.trim())
      .filter((x) => x && x !== place && barnName(x) !== place)
      .join(' · '),
    (cows.data ?? []).map((c) => c.code),
  );

  const saveStep = async (index: number, value: EvidenceValue) => {
    setError(null);
    setSavingStep(index);
    try {
      await submit.mutateAsync([{ index, value }]);
    } catch {
      setError('Chưa lưu được bước này. Kiểm tra mạng rồi thử lại.');
    } finally {
      setSavingStep(null);
    }
  };

  const act = async () => {
    setError(null);
    setBusy(true);
    try {
      if (recheck) redo();
      else if (task.status === 'PLANNED') {
        await start(task);
        if (isIntake) toIntake();
        else if (byCow || feeding) toRun();
      } else if (isIntake) toIntake();
      else if (byCow || (feeding && open)) toRun();
      else if (readings) redo();
      else {
        if (spec) await handIn(null);
        else await complete({ task });
        back();
      }
    } catch {
      setError(
        task.status === 'PLANNED'
          ? 'Chưa bắt đầu được. Thử lại.'
          : 'Chưa nộp được. Kiểm tra mạng rồi thử lại.',
      );
    } finally {
      setBusy(false);
    }
  };

  const cta = recheck
    ? 'Đo lại con này'
    : settled
      ? 'Chờ kiểm tra lại'
      : task.status === 'PLANNED'
        ? canStart
          ? 'Bắt đầu làm'
          : `Mở lúc ${new Date(opensAt).toTimeString().slice(0, 5)}`
        : isIntake
          ? review === 'RETURNED'
            ? 'Sửa rồi nộp lại'
            : 'Nhập từng con'
          : byCow
            ? byCowTitle
            : feeding && open
              ? 'Cho ăn từng bước'
              : readings
                ? 'Làm lại'
                : run && !run.ready
                  ? `Còn ${run.missing} bước để nộp`
                  : !spec
                    ? 'Hoàn thành'
                    : review === 'RETURNED'
                      ? 'Nộp lại'
                      : 'Nộp';
  const ctaDisabled = recheck
    ? false
    : settled ||
      (task.status === 'PLANNED' ? !canStart : feeding && open ? false : !!run && !run.ready);

  return (
    <KeyboardAvoidingView
      behavior={Platform.OS === 'ios' ? 'padding' : undefined}
      style={{ flex: 1, backgroundColor: colors.ground }}
    >
      <StatusBar style="dark" />
      <ScreenHeader
        title={head}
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
                Không làm được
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
      >
        <StatusCard
          task={task}
          review={spec?.review}
          time={time}
          due={due}
          opensAt={canStart ? null : new Date(opensAt).toTimeString().slice(0, 5)}
        />

        {/* Readings sent on their own have no time, place or brief to show: the status card says when. */}
        {!readings && (
          <View>
            <GroupTitle>THÔNG TIN</GroupTitle>
            <Group>
              <InfoRow label="Giờ" value={due ? `${time} – ${due}` : time} />
              <InfoRow label="Nơi" value={place} />
              {details ? <InfoRow label="Chi tiết" value={details} /> : null}
            </Group>
          </View>
        )}

        {/* Cập nhật thông số as it was sent: every part, laid out like the form. */}
        {readings ? <ReadingsSent readings={readings} taskId={id} /> : null}

        {isIntake && intakeDone ? (
          <View>
            <GroupTitle>CÔNG VIỆC</GroupTitle>
            <Group>
              <GroupRow
                icon={Tag}
                tone={intakeDone.full ? 'brand' : 'plain'}
                title="Nhập từng con"
                sub={`${intakeDone.done}/${intakeDone.total} con${intakeDone.look ? ` · ${intakeDone.look} cần để ý` : ''}`}
                subColor={intakeDone.look ? colors.danger : colors.inkMuted}
                right={
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{ fontSize: u(15), fontWeight: '600', color: colors.ink }}
                  >
                    {Math.round((intakeDone.done / Math.max(1, intakeDone.total)) * 100)}%
                  </Text>
                }
                onPress={toIntake}
              />
            </Group>
          </View>
        ) : null}
        {byCow && spec ? (
          <View>
            <GroupTitle>CÔNG VIỆC</GroupTitle>
            <Group>
              <GroupRow
                icon={Tag}
                tone={cowsDone === cows.data!.length ? 'brand' : 'plain'}
                title={byCowTitle}
                sub={`Xong ${cowsDone}/${cows.data!.length} con`}
                subColor={colors.brandInk}
                right={
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{
                      fontSize: u(15),
                      fontWeight: '600',
                      color: colors.ink,
                      fontVariant: ['tabular-nums'],
                    }}
                  >
                    {Math.round((cowsDone / Math.max(1, cows.data!.length)) * 100)}%
                  </Text>
                }
                onPress={started || !open ? toRun : undefined}
                chevron={started || !open}
              />
            </Group>
          </View>
        ) : null}
        {feeding && open && spec ? (
          <View>
            <GroupTitle>CÔNG VIỆC</GroupTitle>
            <Group>
              <GroupRow
                icon={Tag}
                tone={feedDone === 3 ? 'brand' : 'plain'}
                title="Cho ăn từng bước"
                sub={`Kiểm tra máng · Số bao · Ảnh bao · xong ${feedDone}/3`}
                subColor={colors.brandInk}
                onPress={started ? toRun : undefined}
                chevron={started}
              />
            </Group>
          </View>
        ) : null}
        {run && spec ? (
          <>
            {(cows.data?.length ?? 0) > 0 && (
              <View>
                <Group>
                  {runStep(spec.evidence) ? (
                    <GroupRow
                      icon={Tag}
                      tone="brand"
                      title="Làm từng con"
                      sub={`Xong ${cowsDone}/${cows.data!.length} con`}
                      subColor={colors.brandInk}
                      onPress={() => router.push({ pathname: '/run/[id]', params: { id } })}
                    />
                  ) : (
                    // Nothing to type per cow (a catch-up vaccine): the cows named for it, checked by their tags.
                    <GroupRow
                      icon={Tag}
                      tone="brand"
                      title={`${cows.data!.length} con`}
                      sub={cows.data!.map((c) => unbroken(c.code)).join(', ')}
                      subColor={colors.brandInk}
                      chevron={false}
                    />
                  )}
                </Group>
              </View>
            )}
            <View
              style={{
                flexDirection: 'row',
                justifyContent: 'space-between',
                alignItems: 'baseline',
                marginBottom: u(-10),
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{
                  fontSize: u(13),
                  fontWeight: '600',
                  letterSpacing: 0.6,
                  color: colors.inkMuted,
                }}
              >
                {started || !open ? 'CÁC BƯỚC' : 'CÁC BƯỚC · BẮT ĐẦU ĐỂ LÀM'}
              </Text>
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{
                  fontSize: u(15),
                  fontWeight: '600',
                  color: run.ready ? colors.brandInk : colors.inkMuted,
                }}
              >
                {run.doneRequired}/{run.totalRequired}
              </Text>
            </View>
            {run.steps.map((s, i) => (
              <StepCard
                key={s.index}
                step={s}
                last={i === run.steps.length - 1}
                open={open && started}
                photos={photos[s.index] ?? []}
                saving={savingStep === s.index}
                onSave={(v) => void saveStep(s.index, v)}
                onShoot={() => setShooting(s.index)}
                onDropPhoto={(uri) => remove(s.index, uri)}
                onRetryPhoto={(uri) => retry(s.index, uri)}
              />
            ))}
          </>
        ) : null}
        {error ? (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ marginTop: u(14), fontSize: u(15), fontWeight: '400', color: colors.danger }}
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
            // Same inset as the steps above, so the button lines up with the cards.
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

      <EvidenceCamera
        open={shooting != null}
        title={shootingStep?.label ?? 'Chụp ảnh'}
        place={place}
        onShot={(shot) => shooting != null && add(shooting, shot)}
        onClose={() => setShooting(null)}
      />
      <BlockedSheet
        open={blocking}
        sending={blocked.isPending}
        error={blocked.isError ? 'Chưa gửi được. Thử lại.' : null}
        onClose={() => setBlocking(false)}
        onSend={(reason, note) =>
          blocked.mutate({ reason, note: note || null }, { onSuccess: () => setBlocking(false) })
        }
      />
    </KeyboardAvoidingView>
  );
}

const clockOf = (local?: string | null) => (local ? local.slice(11, 16) : null);

/** One line of the task's details: the label left, the value right (iOS settings row). */
function InfoRow({ label, value }: { label: string; value: string }) {
  const { u } = useDesign();
  return (
    <View
      style={{
        minHeight: u(48),
        flexDirection: 'row',
        alignItems: 'center',
        gap: u(16),
        paddingHorizontal: u(14),
        paddingVertical: u(10),
      }}
    >
      <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(15), color: colors.inkMuted }}>
        {label}
      </Text>
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{
          flex: 1,
          textAlign: 'right',
          fontSize: u(15),
          fontWeight: '400',
          color: colors.ink,
        }}
      >
        {value}
      </Text>
    </View>
  );
}

/**
 * Where the task stands, in one card: to start (and when it opens), under way with its due time, handed in and
 * waiting for the owner, sent back with the owner's words, reported as not doable, or done.
 */
function StatusCard({
  task,
  review,
  time,
  due,
  opensAt,
}: {
  task: { status: string };
  review?: TaskReview;
  time: string;
  due?: string | null;
  opensAt: string | null;
}) {
  const { u } = useDesign();
  const state = review?.state ?? 'OPEN';
  const blockedOpen = !!review?.blockedReason && state !== 'SUBMITTED' && state !== 'ACCEPTED';
  const look: {
    icon: LucideIcon;
    tone: TileTone;
    title: string;
    sub?: string;
    note?: string | null;
  } =
    state === 'SUBMITTED'
      ? {
          icon: Clock,
          tone: 'brand',
          // Whether and how the owner checks it is not the worker's to read: handed in is all it says.
          title: `Đã nộp lúc ${clockOf(review?.handedInAt) ?? '—'}`,
        }
      : state === 'ACCEPTED' || task.status === 'COMPLETED'
        ? {
            icon: Check,
            tone: 'brand',
            title: 'Đã xong',
          }
        : state === 'RETURNED'
          ? {
              icon: RotateCcw,
              tone: 'danger',
              title: 'Không đạt · cần làm lại',
              sub: clockOf(review?.redoDueAt) ? `Hạn ${clockOf(review?.redoDueAt)}` : undefined,
              note: review?.decisionNote,
            }
          : blockedOpen
            ? {
                icon: CircleAlert,
                tone: 'danger',
                title: `Đã báo: ${BLOCKED_TEXT[review!.blockedReason!]}`,
                sub: 'Chờ chủ trại',
                note: review?.blockedNote,
              }
            : task.status === 'IN_PROGRESS'
              ? {
                  icon: Play,
                  tone: 'brand',
                  title: 'Đang làm',
                  sub: due ? `Hạn nộp ${due}` : undefined,
                }
              : {
                  icon: Clock,
                  tone: 'plain',
                  title: `Bắt đầu lúc ${time}`,
                  sub: opensAt ? `Mở lúc ${opensAt}` : 'Có thể bắt đầu',
                };
  return (
    <Group>
      <GroupRow icon={look.icon} tone={look.tone} title={look.title} sub={look.sub} />
      {look.note ? (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            paddingHorizontal: u(14),
            paddingVertical: u(12),
            fontSize: u(15),
            lineHeight: u(21),
            color: colors.ink,
          }}
        >
          “{look.note}”
        </Text>
      ) : null}
    </Group>
  );
}
