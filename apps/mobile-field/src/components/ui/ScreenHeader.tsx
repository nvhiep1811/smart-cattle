import { useLingui } from '@lingui/react/macro';
import { router } from 'expo-router';
import { ChevronLeft } from 'lucide-react-native';
import type { ReactNode } from 'react';
import { Pressable, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { colors } from '@/theme/colors';
import { MAX_SCALE, type, useDesign } from '@/theme/responsive';

type Props = {
  title: string;
  /** Small line under the title, e.g. "#7C21D0 · Tài khoản". */
  subtitle?: string;
  /** Show a back chevron; defaults to router.back(), or the app entry when there is no history. */
  back?: boolean | (() => void);
  /** Round actions on the right (IconCircleButton). */
  actions?: ReactNode;
};

/**
 * The canvas's screen header: white bar under the status bar, title left (large on tab roots,
 * compact with a back chevron on pushed screens), actions right, a hairline and soft shadow below.
 */
export function ScreenHeader({ title, subtitle, back, actions }: Props) {
  const { t } = useLingui();
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  // A deep link or a web refresh opens the screen with nothing behind it; GO_BACK would be unhandled.
  const onBack =
    typeof back === 'function'
      ? back
      : () => (router.canGoBack() ? router.back() : router.replace('/'));
  return (
    <View
      style={{
        paddingTop: insets.top + u(6),
        paddingBottom: u(10),
        paddingLeft: back ? u(6) : u(20),
        paddingRight: u(16),
        flexDirection: 'row',
        alignItems: 'center',
        gap: u(8),
        backgroundColor: colors.surface,
        borderBottomWidth: 1,
        borderBottomColor: colors.line,
        shadowColor: colors.ink,
        shadowOpacity: 0.06,
        shadowRadius: u(12),
        shadowOffset: { width: 0, height: u(6) },
        elevation: 2,
        zIndex: 2,
      }}
    >
      {back ? (
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={t`Quay lại`}
          onPress={onBack}
          hitSlop={8}
          style={{ width: 44, height: 44, alignItems: 'center', justifyContent: 'center' }}
        >
          <ChevronLeft size={u(26)} strokeWidth={2} color={colors.ink} />
        </Pressable>
      ) : null}
      <View style={{ flex: 1, minWidth: 0 }}>
        <Text
          accessibilityRole="header"
          numberOfLines={1}
          maxFontSizeMultiplier={MAX_SCALE}
          style={[
            type(u, back ? 19 : 24, back ? 24 : 30, -0.02),
            { fontWeight: '700', color: colors.ink },
          ]}
        >
          {title}
        </Text>
        {subtitle ? (
          <Text
            numberOfLines={1}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 13, 18), { color: colors.inkMuted }]}
          >
            {subtitle}
          </Text>
        ) : null}
      </View>
      {actions ? (
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(10) }}>{actions}</View>
      ) : null}
    </View>
  );
}
