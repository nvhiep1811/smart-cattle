import { useLingui } from '@lingui/react/macro';
import { onlineManager } from '@tanstack/react-query';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { ChevronLeft } from 'lucide-react-native';
import { useState } from 'react';
import { ActivityIndicator, Pressable, Text, TextInput, View } from 'react-native';
import {
  FooterBar,
  KeyboardAwareScrollView,
  KeyboardAwareView,
  Rows,
  RunHeader,
  SwipeSteps,
} from '@/components/ui';
import { useProfile } from '@/features/auth';
import { useAndroidBack } from '@/hooks/useAndroidBack';
import { outbox } from '@/sync';
import { colors } from '@/theme/colors';
import { formatClock } from '@/utils/formatClock';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { PhotoSheet } from '../components/PhotoSheet';
import { MAX_PHOTOS, StackedPhotos } from '../components/StackedPhotos';
import { EvidenceCamera } from '../components/EvidenceCamera';
import { useTaskRun } from '../hooks';
import { useCowPhotoRun } from '../hooks/useCowPhotoRun';
import { useStepDraft } from '../hooks/useStepDraft';
import { useStepFiles, type StepFile } from '../hooks/useStepFiles';
import { useStepPhotos, type StepPhoto } from '../utils/evidencePhotos';
import { taskFacts } from '../utils/taskFacts';

/**
 * Tiêm phòng in two steps (design: App hiện trường · Nộp việc — "Tiêm phòng · từng con một"): 1/2 the vials' labels
 * (1 to 3 photos) and their batch numbers; 2/2 every cow of the work in ONE step, the same kind as Tắm and Cắt móng
 * (useCowPhotoRun). Every cow in, Nộp. The bar counts the two steps, never the cows; a swipe turns them.
 */
export function VaccRunScreen({ id }: { id: string }) {
  const { t } = useLingui();
  const { u } = useDesign();
  const { farmId } = useProfile();
  const { task, spec, submit, handIn, sendPhoto, unsendPhoto } = useTaskRun(id);
  const labels = useStepPhotos(id, sendPhoto, unsendPhoto);
  const files = useStepFiles(id, !!spec);
  const state = spec?.review?.state;
  const readOnly = state === 'SUBMITTED' || state === 'ACCEPTED' || task?.status === 'COMPLETED';
  const { draft, setValue, clear } = useStepDraft(id, spec, task?.status, readOnly);
  const place = task && spec ? taskFacts(task.description, task.title, spec.taskType).place : null;
  const cows = useCowPhotoRun({
    id,
    canEdit: !readOnly && task?.status === 'IN_PROGRESS',
    max: MAX_PHOTOS,
    place,
    skipTitle: t`Không tiêm được`,
    reasons: [
      { key: 'SICK', title: t`Đang ốm` },
      { key: 'NOT_FOUND', title: t`Không thấy con` },
      { key: 'OTHER', title: t`Lý do khác` },
    ],
  });
  const [step, setStep] = useState<0 | 1 | null>(null);
  // The step the screen opened on, kept until the worker moves (a photo sent or a batch typed never jumps ahead).
  const [entry, setEntry] = useState<0 | 1 | null>(null);
  const [shooting, setShooting] = useState(false);
  const [viewing, setViewing] = useState<StepPhoto | null>(null);
  // A label's photo already on the server, seen large (to take off or take again).
  const [held, setHeld] = useState<StepFile | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const back = () => (router.canGoBack() ? router.back() : router.replace('/home'));

  useAndroidBack(
    () => {
      setStep(0);
      return true;
    },
    Boolean(task && spec && !cows.isLoading) && step === 1,
  );

  if (!task || !spec || cows.isLoading) {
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

  const labelAt = spec.evidence.findIndex((e) => e.kind === 'cam');
  const batchAt = spec.evidence.findIndex((e) => e.kind === 'doc');
  const sent = new Map(spec.submitted.map((x) => [x.index, x.value] as const));
  const labelShots = labels.photos[labelAt] ?? [];
  const labelsOnServer = Array.isArray(sent.get(labelAt))
    ? (sent.get(labelAt) as unknown[]).length
    : 0;
  const labelDone =
    labelsOnServer > 0 || labelShots.some((p) => p.state === 'sent' || p.state === 'queued');
  const sendingLabel = labelShots.some((p) => p.state === 'sending');
  const batch =
    (draft?.values[batchAt] as string | undefined) ??
    (sent.get(batchAt) as string | undefined) ??
    '';
  const batchOk = batch.trim() !== '';
  // The work opens on the cows once the labels and batch are on the server (leafing through: on the labels).
  const opened: 0 | 1 = readOnly || !labelDone || !sent.has(batchAt) ? 0 : 1;
  if (entry === null) setEntry(opened);
  const at: 0 | 1 = step ?? entry ?? opened;
  const cowCount = cows.total;
  const caption = [
    task.title?.split(' · ')[0] ?? t`Tiêm phòng`,
    formatClock(task.scheduledAt),
    place,
    t`${cowCount} con`,
  ]
    .filter(Boolean)
    .join(' · ');

  const canCows = readOnly || (labelDone && !sendingLabel && batchOk);
  // The batch number goes up (the draft keeps it meanwhile); Nộp sends it again if this one failed.
  const sendBatch = async () => {
    if (readOnly || batch.trim() === (sent.get(batchAt) ?? '')) return;
    await submit.mutateAsync([{ index: batchAt, value: batch.trim() }]);
  };
  // Tiếp, a swipe or a tap on the bar: the step turns at once, never waits on the network.
  const go = (target: 0 | 1) => {
    if (target === at || (target === 1 && !canCows)) return;
    setError(null);
    setStep(target);
    if (target === 1 && onlineManager.isOnline() && !outbox.waiting(farmId))
      sendBatch().catch(() => setError(t`Chưa lưu được số lô. Kiểm tra mạng, Nộp sẽ gửi lại.`));
  };
  const finish = async () => {
    setError(null);
    setBusy(true);
    try {
      await sendBatch();
      await handIn(null);
      clear();
      back();
    } catch {
      setError(t`Chưa nộp được. Kiểm tra mạng rồi thử lại.`);
    } finally {
      setBusy(false);
    }
  };

  return (
    <KeyboardAwareView style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <RunHeader
        caption={caption}
        title={at === 0 ? t`Nhãn lọ thuốc` : t`Tiêm từng con`}
        at={at + 1}
        total={2}
        backLabel={at > 0 ? t`Bước trước` : t`Quay lại`}
        onBack={() => (at > 0 ? go(0) : back())}
        onPick={(i) => go(i === 0 ? 0 : 1)}
      />

      <SwipeSteps
        stepKey={at}
        canPrev={at === 1 && !busy}
        canNext={at === 0 && !busy && canCows}
        onPrev={() => go(0)}
        onNext={() => go(1)}
      >
        {at === 0 ? (
          <KeyboardAwareScrollView
            style={{ flex: 1 }}
            contentContainerStyle={{ gap: u(16), paddingHorizontal: u(16), paddingBottom: u(16) }}
          >
            <StackedPhotos
              photos={labelShots}
              server={files.data?.get(labelAt)}
              readOnly={readOnly}
              height={240}
              stamp={
                labelShots.length
                  ? `${t`Nhãn lọ`} · ${new Date(labelShots.at(-1)!.takenAt).toTimeString().slice(0, 5)}`
                  : undefined
              }
              empty={t`Chụp nhãn lọ vắc-xin`}
              onOpen={({ photo, file }) => {
                const shot = photo && labelShots.find((p) => p.uri === photo.uri);
                if (shot) setViewing(shot);
                else if (file) setHeld(file);
              }}
              onRetry={(uri) => labels.retry(labelAt, uri)}
              onShoot={() => setShooting(true)}
            />
            <Rows>
              <View
                style={{
                  flexDirection: 'row',
                  alignItems: 'center',
                  gap: u(12),
                  minHeight: u(56),
                  paddingHorizontal: u(16),
                }}
              >
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[iosText(u, 'subheadline'), { color: colors.inkMuted }]}
                >
                  {t`Số lô thuốc`}
                </Text>
                <TextInput
                  value={batch}
                  onChangeText={(text) => setValue(batchAt, text, 0)}
                  editable={!readOnly}
                  placeholder={t`Nhập số lô`}
                  placeholderTextColor={colors.faint}
                  autoCapitalize="characters"
                  returnKeyType="done"
                  accessibilityLabel={t`Số lô thuốc`}
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[
                    iosText(u, 'subheadline', '600'),
                    { flex: 1, textAlign: 'right', color: colors.ink, paddingVertical: u(8) },
                  ]}
                />
              </View>
            </Rows>
          </KeyboardAwareScrollView>
        ) : (
          cows.body
        )}
      </SwipeSteps>

      {at === 0 ? (
        <FooterBar label={t`Tiếp`} onPress={() => go(1)} disabled={!canCows} note={error} />
      ) : cows.footer ? (
        cows.footer
      ) : readOnly ? (
        <FooterBar
          leading={
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={t`Bước trước`}
              onPress={() => go(0)}
              style={{
                height: Math.max(52, u(52)),
                paddingHorizontal: u(14),
                borderRadius: u(14),
                flexDirection: 'row',
                alignItems: 'center',
                justifyContent: 'center',
                gap: u(4),
                backgroundColor: colors.fill,
              }}
            >
              <ChevronLeft size={u(18)} strokeWidth={2.2} color={colors.ink} />
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[iosText(u, 'subheadline', '600'), { color: colors.ink }]}
              >
                {t`Trước`}
              </Text>
            </Pressable>
          }
          label={t`Đóng`}
          onPress={back}
        />
      ) : (
        <FooterBar
          leading={
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={t`Bước trước`}
              onPress={() => go(0)}
              style={{
                height: Math.max(52, u(52)),
                paddingHorizontal: u(14),
                borderRadius: u(14),
                flexDirection: 'row',
                alignItems: 'center',
                justifyContent: 'center',
                gap: u(4),
                backgroundColor: colors.fill,
              }}
            >
              <ChevronLeft size={u(18)} strokeWidth={2.2} color={colors.ink} />
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[iosText(u, 'subheadline', '600'), { color: colors.ink }]}
              >
                {t`Trước`}
              </Text>
            </Pressable>
          }
          label={cows.anySending ? t`Đang gửi ảnh…` : t`Nộp`}
          onPress={() => void finish()}
          disabled={cows.total === 0 || !labelDone || !batchOk || cows.anySending}
          loading={busy}
          note={error ?? cows.error}
        />
      )}

      {at === 1 ? cows.overlays : null}
      <EvidenceCamera
        open={shooting}
        title={t`Đưa nhãn lọ vào khung`}
        place={place ?? t`Tại trại`}
        onShot={(shot) => labels.add(labelAt, shot)}
        onClose={() => setShooting(false)}
      />
      <PhotoSheet
        uri={viewing?.uri ?? null}
        title={t`Nhãn lọ thuốc`}
        onClose={() => setViewing(null)}
        onDelete={
          !readOnly && viewing && viewing.state !== 'sending'
            ? () => labels.remove(labelAt, viewing.uri)
            : undefined
        }
        onRetake={
          !readOnly && viewing && viewing.state !== 'sending'
            ? async () => {
                await labels.remove(labelAt, viewing.uri);
                setTimeout(() => setShooting(true), 350);
              }
            : undefined
        }
        onRetry={viewing?.state === 'failed' ? () => labels.retry(labelAt, viewing.uri) : undefined}
      />
      <PhotoSheet
        uri={null}
        path={held?.downloadPath ?? null}
        title={t`Nhãn lọ thuốc`}
        onClose={() => setHeld(null)}
        onDelete={!readOnly && held ? () => unsendPhoto(held.id) : undefined}
        onRetake={
          !readOnly && held
            ? async () => {
                await unsendPhoto(held.id);
                setTimeout(() => setShooting(true), 350);
              }
            : undefined
        }
      />
    </KeyboardAwareView>
  );
}
