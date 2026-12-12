import type { LucideIcon } from 'lucide-react-native';
import type { ReactNode } from 'react';
import { ActivityIndicator, Pressable, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { selectionFeedback } from '@/utils/motion';
import { ActionLabel } from './ActionLabel';

/** The one action's colour says its kind: red sends now, black asks first, green saves. */
export type FooterTone = 'danger' | 'ink' | 'brand';

const BG: Record<FooterTone, string> = { danger: colors.danger, ink: colors.ink, brand: '#0d5c3f' };

type Props = {
  label: string;
  icon?: LucideIcon;
  tone?: FooterTone;
  onPress: () => void;
  disabled?: boolean;
  loading?: boolean;
  /** A short line above the button (what is missing, a server refusal). */
  note?: string | null;
  /** A square button left of the main one (scan, camera). */
  leading?: ReactNode;
  /** Let the label wrap beside a sibling button instead of clipping. */
  wrapLabel?: boolean;
  /** Off when the tab bar sits under it and already keeps clear of the home indicator. */
  safeBottom?: boolean;
};

/** Footer pinned to the bottom of a task screen: one 52px button with a one-word label, at the same height everywhere. */
export function FooterBar({
  label,
  icon: Icon,
  tone = 'brand',
  onPress,
  disabled,
  loading,
  note,
  leading,
  wrapLabel,
  safeBottom = false,
}: Props) {
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const off = disabled || loading;
  return (
    <View
      style={{
        paddingHorizontal: u(20),
        paddingTop: u(10),
        paddingBottom: (safeBottom ? Math.max(insets.bottom, 12) : 12) + u(8),
        borderTopWidth: 1,
        borderTopColor: colors.line,
        backgroundColor: colors.surface,
        gap: u(8),
      }}
    >
      {note ? (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            ...iosText(u, 'footnote', '500'),
            color: colors.danger,
            textAlign: 'center',
          }}
        >
          {note}
        </Text>
      ) : null}
      <View style={{ flexDirection: 'row', gap: u(10) }}>
        {leading}
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={label}
          accessibilityState={{ disabled: !!off, busy: !!loading }}
          disabled={off}
          onPress={() => {
            selectionFeedback();
            onPress();
          }}
          // NativeWind wraps every Pressable on native and drops a function style; opt out.
          cssInterop={false}
          style={({ pressed }) => ({
            flex: 1,
            ...(wrapLabel
              ? {
                  minHeight: Math.max(52, u(52)),
                  minWidth: 0,
                  paddingVertical: u(8),
                  paddingHorizontal: u(8),
                }
              : { height: Math.max(52, u(52)) }),
            borderRadius: u(14),
            flexDirection: 'row',
            alignItems: 'center',
            justifyContent: 'center',
            gap: u(8),
            backgroundColor: off ? colors.lineStrong : BG[tone],
            opacity: pressed ? 0.85 : 1,
          })}
        >
          {loading ? (
            <ActivityIndicator color="#fff" />
          ) : wrapLabel ? (
            <ActionLabel label={label} icon={Icon} color="#fff" />
          ) : (
            <>
              {Icon && <Icon size={u(19)} strokeWidth={2} color="#fff" />}
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[iosText(u, 'headline'), { color: '#fff' }]}
              >
                {label}
              </Text>
            </>
          )}
        </Pressable>
      </View>
    </View>
  );
}
