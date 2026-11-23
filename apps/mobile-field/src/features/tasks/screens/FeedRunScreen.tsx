import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { Camera, ChevronLeft, X } from 'lucide-react-native';
import { useState } from 'react';
import {
  ActivityIndicator,
  Image,
  KeyboardAvoidingView,
  Platform,
  Pressable,
  ScrollView,
  Text,
  TextInput,
  useWindowDimensions,
  View,
} from 'react-native';
import { FooterBar } from '@/components/ui';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { EvidenceCamera } from '../components/EvidenceCamera';
import { PhotoSheet } from '../components/PhotoSheet';
import { useTaskRun } from '../hooks';
import { useStepPhotos, type StepPhoto } from '../utils/evidencePhotos';
import { barnName } from '../utils/month';
import { pouredIndex } from '../utils/taskSteps';

type Trough = 'LEFT' | 'EMPTY';

const CAMERA = '#1f2421';
const TITLES = ['Kiểm tra máng', 'Số bao lấy', 'Ảnh bao'];

/** "Brahman lai · 14/11 · 3 con · Cám …" → 3. */
const headsOf = (text?: string | null) =>
  Number(/(\d+)\s*con\b/.exec(text ?? '')?.[1] ?? 0) || null;
/** A photo's local time of day, "16:02". */
const clockOf = (iso: string) => new Date(iso).toTimeString().slice(0, 5);

/**
 * Cho ăn in three steps, one screen each (design: bữa ăn hướng C): Kiểm tra máng — the trough photographed in the frame
 * and said Còn or Hết; Số bao lấy — whole bags, the lot's ration filled in, a reason when another number; Ảnh bao — the
 * bags numbered with a pen and photographed, then Nộp. Poured as suggested, the feeding is done at once; the trough also
 * tells the server how the lot eats (three days of Hết add a bag, three of Còn take one off).
 */
export function FeedRunScreen({ id }: { id: string }) {
  const { u } = useDesign();
  const { width } = useWindowDimensions();
  const { task, spec, submit, handIn, sendPhoto, unsendPhoto } = useTaskRun(id);
  const { photos, add, retry, remove } = useStepPhotos(id, sendPhoto, unsendPhoto);
  const [step, setStep] = useState<number | null>(null);
  const [trough, setTrough] = useState<Trough | null>(null);
  const [bags, setBags] = useState<number | null>(null);
  const [why, setWhy] = useState('');
  const [shooting, setShooting] = useState<number | null>(null);
  // A photo seen large (PhotoSheet): its step and the photo.
  const [viewing, setViewing] = useState<{ step: number; photo: StepPhoto } | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const back = () => (router.canGoBack() ? router.back() : router.replace('/home'));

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

  const cams = spec.evidence.map((e, i) => (e.kind === 'cam' ? i : -1)).filter((i) => i >= 0);
  const troughPhoto = cams[0];
  const bagsPhoto = cams[1];
  const troughAt = spec.evidence.findIndex((e) => e.kind === 'trough');
  const bagsAt = pouredIndex(spec) ?? -1;
  const sent = new Map(spec.submitted.map((s) => [s.index, s.value] as const));
  const suggested = spec.rationBags ?? null;
  const poured =
    bags ??
    (typeof sent.get(bagsAt) === 'number' ? (sent.get(bagsAt) as number) : (suggested ?? 1));
  const chosen = trough ?? (sent.get(troughAt) as Trough | undefined) ?? null;
  // Where the worker is: the first step not done yet, unless they went back.
  const firstOpen = !sent.has(troughPhoto) || !sent.has(troughAt) ? 0 : !sent.has(bagsAt) ? 1 : 2;
  const at = step ?? firstOpen;
  const place = barnName(task.description) ?? barnName(task.title) ?? 'Tại trại';
  const heads = headsOf(task.description);
  const off = suggested != null && poured !== suggested;
  const shotsOf = (index: number): StepPhoto[] => photos[index] ?? [];
  const troughShot = shotsOf(troughPhoto).at(-1);
  const troughSent = sent.has(troughPhoto) || troughShot?.state === 'sent';
  const bagShots = shotsOf(bagsPhoto);
  const bagsSent = sent.has(bagsPhoto) || bagShots.some((p) => p.state === 'sent');
  const tile = (width - u(32) - u(10)) / 2;
  // Taken again: the photo goes (off the server too), then the camera opens once the sheet has closed.
  const retake = async (step: number, photo?: StepPhoto) => {
    if (photo) await remove(step, photo.uri);
    setTimeout(() => setShooting(step), 350);
  };
  const drop = (step: number, photo: StepPhoto) =>
    remove(step, photo.uri).catch(() => setError('Chưa gỡ được ảnh. Kiểm tra mạng rồi thử lại.'));

  const next = async () => {
    setError(null);
    setBusy(true);
    try {
      if (at === 0) {
        if (chosen) await submit.mutateAsync([{ index: troughAt, value: chosen }]);
        setStep(1);
      } else if (at === 1) {
        await submit.mutateAsync([{ index: bagsAt, value: poured }]);
        setStep(2);
      } else {
        await handIn(off ? why.trim() : null);
        back();
      }
    } catch {
      setError(at === 2 ? 'Chưa nộp được. Kiểm tra mạng rồi thử lại.' : 'Chưa lưu được. Thử lại.');
    } finally {
      setBusy(false);
    }
  };
  const troughTaken = troughSent || (!!troughShot && troughShot.state !== 'failed');
  const sending = troughShot?.state === 'sending' || bagShots.some((p) => p.state === 'sending');
  const ready =
    at === 0
      ? troughTaken && !!chosen
      : at === 1
        ? poured >= 0 && (!off || why.trim() !== '')
        : bagsSent && troughSent && !sending;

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
    <KeyboardAvoidingView
      behavior={Platform.OS === 'ios' ? 'padding' : undefined}
      style={{ flex: 1, backgroundColor: colors.ground }}
    >
      <StatusBar style="dark" />
      {/* Cho ăn · giờ · chuồng · số con over the step's own title, and where the worker is of three. */}
      <View
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          gap: u(6),
          paddingTop: u(14),
          paddingBottom: u(4),
          paddingHorizontal: u(16),
        }}
      >
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={at > 0 ? 'Bước trước' : 'Quay lại'}
          hitSlop={8}
          onPress={() => (at > 0 ? setStep(at - 1) : back())}
          style={{ width: u(32), height: u(40), justifyContent: 'center' }}
        >
          <ChevronLeft size={u(26)} strokeWidth={2} color={colors.ink} />
        </Pressable>
        <View style={{ flex: 1, minWidth: 0 }}>
          <Text
            numberOfLines={1}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'footnote'), { color: colors.inkMuted }]}
          >
            {['Cho ăn', task.scheduledAt.slice(11, 16), place, heads ? `${heads} con` : null]
              .filter(Boolean)
              .join(' · ')}
          </Text>
          <Text
            accessibilityRole="header"
            numberOfLines={1}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'title3', '700'), { letterSpacing: -0.3, color: colors.ink }]}
          >
            {TITLES[at]}
          </Text>
        </View>
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[
            iosText(u, 'subheadline', '600'),
            { color: colors.inkMuted, fontVariant: ['tabular-nums'] },
          ]}
        >
          {at + 1}/3
        </Text>
      </View>
      <View
        style={{
          flexDirection: 'row',
          gap: u(4),
          paddingTop: u(6),
          paddingBottom: u(12),
          paddingHorizontal: u(16),
        }}
      >
        {[0, 1, 2].map((i) => (
          <View
            key={i}
            style={{
              flex: 1,
              height: u(4),
              borderRadius: u(2),
              backgroundColor: i <= at ? colors.brand : colors.line,
            }}
          />
        ))}
      </View>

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
            {troughShot || troughSent ? (
              <>
                {troughShot ? (
                  <Pressable
                    accessibilityRole="button"
                    accessibilityLabel="Xem ảnh máng"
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
                  />
                )}
                <Pressable
                  accessibilityRole="button"
                  disabled={troughShot?.state === 'sending'}
                  onPress={() =>
                    troughShot?.state === 'failed'
                      ? retry(troughPhoto, troughShot.uri)
                      : void retake(troughPhoto, troughShot).catch(() =>
                          setError('Chưa gỡ được ảnh. Kiểm tra mạng rồi thử lại.'),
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
                    {troughShot?.state === 'failed' ? 'Gửi lại' : 'Chụp lại'}
                  </Text>
                </Pressable>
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
                    {troughShot ? `Ảnh máng · ${clockOf(troughShot.takenAt)}` : 'Ảnh máng đã gửi'}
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
                  Đưa cả máng vào khung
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
                  accessibilityLabel="Chụp máng"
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
            accessibilityLabel="Máng"
            style={{ flexDirection: 'row', gap: u(10) }}
          >
            {(['LEFT', 'EMPTY'] as const).map((v) => {
              const on = chosen === v;
              return (
                <Pressable
                  key={v}
                  accessibilityRole="radio"
                  accessibilityState={{ selected: on }}
                  onPress={() => setTrough(v)}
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
                    {v === 'LEFT' ? 'Còn' : 'Hết'}
                  </Text>
                </Pressable>
              );
            })}
          </View>
        </View>
      )}

      {at === 1 && (
        <View
          style={{
            flex: 1,
            alignItems: 'center',
            justifyContent: 'center',
            gap: u(18),
            paddingHorizontal: u(16),
            paddingBottom: u(16),
          }}
        >
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'subheadline'), { color: colors.inkMuted, textAlign: 'center' }]}
          >
            {[
              suggested != null
                ? heads
                  ? `Khẩu phần ${heads} con = ${suggested} bao`
                  : `Khẩu phần ${suggested} bao`
                : null,
              chosen ? `máng ${chosen === 'EMPTY' ? 'hết' : 'còn'}` : null,
            ]
              .filter(Boolean)
              .join(' · ')}
          </Text>
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(24) }}>
            {round('Bớt 1 bao', '−', () => setBags(Math.max(0, poured - 1)), poured <= 0)}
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
                bao
              </Text>
            </View>
            {round('Thêm 1 bao', '+', () => setBags(poured + 1))}
          </View>
          {/* The note's room is kept, so the bags do not jump when it shows. */}
          <View style={{ alignSelf: 'stretch', height: u(48) }}>
            {off && (
              <TextInput
                value={why}
                onChangeText={setWhy}
                placeholder="Vì sao thêm hay bớt bao?"
                placeholderTextColor={colors.inkMuted}
                maxLength={300}
                accessibilityLabel="Ghi chú cho chủ trại"
                style={{
                  alignSelf: 'stretch',
                  height: u(48),
                  borderRadius: u(12),
                  paddingHorizontal: u(14),
                  backgroundColor: colors.fill,
                  fontSize: u(15),
                  color: colors.ink,
                }}
              />
            )}
          </View>
        </View>
      )}

      {at === 2 && (
        <ScrollView
          style={{ flex: 1 }}
          contentContainerStyle={{ gap: u(12), paddingHorizontal: u(16), paddingBottom: u(16) }}
        >
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'subheadline'), { color: colors.inkMuted }]}
          >
            {poured} bao · ghi số lên bao rồi chụp, chụp nhiều tấm được
          </Text>
          <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: u(10) }}>
            {bagShots.map((p, i) => (
              <Pressable
                key={p.uri}
                accessibilityRole="button"
                accessibilityLabel={`Xem ảnh ${i + 1}`}
                onPress={() => setViewing({ step: bagsPhoto, photo: p })}
                style={{
                  width: tile,
                  height: tile,
                  borderRadius: u(14),
                  overflow: 'hidden',
                  backgroundColor: '#d9dcd9',
                  justifyContent: 'flex-end',
                }}
              >
                <Image
                  source={{ uri: p.uri }}
                  style={{ position: 'absolute', top: 0, right: 0, bottom: 0, left: 0 }}
                  resizeMode="cover"
                />
                {p.state !== 'sent' && (
                  <View
                    style={{
                      position: 'absolute',
                      top: 0,
                      right: 0,
                      bottom: 0,
                      left: 0,
                      alignItems: 'center',
                      justifyContent: 'center',
                      backgroundColor: 'rgba(0,0,0,0.35)',
                    }}
                  >
                    {p.state === 'sending' ? (
                      <ActivityIndicator color="#fff" />
                    ) : (
                      <Text
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={[iosText(u, 'footnote', '600'), { color: '#fff' }]}
                      >
                        Gửi lại
                      </Text>
                    )}
                  </View>
                )}
                <View
                  style={{
                    margin: u(8),
                    alignSelf: 'flex-start',
                    paddingVertical: u(2),
                    paddingHorizontal: u(6),
                    borderRadius: u(6),
                    backgroundColor: 'rgba(255,255,255,0.85)',
                  }}
                >
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={[iosText(u, 'caption1', '600'), { color: colors.ink }]}
                  >
                    Ảnh {i + 1}
                  </Text>
                </View>
                {p.state !== 'sending' && (
                  <Pressable
                    accessibilityRole="button"
                    accessibilityLabel={`Gỡ ảnh ${i + 1}`}
                    hitSlop={6}
                    onPress={() => void drop(bagsPhoto, p)}
                    style={{
                      position: 'absolute',
                      top: u(6),
                      right: u(6),
                      width: u(30),
                      height: u(30),
                      borderRadius: u(15),
                      alignItems: 'center',
                      justifyContent: 'center',
                      backgroundColor: 'rgba(255,255,255,0.92)',
                    }}
                  >
                    <X size={u(14)} strokeWidth={2.4} color={colors.danger} />
                  </Pressable>
                )}
              </Pressable>
            ))}
            <Pressable
              accessibilityRole="button"
              accessibilityLabel="Chụp bao"
              onPress={() => setShooting(bagsPhoto)}
              style={{
                width: tile,
                height: tile,
                borderRadius: u(14),
                borderWidth: 1.5,
                borderStyle: 'dashed',
                borderColor: '#c7ccc8',
                backgroundColor: colors.surface,
                alignItems: 'center',
                justifyContent: 'center',
                gap: u(6),
              }}
            >
              <Camera size={u(28)} strokeWidth={1.8} color={colors.ink} />
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[iosText(u, 'subheadline', '600'), { color: colors.ink }]}
              >
                Chụp bao
              </Text>
            </Pressable>
          </View>
        </ScrollView>
      )}

      <FooterBar
        label={at < 2 ? 'Tiếp' : sending ? 'Đang gửi ảnh…' : 'Nộp'}
        onPress={() => void next()}
        disabled={!ready}
        loading={busy}
        note={error}
      />

      <PhotoSheet
        uri={viewing?.photo.uri ?? null}
        title={viewing?.step === troughPhoto ? 'Ảnh máng' : 'Ảnh bao'}
        onClose={() => setViewing(null)}
        onRetry={
          viewing?.photo.state === 'failed'
            ? () => retry(viewing.step, viewing.photo.uri)
            : undefined
        }
        onDelete={
          viewing && viewing.photo.state !== 'sending'
            ? () => remove(viewing.step, viewing.photo.uri)
            : undefined
        }
        onRetake={
          viewing && viewing.photo.state !== 'sending'
            ? () => retake(viewing.step, viewing.photo)
            : undefined
        }
      />
      <EvidenceCamera
        open={shooting != null}
        title={shooting === troughPhoto ? 'Đưa cả máng vào khung' : 'Chụp các bao đã đổ'}
        place={place}
        onShot={(shot) => shooting != null && add(shooting, shot)}
        onClose={() => setShooting(null)}
      />
    </KeyboardAvoidingView>
  );
}
