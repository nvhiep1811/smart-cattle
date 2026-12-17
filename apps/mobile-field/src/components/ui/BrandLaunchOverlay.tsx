import { Image } from 'expo-image';
import { StatusBar } from 'expo-status-bar';
import { useEffect } from 'react';
import { StyleSheet, Text, View } from 'react-native';
import Animated, {
  Easing,
  cancelAnimation,
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withDelay,
  withRepeat,
  withSequence,
  withTiming,
} from 'react-native-reanimated';
import { colors, MAX_SCALE, useDesign } from '@/theme';

export type LaunchOverlayPhase = 'hidden' | 'showing' | 'exiting';

const EASE_OUT = Easing.bezier(0.22, 1, 0.36, 1);
const EXIT_DURATION_MS = 250;
const REDUCED_EXIT_DURATION_MS = 180;

interface BrandLaunchOverlayProps {
  phase: LaunchOverlayPhase;
  /** Skip entrance animation for pixel-exact handoff from Native Splash. */
  immediate?: boolean;
  onExited: () => void;
}

/**
 * Fullscreen Instagram-style white brand transition overlay.
 * Renders the exact SmartCattle mark (120px) used by Native Splash on pure white,
 * breathes gently on the UI thread with zero spinners, then zooms and dissolves into Home.
 */
export function BrandLaunchOverlay({
  phase,
  immediate = false,
  onExited,
}: BrandLaunchOverlayProps) {
  const { safeBottom } = useDesign();
  const reducedMotion = useReducedMotion();

  const backdropOpacity = useSharedValue(immediate ? 1 : 0);
  const logoOpacity = useSharedValue(immediate ? 1 : 0);
  const logoScale = useSharedValue(immediate || reducedMotion ? 1 : 0.9);
  const footerOpacity = useSharedValue(immediate ? 1 : 0);

  useEffect(() => {
    if (phase === 'hidden') return;

    cancelAnimation(backdropOpacity);
    cancelAnimation(logoOpacity);
    cancelAnimation(logoScale);
    cancelAnimation(footerOpacity);

    if (phase === 'showing') {
      if (immediate) {
        backdropOpacity.value = 1;
        logoOpacity.value = 1;
        logoScale.value = 1;
        footerOpacity.value = 1;
        if (!reducedMotion) {
          logoScale.value = withDelay(
            140,
            withRepeat(
              withTiming(1.035, { duration: 920, easing: Easing.inOut(Easing.sin) }),
              -1,
              true,
            ),
          );
          logoOpacity.value = withDelay(
            140,
            withRepeat(
              withTiming(0.92, { duration: 920, easing: Easing.inOut(Easing.sin) }),
              -1,
              true,
            ),
          );
        }
        return;
      }

      backdropOpacity.value = 0;
      backdropOpacity.value = withTiming(1, { duration: 180, easing: Easing.out(Easing.cubic) });

      logoOpacity.value = 0;
      logoOpacity.value = reducedMotion
        ? withTiming(1, { duration: 180 })
        : withSequence(
            withTiming(1, { duration: 190, easing: Easing.out(Easing.cubic) }),
            withRepeat(
              withTiming(0.92, { duration: 920, easing: Easing.inOut(Easing.sin) }),
              -1,
              true,
            ),
          );

      if (reducedMotion) {
        logoScale.value = 1;
      } else {
        logoScale.value = 0.9;
        logoScale.value = withSequence(
          withTiming(1, { duration: 220, easing: EASE_OUT }),
          withRepeat(
            withTiming(1.035, { duration: 920, easing: Easing.inOut(Easing.sin) }),
            -1,
            true,
          ),
        );
      }

      footerOpacity.value = 0;
      footerOpacity.value = withDelay(
        80,
        withTiming(1, { duration: 220, easing: Easing.out(Easing.quad) }),
      );
      return;
    }

    // phase === 'exiting'
    const exitMs = reducedMotion ? REDUCED_EXIT_DURATION_MS : EXIT_DURATION_MS;
    footerOpacity.value = withTiming(0, { duration: 140, easing: Easing.out(Easing.quad) });
    logoOpacity.value = withTiming(0, { duration: exitMs - 20, easing: Easing.out(Easing.cubic) });
    if (!reducedMotion) {
      logoScale.value = withTiming(1.11, { duration: exitMs, easing: EASE_OUT });
    }
    backdropOpacity.value = withTiming(0, { duration: exitMs, easing: Easing.out(Easing.cubic) });

    const doneTimer = setTimeout(onExited, exitMs + 20);
    return () => clearTimeout(doneTimer);
  }, [
    phase,
    immediate,
    reducedMotion,
    backdropOpacity,
    logoOpacity,
    logoScale,
    footerOpacity,
    onExited,
  ]);

  const backdropStyle = useAnimatedStyle(() => ({
    opacity: backdropOpacity.value,
  }));

  const logoStyle = useAnimatedStyle(() => ({
    opacity: logoOpacity.value,
    transform: [{ scale: logoScale.value }],
  }));

  const footerStyle = useAnimatedStyle(() => ({
    opacity: footerOpacity.value,
  }));

  if (phase === 'hidden') return null;

  return (
    <Animated.View
      pointerEvents={phase === 'showing' ? 'auto' : 'none'}
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
      style={[styles.overlay, backdropStyle]}
    >
      <StatusBar style="dark" />
      <View style={styles.center}>
        <Animated.View style={logoStyle}>
          <Image
            source={require('@/assets/images/smartcattle-splash-mark.png')}
            contentFit="contain"
            transition={0}
            style={styles.logo}
          />
        </Animated.View>
      </View>
      <Animated.View
        style={[styles.footer, { bottom: Math.max(28, safeBottom + 20) }, footerStyle]}
      >
        <View style={styles.accentBar} />
        <Text maxFontSizeMultiplier={MAX_SCALE} style={styles.brandText}>
          SmartCattle
        </Text>
      </Animated.View>
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  overlay: {
    position: 'absolute',
    top: 0,
    right: 0,
    bottom: 0,
    left: 0,
    backgroundColor: '#ffffff',
    zIndex: 9999,
    elevation: 9999,
  },
  center: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  logo: {
    width: 120,
    height: 120,
  },
  footer: {
    position: 'absolute',
    left: 0,
    right: 0,
    alignItems: 'center',
    gap: 8,
  },
  accentBar: {
    width: 24,
    height: 2.5,
    borderRadius: 999,
    backgroundColor: colors.brand,
    opacity: 0.85,
  },
  brandText: {
    fontSize: 14,
    fontWeight: '600',
    letterSpacing: -0.2,
    color: colors.brandInk,
    opacity: 0.72,
  },
});
