import { useLingui } from '@lingui/react/macro';
import { StatusBar } from 'expo-status-bar';
import { ChevronLeft, CloudUpload } from 'lucide-react-native';
import { useState } from 'react';
import {
  ActivityIndicator,
  Image,
  Pressable,
  ScrollView,
  Text,
  TextInput,
  View,
} from 'react-native';
import {
  FooterBar,
  KeyboardAwareScrollView,
  KeyboardAwareView,
  RunHeader,
  SwipeSteps,
} from '@/components/ui';
import { useAndroidBack } from '@/hooks/useAndroidBack';
import { colors } from '@/theme/colors';
import { formatClock } from '@/utils/formatClock';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { EvidenceCamera } from '../components/EvidenceCamera';
import { PhotoSheet } from '../components/PhotoSheet';
import { ServerPhoto } from '../components/ServerPhoto';
import { StackedPhotos } from '../components/StackedPhotos';
import { ReturnedLine } from '../components/SummaryRows';
import { useTaskRun } from '../hooks';
import { useStepFiles, type StepFile } from '../hooks/useStepFiles';
import { useStepRun } from '../hooks/useStepRun';
import { useStepPhotos, type StepPhoto } from '../utils/evidencePhotos';
import { barnName } from '../utils/month';
import { mergeValues } from '../utils/stepDraft';
import { pouredIndex } from '../utils/taskSteps';

type Trough = 'LEFT' | 'EMPTY';

const CAMERA = '#1f2421';

/** "Brahman lai · 14/11 · 3 con · Cám …" → 3. */
const headsOf = (text?: string | null) =>
  Number(/(\d+)\s*con\b/.exec(text ?? '')?.[1] ?? 0) || null;
/** A photo's local time of day, "16:02". */
const clockOf = (iso: string) => new Date(iso).toTimeString().slice(0, 5);

/**
 * Cho ăn in three steps (design: bữa ăn hướng C; App hiện trường · Nộp việc): Kiểm tra máng — the trough photographed
 * in the frame and said Còn or Hết thức ăn; Số bao lấy — whole bags, the lot's ration filled in, a reason when another
 * number; Ảnh bao — the bags numbered with a pen and photographed (sent as they are taken), then Nộp. Every edit is
 * kept locally in a draft and pushed on step transitions/blur; swiping turns pages without ever submitting.
 */
export function FeedRunScreen({ id }: { id: string }) {
  const { t } = useLingui();
  const TITLES = [t`Kiểm tra máng`, t`Số bao lấy`, t`Ảnh bao`];
  const LAST = TITLES.length - 1;
  const { u } = useDesign();
  const { task, spec, submit, handIn, sendPhoto, unsendPhoto } = useTaskRun(id);
  const { photos, add, retry, remove } = useStepPhotos(id, sendPhoto, unsendPhoto);
  // Handed in or decided: the steps only show, to leaf through (photos from the server).
  const readOnly =
    spec?.review?.state === 'SUBMITTED' ||
    spec?.review?.state === 'ACCEPTED' ||
    task?.status === 'COMPLETED';
  const files = useStepFiles(id);
  const [shooting, setShooting] = useState<number | null>(null);
  // A photo seen large (PhotoSheet): its step and the photo.
  const [viewing, setViewing] = useState<{ step: number; photo: StepPhoto } | null>(null);
  // A photo already on the server, seen large (to take off or take again).
  const [held, setHeld] = useState<{ step: number; file: StepFile } | null>(null);

  const cams = spec
    ? spec.evidence.map((e, i) => (e.kind === 'cam' ? i : -1)).filter((i) => i >= 0)
    : [];
  const troughPhoto = cams[0] ?? -1;
  const bagsPhoto = cams[1] ?? -1;
  const troughAt = spec ? spec.evidence.findIndex((e) => e.kind === 'trough') : -1;
  const bagsAt = spec ? (pouredIndex(spec) ?? -1) : -1;
  const sent = new Map((spec?.submitted ?? []).map((s) => [s.index, s.value] as const));
  const defaultAt = readOnly
    ? 0
    : !sent.has(troughPhoto) || !sent.has(troughAt)
      ? 0
      : !sent.has(bagsAt)
        ? 1
        : 2;

  const {
    draft,
    at,
    busy,
    error,
    setError,
    setValue,
    setWhy,
    setAt,
    back,
    goTo,
    leaveOrBack,
    submitAndHandIn,
  } = useStepRun({
    id,
    spec,
    taskStatus: task?.status,
    readOnly,
    lastAt: LAST,
    defaultAt,
    stepOfEvidence: (evIdx) => (evIdx === bagsAt ? 1 : evIdx === bagsPhoto ? 2 : 0),
    stepLabel: (stepIdx) => TITLES[stepIdx] ?? t`Bước`,
    submit,
    handIn,
  });

  useAndroidBack(
    () => {
      leaveOrBack();
      return true;
    },
    Boolean(task && spec) && at > 0,
  );

  if (!task || !spec) {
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

  const merged = mergeValues(draft, spec.submitted);
  const suggested = spec.rationBags ?? null;
  const rawBags = merged[bagsAt];
  const poured = typeof rawBags === 'number' ? rawBags : (suggested ?? 1);
  const rawTrough = merged[troughAt];
  const chosen: Trough | null = rawTrough === 'LEFT' || rawTrough === 'EMPTY' ? rawTrough : null;
  const why = draft?.why ?? '';
  const place = barnName(task.description) ?? barnName(task.title) ?? t`Tại trại`;
  const heads = headsOf(task.description);
  const off = suggested != null && poured !== suggested;
  const shotsOf = (index: number): StepPhoto[] => photos[index] ?? [];
  const troughShot = shotsOf(troughPhoto).at(-1);
  const troughReady =
    sent.has(troughPhoto) || troughShot?.state === 'sent' || troughShot?.state === 'queued';
  const bagShots = shotsOf(bagsPhoto);
  const lastBag = bagShots.at(-1);
  const troughTime = troughShot && clockOf(troughShot.takenAt);
  const bagTime = lastBag && clockOf(lastBag.takenAt);
  const bagsReady =
    sent.has(bagsPhoto) || bagShots.some((p) => p.state === 'sent' || p.state === 'queued');
  const returned = spec.review?.state === 'RETURNED';

  const troughTaken = troughReady || (!!troughShot && troughShot.state !== 'failed');
  const sending = troughShot?.state === 'sending' || bagShots.some((p) => p.state === 'sending');
  const step0Done = troughTaken && !!chosen;
  const step1Valid = poured >= 0 && (!off || why.trim() !== '');
  const step1Done = step1Valid && merged[bagsAt] !== undefined;
  const ready = at === 0 ? step0Done : at === 1 ? step1Valid : bagsReady && troughReady && !sending;

  const moveStep = (target: number) => {
    goTo(target, () => {
      // Confirming step 2 (Số bao lấy) with the default ration records that bag count before moving on.
      if (at === 1 && target > 1 && bagsAt >= 0 && merged[bagsAt] === undefined) {
        setValue(bagsAt, poured, target);
      }
    });
  };

  const canPick = (target: number): boolean => {
    if (target < 0 || target > LAST) return false;
    if (readOnly || target <= at) return true;
    if (target === 1) return step0Done;
    return step0Done && (at === 1 ? step1Valid : step1Done);
  };

  // Taken again: unbind local photo OR any server-only photos of this step first so retaking replaces rather than appends.
  const retake = async (stepIdx: number, photo?: StepPhoto) => {
    if (photo) {
      await remove(stepIdx, photo.uri);
    } else {
      const serverPhotos = files.data?.get(stepIdx) ?? [];
      for (const file of serverPhotos) await unsendPhoto(file.id);
    }
    setTimeout(() => setShooting(stepIdx), 350);
  };

  const next = async () => {
    if (readOnly) return at < LAST ? goTo(at + 1) : back();
    if (at < LAST) {
      moveStep(at + 1);
      return;
    }
    await submitAndHandIn({
      note: off ? why.trim() : null,
      beforeFlush: () => {
        if (bagsAt >= 0 && merged[bagsAt] === undefined) setValue(bagsAt, poured, LAST);
      },
    });
  };

  const round = (label: string, sign: string, onPress: () => void, disabled = false) => (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      disabled={disabled}
      onPress={onPress}
      style={{
        width: u(72),
        height: u(72),
        borderRadius: u(36),
        alignItems: 'center',
        justifyContent: 'center',
        backgroundColor: colors.fill,
        opacity: disabled ? 0.4 : 1,
      }}
    >
      <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(34), color: colors.ink }}>
        {sign}
      </Text>
    </Pressable>
  );

  return (
    <KeyboardAwareView style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <RunHeader
        caption={[t`Cho ăn`, formatClock(task.scheduledAt), place, heads ? t`${heads} con` : null]
          .filter(Boolean)
          .join(' · ')}
        title={TITLES[at]}
        at={at + 1}
        total={TITLES.length}
        backLabel={at > 0 ? t`Bước trước` : t`Quay lại`}
        onBack={leaveOrBack}
        onPick={(i) => {
          if (i !== at && canPick(i)) moveStep(i);
        }}
      />

      <SwipeSteps
        stepKey={at}
        canPrev={at > 0 && !busy}
        canNext={readOnly ? at < LAST : !busy && at < LAST && ready}
        onPrev={() => moveStep(at - 1)}
        onNext={() => moveStep(at + 1)}
      >
        {at === 0 && (
          <View
            style={{
              flex: 1,
              minHeight: 0,
              gap: u(14),
              paddingHorizontal: u(16),
              paddingBottom: u(16),
            }}
          >
            {/* Sent back: the owner's words lead the redo, where the worker starts again. */}
            {returned && !readOnly ? <ReturnedLine note={spec.review?.decisionNote} /> : null}
            <View
              style={{
                flex: 1,
                minHeight: u(260),
                borderRadius: u(18),
                overflow: 'hidden',
                backgroundColor: CAMERA,
                alignItems: 'center',
                justifyContent: 'center',
              }}
            >
              {troughShot || troughReady ? (
                <>
                  {troughShot ? (
                    <Pressable
                      accessibilityRole="button"
                      accessibilityLabel={t`Xem ảnh máng`}
                      onPress={() => setViewing({ step: troughPhoto, photo: troughShot })}
                      style={{ position: 'absolute', top: 0, right: 0, bottom: 0, left: 0 }}
                    >
                      <Image
                        source={{ uri: troughShot.uri }}
                        style={{ width: '100%', height: '100%' }}
                        resizeMode="cover"
                      />
                    </Pressable>
                  ) : (
                    <View
                      style={{
                        position: 'absolute',
                        top: 0,
                        right: 0,
                        bottom: 0,
                        left: 0,
                        backgroundColor: '#8f948f',
                      }}
                    >
                      {files.data?.get(troughPhoto)?.[0] ? (
                        <ServerPhoto path={files.data.get(troughPhoto)![0].downloadPath} />
                      ) : null}
                    </View>
                  )}
                  {troughShot?.state === 'queued' ? (
                    <View
                      style={{
                        position: 'absolute',
                        top: u(12),
                        left: u(12),
                        flexDirection: 'row',
                        alignItems: 'center',
                        gap: u(5),
                        paddingHorizontal: u(10),
                        minHeight: u(28),
                        borderRadius: u(14),
                        backgroundColor: '#b45309',
                      }}
                    >
                      <CloudUpload size={u(13)} strokeWidth={2.3} color="#ffffff" />
                      <Text
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={{ fontSize: u(12), fontWeight: '600', color: '#ffffff' }}
                      >
                        {t`Chờ mạng`}
                      </Text>
                    </View>
                  ) : null}
                  {readOnly ? null : (
                    <Pressable
                      accessibilityRole="button"
                      disabled={troughShot?.state === 'sending' || (!troughShot && files.isPending)}
                      onPress={() =>
                        troughShot?.state === 'failed'
                          ? retry(troughPhoto, troughShot.uri)
                          : void retake(troughPhoto, troughShot).catch(() =>
                              setError(t`Chưa gỡ được ảnh. Kiểm tra mạng rồi thử lại.`),
                            )
                      }
                      style={{
                        position: 'absolute',
                        top: u(12),
                        right: u(12),
                        height: u(34),
                        paddingHorizontal: u(14),
                        borderRadius: u(10),
                        justifyContent: 'center',
                        backgroundColor: 'rgba(255,255,255,0.92)',
                      }}
                    >
                      <Text
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={[
                          iosText(u, 'subheadline', '600'),
                          {
                            fontSize: u(14),
                            color: troughShot?.state === 'failed' ? colors.danger : colors.ink,
                          },
                        ]}
                      >
                        {troughShot?.state === 'failed' ? t`Gửi lại` : t`Chụp lại`}
                      </Text>
                    </Pressable>
                  )}
                  <View
                    style={{
                      position: 'absolute',
                      left: u(12),
                      bottom: u(12),
                      flexDirection: 'row',
                      alignItems: 'center',
                      gap: u(6),
                      paddingVertical: u(3),
                      paddingHorizontal: u(9),
                      borderRadius: u(7),
                      backgroundColor: 'rgba(0,0,0,0.5)',
                    }}
                  >
                    {troughShot?.state === 'sending' && (
                      <ActivityIndicator size="small" color="#fff" />
                    )}
                    <Text
                      maxFontSizeMultiplier={MAX_SCALE}
                      style={[iosText(u, 'caption1'), { color: '#fff' }]}
                    >
                      {troughTime ? t`Ảnh máng · ${troughTime}` : t`Ảnh máng đã gửi`}
                    </Text>
                  </View>
                </>
              ) : (
                <>
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={[
                      iosText(u, 'footnote'),
                      { position: 'absolute', top: u(14), color: 'rgba(255,255,255,0.85)' },
                    ]}
                  >
                    {t`Đưa cả máng vào khung`}
                  </Text>
                  <View
                    style={{
                      position: 'absolute',
                      left: u(24),
                      right: u(24),
                      top: u(40),
                      bottom: u(120),
                      borderRadius: u(14),
                      borderWidth: 2,
                      borderColor: 'rgba(255,255,255,0.6)',
                    }}
                  />
                  <Pressable
                    accessibilityRole="button"
                    accessibilityLabel={t`Chụp máng`}
                    onPress={() => setShooting(troughPhoto)}
                    style={{
                      position: 'absolute',
                      bottom: u(24),
                      width: u(72),
                      height: u(72),
                      borderRadius: u(36),
                      borderWidth: 4,
                      borderColor: '#fff',
                      backgroundColor: 'rgba(255,255,255,0.25)',
                    }}
                  />
                </>
              )}
            </View>
            <View
              accessibilityRole="radiogroup"
              accessibilityLabel={t`Máng`}
              style={{ flexDirection: 'row', gap: u(10) }}
            >
              {(['LEFT', 'EMPTY'] as const).map((v) => {
                const on = chosen === v;
                return (
                  <Pressable
                    key={v}
                    accessibilityRole="radio"
                    accessibilityState={{ selected: on, checked: on, disabled: readOnly }}
                    disabled={readOnly}
                    onPress={() => setValue(troughAt, v, at)}
                    style={{
                      flex: 1,
                      height: u(64),
                      borderRadius: u(16),
                      alignItems: 'center',
                      justifyContent: 'center',
                      backgroundColor: on ? colors.ink : colors.fill,
                    }}
                  >
                    <Text
                      maxFontSizeMultiplier={MAX_SCALE}
                      style={[iosText(u, 'title3', '700'), { color: on ? '#fff' : colors.ink }]}
                    >
                      {v === 'LEFT' ? t`Còn thức ăn` : t`Hết thức ăn`}
                    </Text>
                  </Pressable>
                );
              })}
            </View>
          </View>
        )}

        {at === 1 && (
          <KeyboardAwareScrollView
            style={{ flex: 1 }}
            contentContainerStyle={{
              flexGrow: 1,
              alignItems: 'center',
              justifyContent: 'center',
              gap: u(18),
              paddingHorizontal: u(16),
              paddingVertical: u(16),
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[iosText(u, 'subheadline'), { color: colors.inkMuted, textAlign: 'center' }]}
            >
              {[
                suggested != null
                  ? heads
                    ? t`Khẩu phần ${heads} con = ${suggested} bao`
                    : t`Khẩu phần ${suggested} bao`
                  : null,
                chosen ? (chosen === 'EMPTY' ? t`máng hết` : t`máng còn`) : null,
              ]
                .filter(Boolean)
                .join(' · ')}
            </Text>
            <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(24) }}>
              {round(
                t`Bớt 1 bao`,
                '−',
                () => setValue(bagsAt, Math.max(0, poured - 1), at),
                readOnly || poured <= 0,
              )}
              <View style={{ alignItems: 'center', minWidth: u(96) }}>
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{
                    fontSize: u(72),
                    lineHeight: u(76),
                    fontWeight: '700',
                    color: colors.ink,
                    fontVariant: ['tabular-nums'],
                  }}
                >
                  {poured}
                </Text>
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[iosText(u, 'body'), { color: colors.inkMuted }]}
                >
                  {t`bao`}
                </Text>
              </View>
              {round(t`Thêm 1 bao`, '+', () => setValue(bagsAt, poured + 1, at), readOnly)}
            </View>
            {/* The note's room is kept, so the bags do not jump when it shows. */}
            <View style={{ alignSelf: 'stretch', minHeight: u(48) }}>
              {off && (
                <TextInput
                  value={why}
                  onChangeText={(text) => setWhy(text, at)}
                  editable={!readOnly}
                  placeholder={t`Nhập lý do`}
                  placeholderTextColor={colors.inkMuted}
                  returnKeyType="done"
                  maxLength={300}
                  accessibilityLabel={t`Ghi chú cho chủ trại`}
                  style={{
                    alignSelf: 'stretch',
                    minHeight: u(48),
                    borderRadius: u(12),
                    paddingHorizontal: u(14),
                    paddingVertical: u(10),
                    backgroundColor: colors.fill,
                    fontSize: u(15),
                    color: colors.ink,
                    includeFontPadding: false,
                    textAlignVertical: 'center',
                  }}
                />
              )}
            </View>
          </KeyboardAwareScrollView>
        )}

        {at === 2 && (
          <ScrollView
            style={{ flex: 1 }}
            contentContainerStyle={{ gap: u(12), paddingHorizontal: u(16), paddingBottom: u(16) }}
          >
            <StackedPhotos
              photos={bagShots}
              server={files.data?.get(bagsPhoto)}
              readOnly={readOnly}
              stamp={bagTime ? t`Ảnh bao · ${bagTime}` : undefined}
              empty={t`Chụp bao`}
              onOpen={({ photo, file }) => {
                const shot = photo && bagShots.find((p) => p.uri === photo.uri);
                if (shot) setViewing({ step: bagsPhoto, photo: shot });
                else if (file) setHeld({ step: bagsPhoto, file });
              }}
              onRetry={(uri) => retry(bagsPhoto, uri)}
              onShoot={() => setShooting(bagsPhoto)}
            />
          </ScrollView>
        )}
      </SwipeSteps>

      <FooterBar
        leading={
          at > 0 ? (
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={t`Bước trước`}
              onPress={() => moveStep(at - 1)}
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
          ) : undefined
        }
        label={
          readOnly
            ? at < LAST
              ? t`Tiếp`
              : t`Đóng`
            : at < LAST
              ? t`Tiếp`
              : sending
                ? t`Đang gửi ảnh…`
                : t`Nộp`
        }
        onPress={() => void next()}
        disabled={!readOnly && !ready}
        loading={busy}
        note={error}
      />

      <PhotoSheet
        uri={viewing?.photo.uri ?? null}
        title={viewing?.step === troughPhoto ? t`Ảnh máng` : t`Ảnh bao`}
        onClose={() => setViewing(null)}
        onRetry={
          !readOnly && viewing?.photo.state === 'failed'
            ? () => retry(viewing.step, viewing.photo.uri)
            : undefined
        }
        onDelete={
          !readOnly && viewing && viewing.photo.state !== 'sending'
            ? () => remove(viewing.step, viewing.photo.uri)
            : undefined
        }
        onRetake={
          !readOnly && viewing && viewing.photo.state !== 'sending'
            ? () => retake(viewing.step, viewing.photo)
            : undefined
        }
      />
      <PhotoSheet
        uri={null}
        path={held?.file.downloadPath ?? null}
        title={held?.step === troughPhoto ? t`Ảnh máng` : t`Ảnh bao`}
        onClose={() => setHeld(null)}
        onDelete={!readOnly && held ? () => unsendPhoto(held.file.id) : undefined}
        onRetake={
          !readOnly && held
            ? async () => {
                await unsendPhoto(held.file.id);
                setTimeout(() => setShooting(held.step), 350);
              }
            : undefined
        }
      />
      <EvidenceCamera
        open={shooting != null}
        title={shooting === troughPhoto ? t`Đưa cả máng vào khung` : t`Chụp các bao đã đổ`}
        place={place}
        onShot={(shot) => {
          if (shooting != null) {
            if (!readOnly && !draft) setAt(at);
            add(shooting, shot);
          }
        }}
        onClose={() => setShooting(null)}
      />
    </KeyboardAwareView>
  );
}
