import { useLingui } from '@lingui/react/macro';
import { Image } from 'expo-image';
import { Camera, Check, CloudUpload, RotateCw } from 'lucide-react-native';
import { useState } from 'react';
import { ActivityIndicator, Pressable, Text, View } from 'react-native';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import type { StepFile } from '../hooks/useStepFiles';
import { ServerPhoto } from './ServerPhoto';

/** Photos of one step (or of one cow) at most, everywhere in the app (user 2026-11-30). */
export const MAX_PHOTOS = 3;

export interface StackPhoto {
  uri: string;
  state?: 'sending' | 'queued' | 'sent' | 'failed';
}

/**
 * Every photo step's photos as one straight pile (design: App hiện trường · Nộp việc — Ảnh bao, Ảnh nền chuồng, nhãn lọ,
 * each cow's vaccination photo): the photo in front large, up to two edges of the others peeking straight above it,
 * "1/n" to turn to the next, a tick once sent, the camera on its corner. None yet: one dashed card that opens the
 * camera. Its height is fixed (never squeezed by what is under it) and its width follows the screen.
 */
export function StackedPhotos({
  photos,
  server = [],
  stamp,
  empty,
  hideEmptyLabel,
  readOnly,
  merge,
  max = MAX_PHOTOS,
  height = 220,
  onShoot,
  onOpen,
  onRetry,
}: {
  /** Photos on this phone, oldest first (the newest shows in front). */
  photos: StackPhoto[];
  /** The server's photos, shown when this phone has none. */
  server?: readonly StepFile[];
  /** The line on the front photo ("BL-001 · 08:06"). */
  stamp?: string;
  /** The empty card's words ("Chụp BL-001"), also used as the accessibility label. */
  empty: string;
  /** Render only the camera icon in the empty card while keeping `empty` for accessibility. */
  hideEmptyLabel?: boolean;
  readOnly?: boolean;
  /** The server's photos and this phone's new ones in one pile (a cow's photos sent, then more taken). */
  merge?: boolean;
  /** No camera once this many are taken. */
  max?: number;
  height?: number;
  onShoot: () => void;
  /** The front photo, seen large (to take off or take again): this phone's, or the server's. */
  onOpen?: (front: { photo?: StackPhoto; file?: StepFile }) => void;
  /** Inline one-tap retry for a failed local upload. */
  onRetry?: (uri: string) => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  // Oldest first: the server's (when kept with this phone's, or when this phone has none), then this phone's.
  const all: (StackPhoto | StepFile)[] =
    merge || photos.length === 0 ? [...server, ...photos] : photos;
  const count = all.length;
  const [front, setFront] = useState(0);
  const card = Math.round(u(height));
  const peek = u(7);

  if (count === 0) {
    return readOnly ? null : (
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={empty}
        onPress={onShoot}
        style={{
          flexShrink: 0,
          height: card,
          borderRadius: u(16),
          borderWidth: 1.5,
          borderStyle: 'dashed',
          borderColor: '#c7ccc8',
          backgroundColor: colors.surface,
          alignItems: 'center',
          justifyContent: 'center',
          gap: u(8),
        }}
      >
        <Camera size={u(26)} strokeWidth={1.8} color={colors.ink} />
        {!hideEmptyLabel && (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'subheadline', '600'), { color: colors.ink }]}
          >
            {empty}
          </Text>
        )}
      </Pressable>
    );
  }

  // Newest first in the pile; "1/n" turns to the next.
  const order = [...all].reverse();
  const at = front % count;
  const shown = order[at];
  const local = 'uri' in shown;
  const behind = Math.min(count - 1, 2);
  const state = local ? (shown as StackPhoto).state : 'sent';
  const badge = state != null;

  return (
    <View style={{ flexShrink: 0, height: card + behind * peek }}>
      {Array.from({ length: behind }, (_, i) => behind - i).map((depth) => (
        <View
          key={depth}
          style={{
            position: 'absolute',
            left: u(10) * depth,
            right: u(10) * depth,
            top: (behind - depth) * peek,
            height: card - u(14),
            borderRadius: u(16),
            backgroundColor: depth === 2 ? '#c9cfcb' : '#d4d9d6',
          }}
        />
      ))}
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={stamp ?? empty}
        disabled={!onOpen}
        onPress={() =>
          onOpen?.(local ? { photo: shown as StackPhoto } : { file: shown as StepFile })
        }
        style={{
          position: 'absolute',
          left: 0,
          right: 0,
          bottom: 0,
          height: card,
          borderRadius: u(16),
          overflow: 'hidden',
          backgroundColor: '#dfe3e1',
        }}
      >
        {local ? (
          <Image
            source={{ uri: (shown as StackPhoto).uri }}
            style={{ width: '100%', height: '100%' }}
            contentFit="cover"
          />
        ) : (
          <ServerPhoto path={(shown as StepFile).downloadPath} />
        )}
      </Pressable>
      {count > 1 && (
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={`${at + 1}/${count}`}
          hitSlop={8}
          onPress={() => setFront((f) => f + 1)}
          style={{
            position: 'absolute',
            left: u(12),
            top: behind * peek + u(12),
            paddingHorizontal: u(9),
            paddingVertical: u(3),
            borderRadius: u(10),
            backgroundColor: 'rgba(0,0,0,0.55)',
          }}
        >
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(13), fontWeight: '700', color: '#fff' }}
          >
            {at + 1}/{count}
          </Text>
        </Pressable>
      )}
      {badge ? (
        state === 'failed' && local && onRetry ? (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t`Thử gửi lại ảnh`}
            hitSlop={8}
            onPress={() => onRetry((shown as StackPhoto).uri)}
            style={{
              position: 'absolute',
              right: u(12),
              top: behind * peek + u(12),
              flexDirection: 'row',
              alignItems: 'center',
              gap: u(4),
              paddingHorizontal: u(10),
              minHeight: u(28),
              borderRadius: u(14),
              backgroundColor: colors.danger,
            }}
          >
            <RotateCw size={u(13)} strokeWidth={2.4} color="#fff" />
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(12), fontWeight: '700', color: '#fff' }}
            >
              {t`Thử lại`}
            </Text>
          </Pressable>
        ) : state === 'queued' ? (
          <View
            style={{
              position: 'absolute',
              right: u(12),
              top: behind * peek + u(12),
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
        ) : state === 'sending' ? (
          <View
            style={{
              position: 'absolute',
              right: u(12),
              top: behind * peek + u(12),
              flexDirection: 'row',
              alignItems: 'center',
              gap: u(6),
              paddingHorizontal: u(10),
              minHeight: u(28),
              borderRadius: u(14),
              backgroundColor: 'rgba(17, 20, 18, 0.78)',
            }}
          >
            <ActivityIndicator size="small" color="#ffffff" />
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(12), fontWeight: '600', color: '#ffffff' }}
            >
              {t`Đang gửi`} {photos.filter((p) => p.state === 'sent').length}/{photos.length}
            </Text>
          </View>
        ) : (
          <View
            style={{
              position: 'absolute',
              right: u(12),
              top: behind * peek + u(12),
              width: u(24),
              height: u(24),
              borderRadius: u(12),
              alignItems: 'center',
              justifyContent: 'center',
              backgroundColor: state === 'sent' ? colors.brand : colors.danger,
            }}
          >
            {state === 'failed' ? (
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(13), fontWeight: '700', color: '#fff' }}
              >
                !
              </Text>
            ) : (
              <Check size={u(14)} strokeWidth={3.2} color="#fff" />
            )}
          </View>
        )
      ) : null}
      {stamp ? (
        <View
          style={{
            position: 'absolute',
            left: u(12),
            bottom: u(12),
            paddingHorizontal: u(9),
            paddingVertical: u(3),
            borderRadius: u(7),
            backgroundColor: 'rgba(0,0,0,0.5)',
          }}
        >
          <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(12), color: '#fff' }}>
            {stamp}
          </Text>
        </View>
      ) : null}
      {!readOnly && count < max ? (
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={empty}
          onPress={onShoot}
          style={{
            position: 'absolute',
            right: u(12),
            bottom: u(12),
            width: u(48),
            height: u(48),
            borderRadius: u(24),
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: '#fff',
            shadowColor: '#000',
            shadowOpacity: 0.18,
            shadowRadius: 6,
            shadowOffset: { width: 0, height: 2 },
            elevation: 3,
          }}
        >
          <Camera size={u(22)} strokeWidth={2} color={colors.ink} />
        </Pressable>
      ) : null}
    </View>
  );
}
