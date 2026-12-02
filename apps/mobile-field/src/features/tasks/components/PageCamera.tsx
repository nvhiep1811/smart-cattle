import { CameraView, useCameraPermissions } from 'expo-camera';
import { ImageManipulator, SaveFormat } from 'expo-image-manipulator';
import * as ImagePicker from 'expo-image-picker';
import { StatusBar } from 'expo-status-bar';
import { Image as ImageIcon, X } from 'lucide-react-native';
import { useRef, useState } from 'react';
import { Linking, Modal, Pressable, Text, useWindowDimensions, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { PrimaryButton } from '@/components/ui';
import { MAX_SCALE, useDesign } from '@/theme/responsive';

export type PagePhoto = { uri: string; width: number; height: number };

/** A4 upright: its height over its width. */
const A4 = Math.SQRT2;
/** The frame's share of the screen's width. */
const FRAME = 0.84;

/**
 * The camera of a paper's pages: one page a time, inside an A4 frame in the middle of the screen. A photo taken is cut
 * to the frame (the preview fills the screen, so the frame's part of the photo is known); one picked from the library
 * is kept whole. Either is turned upright as the phone held it.
 */
export function PageCamera({
  open,
  title,
  onPage,
  onClose,
}: {
  open: boolean;
  title: string;
  onPage: (page: PagePhoto) => void;
  onClose: () => void;
}) {
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const screen = useWindowDimensions();
  const camera = useRef<CameraView>(null);
  const [permission, requestPermission] = useCameraPermissions();
  const [busy, setBusy] = useState(false);

  /** The frame's part of a photo the full-screen preview showed (cover: the photo fills the screen, centred). */
  const cut = async (pic: PagePhoto): Promise<PagePhoto> => {
    const seenW = Math.min(pic.width, (pic.height * screen.width) / screen.height);
    const width = Math.round(Math.min(seenW * FRAME, pic.height / A4));
    const height = Math.round(Math.min(width * A4, pic.height));
    const context = ImageManipulator.manipulate(pic.uri).crop({
      originX: Math.round((pic.width - width) / 2),
      originY: Math.round((pic.height - height) / 2),
      width,
      height,
    });
    const image = await context.renderAsync();
    const saved = await image.saveAsync({ compress: 0.9, format: SaveFormat.JPEG });
    return { uri: saved.uri, width: saved.width, height: saved.height };
  };

  const shoot = async () => {
    if (busy) return;
    setBusy(true);
    try {
      const pic = await camera.current?.takePictureAsync({ quality: 0.85 });
      if (pic?.uri) onPage(await cut({ uri: pic.uri, width: pic.width, height: pic.height }));
    } finally {
      setBusy(false);
    }
  };

  const library = async () => {
    const perm = await ImagePicker.requestMediaLibraryPermissionsAsync();
    if (!perm.granted) {
      if (perm.canAskAgain === false) void Linking.openSettings();
      return;
    }
    const res = await ImagePicker.launchImageLibraryAsync({ mediaTypes: ['images'], quality: 0.8 });
    const a = res.canceled ? null : res.assets[0];
    if (a) onPage({ uri: a.uri, width: a.width, height: a.height });
  };

  const corner = (pos: 'tl' | 'tr' | 'bl' | 'br') => ({
    position: 'absolute' as const,
    width: u(30),
    height: u(30),
    borderColor: '#fff',
    ...(pos[0] === 't' ? { top: 0, borderTopWidth: 3 } : { bottom: 0, borderBottomWidth: 3 }),
    ...(pos[1] === 'l' ? { left: 0, borderLeftWidth: 3 } : { right: 0, borderRightWidth: 3 }),
  });
  const frameW = screen.width * FRAME;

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
              style={{ color: '#fff', fontSize: u(17), textAlign: 'center' }}
            >
              {canOpenSettings
                ? 'Quyền camera đang tắt. Mở Cài đặt để cho phép chụp chứng từ.'
                : 'Cần quyền camera để chụp chứng từ.'}
            </Text>
            <PrimaryButton
              label={canOpenSettings ? 'Mở Cài đặt' : 'Cho phép dùng camera'}
              onPress={() =>
                canOpenSettings ? void Linking.openSettings() : void requestPermission()
              }
            />
          </View>
        )}

        {/* The page: A4 upright, in the middle. */}
        <View
          pointerEvents="none"
          style={{
            position: 'absolute',
            left: (screen.width - frameW) / 2,
            top: (screen.height - frameW * A4) / 2,
            width: frameW,
            height: frameW * A4,
          }}
        >
          {(['tl', 'tr', 'bl', 'br'] as const).map((p) => (
            <View key={p} style={corner(p)} />
          ))}
        </View>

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
              style={{ color: 'rgba(255,255,255,0.8)', fontSize: u(13) }}
            >
              Cả trang trong khung, thẳng, đủ sáng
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

        <View
          style={{
            position: 'absolute',
            left: 0,
            right: 0,
            bottom: 0,
            paddingTop: u(18),
            paddingBottom: insets.bottom + u(22),
            paddingHorizontal: u(32),
            flexDirection: 'row',
            alignItems: 'center',
            justifyContent: 'space-between',
            backgroundColor: 'rgba(0,0,0,0.4)',
          }}
        >
          <Pressable
            accessibilityRole="button"
            accessibilityLabel="Chọn ảnh có sẵn"
            onPress={() => void library()}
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
          <Pressable
            accessibilityRole="button"
            accessibilityLabel="Chụp trang"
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
                backgroundColor: '#fff',
                transform: [{ scale: busy ? 0.9 : 1 }],
              }}
            />
          </Pressable>
          <View style={{ width: u(52) }} />
        </View>
      </View>
    </Modal>
  );
}
