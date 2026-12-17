import { useLingui } from '@lingui/react/macro';
import { CameraView, useCameraPermissions } from 'expo-camera';
import { File, Paths } from 'expo-file-system';
import { StatusBar } from 'expo-status-bar';
import { X, Zap, ZapOff } from 'lucide-react-native';
import { useLayoutEffect, useRef, useState } from 'react';
import { Modal, Pressable, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { CameraPermission } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { compressEvidencePhoto } from '@/utils/compressPhoto';
import { tapFeedback } from '@/utils/motion';
import { captureSession } from '../utils/captureSession';

const pad = (n: number) => String(n).padStart(2, '0');

function discardCapture(uri: string) {
  if (!uri.startsWith('file://')) return;
  try {
    const file = new File(uri);
    const cache = Paths.cache.uri.replace(/\/$/, '');
    if (file.uri.startsWith(`${cache}/`) && file.exists) file.delete();
  } catch {
    // A cancelled camera shot is temporary; the OS may already have evicted it.
  }
}

/**
 * Full-screen camera for one step (design TaskRun): what to shoot on top, a guide frame, the place and time it will
 * be stamped with, "Chỉ chụp tại chỗ", and the shutter. There is no gallery: only a photo taken now counts.
 */
type CameraProps = {
  open: boolean;
  title: string;
  place: string;
  onShot: (shot: { uri: string; width: number; height: number }) => void;
  onClose: () => void;
};

export function EvidenceCamera(props: CameraProps) {
  // Mount a fresh clock and capture session on every open.
  return props.open ? <OpenCamera {...props} /> : null;
}

function OpenCamera({ title, place, onShot, onClose }: CameraProps) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const camera = useRef<CameraView>(null);
  const [permission, requestPermission] = useCameraPermissions();
  const [torch, setTorch] = useState(false);
  const [busy, setBusy] = useState(false);
  const [flashing, setFlashing] = useState(false);
  const [now, setNow] = useState(() => new Date());
  const [failed, setFailed] = useState(false);
  const session = useRef<ReturnType<typeof captureSession> | null>(null);
  const flashTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);

  const handleClose = () => {
    session.current?.close();
    session.current = null;
    clearTimeout(flashTimer.current);
    setTorch(false);
    setFlashing(false);
    onClose();
  };

  // The stamp's clock runs while the camera is open.
  useLayoutEffect(() => {
    session.current = captureSession(discardCapture);
    const t = setInterval(() => setNow(new Date()), 15_000);
    return () => {
      session.current?.close();
      session.current = null;
      clearTimeout(flashTimer.current);
      clearInterval(t);
    };
  }, []);

  const shoot = async () => {
    const active = session.current;
    if (!active || busy) return;
    setFailed(false);
    setBusy(true);
    tapFeedback();
    setFlashing(true);
    clearTimeout(flashTimer.current);
    flashTimer.current = setTimeout(() => setFlashing(false), 110);
    const result = await active.take(
      async () => camera.current?.takePictureAsync({ quality: 0.7 }),
      compressEvidencePhoto,
    );
    if (!result || active !== session.current) return;
    setBusy(false);
    if (result === 'failed') {
      setFailed(true);
      return;
    }
    onShot(result);
    handleClose();
  };

  const text = (size: number, weight: '600' | '700' | '800' = '600') => ({
    color: '#fff',
    fontSize: u(size),
    fontWeight: weight,
  });

  const canOpenSettings = permission?.status === 'denied' && permission?.canAskAgain === false;

  return (
    <Modal
      visible
      animationType="slide"
      onRequestClose={handleClose}
      presentationStyle="fullScreen"
      statusBarTranslucent
      navigationBarTranslucent
    >
      <View style={{ flex: 1, backgroundColor: '#000' }}>
        <StatusBar style="light" />
        {permission?.granted ? (
          <CameraView
            ref={camera}
            enableTorch={torch}
            animateShutter
            style={{ position: 'absolute', inset: 0 }}
          />
        ) : (
          <CameraPermission
            message={
              canOpenSettings
                ? tr`Quyền camera đang tắt. Mở Cài đặt để cho phép chụp ảnh bằng chứng.`
                : tr`Cần quyền camera để chụp bằng chứng tại chỗ.`
            }
            canOpenSettings={canOpenSettings}
            onAllow={() => void requestPermission()}
          />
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
          {permission?.granted && (
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={torch ? tr`Tắt đèn pin` : tr`Bật đèn pin`}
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
            accessibilityLabel={tr`Đóng camera`}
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

        {/* Guide frame: keep the subject inside (only over a running camera). */}
        {permission?.granted && (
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
        )}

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
          {failed && (
            <Text
              accessibilityRole="alert"
              accessibilityLiveRegion="assertive"
              maxFontSizeMultiplier={MAX_SCALE}
              style={[
                text(15, '700'),
                { backgroundColor: '#000', padding: u(8), textAlign: 'center' },
              ]}
            >
              {tr`Không chụp được ảnh. Vui lòng thử lại.`}
            </Text>
          )}
          <View style={{ alignItems: 'center', gap: u(2) }}>
            <Text maxFontSizeMultiplier={MAX_SCALE} style={text(15, '700')}>
              {place} · {pad(now.getHours())}:{pad(now.getMinutes())} {tr`· tự đóng dấu`}
            </Text>
            <Text maxFontSizeMultiplier={MAX_SCALE} style={[text(13), { opacity: 0.8 }]}>
              {tr`Chỉ chụp tại chỗ, không chọn ảnh có sẵn`}
            </Text>
          </View>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={tr`Chụp`}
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
