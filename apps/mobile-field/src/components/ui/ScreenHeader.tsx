import { useLingui } from '@lingui/react/macro';
import { router } from 'expo-router';
import { ChevronLeft } from 'lucide-react-native';
import type { ReactNode } from 'react';
import { Pressable, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';

type Props = {
  title: string;
  /** Small line under the title, e.g. "#7C21D0 · Tài khoản". */
  subtitle?: string;
  /** Show the full subtitle when it identifies the record or barn. */
  wrapSubtitle?: boolean;
  /** Show a back chevron; defaults to router.back(), or the app entry when there is no history. */
  back?: boolean | (() => void);
  /** Round actions on the right (IconCircleButton). */
  actions?: ReactNode;
  /** Lines the title may take (2 by default); 1 shrinks a long title to fit rather than wrap. */
  titleLines?: number;
  /** Stand-alone detail bar. Use only when the navigator's header is hidden. */
  compact?: boolean;
};

export function ScreenHeader({
  title,
  subtitle,
  wrapSubtitle,
  back,
  actions,
  titleLines = 2,
  compact = false,
}: Props) {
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
        paddingTop: compact ? insets.top + u(4) : u(14),
        paddingBottom: compact ? u(4) : u(10),
        paddingLeft: (compact ? insets.left : 0) + (back ? u(6) : u(16)),
        paddingRight: (compact ? insets.right : 0) + u(16),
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
            width: compact ? 48 : 44,
            height: compact ? 48 : 44,
            alignItems: 'center',
            justifyContent: 'center',
            opacity: pressed ? 0.5 : 1,
          })}
        >
          <ChevronLeft size={u(compact ? 24 : 28)} strokeWidth={2.2} color={colors.ink} />
        </Pressable>
      ) : null}
      <View style={{ flex: 1, minWidth: 0 }}>
        <Text
          accessibilityRole="header"
          numberOfLines={titleLines}
          adjustsFontSizeToFit={titleLines === 1}
          minimumFontScale={0.75}
          maxFontSizeMultiplier={MAX_SCALE}
          style={[
            compact ? { fontSize: u(20), fontWeight: '700' } : iosText(u, 'title1', '700'),
            { letterSpacing: 0.2, color: colors.ink },
          ]}
        >
          {title}
        </Text>
        {subtitle ? (
          <Text
            numberOfLines={wrapSubtitle ? undefined : 1}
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
