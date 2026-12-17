import { t as ui } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { Image } from 'expo-image';
import { useFocusEffect, useRouter } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { useQueryClient } from '@tanstack/react-query';
import {
  CheckCircle2,
  Eye,
  EyeOff,
  Fingerprint,
  LogOut,
  QrCode,
  ScanFace,
  X,
} from 'lucide-react-native';
import { useCallback, useRef, useState } from 'react';
import {
  Alert,
  AppState,
  Keyboard,
  Platform,
  Pressable,
  ScrollView,
  Text,
  TextInput,
  type TextInputInstance,
  View,
} from 'react-native';
import Svg, { Circle } from 'react-native-svg';
import { ApiError } from '@/api/errors';
import { KeyboardAwareView, PrimaryButton } from '@/components/ui';
import { useKeyboardOpen } from '@/hooks/useKeyboardOverlap';
import { useKeyboardScroll } from '@/hooks/useKeyboardScroll';
import { prefetchHomeData } from '@/lib/homePrefetch';
import { useLaunchTransition } from '@/providers/LaunchTransition';
import { errorFeedback, successFeedback } from '@/utils/motion';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import {
  biometricCapability,
  biometricEnabled,
  forgetBiometricLogin,
  readBiometricLogin,
  saveBiometricLogin,
  type BiometricInfo,
} from '../utils/biometric';
import { invitationCode, InvitationError } from '../utils/invitation';
import { loginError } from '../utils/labels';
import { useSession } from '../hooks/session';

/** Left untouched this long, sign-in plays the intro, like a kiosk. */
const IDLE_MS = 3 * 60 * 1000;

/** Offers Face ID / fingerprint setup cleanly after landing on Home without blocking the sign-in transition. */
function scheduleBiometricOffer(label: string, creds: { username: string; password: string }) {
  setTimeout(() => {
    Alert.alert(ui`Dùng ${label} cho lần sau?`, ui`Đăng nhập nhanh, không phải gõ mật khẩu.`, [
      { text: ui`Để sau`, style: 'cancel' },
      {
        text: ui`Bật`,
        onPress: () => {
          void saveBiometricLogin(creds).then((saved) => {
            if (saved) successFeedback();
          });
        },
      },
    ]);
  }, 480);
}

/** Returning workers sign in with account + password (or Face ID); first-timers go to activation. */
export function LoginScreen() {
  const { t: tr } = useLingui();
  const router = useRouter();
  const queryClient = useQueryClient();
  const { runTransition } = useLaunchTransition();
  const d = useDesign();
  const { scrollRef, onScroll, scrollToFocused } = useKeyboardScroll();
  const keyboardOpen = useKeyboardOpen();
  const { u } = d;
  const { state, signIn } = useSession();
  const [account, setAccount] = useState(() =>
    state.status === 'signedOut' ? (state.prefillAccount ?? '') : '',
  );
  const [password, setPassword] = useState('');
  const [invite, setInvite] = useState<string | null>(null);
  const [shown, setShown] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [bio, setBio] = useState<BiometricInfo | null>(null);
  const passwordRef = useRef<TextInputInstance>(null);
  const autoPromptedRef = useRef(false);
  const endedRemotely = state.status === 'signedOut' && state.endedRemotely;
  const passwordChanged = state.status === 'signedOut' && state.reason === 'passwordChanged';
  const manualSignOut = state.status === 'signedOut' && state.reason === 'manual';

  const username = account.trim();
  const ready = username.length > 0 && password.length > 0;

  const showIntro = useCallback(
    () => router.push({ pathname: '/intro', params: { replay: '1' } }),
    [router],
  );

  // Pause the 3-minute idle kiosk clock while the user is typing or the app is backgrounded.
  const idle = useRef<ReturnType<typeof setTimeout> | null>(null);
  const armIdle = useCallback(() => {
    if (idle.current) clearTimeout(idle.current);
    if (keyboardOpen || AppState.currentState !== 'active') return;
    idle.current = setTimeout(showIntro, IDLE_MS);
  }, [keyboardOpen, showIntro]);
  useFocusEffect(
    useCallback(() => {
      armIdle();
      const sub = AppState.addEventListener('change', (next) => {
        if (next === 'active') armIdle();
        else if (idle.current) clearTimeout(idle.current);
      });
      return () => {
        sub.remove();
        if (idle.current) clearTimeout(idle.current);
      };
    }, [armIdle]),
  );

  const submit = async () => {
    if (busy) return;
    // The button stays solid as drawn; an empty form explains itself instead of greying out.
    if (!ready) return setError(tr`Nhập tài khoản và mật khẩu.`);
    const code = invite === null ? undefined : invitationCode(invite);
    if (code === null) return setError(tr`Nhập mã mời 8 ký tự do chủ trại cung cấp.`);
    Keyboard.dismiss();
    setBusy(true);
    setError(null);
    const shouldOfferBio = Boolean(bio && !bio.enabled);
    const bioName = bio?.label;
    try {
      await runTransition(
        async () => {
          const profile = await signIn(username, password, code);
          const warm = prefetchHomeData(queryClient, profile, { timeoutMs: 1800 });
          router.replace('/home');
          await warm;
        },
        // Auth call enforces its own 8s timeout; prefetch caps at 1.8s so overlay never stalls.
        { maxHoldMs: 10_000, propagateError: true, hapticOnRelease: true },
      );
      if (shouldOfferBio && bioName) {
        scheduleBiometricOffer(bioName, { username, password });
      }
    } catch (err) {
      errorFeedback();
      if (err instanceof InvitationError) {
        if (err.accepted) {
          setInvite(null);
          setError(tr`Đã nhận lời mời. Đăng nhập lại để cập nhật trang trại.`);
        } else if (err.cause instanceof ApiError && [0, 401, 429].includes(err.cause.status)) {
          setError(loginError(err.cause));
        } else if (err.cause instanceof ApiError && err.cause.status === 404) {
          setError(tr`Chức năng nhận lời mời chưa được bật.`);
        } else {
          setError(tr`Chưa nhận được lời mời. Kiểm tra tài khoản, mã mời và thời hạn của mã.`);
        }
      } else setError(loginError(err));
    } finally {
      setBusy(false);
    }
  };

  const quickSignIn = useCallback(async () => {
    if (busy) return;
    const creds = await readBiometricLogin();
    if (!creds) return;
    setBusy(true);
    setError(null);
    try {
      await runTransition(
        async () => {
          const profile = await signIn(creds.username, creds.password);
          const warm = prefetchHomeData(queryClient, profile, { timeoutMs: 1800 });
          router.replace('/home');
          await warm;
        },
        { maxHoldMs: 10_000, propagateError: true, hapticOnRelease: true },
      );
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
  }, [busy, queryClient, router, runTransition, signIn]);

  // Refresh biometric availability on every focus; auto-prompt once on fresh sign-out entry (never right after manual logout).
  useFocusEffect(
    useCallback(() => {
      let alive = true;
      let timer: ReturnType<typeof setTimeout> | null = null;
      void (async () => {
        const [cap, enabled] = await Promise.all([biometricCapability(), biometricEnabled()]);
        if (!alive) return;
        setBio(cap ? { ...cap, enabled } : null);
        if (
          cap &&
          enabled &&
          !autoPromptedRef.current &&
          !endedRemotely &&
          !passwordChanged &&
          !manualSignOut
        ) {
          autoPromptedRef.current = true;
          timer = setTimeout(() => {
            if (alive) void quickSignIn();
          }, 240);
        }
      })();
      return () => {
        alive = false;
        if (timer) clearTimeout(timer);
      };
    }, [endedRemotely, passwordChanged, manualSignOut, quickSignIn]),
  );

  const logo = keyboardOpen ? u(64) : u(112);
  // Canvas column is 104 wide; iOS's system face sets Vietnamese wider, so it may grow, never clip.
  const label = [type(u, 15, 20), { minWidth: u(96), flexShrink: 0, color: colors.inkSoft }];
  const input = {
    flex: 1,
    minWidth: 0,
    fontFamily: Platform.select({ ios: 'System', android: 'sans-serif', default: undefined }),
    fontWeight: '400' as const,
    fontSize: u(16),
    letterSpacing: 0,
    color: colors.ink,
    paddingVertical: u(8),
    includeFontPadding: false,
    textAlignVertical: 'center' as const,
  };
  const link = {
    minHeight: 48,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: u(8),
  } as const;

  return (
    <KeyboardAwareView
      style={{ flex: 1, backgroundColor: colors.brandDeep }}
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
        keyboardDismissMode={Platform.OS === 'ios' ? 'interactive' : 'on-drag'}
        onScroll={onScroll}
        scrollEventThrottle={16}
        bounces={false}
      >
        {/* Canvas: logo & name compact gracefully when keyboard opens so inputs stay fully visible. */}
        <View
          style={{
            flex: keyboardOpen ? 0 : 1,
            alignItems: 'center',
            justifyContent: 'center',
            gap: keyboardOpen ? u(10) : u(20),
            paddingTop: d.safeTop + (keyboardOpen ? u(28) : u(56)),
            paddingBottom: keyboardOpen ? u(16) : u(24),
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
          <View
            style={{
              width: logo,
              height: logo,
              borderRadius: u(30),
              overflow: 'hidden',
              backgroundColor: '#fff',
              shadowColor: '#000',
              shadowOpacity: 0.25,
              shadowRadius: u(20),
              shadowOffset: { width: 0, height: u(14) },
              elevation: 8,
            }}
          >
            <Image
              source={require('@/assets/images/onboarding/cow-sketch.png')}
              accessibilityLabel="SmartCattle"
              contentFit="cover"
              style={{ width: logo, height: logo }}
            />
          </View>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 28, 34, -0.03), { fontWeight: '600', color: '#fff' }]}
          >
            SmartCattle
          </Text>
          {endedRemotely && (
            <View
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
                {tr`Chủ trại đã đăng xuất máy này`}
              </Text>
            </View>
          )}
          {passwordChanged && (
            <View
              accessibilityLiveRegion="polite"
              style={{
                flexDirection: 'row',
                alignItems: 'center',
                gap: u(8),
                marginTop: u(4),
                paddingVertical: u(9),
                paddingHorizontal: u(14),
                borderRadius: 999,
                backgroundColor: 'rgba(255,255,255,0.16)',
                borderWidth: 1,
                borderColor: 'rgba(255,255,255,0.28)',
              }}
            >
              <CheckCircle2 size={u(16)} strokeWidth={2} color="#fff" />
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[type(u, 13, 16), { fontWeight: '500', color: '#fff' }]}
              >
                {tr`Đã đổi mật khẩu · Đăng nhập lại bằng mật khẩu mới`}
              </Text>
            </View>
          )}
        </View>

        {/* Grounded white login sheet: arrives steadily with the route fade instead of bouncing up. */}
        <View
          style={{
            flex: keyboardOpen ? 1 : undefined,
            gap: u(14),
            paddingTop: keyboardOpen ? u(22) : u(30),
            paddingHorizontal: u(22),
            paddingBottom: keyboardOpen ? u(20) : d.bottom(34),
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
                minHeight: Math.max(52, u(56)),
                paddingLeft: u(16),
                paddingRight: u(6),
                paddingVertical: u(4),
              }}
            >
              <Text maxFontSizeMultiplier={MAX_SCALE} style={label}>
                {tr`Tài khoản`}
              </Text>
              <TextInput
                accessibilityLabel={tr`Tài khoản`}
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
                submitBehavior="submit"
                onSubmitEditing={() => {
                  passwordRef.current?.focus();
                  scrollToFocused();
                }}
                placeholder={tr`Tên đăng nhập / SĐT`}
                placeholderTextColor="#71717a"
                selectionColor={colors.brand}
                maxFontSizeMultiplier={MAX_SCALE}
                style={input}
              />
              {account.length > 0 ? (
                <Pressable
                  accessibilityRole="button"
                  accessibilityLabel={tr`Xoá tài khoản`}
                  onPress={() => setAccount('')}
                  style={{ width: 44, height: 44, alignItems: 'center', justifyContent: 'center' }}
                >
                  <X size={u(18)} strokeWidth={1.8} color={colors.inkSoft} />
                </Pressable>
              ) : (
                <View style={{ width: u(10) }} />
              )}
            </View>
            <View style={{ height: 1, marginLeft: u(16), backgroundColor: '#dfe5e1' }} />
            <View
              style={{
                flexDirection: 'row',
                alignItems: 'center',
                gap: u(12),
                minHeight: Math.max(52, u(56)),
                paddingLeft: u(16),
                paddingRight: u(6),
                paddingVertical: u(4),
              }}
            >
              <Text maxFontSizeMultiplier={MAX_SCALE} style={label}>
                {tr`Mật khẩu`}
              </Text>
              <TextInput
                ref={passwordRef}
                accessibilityLabel={tr`Mật khẩu`}
                value={password}
                placeholder={tr`Nhập mật khẩu`}
                placeholderTextColor="#71717a"
                onChangeText={(v) => {
                  setPassword(v);
                  armIdle();
                }}
                secureTextEntry={!shown}
                autoComplete="current-password"
                textContentType="password"
                returnKeyType="go"
                onFocus={() => scrollToFocused()}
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
                accessibilityLabel={shown ? tr`Ẩn mật khẩu` : tr`Hiện mật khẩu`}
                onPress={() => setShown((v) => !v)}
                style={{ width: 48, height: 48, alignItems: 'center', justifyContent: 'center' }}
              >
                {shown ? (
                  <EyeOff size={u(20)} strokeWidth={1.6} color={colors.inkSoft} />
                ) : (
                  <Eye size={u(20)} strokeWidth={1.6} color={colors.inkSoft} />
                )}
              </Pressable>
            </View>
          </View>

          {invite !== null && (
            <TextInput
              accessibilityLabel={tr`Mã mời làm việc`}
              placeholder={tr`Mã mời làm việc (XXXX-XXXX)`}
              placeholderTextColor="#71717a"
              autoCapitalize="characters"
              autoCorrect={false}
              autoComplete="off"
              editable={!busy}
              maxLength={20}
              value={invite}
              onChangeText={setInvite}
              onFocus={() => scrollToFocused()}
              returnKeyType="go"
              onSubmitEditing={submit}
              style={[
                type(u, 16, 21),
                {
                  backgroundColor: colors.field,
                  color: colors.ink,
                  minHeight: 52,
                  paddingHorizontal: u(16),
                  borderRadius: u(16),
                },
              ]}
            />
          )}
          <View
            style={{
              flexDirection: 'row',
              flexWrap: 'wrap',
              justifyContent: 'space-between',
              alignItems: 'center',
            }}
          >
            <Pressable
              accessibilityRole="button"
              disabled={busy}
              accessibilityState={{ expanded: invite !== null }}
              onPress={() => {
                setError(null);
                setInvite(invite === null ? '' : null);
              }}
              style={{ minHeight: 44, justifyContent: 'center' }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[type(u, 15, 18), { color: colors.brandDeep }]}
              >
                {invite === null ? tr`Có mã mời làm việc?` : tr`Không dùng mã mời`}
              </Text>
            </Pressable>
            <Pressable
              accessibilityRole="button"
              onPress={() => router.push('/reset-password')}
              style={{
                alignSelf: 'flex-end',
                minHeight: 44,
                justifyContent: 'center',
                paddingHorizontal: u(4),
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[type(u, 15, 18), { color: colors.brandDeep }]}
              >
                {tr`Quên mật khẩu?`}
              </Text>
            </Pressable>
          </View>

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
            label={invite === null ? tr`Đăng nhập` : tr`Đăng nhập và nhận lời mời`}
            onPress={submit}
            disabled={busy}
            style={{ marginTop: u(6) }}
          />

          {invite === null && bio?.enabled && (
            <Pressable
              accessibilityRole="button"
              onPress={() => void quickSignIn()}
              disabled={busy}
              style={{
                minHeight: Math.max(48, u(50)),
                borderRadius: u(14),
                borderWidth: 1,
                borderColor: '#d7e2dc',
                backgroundColor: '#f5f8f6',
                flexDirection: 'row',
                alignItems: 'center',
                justifyContent: 'center',
                gap: u(8),
                paddingHorizontal: u(16),
              }}
            >
              {bio.kind === 'face' ? (
                <ScanFace size={u(20)} strokeWidth={1.8} color={colors.brandDeep} />
              ) : (
                <Fingerprint size={u(20)} strokeWidth={1.8} color={colors.brandDeep} />
              )}
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[type(u, 16, 20), { fontWeight: '600', color: colors.brandDeep }]}
              >
                {tr`Đăng nhập bằng ${bio.label}`}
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
              {tr`Lần đầu? Kích hoạt bằng mã`}
            </Text>
          </Pressable>
        </View>
      </ScrollView>
      {/* Pinned safely below the status bar outside ScrollView so keyboard never pushes it into system icons. */}
      <Pressable
        accessibilityRole="button"
        onPress={showIntro}
        hitSlop={8}
        style={{
          position: 'absolute',
          right: u(16),
          top: d.safeTop + u(8),
          minHeight: 44,
          justifyContent: 'center',
          paddingHorizontal: u(10),
          zIndex: 20,
        }}
      >
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[type(u, 15, 20), { fontWeight: '500', color: '#fff' }]}
        >
          {tr`Giới thiệu`}
        </Text>
      </Pressable>
    </KeyboardAwareView>
  );
}
