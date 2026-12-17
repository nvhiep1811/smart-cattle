import { CameraView } from 'expo-camera';
import { useLingui } from '@lingui/react/macro';
import { Image } from 'expo-image';
import { router, useFocusEffect, useLocalSearchParams } from 'expo-router';
import { ChevronDown, Image as ImageIcon, SwitchCamera, X, Zap, ZapOff } from 'lucide-react-native';
import { useCallback, useState } from 'react';
import { ActivityIndicator, Pressable, Text, View } from 'react-native';
import { MAX_SCALE, type, useDesign } from '@/theme';
import { AiQuotaNotice } from '@/components/AiQuotaNotice';
import { isQuotaError } from '@/utils/aiQuota';
import { CameraPermission } from '@/components/ui';
import { CowPicker } from '../components/CowPicker';
import { requiresNewScanPhoto, scanError } from '../utils/labels';
import { ErrorCard, PendingCard, ResultCard } from '../components/ResultCard';
import { useScanWorkflow } from '../hooks/useScanWorkflow';

const GLASS = 'rgba(0,0,0,0.42)';

/**
 * Canvas "Quét da": full-screen camera, the cow in a chip at the top left, a corner frame with
 * a framing hint, and a shutter bar. The photo goes through core to the skin model; nothing is
 * kept until the worker sends it to the owner, whose acceptance puts it in the cow's record.
 * Each send to the model uses one AI scan of the farm.
 */
type Opened = { cattleId?: string; code?: string; taskId?: string };

type ScanProps = { keepScan: typeof import('@/features/health').keepScan };

export function ScanScreen({ keepScan }: ScanProps) {
  // Opened for a cow (its "Làm việc"), or for a returned Quét da AI work to scan again. The tabs keep the screen
  // mounted, so another cow or work starts it over.
  const opened = useLocalSearchParams<Opened>();
  return (
    <Scan
      key={`${opened.cattleId ?? ''}:${opened.taskId ?? ''}`}
      opened={opened}
      keepScan={keepScan}
    />
  );
}

function Scan({ opened, keepScan }: ScanProps & { opened: Opened }) {
  const { t } = useLingui();
  const { u, safeTop, safeBottom } = useDesign();
  const [focused, setFocused] = useState(true);

  const {
    farmId,
    camera,
    permission,
    requestPermission,
    facing,
    setFacing,
    torch,
    setTorch,
    cow,
    picking,
    setPicking,
    shot,
    setShot,
    capturing,
    waiting,
    preview,
    toReadings,
    send,
    capture,
    fromLibrary,
    pickCow,
    closePicker,
  } = useScanWorkflow(keepScan, opened);

  useFocusEffect(
    useCallback(() => {
      setFocused(true);
      return () => {
        setFocused(false);
        setTorch(false);
      };
    }, [setTorch]),
  );

  const retake = () => {
    setShot(null);
    preview.reset();
  };

  const close = () => (router.canGoBack() ? router.back() : router.replace('/home'));

  const canUseCamera = focused && permission?.granted === true;
  const canOpenSettings = permission?.status === 'denied' && permission?.canAskAgain === false;
  // The photo on screen: the one sent, or the one waiting for its cow.
  const still = shot ?? waiting;
  const pickerOpen = picking && focused;

  const cowCode = cow?.code;
  return (
    <View style={{ flex: 1, backgroundColor: '#000' }}>
      <View
        style={{ flex: 1 }}
        importantForAccessibility={pickerOpen ? 'no-hide-descendants' : 'auto'}
      >
        {still ? (
          <Image
            source={{ uri: still.photo.uri }}
            contentFit="cover"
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
          <CameraPermission
            message={
              canOpenSettings
                ? t`Quyền camera đang tắt. Mở Cài đặt để bật camera, hoặc chọn ảnh có sẵn từ thư viện.`
                : t`Cần quyền camera để chụp vùng da của bò.`
            }
            canOpenSettings={canOpenSettings}
            onAllow={() => void requestPermission()}
          />
        )}

        {/* Top: cow chip on the left, torch and close on the right, cleared below status bar. */}
        <View
          style={{
            position: 'absolute',
            top: safeTop + u(10),
            left: u(16),
            right: u(16),
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(10),
          }}
        >
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={cow ? t`Bò ${cowCode}, đổi bò` : t`Chọn bò`}
            onPress={() => setPicking(true)}
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              gap: u(8),
              minHeight: 48,
              flexShrink: 1,
              paddingLeft: u(6),
              paddingRight: u(12),
              borderRadius: u(20),
              backgroundColor: GLASS,
            }}
          >
            <View
              style={{
                paddingHorizontal: u(8),
                minHeight: u(28),
                flexShrink: 1,
                paddingVertical: u(3),
                borderRadius: u(14),
                justifyContent: 'center',
                backgroundColor: '#facc15',
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(13), fontWeight: '600', color: '#1c1917' }}
              >
                {cow ? cow.code : t`Chọn bò`}
              </Text>
            </View>
            <ChevronDown size={u(16)} strokeWidth={2.2} color="#fff" />
          </Pressable>
          <View style={{ flex: 1 }} />
          {!still && canUseCamera && (
            <RoundButton
              label={torch ? t`Tắt đèn` : t`Bật đèn`}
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
          <RoundButton label={t`Đóng`} onPress={close} size={u(44)}>
            <X size={u(22)} strokeWidth={2} color="#fff" />
          </RoundButton>
        </View>

        {!still && canUseCamera && <Frame />}

        {/* Bottom: shutter bar while aiming, cleared above bottom safe area / 3-button nav bar. */}
        <View style={{ position: 'absolute', left: 0, right: 0, bottom: safeBottom + u(12) }}>
          {!shot ? (
            <View
              style={{
                flexDirection: 'row',
                alignItems: 'center',
                justifyContent: 'space-around',
              }}
            >
              <RoundButton
                label={t`Chọn ảnh có sẵn`}
                onPress={() => void fromLibrary()}
                size={u(52)}
              >
                <ImageIcon size={u(22)} strokeWidth={1.8} color="#fff" />
              </RoundButton>
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={t`Chụp`}
                disabled={!canUseCamera || capturing}
                onPress={() => void capture()}
                style={{
                  width: u(78),
                  height: u(78),
                  borderRadius: u(39),
                  borderWidth: u(4),
                  borderColor: '#fff',
                  alignItems: 'center',
                  justifyContent: 'center',
                  opacity: canUseCamera && !capturing ? 1 : 0.45,
                }}
              >
                {capturing ? (
                  <ActivityIndicator color="#fff" />
                ) : (
                  <View
                    style={{
                      width: u(62),
                      height: u(62),
                      borderRadius: u(31),
                      backgroundColor: '#fff',
                    }}
                  />
                )}
              </Pressable>
              <RoundButton
                label={t`Đổi camera`}
                onPress={() => setFacing((f) => (f === 'back' ? 'front' : 'back'))}
                size={u(52)}
              >
                <SwitchCamera size={u(22)} strokeWidth={1.8} color="#fff" />
              </RoundButton>
            </View>
          ) : preview.isPending ? (
            <PendingCard />
          ) : preview.isError && isQuotaError(preview.error) ? (
            <View style={{ paddingHorizontal: u(16) }}>
              <AiQuotaNotice meter="VISION" onDismiss={retake} onRetry={() => send(shot)} />
            </View>
          ) : preview.isError ? (
            <ErrorCard
              message={scanError(preview.error)}
              onRetake={retake}
              onRetry={requiresNewScanPhoto(preview.error) ? undefined : () => send(shot)}
            />
          ) : preview.data && cow ? (
            <ResultCard
              preview={preview.data}
              cowCode={cow.code}
              onRetake={retake}
              onNext={toReadings}
            />
          ) : null}
        </View>
      </View>
      <CowPicker
        farmId={farmId}
        open={pickerOpen}
        selectedId={cow?.id ?? null}
        onPick={(next) => {
          if (!pickCow(next) && shot) retake();
        }}
        onClose={closePicker}
      />
    </View>
  );
}

/** Four white corners marking where the sore should sit, with the canvas's framing hint. */
function Frame() {
  const { t } = useLingui();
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
          {t`Chụp gần chỗ da bất thường, cách 30–50 cm, đủ sáng`}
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
        width: Math.max(48, size),
        height: Math.max(48, size),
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
