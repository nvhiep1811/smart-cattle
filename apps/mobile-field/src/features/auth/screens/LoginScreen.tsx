import { Image } from 'expo-image';
import { useFocusEffect, useRouter } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { useQueryClient } from '@tanstack/react-query';
import { Eye, EyeOff, LogOut, QrCode, ScanFace } from 'lucide-react-native';
import { useCallback, useEffect, useRef, useState } from 'react';
import {
  Alert,
  KeyboardAvoidingView,
  Platform,
  Pressable,
  ScrollView,
  Text,
  TextInput,
  type TextInputInstance,
  View,
} from 'react-native';
import Animated, { SlideInDown } from 'react-native-reanimated';
import Svg, { Circle } from 'react-native-svg';
import { ApiError } from '@/api/errors';
import { PrimaryButton } from '@/components/ui';
import { useKeyboardScroll } from '@/hooks/useKeyboardScroll';
import { prefetchHomeData } from '@/lib/homePrefetch';
import { errorFeedback, fade, pop, rise } from '@/utils/motion';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import {
  biometricEnabled,
  biometricLabel,
  forgetBiometricLogin,
  readBiometricLogin,
  saveBiometricLogin,
} from '../utils/biometric';
import { loginError } from '../utils/labels';
import { useSession } from '../hooks/session';

/** Left untouched this long, sign-in plays the intro, like a kiosk. */
const IDLE_MS = 3 * 60 * 1000;

/** Returning workers sign in with account + password (or Face ID); first-timers go to activation. */
export function LoginScreen() {
  const router = useRouter();
  const queryClient = useQueryClient();
  const d = useDesign();
  const scrollRef = useKeyboardScroll();
  const { u } = d;
  const { state, signIn } = useSession();
  const [account, setAccount] = useState('');
  const [password, setPassword] = useState('');
  const [shown, setShown] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [bio, setBio] = useState<{ label: string; enabled: boolean } | null>(null);
  const passwordRef = useRef<TextInputInstance>(null);
  const endedRemotely = state.status === 'signedOut' && state.endedRemotely;

  useEffect(() => {
    void (async () => {
      const label = await biometricLabel();
      if (label) setBio({ label, enabled: await biometricEnabled() });
    })();
  }, []);

  const username = account.trim();
  const ready = username.length > 0 && password.length > 0;

  const finish = () => router.replace('/home');

  const showIntro = useCallback(
    () => router.push({ pathname: '/intro', params: { replay: '1' } }),
    [router],
  );

  // Any touch or keystroke restarts the 3-minute clock; it only runs while this screen is shown.
  const idle = useRef<ReturnType<typeof setTimeout> | null>(null);
  const armIdle = useCallback(() => {
    if (idle.current) clearTimeout(idle.current);
    idle.current = setTimeout(showIntro, IDLE_MS);
  }, [showIntro]);
  useFocusEffect(
    useCallback(() => {
      armIdle();
      return () => {
        if (idle.current) clearTimeout(idle.current);
      };
    }, [armIdle]),
  );

  /** After a first password sign-in, offer Face ID / fingerprint for next time. */
  const offerBiometric = (creds: { username: string; password: string }) =>
    new Promise<void>((resolve) => {
      if (!bio || bio.enabled) return resolve();
      Alert.alert(`Dùng ${bio.label} cho lần sau?`, 'Đăng nhập nhanh, không phải gõ mật khẩu.', [
        { text: 'Để sau', style: 'cancel', onPress: () => resolve() },
        {
          text: 'Bật',
          onPress: () => void saveBiometricLogin(creds).finally(() => resolve()),
        },
      ]);
    });

  const submit = async () => {
    if (busy) return;
    // The button stays solid as drawn; an empty form explains itself instead of greying out.
    if (!ready) return setError('Nhập tài khoản và mật khẩu.');
    setBusy(true);
    setError(null);
    try {
      const profile = await signIn(username, password);
      // Warm today's tasks in parallel with any biometric prompt so Home renders live data on frame 0.
      const warm = prefetchHomeData(queryClient, profile);
      await offerBiometric({ username, password });
      await warm;
      finish();
    } catch (err) {
      errorFeedback();
      setError(loginError(err));
    } finally {
      setBusy(false);
    }
  };

  const quickSignIn = async () => {
    if (busy) return;
    const creds = await readBiometricLogin();
    if (!creds) return;
    setBusy(true);
    setError(null);
    try {
      const profile = await signIn(creds.username, creds.password);
      await prefetchHomeData(queryClient, profile);
      finish();
    } catch (err) {
      if (
        err instanceof ApiError &&
        (err.status === 401 || err.status === 400 || err.status === 403)
      ) {
        await forgetBiometricLogin();
        setBio((b) => (b ? { ...b, enabled: false } : b));
      }
      errorFeedback();
      setError(loginError(err));
    } finally {
      setBusy(false);
    }
  };

  const logo = u(112);
  // Canvas column is 104 wide; iOS's system face sets Vietnamese wider, so it may grow, never clip.
  const label = [type(u, 15, 20), { minWidth: u(104), flexShrink: 0, color: colors.inkSoft }];
  const input = {
    flex: 1,
    minWidth: 0,
    fontFamily: Platform.select({ ios: 'System', android: 'sans-serif', default: undefined }),
    fontWeight: '400' as const,
    fontSize: u(16),
    letterSpacing: 0,
    color: colors.ink,
    paddingVertical: 0,
  };
  const link = {
    minHeight: 44,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: u(8),
  } as const;

  return (
    <KeyboardAvoidingView
      style={{ flex: 1, backgroundColor: colors.brandDeep }}
      behavior={Platform.OS === 'ios' ? 'padding' : undefined}
      onStartShouldSetResponderCapture={() => {
        armIdle();
        return false;
      }}
    >
      <StatusBar style="light" />
      <ScrollView
        ref={scrollRef}
        contentContainerStyle={{ flexGrow: 1 }}
        keyboardShouldPersistTaps="handled"
        bounces={false}
      >
        {/* Canvas: logo, name and the sign-out notice centred on deep green, faint rings behind. */}
        <View
          style={{
            flex: 1,
            alignItems: 'center',
            justifyContent: 'center',
            gap: u(20),
            paddingTop: d.top(47 + 24),
            paddingBottom: u(24),
          }}
        >
          <Svg
            width={u(390)}
            height={u(420)}
            viewBox="0 0 390 420"
            style={{ position: 'absolute', top: 0, alignSelf: 'center' }}
            pointerEvents="none"
          >
            {[110, 160, 210, 260].map((r) => (
              <Circle
                key={r}
                cx={195}
                cy={200}
                r={r}
                stroke="#fff"
                strokeOpacity={0.06}
                fill="none"
              />
            ))}
          </Svg>
          <Animated.View
            entering={pop}
            style={{
              width: logo,
              height: logo,
              borderRadius: u(30),
              overflow: 'hidden',
              backgroundColor: '#fff',
              shadowColor: '#000',
              shadowOpacity: 0.35,
              shadowRadius: u(25),
              shadowOffset: { width: 0, height: u(20) },
              elevation: 10,
            }}
          >
            <Image
              source={require('@/assets/images/onboarding/cow-sketch.png')}
              accessibilityLabel="SmartCattle"
              contentFit="cover"
              style={{ width: logo, height: logo }}
            />
          </Animated.View>
          <Animated.Text
            entering={rise(1)}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 28, 34, -0.03), { fontWeight: '600', color: '#fff' }]}
          >
            SmartCattle
          </Animated.Text>
          {endedRemotely && (
            <Animated.View
              entering={fade(2)}
              accessibilityLiveRegion="polite"
              style={{
                flexDirection: 'row',
                alignItems: 'center',
                gap: u(8),
                marginTop: u(4),
                paddingVertical: u(9),
                paddingHorizontal: u(14),
                borderRadius: 999,
                backgroundColor: 'rgba(255,255,255,0.12)',
                borderWidth: 1,
                borderColor: 'rgba(255,255,255,0.22)',
              }}
            >
              <LogOut size={u(16)} strokeWidth={1.8} color="#fff" />
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[type(u, 13, 16), { fontWeight: '500', color: '#fff' }]}
              >
                Chủ trại đã đăng xuất máy này
              </Text>
            </Animated.View>
          )}
        </View>

        {/* Same spot as the splash's top action: replays the intro. */}
        <Pressable
          accessibilityRole="button"
          onPress={showIntro}
          hitSlop={8}
          style={{
            position: 'absolute',
            right: u(20),
            top: d.top(54),
            minHeight: 44,
            justifyContent: 'center',
            paddingHorizontal: u(8),
          }}
        >
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 15, 20), { fontWeight: '400', color: '#fff' }]}
          >
            Giới thiệu
          </Text>
        </Pressable>

        {/* Canvas: white sheet, 30/22/34 padding, 14 between items. Springs up on arrival. */}
        <Animated.View
          entering={SlideInDown.springify().damping(22).stiffness(150)}
          style={{
            gap: u(14),
            paddingTop: u(30),
            paddingHorizontal: u(22),
            paddingBottom: d.bottom(34),
            backgroundColor: '#fff',
            borderTopLeftRadius: u(32),
            borderTopRightRadius: u(32),
          }}
        >
          <View style={{ borderRadius: u(16), backgroundColor: colors.field, overflow: 'hidden' }}>
            <View
              style={{
                flexDirection: 'row',
                alignItems: 'center',
                gap: u(12),
                height: Math.max(48, u(56)),
                paddingHorizontal: u(16),
              }}
            >
              <Text maxFontSizeMultiplier={MAX_SCALE} style={label}>
                Tài khoản
              </Text>
              <TextInput
                accessibilityLabel="Tài khoản"
                value={account}
                onChangeText={(v) => {
                  setAccount(v);
                  armIdle();
                }}
                autoCapitalize="none"
                autoCorrect={false}
                autoComplete="username"
                textContentType="username"
                returnKeyType="next"
                onSubmitEditing={() => passwordRef.current?.focus()}
                placeholder="Tên đăng nhập / SĐT"
                placeholderTextColor="#a1a1aa"
                selectionColor={colors.brand}
                maxFontSizeMultiplier={MAX_SCALE}
                style={input}
              />
            </View>
            <View style={{ height: 1, marginLeft: u(16), backgroundColor: '#dfe5e1' }} />
            <View
              style={{
                flexDirection: 'row',
                alignItems: 'center',
                gap: u(12),
                height: Math.max(48, u(56)),
                paddingLeft: u(16),
                paddingRight: u(6),
              }}
            >
              <Text maxFontSizeMultiplier={MAX_SCALE} style={label}>
                Mật khẩu
              </Text>
              <TextInput
                ref={passwordRef}
                accessibilityLabel="Mật khẩu"
                value={password}
                placeholder="Nhập mật khẩu"
                placeholderTextColor="#a1a1aa"
                onChangeText={(v) => {
                  setPassword(v);
                  armIdle();
                }}
                secureTextEntry={!shown}
                autoComplete="current-password"
                textContentType="password"
                returnKeyType="go"
                onSubmitEditing={submit}
                selectionColor={colors.brand}
                maxFontSizeMultiplier={MAX_SCALE}
                style={[
                  input,
                  !shown && password.length > 0 ? { letterSpacing: u(16) * 0.12 } : null,
                ]}
              />
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={shown ? 'Ẩn mật khẩu' : 'Hiện mật khẩu'}
                onPress={() => setShown((v) => !v)}
                style={{ width: 44, height: 44, alignItems: 'center', justifyContent: 'center' }}
              >
                {shown ? (
                  <EyeOff size={u(20)} strokeWidth={1.6} color={colors.inkSoft} />
                ) : (
                  <Eye size={u(20)} strokeWidth={1.6} color={colors.inkSoft} />
                )}
              </Pressable>
            </View>
          </View>

          <Pressable
            accessibilityRole="button"
            onPress={() => router.push('/reset-password')}
            style={{
              alignSelf: 'flex-end',
              minHeight: 32,
              justifyContent: 'center',
              paddingHorizontal: u(4),
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[type(u, 15, 18), { color: colors.brandDeep }]}
            >
              Quên mật khẩu?
            </Text>
          </Pressable>

          {error && (
            <Text
              accessibilityLiveRegion="polite"
              maxFontSizeMultiplier={MAX_SCALE}
              style={[type(u, 15, 19), { color: colors.danger }]}
            >
              {error}
            </Text>
          )}

          <PrimaryButton
            label="Đăng nhập"
            onPress={submit}
            loading={busy}
            style={{ marginTop: u(6) }}
          />

          {bio?.enabled && (
            <Pressable
              accessibilityRole="button"
              onPress={quickSignIn}
              disabled={busy}
              style={link}
            >
              <ScanFace size={u(20)} strokeWidth={1.6} color={colors.brandDeep} />
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[type(u, 17, 20), { fontWeight: '500', color: colors.brandDeep }]}
              >
                {bio.label}
              </Text>
            </Pressable>
          )}

          <View style={{ height: 1, backgroundColor: '#e6ebe8' }} />

          <Pressable
            accessibilityRole="button"
            onPress={() => router.push('/activate')}
            style={[link, { minHeight: 48 }]}
          >
            <QrCode size={u(20)} strokeWidth={1.8} color={colors.brandDeep} />
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[type(u, 15, 20), { fontWeight: '400', color: colors.brandDeep }]}
            >
              Lần đầu? Kích hoạt bằng mã
            </Text>
          </Pressable>
        </Animated.View>
      </ScrollView>
    </KeyboardAvoidingView>
  );
}
