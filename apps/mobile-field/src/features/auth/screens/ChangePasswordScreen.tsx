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
import { KeyboardAwareView, PrimaryButton, ScreenHeader } from '@/components/ui';
import { useKeyboardScroll } from '@/hooks/useKeyboardScroll';
import { errorFeedback, successFeedback } from '@/utils/motion';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { PasswordStrengthMeter, Rule } from '../components/PasswordRule';
import { useProfile, useSession } from '../hooks/session';
import { evaluatePasswordChange, PASSWORD_MIN_LENGTH } from '../utils/passwordRules';

function changePasswordError(err: unknown): { message: string; isOldPassword: boolean } {
  if (err instanceof ApiError) {
    if (err.code === 'INVALID_OLD_PASSWORD') {
      return {
        message: 'Mật khẩu hiện tại chưa đúng. Vui lòng kiểm tra lại.',
        isOldPassword: true,
      };
    }
    if (err.status === 429) {
      return {
        message: 'Bạn nhập sai quá nhiều lần. Vui lòng đợi 15 phút hoặc chọn Quên mật khẩu.',
        isOldPassword: false,
      };
    }
    if (err.code === 'INVALID_INPUT' || err.status === 400) {
      return {
        message: 'Mật khẩu mới cần ít nhất 8 ký tự, không quá dài và khác mật khẩu đang dùng.',
        isOldPassword: false,
      };
    }
    return { message: err.message, isOldPassword: false };
  }
  return {
    message: 'Chưa kết nối được. Kiểm tra lại Wi-Fi hoặc 4G rồi thử lại nhé.',
    isOldPassword: false,
  };
}

/**
 * Signed-in password change: validates against core-service rules (8+ chars, BCrypt byte limit,
 * differs from current), updates via POST /auth/change-password, then atomically clears local
 * session and redirects to /login with a confirmation banner.
 */
export function ChangePasswordScreen() {
  const d = useDesign();
  const { u } = d;
  const { scrollRef, onScroll, scrollToFocused } = useKeyboardScroll();
  const { completePasswordChange } = useSession();
  const profile = useProfile();

  const [current, setCurrent] = useState('');
  const [nextPass, setNextPass] = useState('');
  const [confirm, setConfirm] = useState('');
  const [shown, setShown] = useState(false);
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

  const label = [type(u, 12, 16, 0.01), { fontWeight: '500' as const, color: colors.brandInk }];
  const field = {
    width: '100%' as const,
    fontFamily: Platform.select({ ios: 'System', android: 'sans-serif', default: undefined }),
    fontWeight: '400' as const,
    fontSize: u(17),
    color: colors.ink,
    paddingVertical: u(4),
    includeFontPadding: false,
    textAlignVertical: 'center' as const,
  };
  const row = {
    flexDirection: 'row' as const,
    alignItems: 'center' as const,
    minHeight: Math.max(54, u(62)),
    paddingVertical: u(6),
    paddingLeft: u(18),
    paddingRight: u(8),
  };
  const divider = { borderBottomWidth: 1, borderBottomColor: colors.line };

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
      <ScreenHeader title="Đổi mật khẩu" back />
      <ScrollView
        ref={scrollRef}
        contentContainerStyle={{
          flexGrow: 1,
          paddingHorizontal: u(20),
          paddingTop: u(8),
          paddingBottom: u(32),
          gap: u(16),
        }}
        keyboardShouldPersistTaps="handled"
        keyboardDismissMode={Platform.OS === 'ios' ? 'interactive' : 'on-drag'}
        onScroll={onScroll}
        scrollEventThrottle={16}
      >
        <Text maxFontSizeMultiplier={MAX_SCALE} style={[type(u, 15, 21), { color: colors.inkSoft }]}>
          Nhập mật khẩu đang dùng và đặt mật khẩu mới. Sau khi đổi, mọi máy đang đăng nhập sẽ đăng
          xuất để bạn đăng nhập lại bằng mật khẩu mới.
        </Text>

        <View
          style={{
            borderRadius: u(16),
            backgroundColor: colors.surface,
            borderWidth: 1,
            borderColor: colors.line,
            overflow: 'hidden',
          }}
        >
          <View style={[row, divider]}>
            <View style={{ flex: 1, minWidth: 0, gap: u(2) }}>
              <Text maxFontSizeMultiplier={MAX_SCALE} style={label}>
                Mật khẩu hiện tại
              </Text>
              <TextInput
                ref={currentRef}
                accessibilityLabel="Mật khẩu hiện tại"
                value={current}
                onChangeText={(v) => {
                  setCurrent(v);
                  if (error) setError(null);
                }}
                placeholder="Nhập mật khẩu hiện tại"
                placeholderTextColor={colors.inkMuted}
                secureTextEntry={!shown}
                autoComplete="current-password"
                textContentType="password"
                returnKeyType="next"
                submitBehavior="submit"
                onSubmitEditing={() => {
                  nextRef.current?.focus();
                  scrollToFocused();
                }}
                selectionColor={colors.brand}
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

          <View style={[row, divider]}>
            <View style={{ flex: 1, minWidth: 0, gap: u(2) }}>
              <Text maxFontSizeMultiplier={MAX_SCALE} style={label}>
                Mật khẩu mới
              </Text>
              <TextInput
                ref={nextRef}
                accessibilityLabel="Mật khẩu mới"
                value={nextPass}
                onChangeText={(v) => {
                  setNextPass(v);
                  if (error) setError(null);
                }}
                placeholder="Nhập mật khẩu mới"
                placeholderTextColor={colors.inkMuted}
                secureTextEntry={!shown}
                autoComplete="new-password"
                textContentType="newPassword"
                returnKeyType="next"
                submitBehavior="submit"
                onFocus={() => scrollToFocused()}
                onSubmitEditing={() => {
                  confirmRef.current?.focus();
                  scrollToFocused();
                }}
                selectionColor={colors.brand}
                maxFontSizeMultiplier={MAX_SCALE}
                style={field}
              />
            </View>
          </View>

          <View style={row}>
            <View style={{ flex: 1, minWidth: 0, gap: u(2) }}>
              <Text maxFontSizeMultiplier={MAX_SCALE} style={label}>
                Nhập lại mật khẩu mới
              </Text>
              <TextInput
                ref={confirmRef}
                accessibilityLabel="Nhập lại mật khẩu mới"
                value={confirm}
                onChangeText={(v) => {
                  setConfirm(v);
                  if (error) setError(null);
                }}
                placeholder="Nhập lại mật khẩu mới"
                placeholderTextColor={colors.inkMuted}
                secureTextEntry={!shown}
                autoComplete="new-password"
                textContentType="newPassword"
                returnKeyType="go"
                onFocus={() => scrollToFocused()}
                onSubmitEditing={() => void submit()}
                selectionColor={colors.brand}
                maxFontSizeMultiplier={MAX_SCALE}
                style={field}
              />
            </View>
          </View>
        </View>

        <View style={{ marginHorizontal: u(4), gap: u(10) }}>
          <PasswordStrengthMeter d={d} password={nextPass} username={profile.username} />
          <View style={{ gap: u(8) }}>
            <Rule d={d} ok={checks.longEnough} label={`Ít nhất ${PASSWORD_MIN_LENGTH} ký tự`} />
            {overLimit && (
              <Rule d={d} ok={false} warn label="Mật khẩu quá dài, vui lòng rút ngắn bớt." />
            )}
            <Rule
              d={d}
              ok={checks.differsFromCurrent}
              warn={sameAsCurrent}
              label="Khác mật khẩu hiện tại"
            />
            <Rule
              d={d}
              ok={checks.matchesConfirm}
              warn={mismatch}
              label="Hai lần nhập mới giống nhau"
            />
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

        <PrimaryButton
          label="Lưu mật khẩu mới"
          onPress={() => void submit()}
          loading={busy}
          disabled={!canSubmit}
        />
      </ScrollView>
    </KeyboardAwareView>
  );
}
