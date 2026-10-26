import { StatusBar } from 'expo-status-bar';
import { Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';

/** Placeholder for a tab whose screen is drawn on the canvas but not built yet. */
export function ComingSoon({ title, body }: { title: string; body: string }) {
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  return (
    <View
      style={{
        flex: 1,
        backgroundColor: colors.ground,
        paddingTop: insets.top + u(16),
        paddingHorizontal: u(20),
      }}
    >
      <StatusBar style="dark" />
      <Text
        accessibilityRole="header"
        maxFontSizeMultiplier={MAX_SCALE}
        style={[type(u, 26, 32), { fontWeight: '700', color: colors.ink }]}
      >
        {title}
      </Text>
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={[type(u, 14, 20), { marginTop: u(8), color: colors.inkMuted }]}
      >
        {body}
      </Text>
    </View>
  );
}
