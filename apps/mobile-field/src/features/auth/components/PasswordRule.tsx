import { t as ui } from '@lingui/core/macro';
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
  weak: {
    get label() {
      return ui`Yếu`;
    },
    color: colors.danger,
  },
  fair: {
    get label() {
      return ui`Trung bình`;
    },
    color: colors.amber,
  },
  good: {
    get label() {
      return ui`Khá tốt`;
    },
    color: colors.brand,
  },
  strong: {
    get label() {
      return ui`An toàn`;
    },
    color: colors.forest,
  },
};

const HINT_COPY: Record<PasswordStrengthHint, string> = {
  get short() {
    return ui`Cần ít nhất 8 ký tự.`;
  },
  get contains_account() {
    return ui`Không nên dùng trùng số điện thoại hoặc tên đăng nhập.`;
  },
  get common() {
    return ui`Mật khẩu này dễ đoán, nên đổi sang cụm từ dễ nhớ hơn.`;
  },
  get simple() {
    return ui`Nên dùng từ 12 ký tự hoặc thêm chữ số để an toàn hơn.`;
  },
  get good() {
    return ui`Mật khẩu dễ nhớ và đủ an toàn.`;
  },
  get strong() {
    return ui`Mật khẩu rất an toàn.`;
  },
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
          style={[type(d.u, 12, 16), { marginLeft: d.u(4), fontWeight: '600', color: meta.color }]}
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
