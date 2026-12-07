import { CameraView, useCameraPermissions } from 'expo-camera';
import { StatusBar } from 'expo-status-bar';
import { X, Zap, ZapOff } from 'lucide-react-native';
import { useEffect, useRef, useState } from 'react';
import { Linking, Modal, Pressable, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { PrimaryButton } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { compressEvidencePhoto } from '@/utils/compressPhoto';
import { tapFeedback } from '@/utils/motion';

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
  const [torch, setTorch] = useState(false);
  const [busy, setBusy] = useState(false);
  const [flashing, setFlashing] = useState(false);
  const [now, setNow] = useState(() => new Date());

  const handleClose = () => {
    setTorch(false);
    setFlashing(false);
    onClose();
  };

  // The stamp's clock runs while the camera is open.
  useEffect(() => {
    if (!open) return;
    const t = setInterval(() => setNow(new Date()), 15_000);
    return () => clearInterval(t);
  }, [open]);

  const shoot = async () => {
    if (busy) return;
    setBusy(true);
    tapFeedback();
    setFlashing(true);
    setTimeout(() => setFlashing(false), 110);
    try {
      const pic = await camera.current?.takePictureAsync({ quality: 0.7 });
      if (pic?.uri) {
        const compact = await compressEvidencePhoto({
          uri: pic.uri,
          width: pic.width,
          height: pic.height,
        });
        onShot(compact);
        handleClose();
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

  const canOpenSettings = permission?.status === 'denied' && permission?.canAskAgain === false;

  return (
    <Modal
      visible={open}
      animationType="slide"
      onRequestClose={handleClose}
      presentationStyle="fullScreen"
      statusBarTranslucent
      navigationBarTranslucent
    >
      <View style={{ flex: 1, backgroundColor: '#000' }}>
        <StatusBar style="light" />
        {open && permission?.granted ? (
          <CameraView
            ref={camera}
            enableTorch={torch}
            animateShutter
            style={{ position: 'absolute', inset: 0 }}
          />
        ) : (
          <View style={{ flex: 1, justifyContent: 'center', paddingHorizontal: u(28), gap: u(16) }}>
            <Text maxFontSizeMultiplier={MAX_SCALE} style={[text(17), { textAlign: 'center' }]}>
              {canOpenSettings
                ? 'Quyền camera đang tắt. Mở Cài đặt để cho phép chụp ảnh bằng chứng.'
                : 'Cần quyền camera để chụp bằng chứng tại chỗ.'}
            </Text>
            <PrimaryButton
              label={canOpenSettings ? 'Mở Cài đặt' : 'Cho phép dùng camera'}
              onPress={() =>
                canOpenSettings ? void Linking.openSettings() : void requestPermission()
              }
            />
          </View>
        )}

        {flashing ? (
          <View
            pointerEvents="none"
            style={{
              position: 'absolute',
              top: 0,
              right: 0,
              bottom: 0,
              left: 0,
              backgroundColor: 'rgba(255,255,255,0.42)',
            }}
          />
        ) : null}

        <View
          style={{
            position: 'absolute',
            top: Math.max(insets.top, 24) + u(8),
            left: u(16),
            right: u(16),
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(10),
          }}
        >
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            numberOfLines={2}
            style={[text(18, '800'), { flex: 1 }]}
          >
            {title}
          </Text>
          {open && permission?.granted && (
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={torch ? 'Tắt đèn pin' : 'Bật đèn pin'}
              onPress={() => setTorch((v) => !v)}
              hitSlop={8}
              style={{
                width: Math.max(44, u(40)),
                height: Math.max(44, u(40)),
                borderRadius: Math.max(22, u(20)),
                alignItems: 'center',
                justifyContent: 'center',
                backgroundColor: 'rgba(0,0,0,0.45)',
              }}
            >
              {torch ? (
                <Zap size={u(20)} color="#facc15" fill="#facc15" />
              ) : (
                <ZapOff size={u(20)} color="#fff" />
              )}
            </Pressable>
          )}
          <Pressable
            accessibilityRole="button"
            accessibilityLabel="Đóng camera"
            onPress={handleClose}
            hitSlop={10}
            style={{
              width: Math.max(44, u(40)),
              height: Math.max(44, u(40)),
              borderRadius: Math.max(22, u(20)),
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
