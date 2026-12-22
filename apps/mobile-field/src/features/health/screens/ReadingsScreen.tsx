import { readingNumber as one } from '@/i18n/fieldNumber';
import { router } from 'expo-router';
import { useLingui } from '@lingui/react/macro';
import { StatusBar } from 'expo-status-bar';
import { CircleAlert, RotateCcw, Send, ShieldAlert, Tag, Truck } from 'lucide-react-native';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { ActivityIndicator, Alert, Pressable, Text, View } from 'react-native';
import Animated, { FadeIn } from 'react-native-reanimated';
import { ApiError } from '@/api/errors';
import { LateReportReceipt } from '../components/LateReportReceipt';
import { dropSidePhoto, uploadSidePhoto, type Readings } from '@/api/readings.api';
import { scanKey, type Photo } from '@/api/scan.api';
import {
  FooterBar,
  Group,
  GroupRow,
  GroupTitle,
  KeyboardAwareScrollView,
  KeyboardAwareView,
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
import { readingsBody, readingsSubmitError, signalWords, triageBody } from '../utils/readings';
import { placeOf, separationPlaces } from '../utils/separation';
import {
  emptySet,
  isPreviewExpired,
  skinMissing,
  skinReady,
  type SkinSetDraft,
} from '../utils/skinSet';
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

/** What the pile says: a photo the AI suspects of LSD (the surest), else the least sure clear one. */

/**
 * Cập nhật thông số (done first, then reviewed): one iOS form for whatever the worker measured of the cow — temperature,
 * weight, an AI skin scan, signs, a note — sent to the owner, whose acceptance puts it in the cow's record. Opened for
 * returned work, it starts from the readings sent before.
 */
export function ReadingsScreen(props: Props) {
  const { t } = useLingui();
  const before = useTaskReadings(props.taskId);
  if (props.taskId && before.isLoading)
    return (
      <View style={{ flex: 1, backgroundColor: colors.ground }}>
        <ScreenHeader compact title={t`Cập nhật thông số`} back />
        <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center' }}>
          <ActivityIndicator color={colors.brand} />
        </View>
      </View>
    );
  return <Form {...props} before={before.data ?? null} />;
}

/**
 * Cập nhật thông số from a barn's + (design: the + does what a cow's sheet does): the same form, its first row the
 * cow, picked from the barn's tags; opened from a cow, the cow is already filled in.
 */
export function ReadingsPickScreen({ barnId, barn }: { barnId: string; barn?: string }) {
  const { t } = useLingui();
  const { u } = useDesign();
  const cows = useBarnCows(barnId);
  const [cow, setCow] = useState<{ id: string; code: string } | null>(null);
  const [choosing, setChoosing] = useState(true);
  const cowCode = cow?.code;
  const row = (
    <Group>
      <GroupRow
        icon={Tag}
        tone="brand"
        title={t`Mã bò`}
        onPress={() => setChoosing(true)}
        accessibilityLabel={cow ? t`Bò ${cowCode}, đổi bò` : t`Chọn bò`}
        right={
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'body'), { color: cow ? colors.inkMuted : colors.brandInk }]}
          >
            {cow?.code ?? t`Chọn bò`}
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
          <ScreenHeader compact title={t`Cập nhật thông số`} subtitle={barn} wrapSubtitle back />
          <View style={{ padding: u(16), paddingTop: u(4) }}>{row}</View>
        </View>
      )}
      <PickerSheet
        open={choosing}
        title={t`Chọn bò`}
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
  const { t } = useLingui();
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
  const [refreshing, setRefreshing] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // One key per body: a retry of the same readings is answered once, changed readings are new.
  const [late, setLate] = useState<{ id: string; photoCount: number } | null>(null);
  const sent = useRef<{ json: string; key: string; observedAt: string } | null>(null);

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
  const skinFailed = [...skin.sides, ...skin.closeUps].some((s) => s.state === 'error');
  const missingLabels: Record<Missing, string> = {
    temp: t`Nhiệt`,
    kg: t`Cân`,
    skin: t`Bộ ảnh da`,
    condition: t`Tình trạng`,
  };
  const missing =
    'missing' in draft
      ? draft.missing
          .map((field) =>
            field !== 'skin'
              ? missingLabels[field]
              : skinMissing(skin, {
                  side: (side) =>
                    ({
                      LEFT: t`Mặt trái`,
                      FRONT: t`Mặt trước`,
                      RIGHT: t`Mặt phải`,
                      REAR: t`Mặt sau`,
                    })[side],
                  closeUps: (count) => t`Ảnh cận da còn thiếu: ${count}`,
                  position: t`Vị trí ảnh AI`,
                }).join(' · ') ||
                (skinFailed
                  ? t`Có ảnh chưa gửi/hết hạn · chạm ảnh để gửi lại`
                  : t`Ảnh da đang tải`),
          )
          .join(' · ')
      : null;
  const invalid =
    'error' in draft
      ? draft.error === 'temp'
        ? t`Nhiệt từ 35 đến 42 °C`
        : t`Cân phải lớn hơn 0`
      : missing
        ? t`Còn thiếu: ${missing}`
        : null;

  // Urgent readings go with the worker's choice: sent at once (the cow is separated now) or held with a reason.
  const submit = async (choice: 'SEND' | 'HOLD' | null = null, reason: string | null = null) => {
    if (!('body' in draft) || refreshing || send.isPending) return;
    setError(null);
    let closeUpsBody = draft.body.closeUps;
    // Temporary AI previews live 15 minutes on the server: if any elapsed while the form stayed open, refresh
    // automatically from the saved local photo before submitting instead of hitting HTTP 403.
    const expired = skin.closeUps.filter((c) => !c.out && isPreviewExpired(c));
    if (expired.length > 0) {
      setRefreshing(true);
      try {
        let nextSkin = skin;
        for (const c of expired) {
          const fresh = await look.mutateAsync(c.photo);
          const nextLabel = fresh.result.predictedLabel;
          const keepPin = nextLabel === 'LSD' && c.side && c.pin;
          nextSkin = {
            ...nextSkin,
            closeUps: nextSkin.closeUps.map((x) =>
              x.key === c.key
                ? {
                    ...x,
                    state: 'done' as const,
                    id: fresh.id,
                    expiresAt: fresh.expiresAt,
                    label: nextLabel,
                    confidence: fresh.result.confidence,
                    out: null,
                    side: keepPin ? x.side : null,
                    pin: keepPin ? x.pin : null,
                  }
                : x,
            ),
          };
          if (nextLabel === 'LSD' && !keepPin) {
            setSkin(nextSkin);
            setError(t`Ảnh cận da vừa quét lại nghi LSD. Chạm vào ảnh để chọn vị trí rồi gửi.`);
            return;
          }
        }
        setSkin(nextSkin);
        closeUpsBody = nextSkin.closeUps.flatMap((c) =>
          c.id && !c.out
            ? [
                c.side && c.pin
                  ? { previewId: c.id, side: c.side, pinX: c.pin.x, pinY: c.pin.y }
                  : { previewId: c.id },
              ]
            : [],
        );
      } catch (e) {
        setSkin((d) => ({
          ...d,
          closeUps: d.closeUps.map((c) =>
            expired.some((ex) => ex.key === c.key)
              ? { ...c, state: 'error', id: null, expiresAt: null }
              : c,
          ),
        }));
        setError(readingsSubmitError(e));
        return;
      } finally {
        setRefreshing(false);
      }
    }

    const sending = choice === 'SEND';
    const body = {
      ...draft.body,
      closeUps: closeUpsBody,
      choice,
      reason,
      separation: sending ? place.separation : null,
    };
    const json = JSON.stringify(body);
    const now = new Date();
    const { key, observedAt } =
      sent.current?.json === json
        ? sent.current
        : {
            key: scanKey(),
            observedAt: new Date(now.getTime() - now.getTimezoneOffset() * 60000)
              .toISOString()
              .slice(0, 19),
          };
    sent.current = { json, key, observedAt };
    send.mutate(
      {
        body,
        key,
        observedAt,
        proof: sending ? proof : null,
        label: code,
        shots: [...skin.sides, ...skin.closeUps].filter((s) => s.id).map((s) => s.photo),
      },
      {
        onSuccess: ({ receipt, state, photoCount }) => {
          dropDraft(cattleId, taskId);
          if (state) {
            Alert.alert(
              state === 'failed' ? t`Cần kiểm tra trong Chờ gửi` : t`Đã lưu trên máy`,
              receipt
                ? t`Đã nhận phiếu. Một phần dữ liệu vẫn đang chờ gửi.`
                : t`Máy chủ chưa xác nhận. Xem trong Chờ gửi.`,
            );
          } else if (receipt?.kind === 'late') {
            setHolding(0);
            setLate({ id: receipt.id, photoCount });
            return;
          } else successFeedback();
          setHolding(0);
          router.back();
        },
        onError: (e) => {
          setHolding(0);
          if (e instanceof ApiError && e.status === 400 && urgent === false) void triage.refetch();
          if (e instanceof ApiError && e.status === 403 && /diagnosis preview/i.test(e.message)) {
            setSkin((d) => ({
              ...d,
              closeUps: d.closeUps.map((c) =>
                c.out ? c : { ...c, state: 'error', id: null, expiresAt: null },
              ),
            }));
          }
          setError(readingsSubmitError(e));
        },
      },
    );
  };

  // How the readings keep their set: side photos sent before them (taken again: the one before goes), close-ups read
  // as diagnosis previews; one the AI suspects is placed here (the place goes with the readings, so it may be moved).
  const port: SkinSetPort = {
    side: (side, photo, key) => uploadSidePhoto(farmId, cattleId, side, photo, key),
    dropSide: (shot) =>
      shot.id
        ? dropSidePhoto(farmId, shot.id)
            .then(() => undefined)
            .catch((e) => {
              if (e instanceof ApiError && e.status === 404) return undefined;
              throw e;
            })
        : Promise.resolve(),
    closeUp: async (photo) => {
      const p = await look.mutateAsync(photo);
      return {
        id: p.id,
        label: p.result.predictedLabel,
        confidence: p.result.confidence,
        expiresAt: p.expiresAt,
      };
    },
    place: async () => undefined,
    dropCloseUp: async () => undefined,
  };

  const hasDraftContent =
    Boolean(tempText || kgText || condition.well || picked.length || extra.length || note.trim()) ||
    skin.sides.length > 0 ||
    skin.closeUps.length > 0 ||
    proof != null;

  if (late) return <LateReportReceipt id={late.id} code={code} photos={late.photoCount} />;

  const resetForm = () => {
    const apply = () => {
      for (const s of skin.sides) {
        if (s.id) void dropSidePhoto(farmId, s.id).catch(() => undefined);
      }
      dropDraft(cattleId, taskId);
      setTempText(before?.temperature != null ? one(before.temperature) : '');
      setKgText(before?.weightKg != null ? one(before.weightKg) : '');
      setCondition({
        well: before?.healthy === true,
        signs: before?.signs ?? [],
        extra: before?.otherSigns ?? [],
      });
      setNote(before?.note ?? '');
      setSkin(emptySet());
      setPlaceKey(null);
      setProof(null);
      setError(null);
    };
    Alert.alert(t`Làm mới phiếu này?`, t`Xoá toàn bộ ảnh và số đo đang nhập để chụp mới.`, [
      { text: t`Giữ lại`, style: 'cancel' },
      { text: t`Xoá & chụp mới`, style: 'destructive', onPress: apply },
    ]);
  };

  return (
    <KeyboardAwareView style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <ScreenHeader
        compact
        title={recheck ? t`Kiểm tra lại` : sale ? t`Cân & giao bò` : t`Cập nhật thông số`}
        subtitle={barn ? `${code} · ${barn}` : code}
        wrapSubtitle
        back
        actions={
          hasDraftContent ? (
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={t`Làm mới phiếu`}
              onPress={resetForm}
              hitSlop={8}
              style={{
                flexDirection: 'row',
                alignItems: 'center',
                gap: u(4),
                paddingHorizontal: u(10),
                height: u(34),
                borderRadius: u(17),
                backgroundColor: colors.fill,
              }}
            >
              <RotateCcw size={u(14)} strokeWidth={2.2} color={colors.inkMuted} />
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(13), fontWeight: '600', color: colors.inkMuted }}
              >
                {t`Làm mới`}
              </Text>
            </Pressable>
          ) : undefined
        }
      />
      <KeyboardAwareScrollView
        contentContainerStyle={{ padding: u(16), paddingTop: u(4), gap: u(22) }}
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
                {recheck ? t`Vẫn bất thường` : t`Khẩn`}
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
          allowRetakePinnedSide
        />

        <ConditionGroup
          signs={list}
          value={condition}
          onChange={setCondition}
          maxExtra={10}
          flagged={flagged}
        />

        <TextField
          label={t`Ghi chú`}
          value={note}
          onChangeText={setNote}
          maxLength={500}
          multiline
          placeholder={t`Nhập ghi chú`}
        />

        {separating && (
          <Animated.View entering={FadeIn.duration(220)}>
            <GroupTitle>{t`TÁCH BÒ`}</GroupTitle>
            <Group>
              <PlaceRow place={place} onPress={() => setChoosingPlace(true)} />
              <ProofRow proof={proof} onTake={() => void shootProof()} />
            </Group>
          </Animated.View>
        )}
      </KeyboardAwareScrollView>

      {separating ? (
        // Khẩn: two equal choices. Gửi once the cow is apart and photographed there; Không gửi asks why first.
        <FooterBar
          label={t`Gửi`}
          icon={ShieldAlert}
          tone="danger"
          onPress={() => void submit('SEND')}
          disabled={
            !('body' in draft) || waiting || triage.pending || !proof || !barns.data || !cow
          }
          loading={send.isPending || refreshing}
          note={error ?? invalid}
          leading={
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={t`Không gửi`}
              disabled={send.isPending || refreshing}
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
                {t`Không gửi`}
              </Text>
            </Pressable>
          }
        />
      ) : (
        <FooterBar
          label={
            recheck
              ? t`Gửi kết quả kiểm tra`
              : sale
                ? flagged
                  ? t`Gửi · giữ lại con này`
                  : t`Lên xe`
                : t`Gửi chủ trại duyệt`
          }
          icon={sale && !flagged ? Truck : Send}
          onPress={() => void submit()}
          disabled={!('body' in draft) || waiting || triage.pending}
          loading={send.isPending || refreshing}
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
        busy={send.isPending || refreshing}
        onHold={(reason) => void submit('HOLD', reason)}
        onClose={() => setHolding(0)}
      />
    </KeyboardAwareView>
  );
}
