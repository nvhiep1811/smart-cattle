import { CameraView, useCameraPermissions, type BarcodeScanningResult } from 'expo-camera';
import { LinearGradient } from 'expo-linear-gradient';
import { useRouter } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { Camera } from 'lucide-react-native';
import { useEffect, useRef, useState } from 'react';
import {
  KeyboardAvoidingView,
  Platform,
  Pressable,
  ScrollView,
  Text,
  TextInput,
  View,
} from 'react-native';
import Animated, {
  Easing,
  useAnimatedStyle,
  useSharedValue,
  withRepeat,
  withSequence,
  withTiming,
} from 'react-native-reanimated';
import { ApiError } from '@/api/errors';
import { BackButton, PrimaryButton } from '@/components/ui';
import { errorFeedback, fade, rise, successFeedback } from '@/utils/motion';
import { useKeyboardScroll } from '@/hooks/useKeyboardScroll';
import { colors, mono, serif, MAX_SCALE, type, useDesign } from '@/theme';
import { previewActivation } from '@/api/auth.api';
import { CODE_LENGTH, cleanCode, codeFromScan, formatCode } from '../utils/activationCode';
import { setPendingActivation } from '../utils/pendingActivation';

function previewError(err: unknown): string {
  if (err instanceof ApiError) {
    if (err.status === 400 || err.status === 404 || err.status === 410)
      return 'Mã không đúng, đã dùng hoặc đã hết hạn. Nhờ chủ trại cấp mã mới.';
    if (err.status === 429) return 'Thử quá nhiều lần. Đợi một phút rồi thử lại.';
    return err.message;
  }
  return 'Không kiểm tra được mã. Thử lại sau.';
}

/** Canvas: a mint bar at y 276 that breathes between 38% and 74% wide. */
function ScanBar({ left, top, span }: { left: number; top: number; span: number }) {
  const t = useSharedValue(0);
  useEffect(() => {
    t.value = withRepeat(
      withTiming(1, { duration: 1800, easing: Easing.inOut(Easing.quad) }),
      -1,
      true,
    );
  }, [t]);
  const style = useAnimatedStyle(() => ({ width: span * (0.38 + 0.36 * t.value) }));
  return (
    <Animated.View
      pointerEvents="none"
      style={[
        {
          position: 'absolute',
          left,
          top,
          height: 2,
          borderRadius: 2,
          backgroundColor: colors.mint,
          shadowColor: colors.mint,
          shadowOpacity: 0.6,
          shadowRadius: 8,
        },
        style,
      ]}
    />
  );
}

/** First sign-in: scan the QR on the owner's slip or type its 8-character code. */
export function ActivateScreen() {
  const router = useRouter();
  const d = useDesign();
  const scrollRef = useKeyboardScroll();
  const { u } = d;
  const [permission, requestPermission] = useCameraPermissions();
  const [code, setCode] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const handled = useRef<string | null>(null);
  // A wrong code shakes the field, the way a lock refuses a key.
  const shakeX = useSharedValue(0);
  const shakeStyle = useAnimatedStyle(() => ({ transform: [{ translateX: shakeX.value }] }));
  const shake = () => {
    errorFeedback();
    shakeX.set(
      withSequence(
        withTiming(-10, { duration: 45 }),
        withRepeat(withTiming(10, { duration: 70 }), 4, true),
        withTiming(0, { duration: 45 }),
      ),
    );
  };

  const panel = d.top(468);
  const corner = u(36);

  const submit = async (value = code) => {
    if (value.length !== CODE_LENGTH || busy) return;
    setBusy(true);
    setError(null);
    try {
      const preview = await previewActivation(value);
      setPendingActivation({ ...preview, code: value });
      successFeedback();
      router.push('/set-password');
    } catch (err) {
      shake();
      setError(previewError(err));
      handled.current = null;
    } finally {
      setBusy(false);
    }
  };

  const onScan = ({ data }: BarcodeScanningResult) => {
    const scanned = codeFromScan(data);
    if (!scanned || handled.current === scanned || busy) return;
    handled.current = scanned;
    setCode(scanned);
    void submit(scanned);
  };

  const cornerBase = {
    position: 'absolute',
    width: corner,
    height: corner,
    borderColor: '#fff',
  } as const;

  return (
    <KeyboardAvoidingView
      style={{ flex: 1, backgroundColor: colors.ground }}
      behavior={Platform.OS === 'ios' ? 'padding' : undefined}
    >
      <StatusBar style="light" />
      <ScrollView
        ref={scrollRef}
        contentContainerStyle={{ minHeight: d.height }}
        keyboardShouldPersistTaps="handled"
        bounces={false}
      >
        {/* Canvas: the top 468 is the dark viewfinder, rounded 36 at the bottom. */}
        <View
          style={{
            height: panel,
            borderBottomLeftRadius: u(36),
            borderBottomRightRadius: u(36),
            overflow: 'hidden',
            backgroundColor: colors.forest,
          }}
        >
          {permission?.granted ? (
            <CameraView
              style={{ flex: 1 }}
              facing="back"
              barcodeScannerSettings={{ barcodeTypes: ['qr'] }}
              onBarcodeScanned={busy ? undefined : onScan}
            />
          ) : (
            <View
              style={{
                flex: 1,
                alignItems: 'center',
                justifyContent: 'center',
                gap: u(14),
                paddingHorizontal: u(64),
                paddingTop: d.top(60) - u(60),
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[type(u, 15, 20), { color: 'rgba(255,255,255,0.82)', textAlign: 'center' }]}
              >
                Cho phép camera để quét mã QR trên phiếu kích hoạt.
              </Text>
              <Pressable
                accessibilityRole="button"
                onPress={requestPermission}
                style={{
                  flexDirection: 'row',
                  alignItems: 'center',
                  gap: u(8),
                  minHeight: 44,
                  paddingHorizontal: u(16),
                  borderRadius: 999,
                  backgroundColor: 'rgba(255,255,255,0.14)',
                  borderWidth: 1,
                  borderColor: 'rgba(255,255,255,0.28)',
                }}
              >
                <Camera size={u(18)} strokeWidth={1.8} color="#fff" />
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[type(u, 15, 20), { color: '#fff', fontWeight: '600' }]}
                >
                  Bật camera
                </Text>
              </Pressable>
            </View>
          )}
          <LinearGradient
            pointerEvents="none"
            colors={['rgba(0,0,0,0.28)', 'rgba(0,0,0,0)']}
            style={{ position: 'absolute', left: 0, right: 0, top: 0, height: d.top(140) }}
          />
          <View
            pointerEvents="none"
            style={[
              cornerBase,
              {
                left: u(56),
                top: d.top(104),
                borderLeftWidth: 3,
                borderTopWidth: 3,
                borderTopLeftRadius: u(14),
              },
            ]}
          />
          <View
            pointerEvents="none"
            style={[
              cornerBase,
              {
                right: u(56),
                top: d.top(104),
                borderRightWidth: 3,
                borderTopWidth: 3,
                borderTopRightRadius: u(14),
              },
            ]}
          />
          <View
            pointerEvents="none"
            style={[
              cornerBase,
              {
                left: u(56),
                bottom: u(60),
                borderLeftWidth: 3,
                borderBottomWidth: 3,
                borderBottomLeftRadius: u(14),
              },
            ]}
          />
          <View
            pointerEvents="none"
            style={[
              cornerBase,
              {
                right: u(56),
                bottom: u(60),
                borderRightWidth: 3,
                borderBottomWidth: 3,
                borderBottomRightRadius: u(14),
              },
            ]}
          />
          {permission?.granted && <ScanBar left={u(62)} top={d.top(276)} span={d.width - u(124)} />}
        </View>
        <BackButton
          light
          onPress={() => (router.canGoBack() ? router.back() : router.replace('/login'))}
        />

        {/* Canvas: title at y 492, code field, and the action pinned 36 from the bottom. */}
        <View
          style={{
            flex: 1,
            paddingHorizontal: u(28),
            paddingTop: d.top(492) - panel,
            paddingBottom: d.bottom(36),
          }}
        >
          <Animated.Text
            entering={rise(0)}
            accessibilityRole="header"
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 38, 42, -0.03), { fontFamily: serif, color: colors.brandInk }]}
          >
            Kích hoạt
          </Animated.Text>
          <Animated.Text
            entering={rise(1)}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 15, 20), { marginTop: u(6), color: colors.inkMuted }]}
          >
            Quét mã QR hoặc gõ mã trên phiếu
          </Animated.Text>
          <Animated.View entering={rise(2)}>
            <Animated.View
              style={[
                {
                  marginTop: u(20) - 4,
                  padding: 4,
                  borderRadius: u(16) + 4,
                  backgroundColor: error ? 'rgba(190,18,60,0.10)' : 'rgba(0,112,74,0.10)',
                },
                shakeStyle,
              ]}
            >
              <TextInput
                accessibilityLabel="Mã kích hoạt"
                accessibilityHint="8 ký tự trên phiếu chủ trại đưa"
                value={formatCode(code)}
                onChangeText={(text) => {
                  setCode(cleanCode(text));
                  setError(null);
                }}
                autoCapitalize="characters"
                autoCorrect={false}
                autoComplete="off"
                maxLength={CODE_LENGTH + 1}
                returnKeyType="go"
                onSubmitEditing={() => void submit()}
                placeholder="XXXX-XXXX"
                placeholderTextColor="#c4ccc7"
                selectionColor={colors.amber}
                maxFontSizeMultiplier={1.1}
                style={{
                  height: u(66),
                  borderRadius: u(16),
                  backgroundColor: '#fff',
                  borderWidth: 1.5,
                  borderColor: error ? colors.danger : colors.brandInk,
                  textAlign: 'center',
                  fontFamily: mono,
                  fontSize: u(28),
                  fontWeight: '600',
                  letterSpacing: u(28) * 0.16,
                  color: colors.ink,
                  paddingVertical: 0,
                }}
              />
            </Animated.View>
          </Animated.View>
          {error && (
            <Animated.Text
              entering={fade()}
              accessibilityLiveRegion="polite"
              maxFontSizeMultiplier={MAX_SCALE}
              style={[type(u, 14, 19), { marginTop: u(10), color: colors.danger }]}
            >
              {error}
            </Animated.Text>
          )}
          <View style={{ flex: 1, minHeight: u(20) }} />
          <PrimaryButton
            label="Tiếp tục"
            onPress={() => void submit()}
            loading={busy}
            disabled={code.length !== CODE_LENGTH}
          />
        </View>
      </ScrollView>
    </KeyboardAvoidingView>
  );
}
