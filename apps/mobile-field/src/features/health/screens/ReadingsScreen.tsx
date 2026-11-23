import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { CircleAlert, Send, ShieldAlert, Tag, Truck } from 'lucide-react-native';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import {
  ActivityIndicator,
  KeyboardAvoidingView,
  Platform,
  Pressable,
  ScrollView,
  Text,
  View,
} from 'react-native';
import Animated, { FadeIn } from 'react-native-reanimated';
import { ApiError } from '@/api/errors';
import { dropSidePhoto, uploadSidePhoto, type Readings } from '@/api/readings.api';
import { scanKey, type Photo } from '@/api/scan.api';
import {
  FooterBar,
  Group,
  GroupRow,
  GroupTitle,
  PickerSheet,
  ScreenHeader,
  TextField,
} from '@/components/ui';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { successFeedback } from '@/utils/motion';
import { PlaceRow, PlaceSheet, ProofRow, takeProof } from '../components/Separate';
import { ConditionGroup } from '../components/ConditionGroup';
import { MeasureGroup } from '../components/MeasureGroup';
import { SkinSetCapture, type SkinSetPort } from '../components/SkinSetCapture';
import type { Missing } from '../utils/readings';
import {
  useCowLast,
  useBarnCows,
  useHealthSigns,
  useSendReadings,
  useSeparationBarns,
  useSkinPreview,
  useTaskReadings,
  useTriage,
} from '../hooks';
import { UrgentSheet } from '../components/UrgentSheet';
import { settle, type Condition } from '../utils/condition';
import { dropDraft, loadDraft, saveDraft } from '../utils/readingsDraft';
import { readingsBody, signalWords, triageBody } from '../utils/readings';
import { placeOf, separationPlaces } from '../utils/separation';
import { emptySet, skinMissing, skinReady, type SkinSetDraft } from '../utils/skinSet';
import { useProfile } from '@/hooks/useAuth';

type Props = {
  cattleId: string;
  code: string;
  barn?: string;
  taskId?: string;
  /** Opened from work of some cows or a lot (Kiểm tra đàn, Cập nhật thông số cả lô): the readings are this cow's of it. */
  forTaskId?: string;
  /** Opened by Lên xe on a sale run: readings with nothing wrong put the cow on the truck; with a sign it stays. */
  sale?: boolean;
};

const one = (n: number) => n.toLocaleString('vi-VN', { maximumFractionDigits: 1 });

/** What the pile says: a photo the AI suspects of LSD (the surest), else the least sure clear one. */

const MISSING: Record<Missing, string> = {
  temp: 'Nhiệt',
  kg: 'Cân',
  skin: 'Bộ ảnh da',
  condition: 'Tình trạng',
};

/**
 * Cập nhật thông số (done first, then reviewed): one iOS form for whatever the worker measured of the cow — temperature,
 * weight, an AI skin scan, signs, a note — sent to the owner, whose acceptance puts it in the cow's record. Opened for
 * returned work, it starts from the readings sent before.
 */
export function ReadingsScreen(props: Props) {
  const before = useTaskReadings(props.taskId);
  if (props.taskId && before.isLoading)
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
  return <Form {...props} before={before.data ?? null} />;
}

/**
 * Cập nhật thông số from a barn's + (design: the + does what a cow's sheet does): the same form, its first row the
 * cow, picked from the barn's tags; opened from a cow, the cow is already filled in.
 */
export function ReadingsPickScreen({ barnId, barn }: { barnId: string; barn?: string }) {
  const { u } = useDesign();
  const cows = useBarnCows(barnId);
  const [cow, setCow] = useState<{ id: string; code: string } | null>(null);
  const [choosing, setChoosing] = useState(true);
  const row = (
    <Group>
      <GroupRow
        icon={Tag}
        tone="brand"
        title="Mã bò"
        onPress={() => setChoosing(true)}
        accessibilityLabel={cow ? `Mã bò ${cow.code}, đổi bò` : 'Chọn bò'}
        right={
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'body'), { color: cow ? colors.inkMuted : colors.brandInk }]}
          >
            {cow?.code ?? 'Chọn bò'}
          </Text>
        }
      />
    </Group>
  );
  return (
    <>
      {cow ? (
        <Form
          key={cow.id}
          cattleId={cow.id}
          code={cow.code}
          barn={barn}
          before={null}
          cowRow={row}
        />
      ) : (
        <View style={{ flex: 1, backgroundColor: colors.ground }}>
          <StatusBar style="dark" />
          <ScreenHeader title="Cập nhật thông số" subtitle={barn} back />
          <View style={{ padding: u(16), paddingTop: u(4) }}>{row}</View>
        </View>
      )}
      <PickerSheet
        open={choosing}
        title="Chọn bò"
        selected={cow?.id ?? null}
        options={(cows.data ?? []).map((c) => ({
          key: c.id,
          title: c.code,
          sub: [c.breed, c.latestWeightKg != null ? `${one(c.latestWeightKg)} kg` : null]
            .filter(Boolean)
            .join(' · '),
        }))}
        onPick={(id) => {
          const c = cows.data?.find((x) => x.id === id);
          if (c) setCow({ id: c.id, code: c.code });
        }}
        onClose={() => setChoosing(false)}
      />
    </>
  );
}

function Form({
  cattleId,
  code,
  barn,
  taskId,
  forTaskId,
  sale,
  before,
  cowRow,
}: Props & { before: Readings | null; cowRow?: ReactNode }) {
  const { u } = useDesign();
  const signs = useHealthSigns();
  const twin = useCowLast(cattleId);
  const barns = useSeparationBarns();
  const send = useSendReadings();
  const { farmId } = useProfile();
  const look = useSkinPreview(cattleId);
  // What was typed before the worker walked away (to take the cow apart) comes back as it was.
  const [kept] = useState(() => loadDraft(cattleId, taskId));
  const [tempText, setTempText] = useState(
    kept?.tempText ?? (before?.temperature != null ? one(before.temperature) : ''),
  );
  const [kgText, setKgText] = useState(
    kept?.kgText ?? (before?.weightKg != null ? one(before.weightKg) : ''),
  );
  // Tình trạng: Khoẻ, or the signs seen (never both); returned work comes back as it was sent.
  const [condition, setCondition] = useState<Condition>(() => ({
    well: kept?.well ?? before?.healthy === true,
    signs: kept?.picked ?? before?.signs ?? [],
    extra: kept?.extra ?? before?.otherSigns ?? [],
  }));
  const { signs: picked, extra } = condition;
  const [note, setNote] = useState(kept?.note ?? before?.note ?? '');
  // BỘ ẢNH DA: four sides, two close-ups pinned on them (skinSet.ts); kept by the server as they are taken.
  const [skin, setSkin] = useState<SkinSetDraft>(kept?.skin ?? emptySet());
  const [placeKey, setPlaceKey] = useState<string | null>(kept?.place ?? null);
  const [proof, setProof] = useState<Photo | null>(kept?.proof ?? null);
  const [choosingPlace, setChoosingPlace] = useState(false);
  const [holding, setHolding] = useState(0);
  const [error, setError] = useState<string | null>(null);
  // One key per body: a retry of the same readings is answered once, changed readings are new.
  const sent = useRef<{ json: string; key: string } | null>(null);

  const list = signs.data ?? [];
  const cow = twin.data;
  const lastKg = cow?.weights.length ? cow.weights[cow.weights.length - 1].weightKg : null;
  const lastTemp = cow?.temperatures[0]?.celsius ?? null;
  const waiting = [...skin.sides, ...skin.closeUps].some((s) => s.state === 'wait');
  // A re-check given by the owner is judged too, but asks no choice: what it finds settles the work it came from.
  const recheck = !!before?.recheckOf;
  const typed = {
    cattleId,
    tempText,
    kgText,
    well: condition.well,
    signs: picked,
    extra,
    note,
    skin: {
      ready: skinReady(skin),
      sidePhotoIds: skin.sides.flatMap((s) => (s.id ? [s.id] : [])),
      closeUps: skin.closeUps.flatMap((c) =>
        c.id && !c.out ? [{ previewId: c.id, side: c.side, pin: c.pin }] : [],
      ),
    },
    taskId: taskId ?? null,
    forTaskId: forTaskId ?? null,
  };
  // Judged on what makes sense so far: a number out of range does not hide the signs from the server.
  const triage = useTriage(waiting ? null : triageBody(typed));
  // Signs of illness the server sees (fever or warm, the AI, weight lost, a sign): they are the condition, no Khoẻ.
  const flagged = (triage.data?.signals.length ?? 0) > 0;
  const draft = readingsBody({ ...typed, flagged });
  // Khoẻ ticked before the server saw a sign of illness comes off once it does (adjusted while rendering).
  const [wasFlagged, setWasFlagged] = useState(flagged);
  if (flagged !== wasFlagged) {
    setWasFlagged(flagged);
    if (flagged) setCondition((c) => settle(c, true));
  }
  const urgent = triage.data?.urgency === 'URGENT';
  const words = signalWords(
    triage.data?.signals ?? [],
    (code) => list.find((s) => s.code === code)?.label ?? code,
    extra,
  );
  // Sent at once, the cow is taken apart first: where to, and a photo of it there.
  const places = separationPlaces(barns.data ?? [], cow?.barn ?? null);
  const place = placeOf(places, placeKey);
  const separating = urgent && !recheck;

  useEffect(() => {
    saveDraft(cattleId, taskId, {
      tempText,
      kgText,
      well: condition.well,
      picked,
      extra,
      note,
      skin,
      place: placeKey,
      proof,
    });
  }, [cattleId, taskId, tempText, kgText, condition, picked, extra, note, skin, placeKey, proof]);

  const shootProof = async () => {
    const photo = await takeProof();
    if (photo) setProof(photo);
  };

  // What keeps the full check from going: a number a cow cannot have, else the parts still missing.
  const invalid =
    'error' in draft
      ? draft.error === 'temp'
        ? 'Nhiệt từ 35 đến 42 °C'
        : 'Cân phải lớn hơn 0'
      : 'missing' in draft
        ? `Còn thiếu: ${draft.missing
            .map((m) =>
              m === 'skin' ? skinMissing(skin).join(' · ') || 'Ảnh da đang tải' : MISSING[m],
            )
            .join(' · ')}`
        : null;

  // Urgent readings go with the worker's choice: sent at once (the cow is separated now) or held with a reason.
  const submit = (choice: 'SEND' | 'HOLD' | null = null, reason: string | null = null) => {
    if (!('body' in draft)) return;
    setError(null);
    const sending = choice === 'SEND';
    const body = { ...draft.body, choice, reason, separation: sending ? place.separation : null };
    const json = JSON.stringify(body);
    const key = sent.current?.json === json ? sent.current.key : scanKey();
    sent.current = { json, key };
    send.mutate(
      { body, key, proof: sending ? proof : null },
      {
        onSuccess: () => {
          dropDraft(cattleId, taskId);
          successFeedback();
          setHolding(0);
          router.back();
        },
        onError: (e) => {
          setHolding(0);
          if (e instanceof ApiError && e.status === 400 && urgent === false) void triage.refetch();
          setError(
            e instanceof ApiError && e.status === 400
              ? 'Phiếu chưa hợp lệ. Kiểm tra lại số đo rồi gửi.'
              : 'Chưa gửi được. Kiểm tra mạng rồi thử lại.',
          );
        },
      },
    );
  };

  // How the readings keep their set: side photos sent before them (taken again: the one before goes), close-ups read
  // as diagnosis previews; one the AI suspects is placed here (the place goes with the readings, so it may be moved).
  const port: SkinSetPort = {
    side: (side, photo, key) => uploadSidePhoto(farmId, cattleId, side, photo, key),
    dropSide: (shot) =>
      shot.id ? dropSidePhoto(farmId, shot.id).then(() => undefined) : Promise.resolve(),
    closeUp: async (photo) => {
      const p = await look.mutateAsync(photo);
      return { id: p.id, label: p.result.predictedLabel, confidence: p.result.confidence };
    },
    place: async () => undefined,
    dropCloseUp: async () => undefined,
  };

  return (
    <KeyboardAvoidingView
      style={{ flex: 1, backgroundColor: colors.ground }}
      behavior={Platform.OS === 'ios' ? 'padding' : undefined}
    >
      <StatusBar style="dark" />
      <ScreenHeader
        title={recheck ? 'Kiểm tra lại' : sale ? 'Cân & giao bò' : 'Cập nhật thông số'}
        subtitle={barn ? `${code} · ${barn}` : code}
        back
      />
      <ScrollView
        contentContainerStyle={{ padding: u(16), paddingTop: u(4), gap: u(22) }}
        keyboardShouldPersistTaps="handled"
        showsVerticalScrollIndicator={false}
      >
        {/* Opened from a barn: which cow, changeable. */}
        {cowRow}

        {/* The server judged the readings urgent: what it saw, in red, before anything else. */}
        {urgent && (
          <Animated.View
            entering={FadeIn.duration(220)}
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              gap: u(12),
              padding: u(14),
              borderRadius: u(14),
              backgroundColor: colors.dangerSoft,
            }}
          >
            <CircleAlert size={u(22)} strokeWidth={2.2} color={colors.danger} />
            <View style={{ flex: 1, gap: u(2) }}>
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(17), fontWeight: '600', color: colors.danger }}
              >
                {recheck ? 'Vẫn bất thường' : 'Khẩn'}
              </Text>
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(15), color: colors.ink }}
              >
                {words}
              </Text>
            </View>
          </Animated.View>
        )}

        <MeasureGroup
          tempText={tempText}
          onTemp={setTempText}
          kgText={kgText}
          onKg={setKgText}
          lastTemp={lastTemp}
          lastKg={lastKg}
        />

        <SkinSetCapture
          set={skin}
          onChange={setSkin}
          port={port}
          pictureOf={(shot) => shot.photo}
          uriOf={(shot) => shot.photo.uri}
        />

        <ConditionGroup
          signs={list}
          value={condition}
          onChange={setCondition}
          maxExtra={10}
          flagged={flagged}
        />

        <TextField
          label="Ghi chú"
          value={note}
          onChangeText={setNote}
          maxLength={500}
          multiline
          placeholder="Ví dụ: ăn hết khẩu phần"
        />

        {separating && (
          <Animated.View entering={FadeIn.duration(220)}>
            <GroupTitle>TÁCH BÒ</GroupTitle>
            <Group>
              <PlaceRow place={place} onPress={() => setChoosingPlace(true)} />
              <ProofRow proof={proof} onTake={() => void shootProof()} />
            </Group>
          </Animated.View>
        )}
      </ScrollView>

      {separating ? (
        // Khẩn: two equal choices. Gửi once the cow is apart and photographed there; Không gửi asks why first.
        <FooterBar
          label="Gửi"
          icon={ShieldAlert}
          tone="danger"
          onPress={() => submit('SEND')}
          disabled={
            !('body' in draft) || waiting || triage.pending || !proof || !barns.data || !cow
          }
          loading={send.isPending}
          note={error ?? invalid}
          leading={
            <Pressable
              accessibilityRole="button"
              accessibilityLabel="Không gửi"
              disabled={send.isPending}
              onPress={() => setHolding((n) => n + 1)}
              cssInterop={false}
              style={({ pressed }) => ({
                flex: 1,
                height: Math.max(52, u(52)),
                borderRadius: u(14),
                alignItems: 'center',
                justifyContent: 'center',
                backgroundColor: colors.fill,
                opacity: pressed ? 0.85 : 1,
              })}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(17), fontWeight: '600', color: colors.ink }}
              >
                Không gửi
              </Text>
            </Pressable>
          }
        />
      ) : (
        <FooterBar
          label={
            recheck
              ? 'Gửi kết quả kiểm tra'
              : sale
                ? flagged
                  ? 'Gửi · giữ lại con này'
                  : 'Lên xe'
                : 'Gửi chủ trại duyệt'
          }
          icon={sale && !flagged ? Truck : Send}
          onPress={() => submit()}
          disabled={!('body' in draft) || waiting || triage.pending}
          loading={send.isPending}
          note={error ?? invalid}
        />
      )}

      <PlaceSheet
        open={choosingPlace}
        places={places}
        chosen={place.key}
        onPick={setPlaceKey}
        onClose={() => setChoosingPlace(false)}
      />

      <UrgentSheet
        key={holding}
        open={holding > 0}
        words={words}
        start="hold"
        busy={send.isPending}
        onHold={(reason) => submit('HOLD', reason)}
        onClose={() => setHolding(0)}
      />
    </KeyboardAvoidingView>
  );
}
