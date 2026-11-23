import { useLingui } from '@lingui/react/macro';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import {
  ArrowRight,
  Camera,
  Check,
  ChevronRight,
  Play,
  ScanBarcode,
  SearchX,
  SkipForward,
  TriangleAlert,
  Truck,
  X,
  type LucideIcon,
} from 'lucide-react-native';
import { useMemo, useState } from 'react';
import { ActivityIndicator, FlatList, Image, Pressable, Text, View } from 'react-native';
import { ApiError } from '@/api/errors';
import { stepPhotoUrl, type TaskTarget } from '@/api/acceptance.api';
import { useProtectedImage } from '@/hooks';
import { FooterBar, ScreenHeader, Segmented } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { EvidenceCamera } from '../components/EvidenceCamera';
import { LastSkinStrip } from '../components/LastSkinStrip';
import { SkipSheet, type SkipReason } from '../components/SkipSheet';
import { TagScanner } from '../components/TagScanner';
import { useTaskRun } from '../hooks';
import { PhotoSheet } from '../components/PhotoSheet';
import {
  useCowPhoto,
  useCowPhotos,
  useLastCheck,
  useRecordTarget,
  useTargets,
  useUnbindCowPhoto,
} from '../hooks/useTargets';
import {
  byTag,
  checkState,
  clock,
  measured,
  outcomeOf,
  PHOTO_KINDS,
  saleSplit,
  type CheckKind,
  type CheckTab,
} from '../utils/checkRun';
import { barnName } from '../utils/month';

const GAP = 8;

/** "11/11" of a local business time. */
const day = (at: string) => `${at.slice(8, 10)}/${at.slice(5, 7)}`;
/** Whole days from then to now. */
const daysAgo = (at: string) =>
  Math.max(0, Math.floor((Date.now() - new Date(at).getTime()) / 86_400_000));

/**
 * Kiểm tra đàn, or Cập nhật thông số given for some cows or a lot (design: Kiểm tra đàn, hướng A): the cow on the card
 * with its last numbers and skin set, one list under it, the one action pinned at the bottom. Cows go in their order,
 * but the one standing in front of the worker can be taken first (tapped in the list, or its tag scanned). A cow
 * looked over is Ổn with one tap; one showing signs gets its Cập nhật thông số (the same form, its readings this
 * cow's of the work); one not found is skipped with a note for the owner. Every cow in, the work is handed in.
 * Cân & giao bò goes the same way: each cow's full readings, then Lên xe (a cow whose readings show nothing goes on the
 * truck at that time; one showing signs is held back), or Không thấy / Giữ lại with why. No money is shown here.
 */
export function CheckRunScreen({ id, kind }: { id: string; kind: CheckKind }) {
  const { t } = useLingui();
  const { u } = useDesign();
  const { task, spec, start, handIn } = useTaskRun(id);
  const targets = useTargets(id);
  const record = useRecordTarget(id);
  const cowPhoto = useCowPhoto(id);
  // Tắm, Cắt móng: one photo of each cow, taken now, is the cow done.
  const photo = PHOTO_KINDS.includes(kind);
  const [shooting, setShooting] = useState(false);
  // Tắm, Cắt móng: the photo just taken waits on the card to be looked at — taken again or taken off — until Lưu sends it.
  const [draft, setDraft] = useState<{
    cattleId: string;
    uri: string;
    width: number;
    height: number;
    at: string;
  } | null>(null);
  const [pick, setPick] = useState<string | null>(null);
  const [tab, setTab] = useState<CheckTab>('left');
  const [skipping, setSkipping] = useState(false);
  const [scanning, setScanning] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  // Tắm, Cắt móng: a photo saved goes on in the background; its cow counts as done meanwhile (sending), the next on
  // the card at once.
  const [sending, setSending] = useState<Record<string, true>>({});
  // A photo seen large: the one waiting on the card, or a done cow's on the server.
  const [viewing, setViewing] = useState<
    { kind: 'draft' } | { kind: 'cow'; cattleId: string; code: string } | null
  >(null);
  const cowPhotos = useCowPhotos(id, photo);
  const unbindCow = useUnbindCowPhoto(id);
  const viewed = viewing?.kind === 'cow' ? cowPhotos.data?.get(viewing.code) : undefined;
  const viewedImage = useProtectedImage(viewed ? stepPhotoUrl(viewed.downloadPath) : null);
  const list = useMemo(() => targets.data ?? [], [targets.data]);
  // A cow still sending: not yet done on the server (once it is, its sending is over).
  const pending = useMemo(
    () => new Set(list.filter((c) => sending[c.cattleId] && !c.doneAt).map((c) => c.cattleId)),
    [list, sending],
  );
  const shown = useMemo(
    () => list.map((c) => (pending.has(c.cattleId) ? { ...c, ok: true, doneAt: 'sending' } : c)),
    [list, pending],
  );
  const s = useMemo(() => checkState(shown, pick), [shown, pick]);
  const last = useLastCheck(photo ? null : (s.current?.cattleId ?? null));
  const herd = kind === 'herdcheck';
  const sale = kind === 'sell';
  const started = task?.status === 'IN_PROGRESS';
  const state = spec?.review?.state ?? 'OPEN';
  const open = state === 'OPEN' || state === 'RETURNED';
  const place = barnName(task?.description) ?? barnName(task?.title) ?? null;

  if (targets.isLoading || !spec || !task)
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

  const reasons: SkipReason[] = sale
    ? [
        { key: 'NOT_FOUND', title: t`Không thấy con này` },
        { key: 'OTHER', title: t`Giữ lại` },
        { key: 'OTHER', title: t`Lý do khác` },
      ]
    : herd
      ? [
          { key: 'NOT_FOUND', title: t`Không có ở chuồng` },
          { key: 'NOT_FOUND', title: t`Lạc sang chuồng khác` },
          { key: 'NOT_FOUND', title: t`Lý do khác` },
        ]
      : [
          { key: 'NOT_FOUND', title: t`Không thấy con này` },
          { key: 'SICK', title: t`Đang ốm, không làm được` },
          { key: 'OTHER', title: t`Lý do khác` },
        ];

  const fail = (e: unknown) =>
    setError(
      e instanceof ApiError && e.status === 409
        ? t`Con này đã ghi, hoặc việc chưa bắt đầu. Kéo lại danh sách.`
        : t`Chưa lưu được. Kiểm tra mạng rồi thử lại.`,
    );

  const shot = draft && s.current && draft.cattleId === s.current.cattleId ? draft : null;
  const keepShot = (taken: { uri: string; width: number; height: number }) => {
    if (!s.current) return;
    setError(null);
    setDraft({ ...taken, cattleId: s.current.cattleId, at: new Date().toTimeString().slice(0, 5) });
  };
  // Saved: the next cow at once while this one's photo is sent; refused, it comes back on the card to save again.
  const saveShot = () => {
    if (!shot) return;
    const cow = shot;
    setError(null);
    setDraft(null);
    setPick(null);
    setSending((m) => ({ ...m, [cow.cattleId]: true }));
    cowPhoto
      .mutateAsync({
        cattleId: cow.cattleId,
        photo: { uri: cow.uri, width: cow.width, height: cow.height },
      })
      .catch((e: unknown) => {
        setSending((m) => {
          const next = { ...m };
          delete next[cow.cattleId];
          return next;
        });
        setDraft(cow);
        setPick(cow.cattleId);
        fail(e);
      });
  };
  const anySending = pending.size > 0;
  const currentCode = s.current?.code ?? '';
  const fine = async () => {
    if (!s.current) return;
    setError(null);
    try {
      await record.mutateAsync({ cattleId: s.current.cattleId, body: { ok: true } });
      setPick(null);
    } catch (e) {
      fail(e);
    }
  };
  const skip = async (skipped: SkipReason['key'], note: string) => {
    if (!s.current) return;
    setError(null);
    try {
      await record.mutateAsync({ cattleId: s.current.cattleId, body: { skipped, note } });
      setSkipping(false);
      setPick(null);
    } catch (e) {
      fail(e);
    }
  };
  // The cow's readings in the one Cập nhật thông số form; sent, the cow is done and the list comes back with it.
  const readings = () => {
    if (!s.current) return;
    setPick(null);
    router.push({
      pathname: '/readings/[id]',
      params: {
        id: s.current.cattleId,
        code: s.current.code,
        forTaskId: id,
        ...(sale ? { sale: '1' } : {}),
        ...(place ? { barn: place } : {}),
      },
    });
  };
  const finish = async () => {
    setBusy(true);
    setError(null);
    try {
      await handIn(null);
      router.replace({ pathname: '/task/[id]', params: { id } });
    } catch {
      setError(t`Chưa nộp được. Kiểm tra mạng rồi thử lại.`);
    } finally {
      setBusy(false);
    }
  };
  const found = (code: string) => {
    setScanning(false);
    const hit = byTag(list, code);
    if (!hit) setError(t`Thẻ ${code} không có trong việc này.`);
    else if (!hit.left) setError(t`${code} đã ghi rồi.`);
    else {
      setError(null);
      setPick(hit.cow.cattleId);
    }
  };

  const doneCount = s.done.length;
  const total = s.total;
  const progress = t`${doneCount}/${total} con`;
  // Cân & giao bò: the cows on the truck, and those held back (signs, kept back, not found).
  const split = saleSplit(s.done);
  const shownList =
    tab === 'left'
      ? s.rest
      : tab === 'done'
        ? sale
          ? split.boarded
          : s.done
        : sale
          ? split.held
          : s.skipped;
  const check = last.data ?? null;
  const lastWords = check
    ? (() => {
        const numbers = measured(check.temperature, check.weightKg);
        const ago = daysAgo(check.at);
        return numbers ? t`Lần trước ${numbers} · ${ago} ngày` : t`Lần trước · ${ago} ngày`;
      })()
    : last.isLoading
      ? ''
      : t`Chưa có lần kiểm tra nào trong hồ sơ`;
  const setDay = check ? day(check.at) : '';
  const nth = (s.current?.position ?? 0) + 1;
  const lsd = check?.shots.some((x) => x.label === 'LSD') ?? false;
  const hasAi = check?.shots.some((x) => x.kind === 'AI') ?? false;

  const scan = (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t`Quét thẻ tai`}
      onPress={() => setScanning(true)}
      style={{
        width: Math.max(52, u(52)),
        height: Math.max(52, u(52)),
        borderRadius: u(14),
        backgroundColor: colors.fill,
        alignItems: 'center',
        justifyContent: 'center',
      }}
    >
      <ScanBarcode size={u(22)} strokeWidth={2} color={colors.ink} />
    </Pressable>
  );

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <ScreenHeader
        title={
          sale
            ? t`Cân & giao bò`
            : kind === 'bath'
              ? t`Tắm bò`
              : kind === 'hoof'
                ? t`Cắt móng`
                : herd
                  ? t`Kiểm tra đàn`
                  : t`Cập nhật thông số`
        }
        subtitle={place ? `${progress} · ${place}` : progress}
        back
      />
      <View style={{ paddingHorizontal: u(16), paddingTop: u(10) }}>
        <View
          style={{
            height: u(6),
            borderRadius: u(3),
            backgroundColor: colors.line,
            overflow: 'hidden',
          }}
        >
          <View
            style={{
              width: `${total ? (doneCount / total) * 100 : 0}%`,
              height: '100%',
              backgroundColor: colors.brand,
            }}
          />
        </View>
      </View>

      {s.current ? (
        <View
          style={{
            margin: u(16),
            marginBottom: u(4),
            padding: u(14),
            borderRadius: u(20),
            backgroundColor: colors.fill,
            gap: u(10),
          }}
        >
          <View style={{ flexDirection: 'row', alignItems: 'baseline', gap: u(8) }}>
            <Text
              numberOfLines={1}
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(28),
                fontWeight: '700',
                letterSpacing: -0.5,
                color: colors.ink,
                fontVariant: ['tabular-nums'],
              }}
            >
              {s.current.code}
            </Text>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(13),
                fontWeight: '600',
                color: s.picked ? colors.ink : colors.brandInk,
              }}
            >
              {s.picked ? t`Bạn chọn` : t`Tiếp`}
            </Text>
            <View style={{ flex: 1 }} />
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(13), color: colors.inkMuted }}
            >
              {t`con ${nth}`}
            </Text>
          </View>
          {photo ? (
            <>
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(15), color: colors.inkMuted }}
              >
                {`${spec.evidence.find((e) => e.kind === 'cam')?.label ?? t`Ảnh`} · ${t`chụp tại chỗ`}`}
              </Text>
              {shot ? (
                <View
                  style={{
                    height: u(180),
                    borderRadius: u(14),
                    overflow: 'hidden',
                    backgroundColor: colors.fill,
                    justifyContent: 'flex-end',
                  }}
                >
                  <Pressable
                    accessibilityRole="button"
                    accessibilityLabel={t`Xem ảnh ${currentCode}`}
                    onPress={() => setViewing({ kind: 'draft' })}
                    style={{ position: 'absolute', top: 0, right: 0, bottom: 0, left: 0 }}
                  >
                    <Image
                      source={{ uri: shot.uri }}
                      style={{ width: '100%', height: '100%' }}
                      resizeMode="cover"
                    />
                  </Pressable>
                  <View
                    style={{
                      margin: u(10),
                      alignSelf: 'flex-start',
                      paddingVertical: u(3),
                      paddingHorizontal: u(9),
                      borderRadius: u(7),
                      backgroundColor: 'rgba(0,0,0,0.5)',
                    }}
                  >
                    <Text
                      maxFontSizeMultiplier={MAX_SCALE}
                      style={{ fontSize: u(12), color: '#fff', fontVariant: ['tabular-nums'] }}
                    >
                      {`${s.current.code} · ${shot.at}`}
                    </Text>
                  </View>
                  <View
                    style={{
                      position: 'absolute',
                      top: u(8),
                      right: u(8),
                      flexDirection: 'row',
                      gap: u(6),
                    }}
                  >
                    <Pressable
                      accessibilityRole="button"
                      disabled={cowPhoto.isPending}
                      onPress={() => setShooting(true)}
                      style={{
                        height: u(30),
                        paddingHorizontal: u(10),
                        borderRadius: u(8),
                        justifyContent: 'center',
                        backgroundColor: 'rgba(255,255,255,0.92)',
                      }}
                    >
                      <Text
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={{ fontSize: u(13), fontWeight: '600', color: colors.ink }}
                      >
                        {t`Chụp lại`}
                      </Text>
                    </Pressable>
                    <Pressable
                      accessibilityRole="button"
                      accessibilityLabel={t`Gỡ ảnh`}
                      disabled={cowPhoto.isPending}
                      onPress={() => setDraft(null)}
                      style={{
                        width: u(30),
                        height: u(30),
                        borderRadius: u(8),
                        alignItems: 'center',
                        justifyContent: 'center',
                        backgroundColor: 'rgba(255,255,255,0.92)',
                      }}
                    >
                      <X size={u(14)} strokeWidth={2.4} color={colors.danger} />
                    </Pressable>
                  </View>
                </View>
              ) : (
                <Pressable
                  accessibilityRole="button"
                  accessibilityLabel={t`Chụp ${s.current.code}`}
                  disabled={!open || !started || cowPhoto.isPending}
                  onPress={() => setShooting(true)}
                  style={{
                    height: u(180),
                    borderRadius: u(16),
                    borderWidth: 1.5,
                    borderStyle: 'dashed',
                    borderColor: colors.faint,
                    alignItems: 'center',
                    justifyContent: 'center',
                    gap: u(6),
                  }}
                >
                  {cowPhoto.isPending ? (
                    <ActivityIndicator color={colors.brand} />
                  ) : (
                    <Camera size={u(26)} strokeWidth={2} color={colors.ink} />
                  )}
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{ fontSize: u(16), fontWeight: '600', color: colors.ink }}
                  >
                    {cowPhoto.isPending ? t`Đang gửi ảnh` : t`Chụp`}
                  </Text>
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{
                      fontSize: u(15),
                      fontWeight: '600',
                      color: colors.ink,
                      fontVariant: ['tabular-nums'],
                    }}
                  >
                    {s.current.code}
                  </Text>
                </Pressable>
              )}
            </>
          ) : null}
          {!photo && lastWords ? (
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(15), color: colors.inkMuted, fontVariant: ['tabular-nums'] }}
            >
              {lastWords}
            </Text>
          ) : null}
          {!photo && check && check.shots.length > 0 ? (
            <View style={{ gap: u(6) }}>
              <View style={{ flexDirection: 'row', alignItems: 'center' }}>
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{ flex: 1, fontSize: u(13), color: colors.inkMuted }}
                >
                  {t`Bộ ảnh da · ${setDay}`}
                </Text>
                {hasAi ? (
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{
                      fontSize: u(13),
                      fontWeight: '600',
                      color: lsd ? colors.danger : colors.brandInk,
                    }}
                  >
                    {lsd ? t`AI nghi nốt` : t`AI không thấy nốt`}
                  </Text>
                ) : null}
              </View>
              <LastSkinStrip shots={check.shots} code={s.current.code} gap={u(GAP)} />
            </View>
          ) : null}
          {open && started ? (
            <View style={{ flexDirection: 'row', gap: u(GAP) }}>
              {herd || sale ? (
                <Tile
                  icon={TriangleAlert}
                  tint={colors.warning}
                  label={t`Có dấu hiệu`}
                  onPress={readings}
                />
              ) : null}
              <Tile
                icon={herd || sale ? SearchX : SkipForward}
                tint={colors.inkMuted}
                label={herd || sale ? t`Không thấy` : t`Bỏ qua`}
                onPress={() => setSkipping(true)}
              />
            </View>
          ) : null}
        </View>
      ) : (
        <View
          style={{
            margin: u(16),
            marginBottom: u(4),
            padding: u(20),
            borderRadius: u(20),
            backgroundColor: colors.brandSoft,
            alignItems: 'center',
            gap: u(6),
          }}
        >
          <Check size={u(28)} strokeWidth={2.6} color={colors.brandInk} />
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(17), fontWeight: '600', color: colors.brandInk }}
          >
            {total ? t`Xong ${progress}` : t`Việc này chưa có danh sách bò`}
          </Text>
        </View>
      )}

      <View style={{ flex: 1, paddingHorizontal: u(16), paddingTop: u(10) }}>
        <Segmented
          label={t`Danh sách bò`}
          value={tab}
          onChange={setTab}
          options={[
            { key: 'left', label: t`Còn`, count: s.left.length },
            {
              key: 'done',
              label: sale ? t`Lên xe` : photo ? t`Đã chụp` : herd ? t`Xong` : t`Đã làm`,
              count: sale ? split.boarded.length : s.done.length,
            },
            {
              key: 'skipped',
              label: sale ? t`Giữ lại` : herd ? t`Không thấy` : t`Bỏ qua`,
              count: sale ? split.held.length : s.skipped.length,
            },
          ]}
        />
        <FlatList
          data={shownList}
          keyExtractor={(x) => x.cattleId}
          contentContainerStyle={{ paddingBottom: u(16) }}
          showsVerticalScrollIndicator={false}
          renderItem={({ item }) => (
            <Row
              item={item}
              herd={herd}
              sale={sale}
              photo={photo}
              next={item.cattleId === s.next?.cattleId}
              sending={pending.has(item.cattleId)}
              onPick={
                !item.doneAt && open && started
                  ? () => setPick(item.cattleId)
                  : photo && item.ok && item.doneAt && !pending.has(item.cattleId)
                    ? () => setViewing({ kind: 'cow', cattleId: item.cattleId, code: item.code })
                    : undefined
              }
            />
          )}
        />
      </View>

      {open && !started ? (
        <FooterBar
          safeBottom={false}
          label={t`Bắt đầu`}
          icon={Play}
          onPress={() => void start(task)}
          note={error}
        />
      ) : open && s.current && photo ? (
        <FooterBar
          safeBottom={false}
          label={shot ? t`Lưu →` : t`Chụp`}
          icon={shot ? undefined : Camera}
          onPress={() => (shot ? saveShot() : setShooting(true))}
          note={error}
          leading={scan}
        />
      ) : open && s.current ? (
        <FooterBar
          safeBottom={false}
          label={herd ? t`Ổn` : sale ? t`Lên xe` : t`Làm`}
          icon={herd ? Check : sale ? Truck : ArrowRight}
          onPress={() => (herd ? void fine() : readings())}
          loading={record.isPending}
          note={error}
          leading={scan}
        />
      ) : (
        <FooterBar
          safeBottom={false}
          label={open && anySending ? t`Đang gửi ảnh…` : open ? t`Nộp` : t`Xem việc`}
          icon={open && anySending ? undefined : Check}
          onPress={() =>
            open ? void finish() : router.replace({ pathname: '/task/[id]', params: { id } })
          }
          loading={busy}
          disabled={open && (total === 0 || anySending)}
          note={error}
        />
      )}

      <SkipSheet
        key={s.current?.cattleId ?? 'none'}
        open={skipping}
        title={herd ? t`Không thấy` : sale ? t`Không lên xe` : t`Bỏ qua`}
        hint={sale ? t`Ví dụ: khách chê gầy, để lại nuôi thêm` : undefined}
        code={s.current?.code ?? ''}
        reasons={reasons}
        saving={record.isPending}
        error={skipping ? error : null}
        onSave={(skipped, note) => void skip(skipped, note)}
        onClose={() => setSkipping(false)}
      />
      <PhotoSheet
        uri={
          viewing?.kind === 'draft'
            ? (shot?.uri ?? null)
            : viewing?.kind === 'cow'
              ? (viewedImage.uri ?? null)
              : null
        }
        title={viewing?.kind === 'cow' ? viewing.code : (s.current?.code ?? '')}
        onClose={() => setViewing(null)}
        onDelete={
          !open || !started
            ? undefined
            : viewing?.kind === 'draft'
              ? () => setDraft(null)
              : viewed
                ? async () => {
                    await unbindCow.mutateAsync(viewed.attachmentId);
                  }
                : undefined
        }
        onRetake={
          !open || !started
            ? undefined
            : viewing?.kind === 'draft'
              ? () => {
                  setDraft(null);
                  setTimeout(() => setShooting(true), 350);
                }
              : viewing?.kind === 'cow' && viewed
                ? async () => {
                    const cow = viewing.cattleId;
                    await unbindCow.mutateAsync(viewed.attachmentId);
                    setPick(cow);
                    setTimeout(() => setShooting(true), 350);
                  }
                : undefined
        }
      />
      <EvidenceCamera
        open={shooting}
        title={s.current ? t`Chụp ${s.current.code}` : t`Chụp ảnh`}
        place={place ?? t`Tại trại`}
        onShot={(taken) => (photo ? keepShot(taken) : undefined)}
        onClose={() => setShooting(false)}
      />
      <TagScanner
        open={scanning}
        codes={list.map((x) => x.code)}
        onFound={found}
        onClose={() => setScanning(false)}
      />
    </View>
  );
}

/** One of the card's two choices besides the footer's: a white square with its icon over its word. */
function Tile({
  icon: Icon,
  tint,
  label,
  onPress,
}: {
  icon: LucideIcon;
  tint: string;
  label: string;
  onPress: () => void;
}) {
  const { u } = useDesign();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      onPress={onPress}
      style={({ pressed }) => ({
        flex: 1,
        height: u(64),
        borderRadius: u(14),
        backgroundColor: pressed ? colors.line : colors.surface,
        alignItems: 'center',
        justifyContent: 'center',
        gap: u(4),
      })}
    >
      <Icon size={u(22)} strokeWidth={2} color={tint} />
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ fontSize: u(15), fontWeight: '600', color: colors.ink }}
      >
        {label}
      </Text>
    </Pressable>
  );
}

/** A cow of the list: left ones open on the card when tapped; done ones say what became of them. */
function Row({
  item,
  herd,
  sale,
  photo,
  next,
  sending,
  onPick,
}: {
  item: TaskTarget;
  /** Its photo is still being sent. */
  sending?: boolean;
  herd: boolean;
  /** Cân & giao bò: a cow done is on the truck or held back. */
  sale?: boolean;
  /** Tắm, Cắt móng: a cow done is a cow photographed. */
  photo: boolean;
  next: boolean;
  onPick?: () => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const outcome = outcomeOf(item);
  const numbers = measured(item.lastTemperature, item.lastWeightKg);
  const boardedAt = item.boardedAt ? clock(item.boardedAt) : '';
  const sub =
    outcome === 'boarded'
      ? boardedAt
      : outcome === 'skipped'
        ? (item.note ?? '')
        : outcome === 'sent'
          ? sale
            ? t`Có dấu hiệu · chờ duyệt`
            : t`Cập nhật thông số đã gửi`
          : numbers && !photo
            ? t`Lần trước ${numbers}`
            : '';
  const word = sending
    ? { text: t`Đang gửi`, color: colors.inkMuted }
    : outcome === 'boarded'
      ? { text: t`Lên xe`, color: colors.brandInk }
      : outcome === 'ok'
        ? { text: photo ? t`Đã chụp` : t`Ổn`, color: colors.brandInk }
        : outcome === 'sent'
          ? sale
            ? { text: t`Giữ lại`, color: colors.warning }
            : { text: t`Chờ duyệt`, color: colors.waiting }
          : outcome === 'skipped'
            ? {
                text:
                  herd || (sale && item.skipped === 'NOT_FOUND')
                    ? t`Không thấy`
                    : sale
                      ? t`Giữ lại`
                      : t`Bỏ qua`,
                color: colors.warning,
              }
            : null;
  const body = (
    <View
      style={{
        flexDirection: 'row',
        alignItems: 'center',
        gap: u(12),
        minHeight: u(52),
        borderBottomWidth: 1,
        borderBottomColor: colors.line,
      }}
    >
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        numberOfLines={1}
        style={{
          width: u(96),
          fontSize: u(17),
          fontWeight: '600',
          color: colors.ink,
          fontVariant: ['tabular-nums'],
        }}
      >
        {item.code}
      </Text>
      <Text
        numberOfLines={1}
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ flex: 1, fontSize: u(13), color: colors.inkMuted, fontVariant: ['tabular-nums'] }}
      >
        {sub}
      </Text>
      {word ? (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ fontSize: u(15), fontWeight: '600', color: word.color }}
        >
          {word.text}
        </Text>
      ) : next ? (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ fontSize: u(13), fontWeight: '600', color: colors.ink }}
        >
          {t`Tiếp`}
        </Text>
      ) : null}
      {onPick ? <ChevronRight size={u(16)} strokeWidth={2.2} color={colors.faint} /> : null}
    </View>
  );
  if (!onPick) return body;
  const code = item.code;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={item.doneAt ? t`Xem ảnh ${code}` : t`Xem ${code} trước`}
      onPress={onPick}
      style={({ pressed }) => ({ opacity: pressed ? 0.6 : 1 })}
    >
      {body}
    </Pressable>
  );
}
