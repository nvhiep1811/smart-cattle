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
  /** Off when the tab bar sits under it and already keeps clear of the home indicator. */
  safeBottom?: boolean;
};

/** Pinned task action; grows with its label and any sibling actions. */
export function FooterBar({
  label,
  icon: Icon,
  tone = 'brand',
  onPress,
  disabled,
  loading,
  note,
  leading,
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
            minHeight: Math.max(52, u(52)),
            minWidth: 0,
            paddingVertical: u(8),
            paddingHorizontal: u(8),
            borderRadius: u(14),
            flexDirection: 'row',
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: off ? colors.lineStrong : BG[tone],
            opacity: pressed ? 0.85 : 1,
          })}
        >
          {loading ? (
            <ActivityIndicator color={colors.forest} />
          ) : (
            <ActionLabel label={label} icon={Icon} color={off ? colors.forest : '#fff'} />
          )}
        </Pressable>
      </View>
    </View>
  );
}
