import { useLingui } from '@lingui/react/macro';
import { router } from 'expo-router';
import { ChevronLeft } from 'lucide-react-native';
import type { ReactNode } from 'react';
import { Pressable, Text, View } from 'react-native';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';

type Props = {
  title: string;
  /** Small line under the title, e.g. "#7C21D0 · Tài khoản". */
  subtitle?: string;
  /** Show a back chevron; defaults to router.back(), or the app entry when there is no history. */
  back?: boolean | (() => void);
  /** Round actions on the right (IconCircleButton). */
  actions?: ReactNode;
  /** Lines the title may take (2 by default); 1 shrinks a long title to fit rather than wrap. */
  titleLines?: number;
};

/**
 * The screen's large title, iOS style: it sits on the page right under the app's one top bar, with no band, line or
 * shadow of its own, so the two never read as stacked bars. A pushed screen puts its back chevron before the title.
 */
export function ScreenHeader({ title, subtitle, back, actions, titleLines = 2 }: Props) {
  const { t } = useLingui();
  const { u } = useDesign();
  // A deep link or a web refresh opens the screen with nothing behind it; GO_BACK would be unhandled.
  const onBack =
    typeof back === 'function'
      ? back
      : () => (router.canGoBack() ? router.back() : router.replace('/'));
  return (
    <View
      style={{
        paddingTop: u(14),
        paddingBottom: u(10),
        paddingLeft: back ? u(6) : u(16),
        paddingRight: u(16),
        flexDirection: 'row',
        alignItems: 'center',
        gap: u(6),
        backgroundColor: colors.ground,
      }}
    >
      {back ? (
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={t`Quay lại`}
          onPress={onBack}
          hitSlop={8}
          cssInterop={false}
          style={({ pressed }) => ({
            width: 44,
            height: 44,
            alignItems: 'center',
            justifyContent: 'center',
            opacity: pressed ? 0.5 : 1,
          })}
        >
          <ChevronLeft size={u(28)} strokeWidth={2.2} color={colors.ink} />
        </Pressable>
      ) : null}
      <View style={{ flex: 1, minWidth: 0 }}>
        <Text
          accessibilityRole="header"
          numberOfLines={titleLines}
          adjustsFontSizeToFit={titleLines === 1}
          minimumFontScale={0.75}
          maxFontSizeMultiplier={MAX_SCALE}
          style={[iosText(u, 'title1', '700'), { letterSpacing: 0.2, color: colors.ink }]}
        >
          {title}
        </Text>
        {subtitle ? (
          <Text
            numberOfLines={1}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'subheadline'), { marginTop: u(2), color: colors.inkMuted }]}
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
