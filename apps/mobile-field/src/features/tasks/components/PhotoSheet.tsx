import { Image } from 'expo-image';
import { Camera, RotateCw, Trash2, X } from 'lucide-react-native';
import { useState } from 'react';
import { ActivityIndicator, Modal, Pressable, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { stepPhotoUrl } from '@/api/acceptance.api';
import { useProtectedImage } from '@/hooks';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';

/**
 * A photo taken on the spot, seen large: what it shows, then taken again or taken off while the work is open (one
 * not sent yet is sent again). Every place that takes photos opens it from the photo.
 */
export function PhotoSheet({
  uri,
  path,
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
  title: string;
  onClose: () => void;
  /** Takes it again: the photo goes, the camera opens. None: the photo can only be seen. */
  onRetake?: () => Promise<void> | void;
  onDelete?: () => Promise<void> | void;
  /** A photo whose sending failed is sent again. */
  onRetry?: () => void;
}) {
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const [busy, setBusy] = useState<'retake' | 'delete' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const held = useProtectedImage(!uri && path ? stepPhotoUrl(path) : null);
  const shown = uri ?? held.uri ?? null;
  const open = uri != null || path != null;

  const run = async (what: 'retake' | 'delete', action: () => Promise<void> | void) => {
    setError(null);
    setBusy(what);
    try {
      await action();
      onClose();
    } catch {
      setError('Chưa gỡ được ảnh. Kiểm tra mạng rồi thử lại.');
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
    <Modal visible={open} animationType="fade" onRequestClose={onClose} statusBarTranslucent>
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
            {title}
          </Text>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel="Đóng"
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
        <View style={{ flex: 1 }}>
          {shown ? (
            <Image source={{ uri: shown }} style={{ flex: 1 }} contentFit="contain" />
          ) : open ? (
            <ActivityIndicator color="#fff" style={{ flex: 1 }} />
          ) : null}
        </View>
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
                  'Xoá',
                  Trash2,
                  () => void run('delete', onDelete),
                  'danger',
                  busy === 'delete',
                )
              : null}
            {onRetry
              ? button(
                  'Gửi lại',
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
                  'Chụp lại',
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
