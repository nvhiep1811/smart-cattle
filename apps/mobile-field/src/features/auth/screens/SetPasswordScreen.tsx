import { Image } from 'expo-image';
import { Redirect, useRouter } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { Check, Eye, EyeOff, Lock } from 'lucide-react-native';
import { useRef, useState, type ComponentRef } from 'react';
import {
  KeyboardAvoidingView,
  Platform,
  Pressable,
  ScrollView,
  Text,
  TextInput,
  type TextInputInstance,
  View,
} from 'react-native';
import Animated from 'react-native-reanimated';
import { ApiError } from '@/api/errors';
import { BackButton, PrimaryButton } from '@/components/ui';
import { useKeyboardScroll } from '@/hooks/useKeyboardScroll';
import { errorFeedback, pop } from '@/utils/motion';
import { colors, serif, MAX_SCALE, type, useDesign } from '@/theme';
import { acceptActivation } from '@/api/auth.api';
import { useSession } from '../hooks/session';
import { getPendingActivation, setPendingActivation } from '../utils/pendingActivation';

const MIN = 8;
const MAX = 72;

/** "0987654321" → "0987 654 321"; anything else is shown as typed. */
const formatPhone = (u: string) =>
  /^\d{10}$/.test(u) ? `${u.slice(0, 4)} ${u.slice(4, 7)} ${u.slice(7)}` : u;

function acceptError(err: unknown): string {
  if (err instanceof ApiError) {
    if (err.status === 400 || err.status === 404 || err.status === 410)
      return 'Mã đã hết hạn hoặc đã được dùng. Nhờ chủ trại cấp mã mới.';
    if (err.status === 429) return 'Thử quá nhiều lần. Đợi một phút rồi thử lại.';
    return err.message;
  }
  return err instanceof Error ? err.message : 'Không đặt được mật khẩu. Thử lại sau.';
}

type Design = ReturnType<typeof useDesign>;

function Rule({ d, ok, label }: { d: Design; ok: boolean; label: string }) {
  const size = d.u(20);
  return (
    <View style={{ flexDirection: 'row', alignItems: 'center', gap: d.u(10) }}>
      <View
        style={{
          width: size,
          height: size,
          borderRadius: size / 2,
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: ok ? colors.brand : 'transparent',
          borderWidth: ok ? 0 : 1.5,
          borderColor: colors.lineStrong,
        }}
      >
        {ok && (
          <Animated.View entering={pop}>
            <Check size={d.u(12)} strokeWidth={3.2} color="#fff" />
          </Animated.View>
        )}
      </View>
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={[
          type(d.u, 14, 18),
          { fontWeight: '500', color: ok ? colors.brandInk : colors.inkMuted },
        ]}
      >
        {label}
      </Text>
    </View>
  );
}

/** After a valid code: greet the worker by name, set a password, sign in, then load the farm. */
export function SetPasswordScreen() {
  const router = useRouter();
  const d = useDesign();
  const scrollRef = useKeyboardScroll();
  const { u } = d;
  const { signIn } = useSession();
  const pending = getPendingActivation();
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [shown, setShown] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const confirmRef = useRef<TextInputInstance>(null);

  const longEnough = password.length >= MIN && password.length <= MAX;
  const matches = password.length > 0 && password === confirm;

  // Reached without a checked code (e.g. after a reload): start again from scanning.
  if (!pending) return <Redirect href="/activate" />;
  const { code, farmName, displayName, username, employeeCode } = pending;

  const submit = async () => {
    if (!longEnough || !matches || busy) return;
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

  const label = [type(u, 12, 14, 0.01), { fontWeight: '600' as const, color: colors.brandInk }];
  const field = {
    width: '100%' as const,
    fontSize: u(18),
    color: colors.ink,
    paddingVertical: 0,
    letterSpacing: shown ? 0 : u(18) * 0.14,
  };
  const row = {
    flexDirection: 'row' as const,
    alignItems: 'center' as const,
    height: Math.max(52, u(66)),
    paddingLeft: u(20),
    paddingRight: u(8),
  };
  const divider = { borderBottomWidth: 1, borderBottomColor: 'rgba(0,112,74,0.14)' };
  const art = u(340);

  return (
    <KeyboardAvoidingView
      style={{ flex: 1, backgroundColor: colors.ground }}
      behavior={Platform.OS === 'ios' ? 'padding' : undefined}
    >
      <StatusBar style="dark" />
      <Image
        source={require('@/assets/images/onboarding/cow-sketch-soft.png')}
        accessibilityIgnoresInvertColors
        contentFit="cover"
        style={{
          position: 'absolute',
          right: -u(96),
          top: d.top(20),
          width: art,
          height: art,
          opacity: 0.6,
        }}
      />
      <ScrollView
        ref={scrollRef}
        contentContainerStyle={{
          flexGrow: 1,
          justifyContent: 'flex-end',
          paddingHorizontal: u(28),
          paddingTop: d.top(110),
          paddingBottom: d.bottom(36),
        }}
        keyboardShouldPersistTaps="handled"
      >
        {/* Canvas: farm · staff code, then "Chào / name" in the serif display face. */}
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(8) }}>
          <Text
            numberOfLines={1}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 14, 18), { flexShrink: 1, fontWeight: '600', color: colors.brandInk }]}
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
                style={[type(u, 14, 18), { fontWeight: '600', color: colors.brandInk }]}
              >
                {employeeCode}
              </Text>
            </>
          )}
        </View>
        <Text
          accessibilityRole="header"
          maxFontSizeMultiplier={MAX_SCALE}
          style={[
            type(u, 44, 48, -0.03),
            { marginTop: u(8), fontFamily: serif, color: colors.brandInk },
          ]}
        >
          {'Chào\n'}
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
                  Số điện thoại
                </Text>
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[
                    type(u, 18, 22, -0.015),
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
                  accessibilityLabel="Không đổi được"
                />
              </View>
            </View>
            <View style={[row, divider]}>
              <View style={{ flex: 1, minWidth: 0, gap: u(3) }}>
                <Text maxFontSizeMultiplier={MAX_SCALE} style={label}>
                  Mật khẩu mới
                </Text>
                <TextInput
                  accessibilityLabel="Mật khẩu mới"
                  value={password}
                  onChangeText={setPassword}
                  secureTextEntry={!shown}
                  autoComplete="new-password"
                  textContentType="newPassword"
                  maxLength={MAX}
                  returnKeyType="next"
                  onSubmitEditing={() => confirmRef.current?.focus()}
                  selectionColor={colors.amber}
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={field}
                />
              </View>
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={shown ? 'Ẩn mật khẩu' : 'Hiện mật khẩu'}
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
                  Nhập lại
                </Text>
                <TextInput
                  ref={confirmRef}
                  accessibilityLabel="Nhập lại mật khẩu"
                  value={confirm}
                  onChangeText={setConfirm}
                  secureTextEntry={!shown}
                  autoComplete="new-password"
                  textContentType="newPassword"
                  maxLength={MAX}
                  returnKeyType="go"
                  onSubmitEditing={submit}
                  selectionColor={colors.amber}
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={field}
                />
              </View>
            </View>
          </View>
        </View>

        <View style={{ marginTop: u(16), marginHorizontal: u(4), gap: u(9) }}>
          <Rule d={d} ok={longEnough} label={`Từ ${MIN} ký tự trở lên`} />
          <Rule d={d} ok={matches} label="Hai lần nhập giống nhau" />
        </View>

        {error && (
          <Text
            accessibilityLiveRegion="polite"
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 14, 19), { marginTop: u(14), color: colors.danger }]}
          >
            {error}
          </Text>
        )}

        <PrimaryButton
          label="Tiếp tục"
          onPress={submit}
          loading={busy}
          disabled={!longEnough || !matches}
          style={{ marginTop: u(22) }}
        />
      </ScrollView>
      <BackButton onPress={() => (router.canGoBack() ? router.back() : router.replace('/'))} />
    </KeyboardAvoidingView>
  );
}
