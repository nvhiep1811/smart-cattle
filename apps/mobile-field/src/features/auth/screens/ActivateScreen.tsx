import { t as ui } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { CameraView, useCameraPermissions, type BarcodeScanningResult } from 'expo-camera';
import { LinearGradient } from 'expo-linear-gradient';
import { useFocusEffect, useRouter } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { Camera, Settings, Zap, ZapOff } from 'lucide-react-native';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Linking, Platform, Pressable, ScrollView, Text, TextInput, View } from 'react-native';
import Animated, {
  Easing,
  useAnimatedStyle,
  useSharedValue,
  withRepeat,
  withSequence,
  withTiming,
} from 'react-native-reanimated';
import { ApiError } from '@/api/errors';
import { BackButton, KeyboardAwareView, PrimaryButton } from '@/components/ui';
import { errorFeedback, fade, rise, successFeedback } from '@/utils/motion';
import { useKeyboardOpen } from '@/hooks/useKeyboardOverlap';
import { useKeyboardScroll } from '@/hooks/useKeyboardScroll';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { previewActivation } from '@/api/auth.api';
import { CODE_LENGTH, cleanCode, codeFromScan, formatCode } from '../utils/activationCode';
import { setPendingActivation } from '../utils/pendingActivation';

function previewError(err: unknown): string {
  if (err instanceof ApiError) {
    if (err.status === 400 || err.status === 404 || err.status === 410)
      return ui`Mã không đúng, đã dùng hoặc đã hết hạn. Nhờ chủ trại cấp mã mới.`;
    if (err.status === 429) return ui`Thử quá nhiều lần. Đợi một phút rồi thử lại.`;
    return err.message;
  }
  return ui`Không kiểm tra được mã. Thử lại sau.`;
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
  const { t: tr } = useLingui();
  const router = useRouter();
  const d = useDesign();
  const { scrollRef, onScroll } = useKeyboardScroll();
  const keyboardOpen = useKeyboardOpen();
  const { u } = d;
  const [permission, requestPermission] = useCameraPermissions();
  const [focused, setFocused] = useState(true);
  const [torch, setTorch] = useState(false);
  const [code, setCode] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const handled = useRef<string | null>(null);

  useFocusEffect(
    useCallback(() => {
      setFocused(true);
      return () => {
        setFocused(false);
        setTorch(false);
      };
    }, []),
  );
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

  const panel = keyboardOpen ? d.safeTop + u(92) : d.top(440);
  const corner = u(36);
  const canOpenSettings = permission?.status === 'denied' && permission?.canAskAgain === false;
  const canScan = focused && permission?.granted === true;
  const cameraActive = canScan && !keyboardOpen;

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
    <KeyboardAwareView style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="light" />
      <ScrollView
        ref={scrollRef}
        contentContainerStyle={{ flexGrow: 1 }}
        keyboardShouldPersistTaps="handled"
        keyboardDismissMode={Platform.OS === 'ios' ? 'interactive' : 'on-drag'}
        onScroll={onScroll}
        scrollEventThrottle={16}
        bounces={false}
      >
        {/* Canvas: dark viewfinder at top, collapses gently when keyboard opens so input + CTA stay visible. */}
        <View
          style={{
            height: panel,
            borderBottomLeftRadius: u(32),
            borderBottomRightRadius: u(32),
            overflow: 'hidden',
            backgroundColor: colors.forest,
          }}
        >
          {cameraActive ? (
            <CameraView
              style={{ flex: 1 }}
              facing="back"
              enableTorch={torch}
              barcodeScannerSettings={{ barcodeTypes: ['qr'] }}
              onBarcodeScanned={busy ? undefined : onScan}
            />
          ) : keyboardOpen ? (
            <View
              style={{
                flex: 1,
                justifyContent: 'flex-end',
                alignItems: 'center',
                paddingBottom: u(16),
                paddingTop: d.safeTop + u(16),
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[type(u, 14, 18), { color: 'rgba(255,255,255,0.82)' }]}
              >
                {tr`Đang nhập mã kích hoạt 8 ký tự`}
              </Text>
            </View>
          ) : (
            <View
              style={{
                flex: 1,
                alignItems: 'center',
                justifyContent: 'center',
                gap: u(14),
                paddingHorizontal: u(48),
                paddingTop: d.safeTop + u(28),
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[type(u, 15, 20), { color: 'rgba(255,255,255,0.88)', textAlign: 'center' }]}
              >
                {canOpenSettings
                  ? tr`Quyền camera đang tắt. Mở Cài đặt để bật camera quét mã QR, hoặc nhập mã 8 ký tự bên dưới.`
                  : tr`Cho phép camera để quét mã QR trên phiếu kích hoạt.`}
              </Text>
              <Pressable
                accessibilityRole="button"
                onPress={() =>
                  canOpenSettings ? void Linking.openSettings() : void requestPermission()
                }
                style={{
                  flexDirection: 'row',
                  alignItems: 'center',
                  gap: u(8),
                  minHeight: 48,
                  paddingHorizontal: u(18),
                  borderRadius: 999,
                  backgroundColor: 'rgba(255,255,255,0.16)',
                  borderWidth: 1,
                  borderColor: 'rgba(255,255,255,0.32)',
                }}
              >
                {canOpenSettings ? (
                  <Settings size={u(18)} strokeWidth={1.8} color="#fff" />
                ) : (
                  <Camera size={u(18)} strokeWidth={1.8} color="#fff" />
                )}
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[type(u, 15, 20), { color: '#fff', fontWeight: '500' }]}
                >
                  {canOpenSettings ? tr`Mở Cài đặt` : tr`Bật camera`}
                </Text>
              </Pressable>
            </View>
          )}
          <LinearGradient
            pointerEvents="none"
            colors={['rgba(0,0,0,0.34)', 'rgba(0,0,0,0)']}
            style={{ position: 'absolute', left: 0, right: 0, top: 0, height: d.safeTop + u(64) }}
          />
          {!keyboardOpen && (
            <>
              <View
                pointerEvents="none"
                style={[
                  cornerBase,
                  {
                    left: u(56),
                    top: d.safeTop + u(60),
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
                    top: d.safeTop + u(60),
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
                    bottom: u(48),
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
                    bottom: u(48),
                    borderRightWidth: 3,
                    borderBottomWidth: 3,
                    borderBottomRightRadius: u(14),
                  },
                ]}
              />
              {canScan && <ScanBar left={u(62)} top={d.safeTop + u(200)} span={d.width - u(124)} />}
            </>
          )}
        </View>

        {/* Canvas: title, code field, and action pinned cleanly above bottom safe area / keyboard. */}
        <View
          style={{
            flex: 1,
            paddingHorizontal: u(24),
            paddingTop: u(20),
            paddingBottom: keyboardOpen ? u(16) : d.bottom(36),
          }}
        >
          <Animated.Text
            entering={rise(0)}
            accessibilityRole="header"
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 36, 42, -0.03), { color: colors.brandInk }]}
          >
            {tr`Kích hoạt`}
          </Animated.Text>
          <Animated.Text
            entering={rise(1)}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 15, 20), { marginTop: u(6), color: colors.inkMuted }]}
          >
            {tr`Quét mã QR hoặc gõ mã 8 ký tự trên phiếu`}
          </Animated.Text>
          <Animated.View entering={rise(2)}>
            <Animated.View
              style={[
                {
                  marginTop: u(18),
                  padding: 4,
                  borderRadius: u(16) + 4,
                  backgroundColor: error ? 'rgba(190,18,60,0.10)' : 'rgba(0,112,74,0.10)',
                },
                shakeStyle,
              ]}
            >
              <TextInput
                accessibilityLabel={tr`Mã kích hoạt`}
                accessibilityHint={tr`8 ký tự trên phiếu chủ trại đưa`}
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
                placeholderTextColor="#7c8781"
                selectionColor={colors.amber}
                maxFontSizeMultiplier={1.1}
                style={{
                  minHeight: Math.max(58, u(64)),
                  borderRadius: u(16),
                  backgroundColor: '#fff',
                  borderWidth: 1.5,
                  borderColor: error ? colors.danger : colors.brandInk,
                  textAlign: 'center',
                  textAlignVertical: 'center',
                  includeFontPadding: false,
                  fontVariant: ['tabular-nums'],
                  fontSize: u(26),
                  fontWeight: '600',
                  letterSpacing: u(26) * 0.14,
                  color: colors.ink,
                  paddingHorizontal: u(12),
                  paddingVertical: u(10),
                }}
              />
            </Animated.View>
          </Animated.View>
          {error && (
            <Animated.Text
              entering={fade()}
              accessibilityLiveRegion="polite"
              maxFontSizeMultiplier={MAX_SCALE}
              style={[type(u, 15, 19), { marginTop: u(10), color: colors.danger }]}
            >
              {error}
            </Animated.Text>
          )}
          <View style={{ flex: 1, minHeight: u(16) }} />
          <PrimaryButton
            label={tr`Tiếp tục`}
            onPress={() => void submit()}
            loading={busy}
            disabled={code.length !== CODE_LENGTH}
          />
        </View>
      </ScrollView>
      <BackButton
        light
        onPress={() => (router.canGoBack() ? router.back() : router.replace('/login'))}
      />
      {cameraActive && (
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={torch ? tr`Tắt đèn pin` : tr`Bật đèn pin`}
          onPress={() => setTorch((v) => !v)}
          hitSlop={8}
          style={{
            position: 'absolute',
            right: u(16),
            top: d.safeTop + u(8),
            width: 48,
            height: 48,
            borderRadius: 24,
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: 'rgba(0,0,0,0.36)',
            zIndex: 20,
          }}
        >
          {torch ? (
            <Zap size={u(20)} strokeWidth={2} color="#facc15" fill="#facc15" />
          ) : (
            <ZapOff size={u(20)} strokeWidth={2} color="#fff" />
          )}
        </Pressable>
      )}
    </KeyboardAwareView>
  );
}
