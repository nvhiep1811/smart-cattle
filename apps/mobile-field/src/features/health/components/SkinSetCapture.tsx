import { useLingui } from '@lingui/react/macro';
import * as Crypto from 'expo-crypto';
import { libraryAllowed } from '../utils/livePhotos';
import * as ImagePicker from 'expo-image-picker';
import { Camera, Image as ImageIcon, MapPin, RotateCw, Trash2 } from 'lucide-react-native';
import { useState } from 'react';
import { Alert, Keyboard, Platform } from 'react-native';
import { AiQuotaNotice } from '@/components/AiQuotaNotice';
import { isQuotaError } from '@/utils/aiQuota';
import { ApiError } from '@/api/errors';
import type { Photo } from '@/api/scan.api';
import { preparePhoto } from '@/features/scan';
import { compressPhoto } from '@/utils/compressPhoto';
import { EVIDENCE_PHOTO_PRESET, needsEvidenceCompression } from '@/utils/photoCompression';
import { unreadable } from './SkinPile';
import { PinSheet, type SidePicture } from './PinSheet';
import { SkinSetCamera } from './SkinSetCamera';
import { SkinSetGroup } from './SkinSetGroup';
import { ShotView, type ShotAction } from './ShotView';
import {
  SIDE_LABEL,
  addCloseUp,
  suspected,
  dropCloseUp,
  photographed,
  pinCloseUp,
  putSide,
  sideShot,
  unpinSide,
  updateCloseUp,
  updateSide,
  type CloseShot,
  type Pin,
  type Side,
  type SideShot,
  type SkinSetDraft,
} from '../utils/skinSet';

/** Photos of a cow are taken live; the library only stands in on the web test build (no camera there). */
const LIBRARY = libraryAllowed(Platform.OS, process.env.EXPO_PUBLIC_TEST_PHOTOS);

/** react-native-web's Alert.alert shows nothing, so the web build says it with the browser. */
const tell = (title: string, message: string) =>
  Platform.OS === 'web' ? window.alert(`${title}\n${message}`) : Alert.alert(title, message);

/** How a form keeps its set on the server: its sides, its close-ups (read by the AI), and taking them off. */
export type SkinSetPort = {
  side: (side: Side, photo: Photo, key: string) => Promise<{ id: string }>;
  /** Before a side is taken again (the server holds one photo a side); none when the one before may stay until sent. */
  dropSide?: (shot: SideShot) => Promise<void>;
  closeUp: (
    photo: Photo,
    key: string,
  ) => Promise<{
    id: string;
    label: 'LSD' | 'HEALTHY' | null;
    confidence: number | null;
    expiresAt?: string | null;
  }>;
  /** Where on the cow a close-up the AI suspects was taken (intake keeps it on the server; readings send it with them). */
  place: (shot: CloseShot, side: Side, pin: Pin) => Promise<void>;
  dropCloseUp: (shot: CloseShot) => Promise<void>;
};

/** What a photo is taken for: a side, or a close-up (in place of one taken before, when taken again). */
type Target = { kind: 'side'; side: Side } | { kind: 'close'; replace?: CloseShot };
type Asked = Target | null;
/** The photo looked at whole. */
type Viewing = { kind: 'side'; side: Side } | { kind: 'close'; key: string } | null;

/** iOS shows one modal at a time: the next opens once the one closing is gone. */
const AFTER_CLOSE_MS = 400;

/**
 * BỘ ẢNH DA with what it takes: a tap on an empty side opens the camera for that side; a tap on an empty close-up opens
 * the camera close (the AI photo), which goes up at once. A tap on a photo taken shows it whole (ShotView), to take it
 * again or pick another, and for a close-up to place it again or take it off; once the set can no longer change it is
 * only looked at. When the AI suspects LSD, where on the cow it was taken is asked
 * (PinSheet: one of the four side photos, a spot on it); one it reads healthy is a sign of health and is not placed.
 * Photos are shrunk to 1600 px; the form reads the set (skinSet.ts) to send it.
 */
export function SkinSetCapture({
  set,
  onChange,
  port,
  pictureOf,
  uriOf,
  disabled = false,
  allowRetakePinnedSide = false,
}: {
  set: SkinSetDraft;
  onChange: (change: (d: SkinSetDraft) => SkinSetDraft) => void;
  port: SkinSetPort;
  /** The photo of a side, shown whole for pinning. */
  pictureOf: (shot: SideShot) => SidePicture | null;
  uriOf: (shot: SideShot | CloseShot) => string | null;
  disabled?: boolean;
  /** True when pins are client-side until submit (ReadingsScreen): retaking a side unpins close-ups instead of blocking. */
  allowRetakePinnedSide?: boolean;
}) {
  const { t: tr } = useLingui();
  const [limitedKey, setLimitedKey] = useState<string | null>(null);
  const limited = set.closeUps.find((shot) => shot.key === limitedKey && shot.state === 'error');

  const failClose = (key: string, error: unknown) => {
    if (isQuotaError(error)) {
      setLimitedKey(key);
      onChange((d) =>
        updateCloseUp(d, key, {
          state: 'error',
          out: null,
          id: null,
          label: null,
          confidence: null,
        }),
      );
      return;
    }
    setLimitedKey((previous) => (previous === key ? null : previous));
    const out = error instanceof ApiError ? unreadable(error.status, error.code) : null;
    onChange((d) => updateCloseUp(d, key, { state: out ? 'done' : 'error', out }));
  };
  const [asked, setAsked] = useState<Asked>(null);
  const [viewing, setViewing] = useState<Viewing>(null);
  // Placing a close-up the AI suspects: just read, or placed again.
  const [pinning, setPinning] = useState<{
    key: string;
    start: { side: Side; pin: Pin } | null;
    photo: Photo;
  } | null>(null);

  /** A photo the phone cannot read (a broken or unsupported file) is said so, rather than nothing happening. */
  const readableClose = async (raw: Photo) => {
    try {
      return await preparePhoto(raw);
    } catch {
      tell(tr`Không đọc được ảnh này`, tr`Chọn ảnh JPG hoặc PNG khác, hoặc chụp lại.`);
      return null;
    }
  };

  /** Side photos are for human inspection and pinning (never sent to AI Vision), so 1280px @ 0.78 uploads ~3x faster. */
  const readableSide = async (raw: Photo) => {
    try {
      return needsEvidenceCompression(raw, EVIDENCE_PHOTO_PRESET.maxEdge)
        ? await compressPhoto(raw, EVIDENCE_PHOTO_PRESET)
        : raw;
    } catch {
      tell(tr`Không đọc được ảnh này`, tr`Chọn ảnh JPG hoặc PNG khác, hoặc chụp lại.`);
      return null;
    }
  };

  const sendSide = async (side: Side, raw: Photo) => {
    const before = sideShot(set, side);
    // Show thumbnail + spinner immediately so the tile never looks blank while resizing.
    onChange((d) => {
      const next = putSide(d, { side, photo: raw, state: 'wait', id: null });
      return allowRetakePinnedSide ? unpinSide(next, side) : next;
    });
    const photo = await readableSide(raw);
    if (!photo) {
      onChange((d) =>
        before ? putSide(d, before) : { ...d, sides: d.sides.filter((s) => s.side !== side) },
      );
      return;
    }
    if (photo.uri !== raw.uri) {
      onChange((d) => updateSide(d, side, { photo }));
    }
    try {
      if (before?.id && port.dropSide) {
        await port.dropSide(before).catch((e) => {
          if (e instanceof ApiError && e.status === 404) return undefined;
          throw e;
        });
      }
      const kept = await port.side(side, photo, Crypto.randomUUID());
      onChange((d) => updateSide(d, side, { state: 'done', id: kept.id }));
    } catch {
      onChange((d) => updateSide(d, side, { state: 'error' }));
    }
  };

  const retrySide = async (shot: SideShot) => {
    onChange((d) => updateSide(d, shot.side, { state: 'wait', id: null }));
    try {
      const photo = await readableSide(shot.photo);
      if (!photo) {
        onChange((d) => updateSide(d, shot.side, { state: 'error' }));
        return;
      }
      const kept = await port.side(shot.side, photo, Crypto.randomUUID());
      onChange((d) => updateSide(d, shot.side, { photo, state: 'done', id: kept.id }));
    } catch {
      onChange((d) => updateSide(d, shot.side, { state: 'error' }));
    }
  };

  const sendClose = async (raw: Photo, replace?: CloseShot) => {
    // Taken again: the one before goes first (a cow has two close-ups), or nothing changes.
    if (replace) {
      try {
        await port.dropCloseUp(replace).catch((e) => {
          if (e instanceof ApiError && e.status === 404) return undefined;
          throw e;
        });
      } catch {
        Alert.alert(tr`Chưa bỏ được ảnh cũ`, tr`Kiểm tra mạng rồi chụp lại.`);
        return;
      }
      onChange((d) => dropCloseUp(d, replace.key));
    }
    const key = Crypto.randomUUID();
    onChange((d) =>
      addCloseUp(d, { key, side: null, pin: null, photo: raw, state: 'wait', id: null }),
    );
    const photo = await readableClose(raw);
    if (!photo) {
      onChange((d) => dropCloseUp(d, key));
      return;
    }
    if (photo.uri !== raw.uri) {
      onChange((d) => updateCloseUp(d, key, { photo }));
    }
    try {
      const read = await port.closeUp(photo, key);
      onChange((d) =>
        updateCloseUp(d, key, {
          state: 'done',
          id: read.id,
          expiresAt: read.expiresAt ?? null,
          label: read.label,
          confidence: read.confidence,
          out: null,
        }),
      );
      // The AI suspects it: where on the cow is asked at once.
      if (read.label === 'LSD') setPinning({ key, start: null, photo });
    } catch (e) {
      failClose(key, e);
    }
  };

  const retryClose = async (shot: CloseShot) => {
    onChange((d) =>
      updateCloseUp(d, shot.key, { state: 'wait', id: null, expiresAt: null, out: null }),
    );
    const photo = await readableClose(shot.photo);
    if (!photo) {
      onChange((d) => updateCloseUp(d, shot.key, { state: 'error' }));
      return;
    }
    try {
      const read = await port.closeUp(photo, shot.key);
      const keepPin = read.label === 'LSD' && shot.side != null && shot.pin != null;
      onChange((d) =>
        updateCloseUp(d, shot.key, {
          photo,
          state: 'done',
          id: read.id,
          expiresAt: read.expiresAt ?? null,
          label: read.label,
          confidence: read.confidence,
          out: null,
          side: keepPin ? shot.side : null,
          pin: keepPin ? shot.pin : null,
        }),
      );
      if (read.label === 'LSD' && !keepPin) {
        setPinning({ key: shot.key, start: null, photo });
      }
    } catch (e) {
      failClose(shot.key, e);
    }
  };

  const take = (target: Target, photo: Photo) => {
    if (target.kind === 'side') void sendSide(target.side, photo);
    else void sendClose(photo, target.replace);
  };

  const shot = (photo: Photo) => {
    const now = asked;
    setAsked(null);
    if (now) take(now, photo);
  };

  /** The library, over the camera when it is open (cancelled, the camera is still there). */
  const library = async (target: Target) => {
    let res: ImagePicker.ImagePickerResult;
    try {
      res = await ImagePicker.launchImageLibraryAsync({ mediaTypes: ['images'], quality: 1 });
    } catch {
      tell(tr`Không đọc được ảnh này`, tr`Chọn ảnh JPG hoặc PNG khác, hoặc chụp lại.`);
      return;
    }
    const a = res.canceled ? null : res.assets[0];
    if (!a) return;
    setAsked(null);
    take(target, { uri: a.uri, width: a.width, height: a.height });
  };

  /** A side carrying a close-up keeps its photo when the server pins close-ups immediately (intake). */
  const sideHeld = (side: Side) => {
    if (allowRetakePinnedSide) return false;
    if (!set.closeUps.some((c) => c.side === side)) return false;
    Alert.alert(
      tr`Mặt ${SIDE_LABEL[side].toLowerCase()} đang có ảnh cận`,
      tr`Bỏ ảnh cận trên mặt này trước rồi chụp lại.`,
    );
    return true;
  };

  /** Leaves the photo looked at, then does what was asked (a camera, the library, the pin sheet). */
  const thenClose = (next: () => void) => {
    setViewing(null);
    setTimeout(next, AFTER_CLOSE_MS);
  };

  const openCamera = (target: Target) => {
    // The camera owns a different native window; release the form field before opening it.
    Keyboard.dismiss();
    setAsked(target);
  };

  const onSide = (side: Side) => {
    if (sideShot(set, side)) setViewing({ kind: 'side', side });
    else openCamera({ kind: 'side', side });
  };

  const place = (c: CloseShot) =>
    setPinning({
      key: c.key,
      start: c.side && c.pin ? { side: c.side, pin: c.pin } : null,
      photo: c.photo,
    });

  const onCloseUp = (c: CloseShot) => {
    // A suspect not placed yet (and already uploaded): where it is, first.
    if (!disabled && c.state === 'done' && suspected(c) && !c.pin) return place(c);
    setViewing({ kind: 'close', key: c.key });
  };

  const remove = (c: CloseShot) =>
    void port
      .dropCloseUp(c)
      .catch(() => undefined)
      .then(() => onChange((d) => dropCloseUp(d, c.key)));

  // The photo looked at, and what may be done with it while the set can still change.
  const seenSide = viewing?.kind === 'side' ? sideShot(set, viewing.side) : null;
  const seenClose =
    viewing?.kind === 'close' ? (set.closeUps.find((c) => c.key === viewing.key) ?? null) : null;
  const again = (target: Target): ShotAction[] => [
    { label: tr`Chụp lại`, icon: Camera, onPress: () => thenClose(() => openCamera(target)) },
    ...(LIBRARY
      ? [
          {
            label: tr`Chọn ảnh khác`,
            icon: ImageIcon,
            onPress: () => thenClose(() => void library(target)),
          },
        ]
      : []),
  ];
  const actions: ShotAction[] = disabled
    ? []
    : seenSide
      ? [
          ...(seenSide.state === 'error'
            ? [
                {
                  label: tr`Gửi lại`,
                  icon: RotateCw,
                  onPress: () => thenClose(() => void retrySide(seenSide)),
                },
              ]
            : []),
          ...again({ kind: 'side', side: seenSide.side }).map((a) => ({
            ...a,
            onPress: () => {
              if (!sideHeld(seenSide.side)) a.onPress();
            },
          })),
        ]
      : seenClose
        ? [
            ...(seenClose.state === 'error'
              ? [
                  {
                    label: tr`Quét lại`,
                    icon: RotateCw,
                    onPress: () => thenClose(() => void retryClose(seenClose)),
                  },
                ]
              : []),
            ...again({ kind: 'close', replace: seenClose }),
            ...(seenClose.state === 'done' && suspected(seenClose)
              ? [
                  {
                    label: tr`Đổi vị trí`,
                    icon: MapPin,
                    onPress: () => thenClose(() => place(seenClose)),
                  },
                ]
              : []),
            {
              label: tr`Bỏ ảnh`,
              icon: Trash2,
              danger: true,
              onPress: () => thenClose(() => remove(seenClose)),
            },
          ]
        : [];
  const closeIndex = seenClose ? set.closeUps.findIndex((c) => c.key === seenClose.key) + 1 : 0;

  const sides = photographed(set);
  return (
    <>
      <ShotView
        open={viewing != null && (seenSide != null || seenClose != null)}
        title={
          seenSide
            ? tr`Mặt ${SIDE_LABEL[seenSide.side].toLowerCase()}`
            : tr`Ảnh AI cận da ${closeIndex}`
        }
        uri={seenSide ? uriOf(seenSide) : seenClose ? uriOf(seenClose) : null}
        verdict={
          seenClose?.label
            ? {
                text: `${seenClose.label === 'LSD' ? tr`Nghi LSD` : tr`Không thấy nốt`} ${Math.round(seenClose.confidence ?? 0)}%`,
                bad: seenClose.label === 'LSD',
              }
            : null
        }
        note={
          seenClose
            ? (seenClose.out ??
              (suspected(seenClose)
                ? seenClose.side
                  ? tr`Ở mặt ${SIDE_LABEL[seenClose.side].toLowerCase()}`
                  : tr`Chưa chọn vị trí`
                : seenClose.label === 'HEALTHY'
                  ? tr`Tín hiệu khoẻ`
                  : null))
            : null
        }
        actions={actions}
        onClose={() => setViewing(null)}
      />
      {limited && !disabled && (
        <AiQuotaNotice
          meter="VISION"
          onDismiss={() => setLimitedKey(null)}
          onRetry={() => void retryClose(limited)}
        />
      )}
      <SkinSetGroup
        set={set}
        uriOf={uriOf}
        disabled={disabled}
        onSide={onSide}
        onCloseUp={onCloseUp}
        onNewCloseUp={() => openCamera({ kind: 'close' })}
      />
      <PinSheet
        open={pinning != null}
        sides={sides}
        pictureOf={(s) => {
          const shotOf = sideShot(set, s);
          return shotOf ? pictureOf(shotOf) : null;
        }}
        start={pinning?.start ?? null}
        closeUp={pinning?.photo.uri ?? null}
        action={tr`Lưu vị trí`}
        onClose={() => setPinning(null)}
        onDone={(side, pin) => {
          const now = pinning;
          setPinning(null);
          const c = now ? set.closeUps.find((x) => x.key === now.key) : null;
          if (!c) return;
          void port
            .place(c, side, pin)
            .then(() => onChange((d) => pinCloseUp(d, c.key, side, pin)))
            .catch(() => Alert.alert(tr`Chưa lưu được vị trí`, tr`Kiểm tra mạng rồi chọn lại.`));
        }}
      />
      <SkinSetCamera
        open={asked != null}
        kind={asked?.kind ?? 'side'}
        title={
          asked?.kind === 'side'
            ? tr`Mặt ${SIDE_LABEL[asked.side].toLowerCase()}`
            : tr`Ảnh AI cận da`
        }
        hint={
          asked?.kind === 'side' ? tr`Cả con bò trong khung` : tr`Chụp gần vùng da cần soi, rõ nét`
        }
        onShot={shot}
        onLibrary={LIBRARY ? () => asked && void library(asked) : undefined}
        onClose={() => setAsked(null)}
      />
    </>
  );
}
