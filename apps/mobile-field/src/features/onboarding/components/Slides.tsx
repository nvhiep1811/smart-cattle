import { useLingui } from '@lingui/react/macro';
import { Image } from 'expo-image';
import { LinearGradient } from 'expo-linear-gradient';
import { View, type ViewStyle } from 'react-native';
import Animated, { useAnimatedStyle, type SharedValue } from 'react-native-reanimated';
import { BrandMark } from '@/components/ui';
import { enterArt, enterRise } from '@/utils/motion';
import { colors, DISPLAY_TRACKING, MAX_SCALE, type, useDesign } from '@/theme';

/**
 * The three intro slides, drawn exactly as on the canvas (Splash · A, Quảng cáo checklist,
 * AI quét da): same elements at the same canvas coordinates, all scaled by one factor so they fit
 * any phone. The pager draws the dots, next and skip on top.
 */
type Design = ReturnType<typeof useDesign>;

/** Photos rest slightly enlarged so their parallax drift never reveals an edge. */
const MEDIA_SCALE = 1.16;

/** Which page this slide is and the pager's live scroll offset, for scroll-linked motion. */
export type SlideMotion = { index: number; scrollX: SharedValue<number> };

/**
 * Scroll-linked motion, computed on the UI thread from the pager offset (only numbers are
 * captured — calling JS helpers inside these worklets crashes on device):
 * - `media`: photos drift at a slower pace than the page (parallax); scaled 16% so the drift
 *   never shows an edge.
 * - `art`: the transparent engraving drifts and dims.
 * - `float`: cards sink and fade as their page leaves, rise as it arrives.
 * - `head`: the headline fades and slides up into place.
 */
function useSlideMotion({ index, scrollX }: SlideMotion, width: number, lift: number) {
  const media = useAnimatedStyle<ViewStyle>(() => {
    const rel = Math.max(-1, Math.min(1, scrollX.value / width - index));
    return { transform: [{ translateX: rel * width * 0.075 }, { scale: MEDIA_SCALE }] };
  });
  const art = useAnimatedStyle<ViewStyle>(() => {
    const rel = Math.max(-1, Math.min(1, scrollX.value / width - index));
    return { opacity: 1 - Math.abs(rel) * 0.6, transform: [{ translateX: rel * width * 0.22 }] };
  });
  const float = useAnimatedStyle<ViewStyle>(() => {
    const t = Math.min(1, Math.abs(scrollX.value / width - index));
    return {
      opacity: 1 - t * 0.75,
      transform: [{ translateY: t * lift }, { scale: 1 - t * 0.05 }],
    };
  });
  const head = useAnimatedStyle<ViewStyle>(() => {
    const t = Math.min(1, Math.abs(scrollX.value / width - index));
    return { opacity: Math.max(0, 1 - t * 1.6), transform: [{ translateY: t * lift * 0.6 }] };
  });
  return { media, art, float, head };
}

type AnimatedStyle = ReturnType<typeof useAnimatedStyle<ViewStyle>>;

/**
 * One headline size and baseline for all three slides, so swiping never makes the title jump.
 * 36 is the largest that keeps "Checklist công việc," on one line at 390.
 */
const HEADLINE = { px: 36, line: 38, bottom: 108 } as const;

function Headline({
  d,
  lines,
  px,
  line,
  bottom,
  motion,
}: {
  d: Design;
  lines: [string, string];
  px: number;
  line: number;
  bottom: number;
  motion: AnimatedStyle;
}) {
  const t = type(d.u, px, line, DISPLAY_TRACKING);
  return (
    <Animated.View
      accessibilityRole="header"
      style={[
        { position: 'absolute', left: d.u(28), right: d.u(28), bottom: d.bottom(bottom) },
        motion,
      ]}
    >
      <Animated.Text
        entering={enterRise(400)}
        maxFontSizeMultiplier={MAX_SCALE}
        style={[t, { fontWeight: '600', color: colors.ink }]}
      >
        {lines[0]}
      </Animated.Text>
      <Animated.Text
        entering={enterRise(550)}
        maxFontSizeMultiplier={MAX_SCALE}
        style={[t, { fontWeight: '600', color: colors.brand }]}
      >
        {lines[1]}
      </Animated.Text>
    </Animated.View>
  );
}

/** Canvas: dark wash over the top 150 px of a photo, behind the brand mark and skip. */
function TopShade({ d, alpha = 0.55 }: { d: Design; alpha?: number }) {
  return (
    <LinearGradient
      pointerEvents="none"
      colors={[`rgba(8,30,21,${alpha})`, 'rgba(8,30,21,0)']}
      style={{ position: 'absolute', left: 0, right: 0, top: 0, height: d.top(150) }}
    />
  );
}

export function SlideIntro(props: SlideMotion) {
  const { t: tr } = useLingui();
  const d = useDesign();
  const w = d.u(342);
  const m = useSlideMotion(props, d.width, d.u(40));
  return (
    <View
      style={{
        width: d.width,
        height: d.height,
        backgroundColor: colors.ground,
        overflow: 'hidden',
      }}
    >
      <Animated.View
        style={[
          {
            position: 'absolute',
            left: (d.width - w) / 2,
            top: d.top(132),
            width: w,
            height: d.u(380),
          },
          m.art,
        ]}
      >
        <Animated.View entering={enterArt} style={{ flex: 1 }}>
          <Image
            source={require('@/assets/images/onboarding/cow-head.png')}
            accessibilityIgnoresInvertColors
            contentFit="contain"
            style={{ width: '100%', height: '100%' }}
          />
        </Animated.View>
      </Animated.View>
      <BrandMark entering={enterRise(150)} />
      <Headline d={d} lines={[tr`Nuôi bò thịt.`, tr`Nghĩ ít hơn.`]} {...HEADLINE} motion={m.head} />
    </View>
  );
}

/** The farmer-with-checklist engraving is 720 × 759; drawn 350 wide on the canvas frame. */
const FARMER_ASPECT = 759 / 720;

export function SlideChecklist(props: SlideMotion) {
  const { t: tr } = useLingui();
  const d = useDesign();
  const w = d.u(350);
  const m = useSlideMotion(props, d.width, d.u(40));
  return (
    <View
      style={{
        width: d.width,
        height: d.height,
        backgroundColor: colors.ground,
        overflow: 'hidden',
      }}
    >
      <Animated.View
        style={[
          {
            position: 'absolute',
            left: (d.width - w) / 2,
            top: d.top(140),
            width: w,
            height: w * FARMER_ASPECT,
          },
          m.art,
        ]}
      >
        <Animated.View entering={enterArt} style={{ flex: 1 }}>
          <Image
            source={require('@/assets/images/onboarding/farmer-checklist.webp')}
            accessibilityLabel={tr`Tranh khắc người chăm bò cầm bảng việc cần làm bên máng cỏ`}
            contentFit="contain"
            style={{ width: '100%', height: '100%' }}
          />
        </Animated.View>
      </Animated.View>
      <BrandMark entering={enterRise(150)} />
      <Headline
        d={d}
        lines={[tr`Checklist công việc,`, tr`theo dõi online.`]}
        {...HEADLINE}
        motion={m.head}
      />
    </View>
  );
}

/** The skin-scan photo crop is 534 × 768; the lesion sits on the cow's neck at (420, 487). */
const SCAN_PHOTO = { w: 534, h: 768, x: 420, y: 487 };

export function SlideSkinScan(props: SlideMotion) {
  const { t: tr } = useLingui();
  const d = useDesign();
  const { u } = d;
  const m = useSlideMotion(props, d.width, u(48));
  const photoH = d.top(560);
  // Where the neck lands after `cover` scaling, so the marker stays on the cow on any screen.
  const scale = Math.max(d.width / SCAN_PHOTO.w, photoH / SCAN_PHOTO.h);
  // The photo rests at the parallax scale (1.16 about its centre), so the marker follows it.
  const ringX =
    d.width / 2 +
    (SCAN_PHOTO.x * scale - (SCAN_PHOTO.w * scale - d.width) / 2 - d.width / 2) * MEDIA_SCALE;
  const ringY =
    photoH / 2 +
    (SCAN_PHOTO.y * scale - (SCAN_PHOTO.h * scale - photoH) / 2 - photoH / 2) * MEDIA_SCALE;
  const ring = u(34);

  return (
    <View
      style={{
        width: d.width,
        height: d.height,
        backgroundColor: colors.ground,
        overflow: 'hidden',
      }}
    >
      <View
        style={{
          position: 'absolute',
          left: 0,
          right: 0,
          top: 0,
          height: photoH,
          overflow: 'hidden',
        }}
      >
        <Animated.View entering={enterArt} style={{ flex: 1 }}>
          <Animated.View style={[{ flex: 1 }, m.media]}>
            <Image
              source={require('@/assets/images/onboarding/skin-scan.jpg')}
              accessibilityLabel={tr`Nhân viên trại cầm điện thoại quét da một con bò trong chuồng`}
              contentFit="cover"
              style={{ flex: 1 }}
            />
          </Animated.View>
        </Animated.View>
      </View>
      <TopShade d={d} alpha={0.6} />
      <LinearGradient
        pointerEvents="none"
        colors={['rgba(247,247,244,0)', colors.ground]}
        style={{ position: 'absolute', left: 0, right: 0, top: d.top(420), height: u(142) + 2 }}
      />
      <BrandMark light entering={enterRise(150)} />

      <View
        style={{
          position: 'absolute',
          left: ringX - ring / 2,
          top: ringY - ring / 2,
          width: ring,
          height: ring,
          borderRadius: ring / 2,
          borderWidth: 2,
          borderColor: '#fff',
          backgroundColor: 'rgba(225,29,72,0.22)',
          shadowColor: '#e11d48',
          shadowOpacity: 0.55,
          shadowRadius: u(10),
        }}
      />
      <Headline d={d} lines={[tr`AI quét da,`, tr`báo bệnh sớm.`]} {...HEADLINE} motion={m.head} />
    </View>
  );
}
