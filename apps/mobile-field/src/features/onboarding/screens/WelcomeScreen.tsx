import { useLocalSearchParams, useRouter } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { View } from 'react-native';
import Animated from 'react-native-reanimated';
import { PrimaryButton } from '@/components/ui';
import { enterRise } from '@/utils/motion';
import { colors, serif, DISPLAY_TRACKING, MAX_SCALE, type, useDesign } from '@/theme';
import { markOnboarded } from '../utils/flag';

/** After the slides: the canvas's text-only welcome, then activation by code. */
export function WelcomeScreen() {
  const router = useRouter();
  const replay = useLocalSearchParams<{ replay?: string }>().replay === '1';
  const d = useDesign();
  const { u } = d;

  const start = async () => {
    // Replayed from sign-in: the worker already has an account, so return there.
    if (replay) return router.dismissTo('/login');
    await markOnboarded();
    // Sign-in sits under activation, so "back" from activation lands on sign-in, not the slides.
    router.replace('/login');
    router.push('/activate');
  };

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <View
        style={{
          flex: 1,
          alignItems: 'center',
          justifyContent: 'center',
          paddingHorizontal: u(32),
          paddingBottom: u(60),
        }}
      >
        <Animated.Text
          entering={enterRise(200)}
          maxFontSizeMultiplier={MAX_SCALE}
          style={[
            type(u, 16, 22),
            { fontWeight: '600', color: colors.brandInk, textAlign: 'center' },
          ]}
        >
          Chào mừng bạn đến với
        </Animated.Text>
        <Animated.Text
          entering={enterRise(400)}
          accessibilityRole="header"
          maxFontSizeMultiplier={MAX_SCALE}
          numberOfLines={1}
          adjustsFontSizeToFit
          style={[
            type(u, 58, 60, DISPLAY_TRACKING),
            { marginTop: u(10), fontFamily: serif, color: colors.brandInk, textAlign: 'center' },
          ]}
        >
          SmartCattle
        </Animated.Text>
        <Animated.View entering={enterRise(700)} style={{ alignItems: 'center' }}>
          <View
            style={{ marginTop: u(16), width: u(28), height: 2, backgroundColor: colors.amber }}
          />
          <Animated.Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[
              type(u, 18, 26),
              { marginTop: u(16), color: colors.inkMuted, textAlign: 'center' },
            ]}
          >
            Ứng dụng dành cho nhân viên trại
          </Animated.Text>
        </Animated.View>
      </View>
      <Animated.View
        entering={enterRise(1100)}
        style={{ position: 'absolute', left: u(28), right: u(28), bottom: d.bottom(40) }}
      >
        <PrimaryButton label="Bắt đầu" onPress={start} />
      </Animated.View>
    </View>
  );
}
