import * as Haptics from 'expo-haptics';
import { Platform } from 'react-native';
import {
  Easing,
  FadeIn,
  FadeInDown,
  Keyframe,
  ZoomIn,
  type WithSpringConfig,
} from 'react-native-reanimated';

/**
 * Shared motion language. Everything runs on the UI thread through Reanimated, and the layout
 * animations follow the system "Reduce Motion" setting by default.
 */

/** Press feedback: quick, slightly bouncy, settles without wobble. */
export const pressSpring: WithSpringConfig = { damping: 18, stiffness: 420, mass: 0.6 };

/** Content arriving on a screen: rises a little and fades, staggered by `order`. */
export const rise = (order = 0) =>
  FadeInDown.springify()
    .damping(20)
    .stiffness(170)
    .delay(60 + order * 70);

export const fade = (order = 0) => FadeIn.duration(320).delay(order * 70);

/** A tick or badge that pops into place. */
export const pop = ZoomIn.springify().damping(12).stiffness(260);

/**
 * Splash choreography, matching the design canvas's CSS (`sc-img`, `sc-rise`, `sc-fade`):
 * the artwork settles from 106% over 1.4 s, then brand, headline lines and controls rise 18 px in
 * turn, all on the canvas's ease-out curve cubic-bezier(.22, 1, .36, 1).
 */
const CANVAS_EASE = Easing.bezier(0.22, 1, 0.36, 1);

export const enterArt = new Keyframe({
  0: { opacity: 0, transform: [{ scale: 1.06 }] },
  100: { opacity: 1, transform: [{ scale: 1 }], easing: CANVAS_EASE },
}).duration(1400);

/** `delayMs` is the canvas's `--d`. */
export const enterRise = (delayMs: number) =>
  new Keyframe({
    0: { opacity: 0, transform: [{ translateY: 18 }] },
    100: { opacity: 1, transform: [{ translateY: 0 }], easing: CANVAS_EASE },
  })
    .duration(900)
    .delay(delayMs);

export const enterFade = (delayMs: number) =>
  new Keyframe({ 0: { opacity: 0 }, 100: { opacity: 1, easing: Easing.out(Easing.quad) } })
    .duration(800)
    .delay(delayMs);

/** Haptics are a device feature; the web build simply skips them. */
const native = Platform.OS !== 'web';

export const tapFeedback = () => {
  if (native) void Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light).catch(() => undefined);
};

export const selectionFeedback = () => {
  if (native) void Haptics.selectionAsync().catch(() => undefined);
};

export const errorFeedback = () => {
  if (native)
    void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error).catch(() => undefined);
};

export const successFeedback = () => {
  if (native)
    void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => undefined);
};
