import { useLingui } from '@lingui/react/macro';
import { Image } from 'expo-image';
import { Camera, ChevronLeft, ChevronRight, RotateCw, Trash2, X } from 'lucide-react-native';
import { useState } from 'react';
import { ActivityIndicator, Modal, Pressable, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { stepPhotoUrl } from '@/api/acceptance.api';
import { useImageHeaders, useProtectedImage } from '@/hooks';
import { loadImage } from '@/lib/protectedImages';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';

/**
 * A photo taken on the spot, seen large: what it shows, then taken again or taken off while the work is open (one
 * not sent yet is sent again). Every place that takes photos opens it from the photo.
 */
export function PhotoSheet({
  uri,
  path,
  paths,
  title,
  onClose,
  onRetake,
  onDelete,
  onRetry,
}: {
  /** The photo (a local file or a protected image's cached file); none closes the sheet. */
  uri: string | null;
  /** Or a photo the server holds (handed in, or seen again later), read with the person's token. */
  path?: string | null;
  /** Or multiple server photos of one step (read-only gallery in TaskHistory). */
  paths?: readonly string[] | null;
  title: string;
  onClose: () => void;
  /** Takes it again: the photo goes, the camera opens. None: the photo can only be seen. */
  onRetake?: () => Promise<void> | void;
  onDelete?: () => Promise<void> | void;
  /** A photo whose sending failed is sent again. */
  onRetry?: () => void;
}) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const headers = useImageHeaders();
  const [busy, setBusy] = useState<'retake' | 'delete' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [cursorState, setCursorState] = useState<{
    list: readonly string[] | null | undefined;
    index: number;
  }>({
    list: paths,
    index: 0,
  });

  const gallery = paths && paths.length > 0 ? paths : null;
  const activeIndex = gallery
    ? cursorState.list === gallery
      ? Math.min(cursorState.index, gallery.length - 1)
      : 0
    : 0;
  const activePath = gallery ? gallery[activeIndex] : (path ?? null);
  const activeUrl = !uri && activePath ? stepPhotoUrl(activePath) : null;
  const held = useProtectedImage(activeUrl);
  const shown = uri ?? held.uri ?? null;
  const open = uri != null || activePath != null;

  const setCursor = (next: number) => {
    if (!gallery) return;
    const wrapped = ((next % gallery.length) + gallery.length) % gallery.length;
    setCursorState({ list: gallery, index: wrapped });
  };

  const run = async (what: 'retake' | 'delete', action: () => Promise<void> | void) => {
    setError(null);
    setBusy(what);
    try {
      await action();
      onClose();
    } catch {
      setError(tr`Chưa gỡ được ảnh. Kiểm tra mạng rồi thử lại.`);
    } finally {
      setBusy(null);
    }
  };

  const button = (
    label: string,
    Icon: typeof Camera,
    onPress: () => void,
    tone: 'light' | 'danger',
    loading: boolean,
  ) => (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      disabled={busy != null}
      onPress={onPress}
      cssInterop={false}
      style={({ pressed }) => ({
        flex: 1,
        height: u(52),
        borderRadius: u(14),
        flexDirection: 'row',
        alignItems: 'center',
        justifyContent: 'center',
        gap: u(8),
        backgroundColor: tone === 'light' ? '#fff' : 'rgba(255,255,255,0.12)',
        opacity: pressed || (busy != null && !loading) ? 0.6 : 1,
      })}
    >
      {loading ? (
        <ActivityIndicator color={tone === 'light' ? colors.ink : '#fff'} />
      ) : (
        <>
          <Icon size={u(18)} strokeWidth={2} color={tone === 'light' ? colors.ink : '#ff6b81'} />
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'headline'), { color: tone === 'light' ? colors.ink : '#ff6b81' }]}
          >
            {label}
          </Text>
        </>
      )}
    </Pressable>
  );

  return (
    <Modal
      visible={open}
      animationType="fade"
      onRequestClose={onClose}
      statusBarTranslucent
      navigationBarTranslucent
    >
      <View
        style={{
          flex: 1,
          backgroundColor: '#000',
          paddingTop: insets.top,
          paddingBottom: Math.max(insets.bottom, u(12)),
        }}
      >
        <View
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(10),
            paddingHorizontal: u(16),
            height: u(52),
          }}
        >
          <Text
            numberOfLines={1}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'headline'), { flex: 1, color: '#fff' }]}
          >
            {gallery && gallery.length > 1
              ? `${title} · ${activeIndex + 1}/${gallery.length}`
              : title}
          </Text>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={tr`Đóng`}
            hitSlop={10}
            onPress={onClose}
            style={{
              width: u(36),
              height: u(36),
              borderRadius: u(18),
              alignItems: 'center',
              justifyContent: 'center',
              backgroundColor: 'rgba(255,255,255,0.14)',
            }}
          >
            <X size={u(18)} color="#fff" />
          </Pressable>
        </View>
        <View style={{ flex: 1, justifyContent: 'center' }}>
          {shown ? (
            <Image source={{ uri: shown }} style={{ flex: 1 }} contentFit="contain" />
          ) : open && held.state === 'failed' ? (
            <View style={{ alignItems: 'center', gap: u(12), paddingHorizontal: u(24) }}>
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[
                  iosText(u, 'subheadline'),
                  { color: 'rgba(255,255,255,0.85)', textAlign: 'center' },
                ]}
              >
                {tr`Không tải được ảnh. Kiểm tra mạng rồi thử lại.`}
              </Text>
              {activeUrl && headers ? (
                <Pressable
                  accessibilityRole="button"
                  accessibilityLabel={tr`Thử lại`}
                  onPress={() => loadImage(activeUrl, headers)}
                  cssInterop={false}
                  style={({ pressed }) => ({
                    flexDirection: 'row',
                    alignItems: 'center',
                    gap: u(6),
                    paddingHorizontal: u(16),
                    height: u(40),
                    borderRadius: u(12),
                    backgroundColor: 'rgba(255,255,255,0.16)',
                    opacity: pressed ? 0.65 : 1,
                  })}
                >
                  <RotateCw size={u(16)} color="#fff" />
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={[iosText(u, 'subheadline', '600'), { color: '#fff' }]}
                  >
                    {tr`Thử lại`}
                  </Text>
                </Pressable>
              ) : null}
            </View>
          ) : open ? (
            <ActivityIndicator color="#fff" style={{ flex: 1 }} />
          ) : null}
        </View>
        {gallery && gallery.length > 1 ? (
          <View
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              justifyContent: 'center',
              gap: u(18),
              paddingTop: u(12),
              paddingHorizontal: u(16),
            }}
          >
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={tr`Ảnh trước`}
              hitSlop={10}
              onPress={() => setCursor(activeIndex - 1)}
              cssInterop={false}
              style={({ pressed }) => ({
                width: u(44),
                height: u(44),
                borderRadius: u(22),
                alignItems: 'center',
                justifyContent: 'center',
                backgroundColor: 'rgba(255,255,255,0.16)',
                opacity: pressed ? 0.65 : 1,
              })}
            >
              <ChevronLeft size={u(22)} color="#fff" />
            </Pressable>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[
                iosText(u, 'subheadline', '600'),
                { color: '#fff', fontVariant: ['tabular-nums'] },
              ]}
            >
              {activeIndex + 1} / {gallery.length}
            </Text>
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={tr`Ảnh tiếp theo`}
              hitSlop={10}
              onPress={() => setCursor(activeIndex + 1)}
              cssInterop={false}
              style={({ pressed }) => ({
                width: u(44),
                height: u(44),
                borderRadius: u(22),
                alignItems: 'center',
                justifyContent: 'center',
                backgroundColor: 'rgba(255,255,255,0.16)',
                opacity: pressed ? 0.65 : 1,
              })}
            >
              <ChevronRight size={u(22)} color="#fff" />
            </Pressable>
          </View>
        ) : null}
        {error ? (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[
              iosText(u, 'footnote', '600'),
              { color: '#ff6b81', textAlign: 'center', paddingTop: u(10) },
            ]}
          >
            {error}
          </Text>
        ) : null}
        {onRetake || onDelete || onRetry ? (
          <View
            style={{
              flexDirection: 'row',
              gap: u(10),
              paddingHorizontal: u(16),
              paddingTop: u(12),
            }}
          >
            {onDelete
              ? button(
                  tr`Xoá`,
                  Trash2,
                  () => void run('delete', onDelete),
                  'danger',
                  busy === 'delete',
                )
              : null}
            {onRetry
              ? button(
                  tr`Gửi lại`,
                  RotateCw,
                  () => {
                    onRetry();
                    onClose();
                  },
                  'light',
                  false,
                )
              : null}
            {onRetake && !onRetry
              ? button(
                  tr`Chụp lại`,
                  Camera,
                  () => void run('retake', onRetake),
                  'light',
                  busy === 'retake',
                )
              : null}
          </View>
        ) : null}
      </View>
    </Modal>
  );
}
