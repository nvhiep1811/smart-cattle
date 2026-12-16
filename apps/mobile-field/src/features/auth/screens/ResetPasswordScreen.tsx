import { t as ui } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { Image } from 'expo-image';
import { useRouter } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { Eye, EyeOff } from 'lucide-react-native';
import { useRef, useState } from 'react';
import {
  Platform,
  Pressable,
  ScrollView,
  Text,
  TextInput,
  type TextInputInstance,
  View,
} from 'react-native';
import { ApiError } from '@/api/errors';
import { requestPasswordReset, resetPassword } from '@/api/auth.api';
import { BackButton, KeyboardAwareView, PrimaryButton } from '@/components/ui';
import { useKeyboardOpen } from '@/hooks/useKeyboardOverlap';
import { useKeyboardScroll } from '@/hooks/useKeyboardScroll';
import { errorFeedback } from '@/utils/motion';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { PasswordStrengthMeter, Rule } from '../components/PasswordRule';
import { evaluateNewPassword, PASSWORD_MIN_LENGTH } from '../utils/passwordRules';

const CODE_LENGTH = 12;

/** Shown in groups of four like the owner's screen: "K7QM-4XPA-9RTW". */
const formatCode = (raw: string) =>
  raw
    .replace(/[^A-Za-z0-9]/g, '')
    .toUpperCase()
    .slice(0, CODE_LENGTH)
    .replace(/(.{4})(?=.)/g, '$1-');

function resetError(err: unknown): string {
  if (err instanceof ApiError) {
    if (err.status === 400)
      return ui`Mã không đúng, đã dùng hoặc đã hết hạn. Nhờ chủ trại cấp mã mới.`;
    if (err.status === 429) return ui`Thử quá nhiều lần. Đợi 15 phút rồi thử lại.`;
    return err.message;
  }
  return ui`Không kết nối được máy chủ. Kiểm tra mạng rồi thử lại.`;
}

function emailError(err: unknown): string {
  if (err instanceof ApiError && err.status === 429)
    return ui`Bạn đã yêu cầu nhiều lần. Đợi 15 phút rồi thử lại.`;
  if (err instanceof ApiError && err.status === 503)
    return ui`Máy chủ chưa gửi được email. Thử lại sau.`;
  return ui`Không kết nối được máy chủ. Kiểm tra mạng rồi thử lại.`;
}

/**
 * Quên mật khẩu. By default the worker types the one-time code their owner made (Nhân viên → … → Mã đặt lại mật
 * khẩu) and a new password; every phone signed in to the account is signed out, so they sign in again. A worker
 * who activated through an emailed invitation can instead get a reset link by email (it opens the web page).
 */
export function ResetPasswordScreen() {
  const { t: tr } = useLingui();
  const router = useRouter();
  const d = useDesign();
  const { u } = d;
  const { scrollRef, onScroll } = useKeyboardScroll();
  const keyboardOpen = useKeyboardOpen();
  const [mode, setMode] = useState<'code' | 'email'>('code');
  const [code, setCode] = useState('');
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [identifier, setIdentifier] = useState('');
  const [shown, setShown] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState<'reset' | 'mailed' | null>(null);
  const passwordRef = useRef<TextInputInstance>(null);
  const confirmRef = useRef<TextInputInstance>(null);

  const codeReady = code.replace(/-/g, '').length === CODE_LENGTH;
  const checks = evaluateNewPassword(password, confirm);
  const overLimit = !checks.withinByteLimit;
  const mismatch = confirm.length > 0 && !checks.matchesConfirm;
  const canReset = codeReady && checks.valid && !busy;

  const submitCode = async () => {
    if (!canReset) return;
    setBusy(true);
    setError(null);
    try {
      await resetPassword(code, password);
      setDone('reset');
    } catch (err) {
      errorFeedback();
      setError(resetError(err));
    } finally {
      setBusy(false);
    }
  };

  const submitEmail = async () => {
    const value = identifier.trim();
    if (!value || busy) return;
    setBusy(true);
    setError(null);
    try {
      await requestPasswordReset(value);
      setDone('mailed');
    } catch (err) {
      errorFeedback();
      setError(emailError(err));
    } finally {
      setBusy(false);
    }
  };

  const switchMode = () => {
    setMode((m) => (m === 'code' ? 'email' : 'code'));
    setError(null);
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
  const back = () => (router.canGoBack() ? router.back() : router.replace('/login'));

  const title =
    done === 'reset'
      ? tr`Đã đặt\nmật khẩu mới`
      : done === 'mailed'
        ? tr`Kiểm tra\nemail`
        : tr`Quên\nmật khẩu`;
  const lead =
    done === 'reset'
      ? tr`Mọi điện thoại đang đăng nhập đã bị đăng xuất. Đăng nhập lại bằng mật khẩu mới.`
      : done === 'mailed'
        ? tr`Nếu tài khoản lấy lại được qua email, liên kết đặt lại mật khẩu đã được gửi. Mở email trên điện thoại, đặt mật khẩu mới rồi quay lại đăng nhập.`
        : mode === 'code'
          ? tr`Nhờ chủ trại tạo “Mã đặt lại mật khẩu” trong mục Nhân viên, rồi nhập mã đó cùng mật khẩu mới.`
          : tr`Nhập email hoặc số điện thoại đăng nhập. Liên kết đặt lại được gửi tới email của tài khoản (nếu có).`;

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
        <Text
          accessibilityRole="header"
          maxFontSizeMultiplier={MAX_SCALE}
          style={[type(u, 44, 48, -0.03), { color: colors.brandInk }]}
        >
          {title}
        </Text>
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[type(u, 15, 21), { marginTop: u(10), color: colors.inkSoft }]}
        >
          {lead}
        </Text>

        {!done && (
          <View
            style={{
              marginTop: u(24) - 4,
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
              {mode === 'code' ? (
                <>
                  <View style={[row, divider]}>
                    <View style={{ flex: 1, minWidth: 0, gap: u(3) }}>
                      <Text maxFontSizeMultiplier={MAX_SCALE} style={label}>
                        {tr`Mã từ chủ trại`}
                      </Text>
                      <TextInput
                        accessibilityLabel={tr`Mã đặt lại mật khẩu`}
                        value={code}
                        onChangeText={(v) => setCode(formatCode(v))}
                        placeholder="XXXX-XXXX-XXXX"
                        placeholderTextColor={colors.inkMuted}
                        autoCapitalize="characters"
                        autoCorrect={false}
                        autoComplete="one-time-code"
                        textContentType="oneTimeCode"
                        returnKeyType="next"
                        submitBehavior="submit"
                        onSubmitEditing={() => passwordRef.current?.focus()}
                        selectionColor={colors.amber}
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={[field, { letterSpacing: u(1.5), fontVariant: ['tabular-nums'] }]}
                      />
                    </View>
                  </View>
                  <View style={[row, divider]}>
                    <View style={{ flex: 1, minWidth: 0, gap: u(3) }}>
                      <Text maxFontSizeMultiplier={MAX_SCALE} style={label}>
                        {tr`Mật khẩu mới`}
                      </Text>
                      <TextInput
                        ref={passwordRef}
                        accessibilityLabel={tr`Mật khẩu mới`}
                        value={password}
                        placeholder={tr`Nhập mật khẩu mới`}
                        placeholderTextColor="#a1a1aa"
                        onChangeText={setPassword}
                        secureTextEntry={!shown}
                        autoComplete="new-password"
                        textContentType="newPassword"
                        returnKeyType="next"
                        submitBehavior="submit"
                        onSubmitEditing={() => confirmRef.current?.focus()}
                        selectionColor={colors.amber}
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={field}
                      />
                    </View>
                    <Pressable
                      accessibilityRole="button"
                      accessibilityLabel={shown ? tr`Ẩn mật khẩu` : tr`Hiện mật khẩu`}
                      onPress={() => setShown((v) => !v)}
                      style={{
                        width: 48,
                        height: 48,
                        alignItems: 'center',
                        justifyContent: 'center',
                      }}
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
                        placeholderTextColor="#a1a1aa"
                        onChangeText={setConfirm}
                        secureTextEntry={!shown}
                        autoComplete="new-password"
                        textContentType="newPassword"
                        returnKeyType="go"
                        onSubmitEditing={submitCode}
                        selectionColor={colors.amber}
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={field}
                      />
                    </View>
                  </View>
                </>
              ) : (
                <View style={row}>
                  <View style={{ flex: 1, minWidth: 0, gap: u(3) }}>
                    <Text maxFontSizeMultiplier={MAX_SCALE} style={label}>
                      {tr`Email hoặc số điện thoại`}
                    </Text>
                    <TextInput
                      accessibilityLabel={tr`Email hoặc số điện thoại`}
                      value={identifier}
                      placeholder={tr`Nhập email hoặc số điện thoại`}
                      placeholderTextColor="#a1a1aa"
                      onChangeText={setIdentifier}
                      autoCapitalize="none"
                      autoCorrect={false}
                      autoComplete="username"
                      textContentType="username"
                      returnKeyType="send"
                      onSubmitEditing={submitEmail}
                      selectionColor={colors.amber}
                      maxFontSizeMultiplier={MAX_SCALE}
                      style={field}
                    />
                  </View>
                </View>
              )}
            </View>
          </View>
        )}

        {!done && mode === 'code' && (
          <View style={{ marginTop: u(16), marginHorizontal: u(4), gap: u(10) }}>
            <PasswordStrengthMeter d={d} password={password} />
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
        )}

        {error && (
          <Text
            accessibilityLiveRegion="polite"
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 15, 19), { marginTop: u(14), color: colors.danger }]}
          >
            {error}
          </Text>
        )}

        {done ? (
          <PrimaryButton
            label={tr`Về đăng nhập`}
            onPress={() => router.replace('/login')}
            style={{ marginTop: u(22) }}
          />
        ) : mode === 'code' ? (
          <PrimaryButton
            label={tr`Đặt mật khẩu mới`}
            onPress={submitCode}
            loading={busy}
            disabled={!codeReady || !checks.valid}
            style={{ marginTop: u(22) }}
          />
        ) : (
          <PrimaryButton
            label={tr`Gửi liên kết`}
            onPress={submitEmail}
            loading={busy}
            disabled={!identifier.trim()}
            style={{ marginTop: u(22) }}
          />
        )}

        {!done && (
          <Pressable
            accessibilityRole="button"
            onPress={switchMode}
            style={{
              alignSelf: 'center',
              minHeight: 44,
              justifyContent: 'center',
              marginTop: u(8),
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[type(u, 15, 18), { color: colors.brandDeep }]}
            >
              {mode === 'code'
                ? tr`Không có mã? Nhận liên kết qua email`
                : tr`Có mã từ chủ trại? Nhập mã`}
            </Text>
          </Pressable>
        )}
      </ScrollView>
      <BackButton onPress={back} />
    </KeyboardAwareView>
  );
}
