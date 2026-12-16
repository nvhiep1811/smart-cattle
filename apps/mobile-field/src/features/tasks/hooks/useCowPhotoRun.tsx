import { useLingui } from '@lingui/react/macro';
import { Ban, ScanBarcode } from 'lucide-react-native';
import { useMemo, useState, type ReactNode } from 'react';
import { FlatList, Pressable, Text, View } from 'react-native';
import { ApiError } from '@/api/errors';
import type { TaskTarget } from '@/api/acceptance.api';
import { FooterBar, PhotoPile, Segmented, ValueRow, type ValueTone } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { CowCardHead } from '../components/CowCardHead';
import { EvidenceCamera } from '../components/EvidenceCamera';
import { PhotoSheet } from '../components/PhotoSheet';
import { ServerPhoto } from '../components/ServerPhoto';
import { SkipSheet, type SkipReason } from '../components/SkipSheet';
import { StackedPhotos } from '../components/StackedPhotos';
import { TagScanner } from '../components/TagScanner';
import { byTag, checkState, type CheckTab } from '../utils/checkRun';
import type { StepFile } from './useStepFiles';
import {
  useCowPhoto,
  useCowPhotoLists,
  useRecordTarget,
  useTargets,
  useUnbindCowPhoto,
} from './useTargets';

type Shot = { uri: string; width: number; height: number; at: string };

/**
 * Work each cow is photographed for (Tắm, Cắt móng, Tiêm phòng's cows), one kind for all (design: App hiện trường · Nộp
 * việc — "Tiêm phòng · từng con một"): the cow being done is ONE card (its tag, "con n/N", its photos as one pile), the
 * herd in one list under it, scan, "không làm được" and Lưu pinned in the footer. Lưu goes on in the background and
 * the next cow comes up at once (refused, the cow comes back on the card). A cow done is opened again from the list or
 * by its tag: its photos seen large, taken off or taken again, one more taken while under `max`; its last photo off,
 * it is to do again. Gives the screen its body, its footer while a cow is on the card (none: the screen's own Nộp),
 * and its sheets.
 */
export function useCowPhotoRun({
  id,
  canEdit,
  max,
  place,
  reasons,
  skipTitle,
  safeBottom,
}: {
  id: string;
  /** The work is under way and the worker's to do (not handed in, not done). */
  canEdit: boolean;
  /** Photos of one cow at most. */
  max: number;
  place: string | null;
  reasons: SkipReason[];
  /** The footer square's and its sheet's words ("Không tiêm được", "Bỏ qua"). */
  skipTitle: string;
  safeBottom?: boolean;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const targets = useTargets(id);
  const record = useRecordTarget(id);
  const cowPhoto = useCowPhoto(id);
  const unbindCow = useUnbindCowPhoto(id);
  const cowPhotos = useCowPhotoLists(id, true);
  const [tab, setTab] = useState<CheckTab>('left');
  const [pick, setPick] = useState<string | null>(null);
  // A cow done already, opened again from the list or by its tag.
  const [look, setLook] = useState<string | null>(null);
  // Photos taken of a cow, waiting on the card for Lưu; then sending in the background.
  const [shots, setShots] = useState<Record<string, Shot[]>>({});
  const [sending, setSending] = useState<Record<string, Shot[]>>({});
  const [shooting, setShooting] = useState(false);
  // A photo seen large: one on this phone (not saved yet), or one on the server.
  const [viewing, setViewing] = useState<string | null>(null);
  const [held, setHeld] = useState<{ file: StepFile; cattleId: string } | null>(null);
  const [skipping, setSkipping] = useState(false);
  const [scanning, setScanning] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const list = useMemo(() => targets.data ?? [], [targets.data]);
  // A cow sending counts as done meanwhile (once the server has it, its sending is over).
  const pending = useMemo(
    () => new Set(list.filter((c) => sending[c.cattleId] && !c.doneAt).map((c) => c.cattleId)),
    [list, sending],
  );
  const shown = useMemo(
    () => list.map((c) => (pending.has(c.cattleId) ? { ...c, ok: true, doneAt: 'sending' } : c)),
    [list, pending],
  );
  const s = useMemo(() => checkState(shown, pick), [shown, pick]);
  const current = canEdit ? s.current : null;
  const looked = look
    ? (shown.find(
        (c) => c.cattleId === look && c.doneAt && !c.skipped && !pending.has(c.cattleId),
      ) ?? null)
    : null;
  // The card: a cow opened again, else the cow being done.
  const card = looked ?? current;
  const cowCode = card?.code ?? '';
  const mine = card ? (shots[card.cattleId] ?? []) : [];
  const cardFiles = card ? (cowPhotos.data?.get(card.code) ?? []) : [];
  const nth = card ? list.findIndex((c) => c.cattleId === card.cattleId) + 1 : 0;
  const shownList = looked
    ? shown
    : current
      ? tab === 'left'
        ? s.rest
        : tab === 'done'
          ? s.done.filter((c) => !c.skipped)
          : s.skipped
      : shown;

  const fail = (e: unknown) =>
    setError(
      e instanceof ApiError && e.status === 409
        ? t`Con này đã ghi, hoặc việc chưa bắt đầu. Kéo lại danh sách.`
        : t`Chưa lưu được. Kiểm tra mạng rồi thử lại.`,
    );
  const without = <T,>(m: Record<string, T>, key: string) => {
    const next = { ...m };
    delete next[key];
    return next;
  };

  // Lưu: the cow's new photos go on in the background and the next cow comes up at once (a cow opened again closes).
  const save = () => {
    if (!card || mine.length === 0) return;
    const cow = card.cattleId;
    const photos = mine;
    setError(null);
    setShots((m) => without(m, cow));
    setSending((m) => ({ ...m, [cow]: photos }));
    if (looked) setLook(null);
    else setPick(null);
    cowPhoto
      .mutateAsync({
        cattleId: cow,
        photos: photos.map(({ uri, width, height }) => ({ uri, width, height })),
      })
      .then((res) => (res ? targets.refetch() : undefined))
      .then(() => setSending((m) => without(m, cow)))
      .catch((e: unknown) => {
        setSending((m) => without(m, cow));
        setShots((m) => ({ ...m, [cow]: [...photos, ...(m[cow] ?? [])] }));
        if (looked) setLook(cow);
        else setPick(cow);
        fail(e);
      });
  };
  const skip = async (skipped: SkipReason['key'], note: string) => {
    if (!current) return;
    setError(null);
    try {
      await record.mutateAsync({ cattleId: current.cattleId, body: { skipped, note } });
      setSkipping(false);
      setPick(null);
    } catch (e) {
      fail(e);
    }
  };
  const found = (code: string) => {
    setScanning(false);
    const hit = byTag(shown, code);
    if (!hit) setError(t`Thẻ ${code} không có trong việc này.`);
    else if (hit.left) {
      setError(null);
      setLook(null);
      setPick(hit.cow.cattleId);
    } else if (!hit.cow.skipped && !pending.has(hit.cow.cattleId)) {
      setError(null);
      setLook(hit.cow.cattleId);
    } else setError(t`${code} đã ghi rồi.`);
  };
  // A cow's photo on the server taken off; its last one off, the cow is to do again and on the card.
  const drop = async (h: { file: StepFile; cattleId: string }) => {
    const code = list.find((c) => c.cattleId === h.cattleId)?.code;
    const last = (code ? (cowPhotos.data?.get(code)?.length ?? 0) : 0) <= 1;
    await unbindCow.mutateAsync(h.file.id);
    if (last) {
      await targets.refetch();
      setLook(null);
      setPick(h.cattleId);
    }
  };
  const forget = (cow: string, uri: string) =>
    setShots((m) => ({ ...m, [cow]: (m[cow] ?? []).filter((p) => p.uri !== uri) }));

  const square = (label: string, icon: ReactNode, onPress: () => void) => (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      onPress={onPress}
      style={{
        width: Math.max(52, u(52)),
        height: Math.max(52, u(52)),
        borderRadius: u(14),
        backgroundColor: colors.fill,
        alignItems: 'center',
        justifyContent: 'center',
      }}
    >
      {icon}
    </Pressable>
  );

  const body = (
    <View style={{ flex: 1, minHeight: 0, paddingHorizontal: u(16), gap: u(10) }}>
      {card ? (
        // The cow being done (or opened again): everything about it in this one card.
        <View
          style={{
            flexShrink: 0,
            borderRadius: u(20),
            backgroundColor: colors.fill,
            padding: u(12),
            gap: u(10),
          }}
        >
          <CowCardHead code={card.code} nth={nth} total={s.total} />
          <StackedPhotos
            key={card.cattleId}
            photos={mine.map((p) => ({ uri: p.uri }))}
            server={cardFiles}
            merge
            readOnly={!canEdit}
            max={max}
            stamp={mine.length ? `${card.code} · ${mine.at(-1)!.at}` : undefined}
            empty={t`Chụp ${cowCode}`}
            height={200}
            onOpen={({ photo, file }) => {
              if (photo) setViewing(photo.uri);
              else if (file) setHeld({ file, cattleId: card.cattleId });
            }}
            onShoot={() => setShooting(true)}
          />
        </View>
      ) : null}
      {current && !looked ? (
        <Segmented
          label={t`Danh sách bò`}
          value={tab}
          onChange={setTab}
          options={[
            { key: 'left', label: t`Còn`, count: s.left.length },
            { key: 'done', label: t`Xong`, count: s.done.length - s.skipped.length },
            { key: 'skipped', label: t`Bỏ qua`, count: s.skipped.length },
          ]}
        />
      ) : null}
      {s.total === 0 ? (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ margin: u(16), fontSize: u(15), color: colors.inkMuted, textAlign: 'center' }}
        >
          {t`Việc này chưa có danh sách bò`}
        </Text>
      ) : (
        <FlatList
          data={shownList}
          keyExtractor={(c) => c.cattleId}
          style={{ flexGrow: 0, borderRadius: u(16), backgroundColor: colors.fill }}
          showsVerticalScrollIndicator={false}
          ItemSeparatorComponent={() => (
            <View style={{ height: 1, backgroundColor: colors.line }} />
          )}
          renderItem={({ item }) => (
            <CowRow
              item={item}
              sending={pending.has(item.cattleId)}
              photos={sending[item.cattleId]?.length ?? cowPhotos.data?.get(item.code)?.length ?? 0}
              coverPath={cowPhotos.data?.get(item.code)?.at(-1)?.downloadPath}
              onOpen={
                !item.doneAt && canEdit
                  ? () => {
                      setLook(null);
                      setPick(item.cattleId);
                    }
                  : item.doneAt && !item.skipped && !pending.has(item.cattleId)
                    ? () => setLook(item.cattleId)
                    : undefined
              }
            />
          )}
        />
      )}
    </View>
  );

  const footer = looked ? (
    <FooterBar
      safeBottom={safeBottom}
      label={mine.length ? t`Lưu` : t`Xong`}
      onPress={() => (mine.length ? save() : setLook(null))}
      note={error}
    />
  ) : current ? (
    <FooterBar
      safeBottom={safeBottom}
      label={t`Lưu`}
      onPress={save}
      disabled={mine.length === 0}
      note={error}
      leading={
        <>
          {square(
            t`Quét thẻ tai`,
            <ScanBarcode size={u(22)} strokeWidth={2} color={colors.ink} />,
            () => setScanning(true),
          )}
          {square(skipTitle, <Ban size={u(22)} strokeWidth={2} color={colors.ink} />, () =>
            setSkipping(true),
          )}
        </>
      }
    />
  ) : null;

  const overlays = (
    <>
      <EvidenceCamera
        open={shooting}
        title={t`Chụp ${cowCode}`}
        place={place ?? t`Tại trại`}
        onShot={(shot) => {
          if (!card) return;
          setShots((m) => ({
            ...m,
            [card.cattleId]: [
              ...(m[card.cattleId] ?? []),
              { ...shot, at: new Date().toTimeString().slice(0, 5) },
            ],
          }));
        }}
        onClose={() => setShooting(false)}
      />
      <PhotoSheet
        uri={viewing}
        title={card?.code ?? ''}
        onClose={() => setViewing(null)}
        onDelete={canEdit && card && viewing ? () => forget(card.cattleId, viewing) : undefined}
        onRetake={
          canEdit && card && viewing
            ? () => {
                forget(card.cattleId, viewing);
                setTimeout(() => setShooting(true), 350);
              }
            : undefined
        }
      />
      <PhotoSheet
        uri={null}
        path={held?.file.downloadPath ?? null}
        title={list.find((c) => c.cattleId === held?.cattleId)?.code ?? ''}
        onClose={() => setHeld(null)}
        onDelete={canEdit && held ? () => drop(held) : undefined}
        onRetake={
          canEdit && held
            ? async () => {
                await drop(held);
                setTimeout(() => setShooting(true), 350);
              }
            : undefined
        }
      />
      <SkipSheet
        key={current?.cattleId ?? 'none'}
        open={skipping}
        title={skipTitle}
        code={current?.code ?? ''}
        reasons={reasons}
        saving={record.isPending}
        error={skipping ? error : null}
        hint={t`Nhập lý do cho chủ trại`}
        onSave={(skipped, note) => void skip(skipped, note)}
        onClose={() => setSkipping(false)}
      />
      <TagScanner
        open={scanning}
        codes={list.map((c) => c.code)}
        onFound={found}
        onClose={() => setScanning(false)}
      />
    </>
  );

  return {
    body,
    footer,
    overlays,
    error,
    /** Some cow's photos still going up: Nộp waits. */
    anySending: pending.size > 0,
    total: s.total,
    left: s.left.length,
    isLoading: targets.isLoading,
  };
}

/**
 * A cow of the list: its tag, then its photos as a pile once done (tapped, the cow opens again on the card), "Đang
 * gửi" while its photos go up, why when skipped, or nothing yet.
 */
function CowRow({
  item,
  photos,
  coverPath,
  sending,
  onOpen,
}: {
  item: TaskTarget;
  photos: number;
  coverPath?: string;
  sending: boolean;
  onOpen?: () => void;
}) {
  const { t } = useLingui();
  const tone: ValueTone = item.skipped ? 'warning' : 'muted';
  const why =
    item.skipped === 'SICK'
      ? t`Đang ốm`
      : item.skipped === 'NOT_FOUND'
        ? t`Không thấy con`
        : item.note || t`Bỏ qua`;
  return (
    <ValueRow
      label={item.code}
      strong
      value={item.skipped ? why : sending ? t`Đang gửi` : item.doneAt ? undefined : '—'}
      tone={tone}
      onPress={onOpen}
      photos={
        !item.skipped && item.doneAt && !sending ? (
          <PhotoPile
            uris={[]}
            cover={coverPath ? <ServerPhoto path={coverPath} /> : undefined}
            count={Math.max(photos, 1)}
          />
        ) : undefined
      }
    />
  );
}
