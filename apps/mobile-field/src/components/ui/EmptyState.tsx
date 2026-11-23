import type { LucideIcon } from 'lucide-react-native';
import { Text, View } from 'react-native';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';

/** Centered icon, title and one line, for an empty list or a failed load. */
export function EmptyState({
  icon: Icon,
  title,
  body,
}: {
  icon: LucideIcon;
  title: string;
  body?: string;
}) {
  const { u } = useDesign();
  return (
    <View
      style={{ alignItems: 'center', gap: u(8), paddingVertical: u(40), paddingHorizontal: u(24) }}
    >
      <View
        style={{
          width: u(56),
          height: u(56),
          borderRadius: u(16),
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: colors.fill,
        }}
      >
        <Icon size={u(24)} strokeWidth={1.8} color={colors.inkMuted} />
      </View>
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={[iosText(u, 'headline'), { color: colors.ink, textAlign: 'center' }]}
      >
        {title}
      </Text>
      {body ? (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[iosText(u, 'subheadline'), { color: colors.inkMuted, textAlign: 'center' }]}
        >
          {body}
        </Text>
      ) : null}
    </View>
  );
}
