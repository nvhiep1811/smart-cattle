import { Check } from 'lucide-react-native';
import { Text, View } from 'react-native';
import Animated from 'react-native-reanimated';
import { pop } from '@/utils/motion';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';

type Design = ReturnType<typeof useDesign>;

/** One password rule with its tick: green once met (set-password and reset-password screens). */
export function Rule({ d, ok, label }: { d: Design; ok: boolean; label: string }) {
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
          backgroundColor: ok ? colors.brand : 'transparent',
          borderWidth: ok ? 0 : 1.5,
          borderColor: colors.lineStrong,
        }}
      >
        {ok && (
          <Animated.View entering={pop}>
            <Check size={d.u(12)} strokeWidth={3.2} color="#fff" />
          </Animated.View>
        )}
      </View>
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={[
          type(d.u, 14, 18),
          { fontWeight: '500', color: ok ? colors.brandInk : colors.inkMuted },
        ]}
      >
        {label}
      </Text>
    </View>
  );
}
