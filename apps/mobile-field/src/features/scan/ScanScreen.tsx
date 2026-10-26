import { useMutation } from '@tanstack/react-query';
import { CameraView, useCameraPermissions, type CameraType } from 'expo-camera';
import * as ImagePicker from 'expo-image-picker';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { ChevronDown, Image as ImageIcon, SwitchCamera, X, Zap, ZapOff } from 'lucide-react-native';
import { useRef, useState } from 'react';
import { Image, Pressable, Text, View } from 'react-native';
import { useProfile } from '@/features/auth';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { PrimaryButton, errorFeedback, successFeedback, tapFeedback } from '@/ui';
import { previewDiagnosis, saveDiagnosis, scanKey, type Cow, type Photo } from './api';
import { CowPicker } from './components/CowPicker';
import { scanError } from './labels';
import { preparePhoto } from './prepare';
import { ErrorCard, PendingCard, ResultCard } from './components/ResultCard';

const GLASS = 'rgba(0,0,0,0.42)';

/** A photo on its way to the model, with the key that makes resending it safe. */
type Shot = { photo: Photo; key: string };

/**
 * Canvas "Quét da": full-screen camera, the cow in a chip at the top left, a corner frame with
 * a framing hint, and a shutter bar. The photo goes through core to the skin model; nothing is
 * kept until the worker saves it to the cow's record. Each send uses one AI scan of the farm.
 */
export function ScanScreen() {
  const { u, top, bottom } = useDesign();
  const { farmId } = useProfile();
  const camera = useRef<CameraView>(null);
  const [permission, requestPermission] = useCameraPermissions();
  const [facing, setFacing] = useState<CameraType>('back');
  const [torch, setTorch] = useState(false);
  const [cow, setCow] = useState<Cow | null>(null);
  const [picking, setPicking] = useState(true);
  const [shot, setShot] = useState<Shot | null>(null);

  const preview = useMutation({
    mutationFn: async ({ cattleId, photo, key }: Shot & { cattleId: string }) =>
      previewDiagnosis(farmId, cattleId, await preparePhoto(photo), key),
    onSuccess: () => successFeedback(),
    onError: () => errorFeedback(),
  });
  const save = useMutation({
    mutationFn: (previewId: string) => saveDiagnosis(farmId, previewId),
    onSuccess: () => successFeedback(),
    onError: () => errorFeedback(),
  });

  const send = (next: Shot) => {
    if (!cow) return;
    setShot(next);
    save.reset();
    preview.mutate({ ...next, cattleId: cow.id });
  };

  const capture = async () => {
    if (!cow) return setPicking(true);
    tapFeedback();
    const pic = await camera.current?.takePictureAsync({ quality: 0.9 });
    if (pic)
      send({ photo: { uri: pic.uri, width: pic.width, height: pic.height }, key: scanKey() });
  };

  const fromLibrary = async () => {
    if (!cow) return setPicking(true);
    const res = await ImagePicker.launchImageLibraryAsync({ mediaTypes: ['images'], quality: 1 });
    const asset = res.canceled ? null : res.assets[0];
    if (asset)
      send({ photo: { uri: asset.uri, width: asset.width, height: asset.height }, key: scanKey() });
  };

  const retake = () => {
    setShot(null);
    preview.reset();
    save.reset();
  };

  const close = () => (router.canGoBack() ? router.back() : router.replace('/home'));

  const canUseCamera = permission?.granted === true;

  return (
    <View style={{ flex: 1, backgroundColor: '#000' }}>
      <StatusBar style="light" />

      {shot ? (
        <Image
          source={{ uri: shot.photo.uri }}
          resizeMode="cover"
          style={{ position: 'absolute', top: 0, right: 0, bottom: 0, left: 0 }}
        />
      ) : canUseCamera ? (
        <CameraView
          ref={camera}
          facing={facing}
          enableTorch={torch}
          animateShutter
          style={{ position: 'absolute', top: 0, right: 0, bottom: 0, left: 0 }}
        />
      ) : (
        <View
          style={{
            flex: 1,
            justifyContent: 'center',
            paddingHorizontal: u(28),
            gap: u(16),
          }}
        >
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 18, 25), { color: '#fff', textAlign: 'center' }]}
          >
            Cần quyền camera để chụp vùng da của bò.
          </Text>
          {permission?.canAskAgain !== false && (
            <PrimaryButton
              label="Cho phép dùng camera"
              onPress={() => void requestPermission()}
              style={{ backgroundColor: colors.brand }}
            />
          )}
        </View>
      )}

      {/* Top: cow chip on the left, torch and close on the right. */}
      <View
        style={{
          position: 'absolute',
          top: top(56),
          left: u(16),
          right: u(16),
          flexDirection: 'row',
          alignItems: 'center',
          gap: u(10),
        }}
      >
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={cow ? `Bò ${cow.code}, đổi bò` : 'Chọn bò'}
          onPress={() => setPicking(true)}
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(8),
            height: u(40),
            paddingLeft: u(6),
            paddingRight: u(12),
            borderRadius: u(20),
            backgroundColor: GLASS,
          }}
        >
          <View
            style={{
              paddingHorizontal: u(8),
              height: u(28),
              borderRadius: u(14),
              justifyContent: 'center',
              backgroundColor: '#facc15',
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(13), fontWeight: '800', color: '#1c1917' }}
            >
              {cow ? cow.code : 'Chọn bò'}
            </Text>
          </View>
          <ChevronDown size={u(16)} strokeWidth={2.2} color="#fff" />
        </Pressable>
        <View style={{ flex: 1 }} />
        {!shot && canUseCamera && (
          <RoundButton
            label={torch ? 'Tắt đèn' : 'Bật đèn'}
            onPress={() => setTorch((t) => !t)}
            size={u(44)}
          >
            {torch ? (
              <Zap size={u(20)} strokeWidth={2} color="#facc15" fill="#facc15" />
            ) : (
              <ZapOff size={u(20)} strokeWidth={2} color="#fff" />
            )}
          </RoundButton>
        )}
        <RoundButton label="Đóng" onPress={close} size={u(44)}>
          <X size={u(22)} strokeWidth={2} color="#fff" />
        </RoundButton>
      </View>

      {!shot && canUseCamera && <Frame />}

      {/* Bottom: shutter bar while aiming, the verdict once a photo is sent. */}
      <View style={{ position: 'absolute', left: 0, right: 0, bottom: bottom(34) + u(16) }}>
        {!shot ? (
          <View
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              justifyContent: 'space-around',
            }}
          >
            <RoundButton label="Chọn ảnh có sẵn" onPress={() => void fromLibrary()} size={u(52)}>
              <ImageIcon size={u(22)} strokeWidth={1.8} color="#fff" />
            </RoundButton>
            <Pressable
              accessibilityRole="button"
              accessibilityLabel="Chụp"
              disabled={!canUseCamera}
              onPress={() => void capture()}
              style={{
                width: u(78),
                height: u(78),
                borderRadius: u(39),
                borderWidth: u(4),
                borderColor: '#fff',
                alignItems: 'center',
                justifyContent: 'center',
                opacity: canUseCamera ? 1 : 0.4,
              }}
            >
              <View
                style={{
                  width: u(62),
                  height: u(62),
                  borderRadius: u(31),
                  backgroundColor: '#fff',
                }}
              />
            </Pressable>
            <RoundButton
              label="Đổi camera"
              onPress={() => setFacing((f) => (f === 'back' ? 'front' : 'back'))}
              size={u(52)}
            >
              <SwitchCamera size={u(22)} strokeWidth={1.8} color="#fff" />
            </RoundButton>
          </View>
        ) : preview.isPending ? (
          <PendingCard />
        ) : preview.isError ? (
          <ErrorCard
            message={scanError(preview.error)}
            onRetake={retake}
            onRetry={() => send(shot)}
          />
        ) : preview.data && cow ? (
          <ResultCard
            preview={preview.data}
            cowCode={cow.code}
            saving={save.isPending}
            saved={save.isSuccess}
            onRetake={retake}
            onSave={() => save.mutate(preview.data.id)}
          />
        ) : null}
        {save.isError && (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 13, 18), { marginTop: u(8), textAlign: 'center', color: '#fecdd3' }]}
          >
            {scanError(save.error)}
          </Text>
        )}
      </View>

      <CowPicker
        farmId={farmId}
        open={picking}
        selectedId={cow?.id ?? null}
        onPick={(next) => {
          setCow(next);
          setPicking(false);
          if (shot) retake();
        }}
        onClose={() => setPicking(false)}
      />
    </View>
  );
}

/** Four white corners marking where the sore should sit, with the canvas's framing hint. */
function Frame() {
  const { u } = useDesign();
  const size = u(260);
  const arm = u(34);
  const line = 3;
  const corner = (v: 'top' | 'bottom', h: 'left' | 'right') => ({
    position: 'absolute' as const,
    [v]: 0,
    [h]: 0,
    width: arm,
    height: arm,
    borderColor: '#fff',
    [`border${v === 'top' ? 'Top' : 'Bottom'}Width`]: line,
    [`border${h === 'left' ? 'Left' : 'Right'}Width`]: line,
    [`border${v === 'top' ? 'Top' : 'Bottom'}${h === 'left' ? 'Left' : 'Right'}Radius`]: u(14),
  });
  return (
    <View
      pointerEvents="none"
      style={{
        position: 'absolute',
        top: 0,
        right: 0,
        bottom: 0,
        left: 0,
        alignItems: 'center',
        justifyContent: 'center',
        paddingBottom: u(40),
      }}
    >
      <View style={{ width: size, height: size }}>
        <View style={corner('top', 'left')} />
        <View style={corner('top', 'right')} />
        <View style={corner('bottom', 'left')} />
        <View style={corner('bottom', 'right')} />
      </View>
      <View
        style={{
          marginTop: u(18),
          paddingHorizontal: u(14),
          paddingVertical: u(8),
          borderRadius: u(16),
          backgroundColor: GLASS,
          maxWidth: u(320),
        }}
      >
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[type(u, 13, 18), { color: '#fff', textAlign: 'center' }]}
        >
          Chụp gần chỗ da bất thường, cách 30–50 cm, đủ sáng
        </Text>
      </View>
    </View>
  );
}

function RoundButton({
  label,
  onPress,
  size,
  children,
}: {
  label: string;
  onPress: () => void;
  size: number;
  children: React.ReactNode;
}) {
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      onPress={onPress}
      style={{
        width: Math.max(44, size),
        height: Math.max(44, size),
        borderRadius: size,
        alignItems: 'center',
        justifyContent: 'center',
        backgroundColor: GLASS,
      }}
    >
      {children}
    </Pressable>
  );
}
