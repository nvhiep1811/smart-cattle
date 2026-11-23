import { CameraView, useCameraPermissions } from 'expo-camera';
import { StatusBar } from 'expo-status-bar';
import { X } from 'lucide-react-native';
import { useEffect, useRef, useState } from 'react';
import { Modal, Pressable, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { PrimaryButton } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';

const pad = (n: number) => String(n).padStart(2, '0');

/**
 * Full-screen camera for one step (design TaskRun): what to shoot on top, a guide frame, the place and time it will
 * be stamped with, "Chỉ chụp tại chỗ", and the shutter. There is no gallery: only a photo taken now counts.
 */
export function EvidenceCamera({
  open,
  title,
  place,
  onShot,
  onClose,
}: {
  open: boolean;
  title: string;
  place: string;
  onShot: (shot: { uri: string; width: number; height: number }) => void;
  onClose: () => void;
}) {
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const camera = useRef<CameraView>(null);
  const [permission, requestPermission] = useCameraPermissions();
  const [busy, setBusy] = useState(false);
  const [now, setNow] = useState(() => new Date());

  // The stamp's clock runs while the camera is open.
  useEffect(() => {
    if (!open) return;
    const t = setInterval(() => setNow(new Date()), 15_000);
    return () => clearInterval(t);
  }, [open]);

  const shoot = async () => {
    if (busy) return;
    setBusy(true);
    try {
      const pic = await camera.current?.takePictureAsync({ quality: 0.6 });
      if (pic?.uri) {
        onShot({ uri: pic.uri, width: pic.width, height: pic.height });
        onClose();
      }
    } finally {
      setBusy(false);
    }
  };

  const text = (size: number, weight: '600' | '700' | '800' = '600') => ({
    color: '#fff',
    fontSize: u(size),
    fontWeight: weight,
  });

  return (
    <Modal
      visible={open}
      animationType="slide"
      onRequestClose={onClose}
      presentationStyle="fullScreen"
    >
      <View style={{ flex: 1, backgroundColor: '#000' }}>
        <StatusBar style="light" />
        {permission?.granted ? (
          <CameraView ref={camera} animateShutter style={{ position: 'absolute', inset: 0 }} />
        ) : (
          <View style={{ flex: 1, justifyContent: 'center', paddingHorizontal: u(28), gap: u(16) }}>
            <Text maxFontSizeMultiplier={MAX_SCALE} style={[text(17), { textAlign: 'center' }]}>
              Cần quyền camera để chụp bằng chứng tại chỗ.
            </Text>
            {permission?.canAskAgain !== false && (
              <PrimaryButton
                label="Cho phép dùng camera"
                onPress={() => void requestPermission()}
              />
            )}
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
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            numberOfLines={2}
            style={[text(18, '800'), { flex: 1 }]}
          >
            {title}
          </Text>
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

        {/* Guide frame: keep the subject inside. */}
        <View
          pointerEvents="none"
          style={{
            position: 'absolute',
            left: u(28),
            right: u(28),
            top: '24%',
            bottom: '30%',
            borderRadius: u(18),
            borderWidth: 2,
            borderColor: 'rgba(255,255,255,0.85)',
          }}
        />

        <View
          style={{
            position: 'absolute',
            left: 0,
            right: 0,
            bottom: 0,
            paddingTop: u(14),
            paddingBottom: insets.bottom + u(20),
            alignItems: 'center',
            gap: u(14),
            backgroundColor: 'rgba(0,0,0,0.35)',
          }}
        >
          <View style={{ alignItems: 'center', gap: u(2) }}>
            <Text maxFontSizeMultiplier={MAX_SCALE} style={text(15, '700')}>
              {place} · {pad(now.getHours())}:{pad(now.getMinutes())} · tự đóng dấu
            </Text>
            <Text maxFontSizeMultiplier={MAX_SCALE} style={[text(13), { opacity: 0.8 }]}>
              Chỉ chụp tại chỗ, không chọn ảnh có sẵn
            </Text>
          </View>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel="Chụp"
            disabled={!permission?.granted || busy}
            onPress={() => void shoot()}
            style={{
              width: u(74),
              height: u(74),
              borderRadius: u(37),
              borderWidth: 4,
              borderColor: '#fff',
              alignItems: 'center',
              justifyContent: 'center',
              opacity: permission?.granted ? 1 : 0.4,
            }}
          >
            <View
              style={{
                width: u(58),
                height: u(58),
                borderRadius: u(29),
                backgroundColor: busy ? colors.brand : '#fff',
              }}
            />
          </Pressable>
        </View>
      </View>
    </Modal>
  );
}
