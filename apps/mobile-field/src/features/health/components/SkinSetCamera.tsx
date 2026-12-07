import { CameraView, useCameraPermissions } from 'expo-camera';
import { StatusBar } from 'expo-status-bar';
import { Image as ImageIcon, Sparkles, X } from 'lucide-react-native';
import { useRef, useState } from 'react';
import { Linking, Modal, Pressable, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import type { Photo } from '@/api/scan.api';
import { PrimaryButton } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';

/**
 * The camera of a skin set: one photo a time, for the part asked. A side of the cow fills a wide frame (the whole cow
 * in it); a close-up fills a square frame near the skin, read by the AI. The library sits bottom left.
 */
export function SkinSetCamera({
  open,
  kind,
  title,
  hint,
  onShot,
  onLibrary,
  onClose,
}: {
  open: boolean;
  kind: 'side' | 'close';
  title: string;
  hint: string;
  onShot: (photo: Photo) => void;
  /** The library instead of the camera: the web test build only (photos of a cow are taken live). */
  onLibrary?: () => void;
  onClose: () => void;
}) {
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const camera = useRef<CameraView>(null);
  const [permission, requestPermission] = useCameraPermissions();
  const [busy, setBusy] = useState(false);
  const close = kind === 'close';

  const shoot = async () => {
    if (busy) return;
    setBusy(true);
    try {
      const pic = await camera.current?.takePictureAsync({ quality: 0.7 });
      if (pic?.uri) onShot({ uri: pic.uri, width: pic.width, height: pic.height });
    } finally {
      setBusy(false);
    }
  };

  const corner = (pos: 'tl' | 'tr' | 'bl' | 'br') => ({
    position: 'absolute' as const,
    width: u(34),
    height: u(34),
    borderColor: '#fff',
    ...(pos[0] === 't' ? { top: 0, borderTopWidth: 3 } : { bottom: 0, borderBottomWidth: 3 }),
    ...(pos[1] === 'l' ? { left: 0, borderLeftWidth: 3 } : { right: 0, borderRightWidth: 3 }),
    ...(pos === 'tl' && { borderTopLeftRadius: u(14) }),
    ...(pos === 'tr' && { borderTopRightRadius: u(14) }),
    ...(pos === 'bl' && { borderBottomLeftRadius: u(14) }),
    ...(pos === 'br' && { borderBottomRightRadius: u(14) }),
  });

  const canOpenSettings = permission?.status === 'denied' && permission?.canAskAgain === false;

  return (
    <Modal
      visible={open}
      animationType="slide"
      onRequestClose={onClose}
      presentationStyle="fullScreen"
      statusBarTranslucent
      navigationBarTranslucent
    >
      <View style={{ flex: 1, backgroundColor: '#000' }}>
        <StatusBar style="light" />
        {open && permission?.granted ? (
          <CameraView ref={camera} animateShutter style={{ position: 'absolute', inset: 0 }} />
        ) : (
          <View style={{ flex: 1, justifyContent: 'center', paddingHorizontal: u(28), gap: u(16) }}>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ color: '#fff', fontSize: u(17), fontWeight: '400', textAlign: 'center' }}
            >
              {canOpenSettings
                ? 'Quyền camera đang tắt. Mở Cài đặt để cho phép chụp da bò.'
                : 'Cần quyền camera để chụp da bò.'}
            </Text>
            <PrimaryButton
              label={canOpenSettings ? 'Mở Cài đặt' : 'Cho phép dùng camera'}
              onPress={() =>
                canOpenSettings ? void Linking.openSettings() : void requestPermission()
              }
            />
          </View>
        )}

        <View
          style={{
            position: 'absolute',
            top: insets.top + u(8),
            left: u(16),
            right: u(16),
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(12),
          }}
        >
          <View style={{ flex: 1 }}>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              numberOfLines={1}
              style={{ color: '#fff', fontSize: u(20), fontWeight: '700' }}
            >
              {title}
            </Text>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              numberOfLines={1}
              style={{ color: 'rgba(255,255,255,0.8)', fontSize: u(13), fontWeight: '400' }}
            >
              {hint}
            </Text>
          </View>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel="Đóng camera"
            onPress={onClose}
            hitSlop={10}
            style={{
              width: u(40),
              height: u(40),
              borderRadius: u(20),
              alignItems: 'center',
              justifyContent: 'center',
              backgroundColor: 'rgba(0,0,0,0.45)',
            }}
          >
            <X size={u(22)} color="#fff" />
          </Pressable>
        </View>

        {/* The frame of the part asked: the whole cow wide, or the skin near and square. */}
        <View
          pointerEvents="none"
          style={{
            position: 'absolute',
            left: close ? u(48) : u(16),
            right: close ? u(48) : u(16),
            top: close ? '22%' : '26%',
            aspectRatio: close ? 1 : 4 / 3,
          }}
        >
          {(['tl', 'tr', 'bl', 'br'] as const).map((p) => (
            <View key={p} style={corner(p)} />
          ))}
        </View>

        <View
          style={{
            position: 'absolute',
            left: 0,
            right: 0,
            bottom: 0,
            paddingTop: u(18),
            paddingBottom: insets.bottom + u(22),
            flexDirection: 'row',
            alignItems: 'center',
            justifyContent: 'space-between',
            paddingHorizontal: u(32),
            backgroundColor: 'rgba(0,0,0,0.4)',
          }}
        >
          {onLibrary ? (
            <Pressable
              accessibilityRole="button"
              accessibilityLabel="Chọn ảnh có sẵn"
              onPress={onLibrary}
              style={{
                width: u(52),
                height: u(52),
                borderRadius: u(12),
                alignItems: 'center',
                justifyContent: 'center',
                backgroundColor: 'rgba(255,255,255,0.16)',
              }}
            >
              <ImageIcon size={u(24)} strokeWidth={2} color="#fff" />
            </Pressable>
          ) : (
            // Taken live only: the shutter stays centred.
            <View style={{ width: u(52), height: u(52) }} />
          )}
          <Pressable
            accessibilityRole="button"
            accessibilityLabel="Chụp"
            disabled={!permission?.granted || busy}
            onPress={() => void shoot()}
            style={{
              width: u(78),
              height: u(78),
              borderRadius: u(39),
              borderWidth: 4,
              borderColor: '#fff',
              alignItems: 'center',
              justifyContent: 'center',
              opacity: permission?.granted ? 1 : 0.4,
            }}
          >
            <View
              style={{
                width: u(62),
                height: u(62),
                borderRadius: u(31),
                alignItems: 'center',
                justifyContent: 'center',
                backgroundColor: close ? colors.brand : '#fff',
                transform: [{ scale: busy ? 0.9 : 1 }],
              }}
            >
              {close && <Sparkles size={u(24)} strokeWidth={2.2} color="#fff" />}
            </View>
          </Pressable>
          <View style={{ width: u(52) }} />
        </View>
      </View>
    </Modal>
  );
}
