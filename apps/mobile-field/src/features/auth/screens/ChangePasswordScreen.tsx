import { t as ui } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { router } from 'expo-router';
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
import { changePassword } from '@/api/auth.api';
import { FooterBar, KeyboardAwareView, ScreenHeader } from '@/components/ui';
import { useKeyboardScroll } from '@/hooks/useKeyboardScroll';
import { errorFeedback, successFeedback } from '@/utils/motion';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { useProfile, useSession } from '../hooks/session';
import { evaluatePasswordChange, PASSWORD_MIN_LENGTH } from '../utils/passwordRules';

type PasswordField = 'current' | 'new' | 'confirm';

function changePasswordError(err: unknown): { message: string; isOldPassword: boolean } {
  if (err instanceof ApiError) {
    if (err.code === 'INVALID_OLD_PASSWORD') {
      return {
        message: ui`Mật khẩu hiện tại chưa đúng. Vui lòng kiểm tra lại.`,
        isOldPassword: true,
      };
    }
    if (err.status === 429) {
      return {
        message: ui`Bạn đã thử quá nhiều lần. Vui lòng thử lại sau.`,
        isOldPassword: false,
      };
    }
    if (err.code === 'INVALID_INPUT' || err.status === 400) {
      return {
        message: ui`Mật khẩu mới cần ít nhất 8 ký tự, không quá dài và khác mật khẩu đang dùng.`,
        isOldPassword: false,
      };
    }
    return { message: err.message, isOldPassword: false };
  }
  return {
    message: ui`Chưa kết nối được. Kiểm tra lại Wi-Fi hoặc 4G rồi thử lại nhé.`,
    isOldPassword: false,
  };
}

/**
 * Signed-in password change: validates against core-service rules (8+ chars, BCrypt byte limit,
 * differs from current), updates via POST /auth/change-password, then atomically clears local
 * session and redirects to /login with a confirmation banner.
 */
export function ChangePasswordScreen() {
  const { t: tr } = useLingui();
  const d = useDesign();
  const { u } = d;
  const { scrollRef, onScroll, scrollToFocused } = useKeyboardScroll();
  const { completePasswordChange } = useSession();
  const profile = useProfile();

  const [current, setCurrent] = useState('');
  const [nextPass, setNextPass] = useState('');
  const [confirm, setConfirm] = useState('');
  const [shown, setShown] = useState<PasswordField | null>(null);
  const [focused, setFocused] = useState<PasswordField | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const currentRef = useRef<TextInputInstance>(null);
  const nextRef = useRef<TextInputInstance>(null);
  const confirmRef = useRef<TextInputInstance>(null);

  const checks = evaluatePasswordChange(current, nextPass, confirm);
  const overLimit = !checks.withinByteLimit;
  const sameAsCurrent = nextPass.length > 0 && !checks.differsFromCurrent;
  const mismatch = confirm.length > 0 && !checks.matchesConfirm;
  const canSubmit = checks.valid && !busy;
  const newPasswordError = overLimit
    ? tr`Mật khẩu quá dài. Hãy rút ngắn bớt.`
    : sameAsCurrent
      ? tr`Hãy đặt mật khẩu khác mật khẩu hiện tại.`
      : null;

  const submit = async () => {
    if (!canSubmit) return;
    setBusy(true);
    setError(null);
    try {
      await changePassword(current, nextPass);
      successFeedback();
      await completePasswordChange(profile.username);
      router.replace('/login');
    } catch (err) {
      errorFeedback();
      const parsed = changePasswordError(err);
      setError(parsed.message);
      if (parsed.isOldPassword) {
        currentRef.current?.focus();
      }
    } finally {
      setBusy(false);
    }
  };

  const label = [type(u, 14, 19), { fontWeight: '600' as const, color: colors.ink }];
  const group = { gap: u(5) };
  const minPasswordHint = tr`Ít nhất ${PASSWORD_MIN_LENGTH} ký tự`;
  const field = {
    flex: 1,
    minWidth: 0,
    minHeight: 48,
    fontFamily: Platform.select({ ios: 'System', android: 'sans-serif', default: undefined }),
    fontWeight: '400' as const,
    fontSize: u(17),
    color: colors.ink,
    paddingStart: u(12),
    paddingVertical: u(8),
    includeFontPadding: false,
    textAlignVertical: 'center' as const,
  };
  const inputRow = {
    flexDirection: 'row' as const,
    alignItems: 'center' as const,
    backgroundColor: colors.field,
    borderWidth: 1,
    borderColor: colors.lineStrong,
    borderRadius: u(12),
  };
  const focusedRow = { borderColor: colors.brandInk };
  const hint = type(u, 13, 18);
  const focusField = (key: PasswordField) => {
    setFocused(key);
    scrollToFocused();
  };
  const blurField = (key: PasswordField) =>
    setFocused((previous) => (previous === key ? null : previous));
  const visibilityButton = (key: PasswordField, name: string) => {
    const visible = shown === key;
    const Icon = visible ? EyeOff : Eye;
    return (
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={visible ? tr`Ẩn ${name}` : tr`Hiện ${name}`}
        onPress={() => setShown((previous) => (previous === key ? null : key))}
        style={{ width: 48, height: 48, alignItems: 'center', justifyContent: 'center' }}
      >
        <Icon size={u(20)} strokeWidth={1.6} color={colors.inkMuted} />
      </Pressable>
    );
  };

  return (
    <KeyboardAwareView
      style={{
        flex: 1,
        backgroundColor: colors.ground,
        maxWidth: d.contentMaxWidth,
        width: '100%',
        alignSelf: 'center',
      }}
    >
      <ScreenHeader compact title={tr`Đổi mật khẩu`} back />
      <ScrollView
        ref={scrollRef}
        contentContainerStyle={{
          flexGrow: 1,
          paddingHorizontal: u(20),
          paddingTop: u(8),
          paddingBottom: u(20),
          gap: u(16),
        }}
        keyboardShouldPersistTaps="handled"
        keyboardDismissMode={Platform.OS === 'ios' ? 'interactive' : 'on-drag'}
        onScroll={onScroll}
        scrollEventThrottle={16}
      >
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[type(u, 15, 21), { color: colors.inkSoft }]}
        >
          {tr`Sau khi đổi mật khẩu, bạn cần đăng nhập lại trên mọi thiết bị.`}
        </Text>

        <View style={{ gap: u(14) }}>
          <View style={group}>
            <Text maxFontSizeMultiplier={MAX_SCALE} style={label}>
              {tr`Mật khẩu hiện tại`}
            </Text>
            <View style={[inputRow, focused === 'current' && focusedRow]}>
              <TextInput
                ref={currentRef}
                accessibilityLabel={tr`Mật khẩu hiện tại`}
                value={current}
                onChangeText={(v) => {
                  setCurrent(v);
                  if (error) setError(null);
                }}
                secureTextEntry={shown !== 'current'}
                autoComplete="current-password"
                textContentType="password"
                returnKeyType="next"
                submitBehavior="submit"
                onFocus={() => focusField('current')}
                onBlur={() => blurField('current')}
                onSubmitEditing={() => {
                  nextRef.current?.focus();
                  scrollToFocused();
                }}
                selectionColor={colors.brand}
                maxFontSizeMultiplier={MAX_SCALE}
                style={field}
              />
              {visibilityButton('current', tr`mật khẩu hiện tại`)}
            </View>
          </View>

          <View style={group}>
            <Text maxFontSizeMultiplier={MAX_SCALE} style={label}>
              {tr`Mật khẩu mới`}
            </Text>
            <View style={[inputRow, focused === 'new' && focusedRow]}>
              <TextInput
                ref={nextRef}
                accessibilityLabel={tr`Mật khẩu mới`}
                accessibilityHint={minPasswordHint}
                value={nextPass}
                onChangeText={(v) => {
                  setNextPass(v);
                  if (error) setError(null);
                }}
                secureTextEntry={shown !== 'new'}
                autoComplete="new-password"
                textContentType="newPassword"
                returnKeyType="next"
                submitBehavior="submit"
                onFocus={() => focusField('new')}
                onBlur={() => blurField('new')}
                onSubmitEditing={() => {
                  confirmRef.current?.focus();
                  scrollToFocused();
                }}
                selectionColor={colors.brand}
                maxFontSizeMultiplier={MAX_SCALE}
                style={field}
              />
              {visibilityButton('new', tr`mật khẩu mới`)}
            </View>
            <Text
              accessibilityLiveRegion="polite"
              maxFontSizeMultiplier={MAX_SCALE}
              style={[hint, { color: newPasswordError ? colors.danger : colors.inkMuted }]}
            >
              {newPasswordError ?? minPasswordHint}
            </Text>
          </View>

          <View style={group}>
            <Text maxFontSizeMultiplier={MAX_SCALE} style={label}>
              {tr`Nhập lại mật khẩu mới`}
            </Text>
            <View style={[inputRow, focused === 'confirm' && focusedRow]}>
              <TextInput
                ref={confirmRef}
                accessibilityLabel={tr`Nhập lại mật khẩu mới`}
                value={confirm}
                onChangeText={(v) => {
                  setConfirm(v);
                  if (error) setError(null);
                }}
                secureTextEntry={shown !== 'confirm'}
                autoComplete="new-password"
                textContentType="newPassword"
                returnKeyType="go"
                onFocus={() => focusField('confirm')}
                onBlur={() => blurField('confirm')}
                onSubmitEditing={() => void submit()}
                selectionColor={colors.brand}
                maxFontSizeMultiplier={MAX_SCALE}
                style={field}
              />
              {visibilityButton('confirm', tr`mật khẩu nhập lại`)}
            </View>
            {mismatch ? (
              <Text
                accessibilityLiveRegion="polite"
                maxFontSizeMultiplier={MAX_SCALE}
                style={[hint, { color: colors.danger }]}
              >
                {tr`Chưa khớp với mật khẩu mới.`}
              </Text>
            ) : null}
          </View>
        </View>

        {error && (
          <Text
            accessibilityLiveRegion="polite"
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 15, 20), { color: colors.danger }]}
          >
            {error}
          </Text>
        )}
      </ScrollView>
      <FooterBar
        safeBottom
        label={tr`Lưu mật khẩu mới`}
        onPress={() => void submit()}
        loading={busy}
        disabled={!canSubmit}
      />
    </KeyboardAwareView>
  );
}
