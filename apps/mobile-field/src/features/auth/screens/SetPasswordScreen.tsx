import { t as ui } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { Image } from 'expo-image';
import { Redirect, useRouter } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { Eye, EyeOff, Lock } from 'lucide-react-native';
import { useEffect, useRef, useState } from 'react';
import {
  ActivityIndicator,
  Platform,
  Pressable,
  ScrollView,
  Text,
  TextInput,
  type TextInputInstance,
  View,
} from 'react-native';
import { ApiError } from '@/api/errors';
import { BackButton, KeyboardAwareView, PrimaryButton } from '@/components/ui';
import { useKeyboardOpen } from '@/hooks/useKeyboardOverlap';
import { useKeyboardScroll } from '@/hooks/useKeyboardScroll';
import { errorFeedback } from '@/utils/motion';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { acceptActivation } from '@/api/auth.api';
import { PasswordStrengthMeter, Rule } from '../components/PasswordRule';
import { useSession } from '../hooks/session';
import { evaluateNewPassword, PASSWORD_MIN_LENGTH } from '../utils/passwordRules';
import {
  getPendingActivation,
  restorePendingActivation,
  setPendingActivation,
  type PendingActivation,
} from '../utils/pendingActivation';

/** "0987654321" → "0987 654 321"; anything else is shown as typed. */
const formatPhone = (u: string) =>
  /^\d{10}$/.test(u) ? `${u.slice(0, 4)} ${u.slice(4, 7)} ${u.slice(7)}` : u;

function acceptError(err: unknown): string {
  if (err instanceof ApiError) {
    if (err.status === 400 || err.status === 404 || err.status === 410)
      return ui`Mã đã hết hạn hoặc đã được dùng. Nhờ chủ trại cấp mã mới.`;
    if (err.status === 429) return ui`Thử quá nhiều lần. Đợi một phút rồi thử lại.`;
    return err.message;
  }
  return ui`Không đặt được mật khẩu. Thử lại sau.`;
}

/** After a valid code: greet the worker by name, set a password, sign in, then load the farm. */
export function SetPasswordScreen() {
  const { t: tr } = useLingui();
  const router = useRouter();
  const d = useDesign();
  const { scrollRef, onScroll } = useKeyboardScroll();
  const keyboardOpen = useKeyboardOpen();
  const { u } = d;
  const { signIn } = useSession();
  const [pending, setPending] = useState<PendingActivation | null>(() => getPendingActivation());
  const [restoring, setRestoring] = useState(() => !getPendingActivation());
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [shown, setShown] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const confirmRef = useRef<TextInputInstance>(null);

  useEffect(() => {
    if (pending) return;
    let alive = true;
    void restorePendingActivation().then((restored) => {
      if (!alive) return;
      if (restored) setPending(restored);
      setRestoring(false);
    });
    return () => {
      alive = false;
    };
  }, [pending]);

  const checks = evaluateNewPassword(password, confirm);
  const overLimit = !checks.withinByteLimit;
  const mismatch = confirm.length > 0 && !checks.matchesConfirm;

  if (restoring) {
    return (
      <View
        style={{
          flex: 1,
          backgroundColor: colors.ground,
          alignItems: 'center',
          justifyContent: 'center',
        }}
      >
        <ActivityIndicator color={colors.brand} />
      </View>
    );
  }

  // Reached without a checked code (or TTL expired): start again from scanning.
  if (!pending) return <Redirect href="/activate" />;
  const { code, farmName, displayName, username, employeeCode } = pending;

  const submit = async () => {
    if (!checks.valid || busy) return;
    setBusy(true);
    setError(null);
    try {
      await acceptActivation(code, password);
      await signIn(username, password);
      router.replace('/ready');
      // Cleared only after leaving: clearing first would re-render this screen into its redirect.
      setPendingActivation(null);
    } catch (err) {
      errorFeedback();
      setError(acceptError(err));
    } finally {
      setBusy(false);
    }
  };

  const label = [type(u, 12, 14, 0.01), { fontWeight: '400' as const, color: colors.brandInk }];
  const field = {
    width: '100%' as const,
    fontFamily: Platform.select({ ios: 'System', android: 'sans-serif', default: undefined }),
    fontWeight: '400' as const,
    fontSize: u(19),
    letterSpacing: 0,
    color: colors.ink,
    paddingVertical: u(4),
    includeFontPadding: false,
    textAlignVertical: 'center' as const,
  };
  const row = {
    flexDirection: 'row' as const,
    alignItems: 'center' as const,
    minHeight: Math.max(54, u(64)),
    paddingVertical: u(6),
    paddingLeft: u(20),
    paddingRight: u(8),
  };
  const divider = { borderBottomWidth: 1, borderBottomColor: 'rgba(0,112,74,0.14)' };
  const art = u(320);

  return (
    <KeyboardAwareView style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <Image
        source={require('@/assets/images/onboarding/cow-sketch-soft.png')}
        accessibilityIgnoresInvertColors
        contentFit="cover"
        style={{
          position: 'absolute',
          right: -u(96),
          top: d.safeTop + u(8),
          width: art,
          height: art,
          opacity: keyboardOpen ? 0.25 : 0.6,
        }}
      />
      <ScrollView
        ref={scrollRef}
        contentContainerStyle={{
          flexGrow: 1,
          justifyContent: keyboardOpen ? 'flex-start' : 'flex-end',
          paddingHorizontal: u(24),
          paddingTop: d.safeTop + u(58),
          paddingBottom: keyboardOpen ? u(20) : d.bottom(36),
        }}
        keyboardShouldPersistTaps="handled"
        keyboardDismissMode={Platform.OS === 'ios' ? 'interactive' : 'on-drag'}
        onScroll={onScroll}
        scrollEventThrottle={16}
      >
        {/* Canvas: farm · staff code, then "Chào / name" in the serif display face. */}
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(8) }}>
          <Text
            numberOfLines={1}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 15, 18), { flexShrink: 1, fontWeight: '400', color: colors.brandInk }]}
          >
            {farmName}
          </Text>
          {employeeCode && (
            <>
              <View
                style={{ width: 3, height: 3, borderRadius: 2, backgroundColor: colors.amber }}
              />
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[type(u, 15, 18), { fontWeight: '400', color: colors.brandInk }]}
              >
                {employeeCode}
              </Text>
            </>
          )}
        </View>
        <Text
          accessibilityRole="header"
          maxFontSizeMultiplier={MAX_SCALE}
          style={[type(u, 44, 48, -0.03), { marginTop: u(8), color: colors.brandInk }]}
        >
          {tr`Chào\n`}
          {displayName || formatPhone(username)}
        </Text>

        {/* Canvas: one white card, 1.5 green border with a 4 px soft ring. */}
        <View
          style={{
            marginTop: u(28) - 4,
            padding: 4,
            borderRadius: u(16) + 4,
            backgroundColor: 'rgba(0,112,74,0.10)',
          }}
        >
          <View
            style={{
              borderRadius: u(16),
              backgroundColor: '#fff',
              borderWidth: 1.5,
              borderColor: colors.brandInk,
            }}
          >
            <View style={[row, divider]}>
              <View style={{ flex: 1, minWidth: 0, gap: u(3) }}>
                <Text maxFontSizeMultiplier={MAX_SCALE} style={label}>
                  {tr`Số điện thoại`}
                </Text>
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[
                    type(u, 20, 22, -0.015),
                    { color: colors.ink, fontVariant: ['tabular-nums'] },
                  ]}
                >
                  {formatPhone(username)}
                </Text>
              </View>
              <View style={{ paddingRight: u(14) }}>
                <Lock
                  size={u(16)}
                  strokeWidth={1.8}
                  color={colors.inkMuted}
                  accessibilityLabel={tr`Không đổi được`}
                />
              </View>
            </View>
            <View style={[row, divider]}>
              <View style={{ flex: 1, minWidth: 0, gap: u(3) }}>
                <Text maxFontSizeMultiplier={MAX_SCALE} style={label}>
                  {tr`Mật khẩu mới`}
                </Text>
                <TextInput
                  accessibilityLabel={tr`Mật khẩu mới`}
                  value={password}
                  placeholder={tr`Nhập mật khẩu mới`}
                  placeholderTextColor="#71717a"
                  onChangeText={setPassword}
                  secureTextEntry={!shown}
                  autoComplete="new-password"
                  textContentType="newPassword"
                  returnKeyType="next"
                  submitBehavior="submit"
                  onSubmitEditing={() => confirmRef.current?.focus()}
                  selectionColor={colors.amber}
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[
                    field,
                    !shown && password.length > 0 ? { letterSpacing: u(18) * 0.14 } : null,
                  ]}
                />
              </View>
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={shown ? tr`Ẩn mật khẩu` : tr`Hiện mật khẩu`}
                onPress={() => setShown((v) => !v)}
                style={{ width: 48, height: 48, alignItems: 'center', justifyContent: 'center' }}
              >
                {shown ? (
                  <EyeOff size={u(20)} strokeWidth={1.6} color={colors.inkMuted} />
                ) : (
                  <Eye size={u(20)} strokeWidth={1.6} color={colors.inkMuted} />
                )}
              </Pressable>
            </View>
            <View style={row}>
              <View style={{ flex: 1, minWidth: 0, gap: u(3) }}>
                <Text maxFontSizeMultiplier={MAX_SCALE} style={label}>
                  {tr`Nhập lại`}
                </Text>
                <TextInput
                  ref={confirmRef}
                  accessibilityLabel={tr`Nhập lại mật khẩu`}
                  value={confirm}
                  placeholder={tr`Nhập lại mật khẩu`}
                  placeholderTextColor="#71717a"
                  onChangeText={setConfirm}
                  secureTextEntry={!shown}
                  autoComplete="new-password"
                  textContentType="newPassword"
                  returnKeyType="go"
                  onSubmitEditing={submit}
                  selectionColor={colors.amber}
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[
                    field,
                    !shown && confirm.length > 0 ? { letterSpacing: u(18) * 0.14 } : null,
                  ]}
                />
              </View>
            </View>
          </View>
        </View>

        <View style={{ marginTop: u(16), marginHorizontal: u(4), gap: u(10) }}>
          <PasswordStrengthMeter d={d} password={password} username={username} />
          <View style={{ gap: u(8) }}>
            <Rule d={d} ok={checks.longEnough} label={tr`Ít nhất ${PASSWORD_MIN_LENGTH} ký tự`} />
            {overLimit && (
              <Rule d={d} ok={false} warn label={tr`Mật khẩu quá dài, vui lòng rút ngắn bớt.`} />
            )}
            <Rule
              d={d}
              ok={checks.matchesConfirm}
              warn={mismatch}
              label={tr`Hai lần nhập giống nhau`}
            />
          </View>
        </View>

        {error && (
          <Text
            accessibilityLiveRegion="polite"
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 15, 19), { marginTop: u(14), color: colors.danger }]}
          >
            {error}
          </Text>
        )}

        <PrimaryButton
          label={tr`Tiếp tục`}
          onPress={submit}
          loading={busy}
          disabled={!checks.valid}
          style={{ marginTop: u(22) }}
        />
      </ScrollView>
      <BackButton onPress={() => (router.canGoBack() ? router.back() : router.replace('/'))} />
    </KeyboardAwareView>
  );
}
