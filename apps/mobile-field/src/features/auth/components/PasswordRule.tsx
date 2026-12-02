import { AlertCircle, Check } from 'lucide-react-native';
import { Text, View } from 'react-native';
import Animated from 'react-native-reanimated';
import { pop } from '@/utils/motion';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import {
  evaluatePasswordStrength,
  type PasswordStrengthHint,
  type PasswordStrengthLevel,
} from '../utils/passwordRules';

type Design = ReturnType<typeof useDesign>;

/** One password rule with its tick: green once met, red when explicitly warning. */
export function Rule({
  d,
  ok,
  warn = false,
  label,
}: {
  d: Design;
  ok: boolean;
  warn?: boolean;
  label: string;
}) {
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
          backgroundColor: warn ? colors.dangerSoft : ok ? colors.brand : 'transparent',
          borderWidth: warn ? 1.5 : ok ? 0 : 1.5,
          borderColor: warn ? colors.danger : colors.lineStrong,
        }}
      >
        {warn ? (
          <AlertCircle size={d.u(12)} strokeWidth={2.5} color={colors.danger} />
        ) : ok ? (
          <Animated.View entering={pop}>
            <Check size={d.u(12)} strokeWidth={3.2} color={colors.surface} />
          </Animated.View>
        ) : null}
      </View>
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={[
          type(d.u, 14, 18),
          {
            flex: 1,
            fontWeight: warn ? '600' : '500',
            color: warn ? colors.danger : ok ? colors.brandInk : colors.inkMuted,
          },
        ]}
      >
        {label}
      </Text>
    </View>
  );
}

const LEVEL_META: Record<PasswordStrengthLevel, { label: string; color: string }> = {
  weak: { label: 'Yếu', color: colors.danger },
  fair: { label: 'Trung bình', color: colors.amber },
  good: { label: 'Khá tốt', color: colors.brand },
  strong: { label: 'An toàn', color: colors.forest },
};

const HINT_COPY: Record<PasswordStrengthHint, string> = {
  short: 'Cần ít nhất 8 ký tự.',
  contains_account: 'Không nên dùng trùng số điện thoại hoặc tên đăng nhập.',
  common: 'Mật khẩu này dễ đoán, nên đổi sang cụm từ dễ nhớ hơn.',
  simple: 'Nên dùng từ 12 ký tự hoặc thêm chữ số để an toàn hơn.',
  good: 'Mật khẩu dễ nhớ và đủ an toàn.',
  strong: 'Mật khẩu rất an toàn.',
};

/** Non-blocking 4-bar strength indicator with plain Vietnamese guidance. */
export function PasswordStrengthMeter({
  d,
  password,
  username,
}: {
  d: Design;
  password: string;
  username?: string | null;
}) {
  if (!password) return null;
  const strength = evaluatePasswordStrength(password, { username });
  const meta = LEVEL_META[strength.level];
  return (
    <View style={{ gap: d.u(6) }} accessibilityLiveRegion="polite">
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: d.u(6) }}>
        {[1, 2, 3, 4].map((bar) => (
          <View
            key={bar}
            style={{
              flex: 1,
              height: d.u(4),
              borderRadius: d.u(2),
              backgroundColor: bar <= strength.score ? meta.color : colors.line,
            }}
          />
        ))}
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[
            type(d.u, 12, 16),
            { marginLeft: d.u(4), fontWeight: '600', color: meta.color },
          ]}
        >
          {meta.label}
        </Text>
      </View>
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={[type(d.u, 13, 17), { color: colors.inkMuted }]}
      >
        {HINT_COPY[strength.hint]}
      </Text>
    </View>
  );
}
