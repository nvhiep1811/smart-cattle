import { useLingui } from '@lingui/react/macro';
import { useLocalSearchParams, useRouter } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { ArrowRight } from 'lucide-react-native';
import { useCallback, useEffect, useRef, useState } from 'react';
import { FlatList, Pressable, View } from 'react-native';
import Animated, {
  interpolateColor,
  useAnimatedReaction,
  useAnimatedScrollHandler,
  useAnimatedStyle,
  useSharedValue,
  withSpring,
  type SharedValue,
} from 'react-native-reanimated';
import { scheduleOnRN } from 'react-native-worklets';
import { colors, MAX_SCALE, useDesign } from '@/theme';
import { enterFade, enterRise, pressSpring, selectionFeedback, tapFeedback } from '@/utils/motion';
import { markOnboarded } from '../utils/flag';
import { SlideChecklist, SlideIntro, SlideSkinScan } from '../components/Slides';

const SLIDES = [SlideIntro, SlideChecklist, SlideSkinScan];
/** Only slide 3 opens on a photo; there the top action and the status bar turn light. */
const ON_PHOTO = [false, false, true];
/** Replay from sign-in turns pages by itself until the worker touches the screen. */
const AUTOPLAY_MS = 5000;

const DOT_IDLE = 'rgba(0,112,74,0.22)';

/**
 * A page dot that stretches and fills with the finger: its width follows the live scroll offset,
 * not the settled page. Only numbers and strings are captured — a JS helper called inside the
 * worklet would crash on device.
 */
function Dot({
  index,
  scrollX,
  width,
  on,
  off,
}: {
  index: number;
  scrollX: SharedValue<number>;
  width: number;
  on: number;
  off: number;
}) {
  const style = useAnimatedStyle(() => {
    const t = Math.max(0, 1 - Math.abs(scrollX.value / width - index));
    return {
      width: off + (on - off) * t,
      backgroundColor: interpolateColor(t, [0, 1], [DOT_IDLE, colors.brand]),
    };
  });
  return <Animated.View style={[{ height: off, borderRadius: 999 }, style]} />;
}

/**
 * Three swipeable intro slides. On first launch they lead to the welcome screen; opened again
 * from sign-in (`?replay=1`, after 3 idle minutes or "Giới thiệu") they play by themselves.
 * Either way the top-right action goes straight to sign-in.
 */
export function OnboardingScreen() {
  const { t: tr } = useLingui();
  const router = useRouter();
  const replay = useLocalSearchParams<{ replay?: string }>().replay === '1';
  const d = useDesign();
  const { u } = d;
  const width = Math.round(d.width);
  const list = useRef<FlatList<number>>(null);
  const scrollX = useSharedValue(0);
  const nextScale = useSharedValue(1);
  const [page, setPage] = useState(0);
  const [touched, setTouched] = useState(false);

  // The welcome splash closes every run of the intro, first launch or replay.
  const toWelcome = useCallback(
    () => router.push(replay ? { pathname: '/welcome', params: { replay: '1' } } : '/welcome'),
    [replay, router],
  );

  const toLogin = useCallback(async () => {
    tapFeedback();
    if (replay && router.canGoBack()) return router.back();
    await markOnboarded();
    router.replace('/login');
  }, [replay, router]);

  const goTo = useCallback((index: number) => {
    list.current?.scrollToIndex({ index, animated: true });
  }, []);

  useEffect(() => {
    if (!replay || touched) return;
    const timer = setTimeout(
      () => (page === SLIDES.length - 1 ? toWelcome() : goTo(page + 1)),
      AUTOPLAY_MS,
    );
    return () => clearTimeout(timer);
  }, [replay, touched, page, goTo, toWelcome]);

  const next = () => {
    if (page < SLIDES.length - 1) goTo(page + 1);
    else toWelcome();
  };

  const onScroll = useAnimatedScrollHandler((e) => {
    scrollX.value = e.contentOffset.x;
  });

  // The settled page (status bar, autoplay, a11y label) follows the scroll from the UI thread.
  const settle = useCallback(
    (index: number) => {
      const clamped = Math.max(0, Math.min(SLIDES.length - 1, index));
      setPage(clamped);
      if (touched) selectionFeedback();
    },
    [touched],
  );
  useAnimatedReaction(
    () => Math.round(scrollX.value / width),
    (current, previous) => {
      if (previous !== null && current !== previous) scheduleOnRN(settle, current);
    },
  );

  // The top action stays green on the engravings and blends to white on the photo as you swipe.
  const actionColor = useAnimatedStyle(() => ({
    color: interpolateColor(
      scrollX.value / width,
      [0, 1, 2],
      [colors.brandInk, colors.brandInk, '#ffffff'],
    ),
  }));
  const nextStyle = useAnimatedStyle(() => ({ transform: [{ scale: nextScale.value }] }));

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style={ON_PHOTO[page] ? 'light' : 'dark'} animated />
      <Animated.FlatList
        ref={list}
        data={[0, 1, 2]}
        keyExtractor={(i) => String(i)}
        horizontal
        pagingEnabled
        bounces={false}
        showsHorizontalScrollIndicator={false}
        onScroll={onScroll}
        onScrollBeginDrag={() => setTouched(true)}
        scrollEventThrottle={16}
        getItemLayout={(_, index) => ({ length: width, offset: width * index, index })}
        renderItem={({ item }) => {
          const Slide = SLIDES[item];
          return <Slide index={item} scrollX={scrollX} />;
        }}
      />

      {/* Top-right action safely cleared below the status bar — straight to sign-in. */}
      <Animated.View
        entering={enterFade(1000)}
        style={{ position: 'absolute', right: u(16), top: d.safeTop + u(8) }}
      >
        <Pressable
          accessibilityRole="button"
          onPress={() => void toLogin()}
          hitSlop={8}
          style={{
            minHeight: 44,
            justifyContent: 'center',
            paddingHorizontal: u(8),
          }}
        >
          <Animated.Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[{ fontSize: u(15), fontWeight: '400' }, actionColor]}
          >
            {tr`Đăng nhập`}
          </Animated.Text>
        </Pressable>
      </Animated.View>

      {/* Canvas: dots and the 56 next button, 28 from the sides, 40 from the bottom. */}
      <Animated.View
        entering={enterRise(800)}
        style={{
          position: 'absolute',
          left: u(28),
          right: u(28),
          bottom: d.bottom(40),
          flexDirection: 'row',
          alignItems: 'center',
          justifyContent: 'space-between',
        }}
      >
        <View
          accessible
          accessibilityLabel={tr`Trang ${page + 1} trên ${SLIDES.length}`}
          style={{ flexDirection: 'row', alignItems: 'center', gap: u(6) }}
        >
          {SLIDES.map((_, i) => (
            <Dot key={i} index={i} scrollX={scrollX} width={width} on={u(24)} off={u(8)} />
          ))}
        </View>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={tr`Tiếp`}
          onPress={() => {
            tapFeedback();
            setTouched(true);
            next();
          }}
          onPressIn={() => {
            nextScale.set(withSpring(0.92, pressSpring));
          }}
          onPressOut={() => {
            nextScale.set(withSpring(1, pressSpring));
          }}
        >
          <Animated.View
            style={[
              {
                width: Math.max(48, u(56)),
                height: Math.max(48, u(56)),
                borderRadius: 999,
                backgroundColor: colors.brandDeep,
                alignItems: 'center',
                justifyContent: 'center',
              },
              nextStyle,
            ]}
          >
            <ArrowRight size={u(22)} strokeWidth={2} color="#fff" />
          </Animated.View>
        </Pressable>
      </Animated.View>
    </View>
  );
}
