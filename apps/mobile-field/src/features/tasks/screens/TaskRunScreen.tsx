import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { ChevronLeft, CircleAlert, ClipboardX, Clock, Tag } from 'lucide-react-native';
import { useState } from 'react';
import {
  ActivityIndicator,
  KeyboardAvoidingView,
  Platform,
  Pressable,
  ScrollView,
  Text,
  TextInput,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import type { EvidenceValue, TaskReview } from '@/api/acceptance.api';
import { EmptyState, Group, GroupRow, PrimaryButton } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { BLOCKED_TEXT, BlockedSheet } from '../components/BlockedSheet';
import { EvidenceCamera } from '../components/EvidenceCamera';
import { StepCard } from '../components/StepCard';
import { useTaskRun } from '../hooks';
import { useTargets } from '../hooks/useTargets';
import { runStep } from '../utils/cowRun';
import { useStepPhotos } from '../utils/evidencePhotos';
import { pouredOff, taskSteps } from '../utils/taskSteps';
import { REVIEW_TEXT } from '../utils/taxonomy';

/** Starting opens this long before the planned time. */
const EARLY_START_MIN = 30;

/** "Chuồng A" from "Chuồng A - Bò vỗ béo · thùng nước", else the farm. */
const placeOf = (text?: string | null) =>
  text?.match(/Chuồng\s+[A-Za-zÀ-ỹ0-9]+/)?.[0] ?? 'Tại trại';

/**
 * One task as the worker does it (design: luồng làm việc được giao). The head says what, when and how the owner checks
 * it; the owner's word (returned, or the worker's own "không làm được") sits under it; then the task's steps as a
 * line — each one's input while it is the step being done, photos only from the camera here. The bar at the bottom
 * follows the work: opens 30 minutes before, start, how many steps are left, hand it in.
 */
export function TaskRunScreen({ id }: { id: string }) {
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const { task, isLoading, spec, look, submit, start, complete, handIn, blocked, sendPhoto } =
    useTaskRun(id);
  const { photos, add, retry, remove } = useStepPhotos(id, sendPhoto);
  const cows = useTargets(id);
  const [shooting, setShooting] = useState<number | null>(null);
  const [blocking, setBlocking] = useState(false);
  const [savingStep, setSavingStep] = useState<number | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [openedAt] = useState(() => Date.now());
  // Why a feeding was poured off its ration; sent with the hand-in.
  const [why, setWhy] = useState('');
  const back = () => (router.canGoBack() ? router.back() : router.replace('/home'));

  if (isLoading) {
    return (
      <View
        style={{
          flex: 1,
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: colors.ground,
        }}
      >
        <ActivityIndicator color={colors.brand} />
      </View>
    );
  }
  if (!task) {
    return (
      <View style={{ flex: 1, backgroundColor: colors.ground, paddingTop: insets.top + u(16) }}>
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
  const run = spec ? taskSteps(spec) : null;
  const time = task.scheduledAt.slice(11, 16);
  const due = task.dueAt?.slice(11, 16);
  const opensAt = new Date(task.scheduledAt).getTime() - EARLY_START_MIN * 60_000;
  const canStart = openedAt >= opensAt;
  const place =
    placeOf(task.description) !== 'Tại trại' ? placeOf(task.description) : placeOf(task.title);
  const shootingStep = shooting != null ? run?.steps[shooting] : undefined;

  const off = spec && open && started ? pouredOff(spec) : null;
  const needsWhy = !!off && !!run?.ready && !why.trim();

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
      if (task.status === 'PLANNED') await start(task);
      else {
        if (spec) await handIn(off ? why.trim() : null);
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

  const cta =
    task.status === 'PLANNED'
      ? canStart
        ? 'Bắt đầu làm'
        : `Mở lúc ${new Date(opensAt).toTimeString().slice(0, 5)}`
      : run && !run.ready
        ? `Còn ${run.missing} bước để nộp`
        : needsWhy
          ? 'Ghi lý do đổ lệch định mức'
          : !spec
            ? 'Hoàn thành'
            : review === 'RETURNED'
              ? 'Nộp lại cho chủ trại'
              : spec.reviewLevel === 'auto'
                ? 'Nộp và hoàn thành'
                : 'Nộp cho chủ trại';
  const ctaDisabled = task.status === 'PLANNED' ? !canStart : (!!run && !run.ready) || needsWhy;

  const chip = (label: string, strong = false) => (
    <View
      style={{
        paddingHorizontal: u(10),
        height: u(28),
        borderRadius: u(14),
        justifyContent: 'center',
        backgroundColor: strong ? colors.brandSoft : colors.fill,
      }}
    >
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{
          fontSize: u(13),
          fontWeight: '600',
          color: strong ? colors.brandInk : colors.inkMuted,
        }}
      >
        {label}
      </Text>
    </View>
  );

  return (
    <KeyboardAvoidingView
      behavior={Platform.OS === 'ios' ? 'padding' : undefined}
      style={{ flex: 1, backgroundColor: colors.ground }}
    >
      <StatusBar style="dark" />
      <View
        style={{
          paddingTop: insets.top + u(6),
          paddingHorizontal: u(12),
          flexDirection: 'row',
          alignItems: 'center',
          justifyContent: 'space-between',
        }}
      >
        <Pressable
          accessibilityRole="button"
          accessibilityLabel="Quay lại"
          onPress={back}
          hitSlop={12}
          style={{ padding: u(8) }}
        >
          <ChevronLeft size={u(26)} color={colors.ink} />
        </Pressable>
        {open && spec ? (
          <Pressable
            accessibilityRole="button"
            onPress={() => setBlocking(true)}
            hitSlop={8}
            style={{
              paddingHorizontal: u(12),
              height: u(34),
              borderRadius: u(17),
              justifyContent: 'center',
              backgroundColor: colors.fill,
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(14), fontWeight: '700', color: colors.ink }}
            >
              Không làm được
            </Text>
          </Pressable>
        ) : null}
      </View>

      <ScrollView
        contentContainerStyle={{ paddingHorizontal: u(20), paddingBottom: u(140) }}
        keyboardShouldPersistTaps="handled"
      >
        <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: u(6), marginBottom: u(10) }}>
          {look?.typeName ? chip(look.typeName) : null}
          {look?.reviewLevel ? chip(REVIEW_TEXT[look.reviewLevel], true) : null}
        </View>
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ fontSize: u(26), lineHeight: u(32), fontWeight: '700', color: colors.ink }}
        >
          {task.title ?? 'Công việc'}
        </Text>
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(6), marginTop: u(8) }}>
          <Clock size={u(16)} color={colors.inkMuted} />
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(15), color: colors.inkMuted }}
          >
            {due ? `${time} – ${due}` : time} · {place}
            {review === 'SUBMITTED'
              ? ' · đã nộp'
              : started
                ? ' · đang làm'
                : task.status === 'COMPLETED'
                  ? ' · đã xong'
                  : ''}
          </Text>
        </View>

        {spec?.review && review !== 'OPEN' ? <ReviewBanner review={spec.review} /> : null}
        {spec?.review?.blockedReason && review !== 'SUBMITTED' && review !== 'ACCEPTED' ? (
          <View
            style={{
              marginTop: u(14),
              padding: u(14),
              borderRadius: u(14),
              gap: u(4),
              backgroundColor: colors.dangerSoft,
            }}
          >
            <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(6) }}>
              <CircleAlert size={u(16)} color={colors.danger} />
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(15), fontWeight: '700', color: colors.danger }}
              >
                Đã báo: {BLOCKED_TEXT[spec.review.blockedReason]} · chờ chủ trại
              </Text>
            </View>
            {spec.review.blockedNote ? (
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(14), color: colors.ink }}
              >
                “{spec.review.blockedNote}”
              </Text>
            ) : null}
          </View>
        ) : null}
        {task.description ? (
          <View
            style={{
              marginTop: u(14),
              padding: u(14),
              borderRadius: u(14),
              backgroundColor: colors.fill,
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(15), lineHeight: u(21), color: colors.ink }}
            >
              {task.description}
            </Text>
          </View>
        ) : null}

        {run && spec ? (
          <>
            {(cows.data?.length ?? 0) > 0 && (
              <View style={{ marginTop: u(20) }}>
                <Group>
                  {runStep(spec.evidence) ? (
                    <GroupRow
                      icon={Tag}
                      tone="brand"
                      title="Làm từng con"
                      sub={`Xong ${cows.data!.filter((c) => c.doneAt).length}/${cows.data!.length} con`}
                      subColor={colors.brandInk}
                      onPress={() => router.push({ pathname: '/run/[id]', params: { id } })}
                    />
                  ) : (
                    // Nothing to type per cow (a catch-up vaccine): the cows named for it, checked by their tags.
                    <GroupRow
                      icon={Tag}
                      tone="brand"
                      title={`${cows.data!.length} con`}
                      sub={cows.data!.map((c) => c.code).join(', ')}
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
                marginTop: u(24),
                marginBottom: u(12),
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{
                  fontSize: u(13),
                  fontWeight: '700',
                  letterSpacing: 0.6,
                  color: colors.inkMuted,
                }}
              >
                {started || !open ? 'CÁC BƯỚC' : 'CÁC BƯỚC · BẮT ĐẦU ĐỂ LÀM'}
              </Text>
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{
                  fontSize: u(14),
                  fontWeight: '700',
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
        {off ? (
          <View style={{ marginTop: u(16), gap: u(8) }}>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(15), fontWeight: '700', color: colors.ink }}
            >
              Đổ {String(off.poured).replace('.', ',')} bao, định mức{' '}
              {String(off.ration).replace('.', ',')} bao. Vì sao?
            </Text>
            <TextInput
              value={why}
              onChangeText={setWhy}
              maxLength={500}
              multiline
              placeholder="Ví dụ: thêm cho bê yếu, bò bỏ ăn"
              placeholderTextColor={colors.faint}
              accessibilityLabel="Lý do đổ lệch định mức"
              style={{
                minHeight: u(64),
                borderRadius: u(12),
                paddingHorizontal: u(14),
                paddingVertical: u(10),
                fontSize: u(15),
                color: colors.ink,
                backgroundColor: colors.fill,
                textAlignVertical: 'top',
              }}
            />
          </View>
        ) : null}
        {error ? (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ marginTop: u(14), fontSize: u(14), fontWeight: '600', color: colors.danger }}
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
            paddingHorizontal: u(20),
            paddingTop: u(12),
            paddingBottom: insets.bottom + u(12),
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

/** Where the owner's review stands: handed in and waiting, sent back with the owner's note, or accepted. */
function ReviewBanner({ review }: { review: TaskReview }) {
  const { u } = useDesign();
  const back = review.state === 'RETURNED';
  const done = review.state === 'ACCEPTED';
  const title = back
    ? `Cần làm lại${clockOf(review.redoDueAt) ? ` · hạn ${clockOf(review.redoDueAt)}` : ''}`
    : done
      ? 'Chủ trại đã duyệt · Đạt'
      : `Đã nộp lúc ${clockOf(review.handedInAt) ?? '—'} · chờ chủ trại xem`;
  return (
    <View
      style={{
        marginTop: u(16),
        padding: u(14),
        borderRadius: u(14),
        gap: u(4),
        backgroundColor: back ? '#fff1e6' : colors.brandSoft,
      }}
    >
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ fontSize: u(15), fontWeight: '700', color: back ? '#9a3412' : colors.brandInk }}
      >
        {title}
      </Text>
      {review.decisionNote ? (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ fontSize: u(14), lineHeight: u(20), color: colors.ink }}
        >
          Chủ trại: “{review.decisionNote}”
        </Text>
      ) : null}
    </View>
  );
}
