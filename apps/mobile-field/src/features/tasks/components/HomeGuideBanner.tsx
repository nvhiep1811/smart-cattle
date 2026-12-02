import { Camera, ClipboardCheck, Tag, X } from 'lucide-react-native';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import Animated, {
  Easing,
  useAnimatedStyle,
  useSharedValue,
  withTiming,
} from 'react-native-reanimated';
import { kvStorage } from '@/sync';
import { colors, iosText, MAX_SCALE, useDesign } from '@/theme';
import { selectionFeedback, tapFeedback } from '@/utils/motion';

const GUIDE_STORAGE_KEY = 'smartcattle_home_guide_seen_v1';
const SLIDE_EASE = Easing.bezier(0.22, 1, 0.36, 1);

const STEPS = [
  {
    icon: ClipboardCheck,
    title: 'Xem & nộp việc trong ca',
    body: 'Chạm vào thẻ việc nổi bật hoặc danh sách bên dưới để làm từng bước và gửi báo cáo.',
  },
  {
    icon: Camera,
    title: 'Chụp kiểm tra sức khỏe bò',
    body: 'Dùng nút máy ảnh ở giữa thanh đáy để chụp vùng da bò và gửi kiểm tra nhanh tại chuồng.',
  },
  {
    icon: Tag,
    title: 'Tra cứu đàn & ghi việc nhanh',
    body: 'Mở tab Bò để tìm theo mã thẻ tai, xem tình trạng từng con hoặc bấm "+ Ghi việc" tại chuồng.',
  },
] as const;

/**
 * First-run 3-step guide panel docked flush beneath AppTopBar.
 * Overlays the top edge with a smooth slide-down/slide-up transition without shifting page layout.
 */
export function HomeGuideBanner({ maxWidth }: { maxWidth?: number }) {
  const { u } = useDesign();
  const [mounted, setMounted] = useState(false);
  const [step, setStep] = useState(0);
  const progress = useSharedValue(0);
  const dismissTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  useEffect(() => {
    let alive = true;
    void Promise.resolve(kvStorage.getItem(GUIDE_STORAGE_KEY))
      .then((seen) => {
        if (!alive || seen === '1') return;
        setMounted(true);
        progress.set(withTiming(1, { duration: 320, easing: SLIDE_EASE }));
      })
      .catch(() => undefined);
    return () => {
      alive = false;
      if (dismissTimerRef.current) clearTimeout(dismissTimerRef.current);
    };
  }, [progress]);

  const dismiss = useCallback(() => {
    tapFeedback();
    void Promise.resolve(kvStorage.setItem(GUIDE_STORAGE_KEY, '1')).catch(() => undefined);
    progress.set(withTiming(0, { duration: 220, easing: SLIDE_EASE }));
    if (dismissTimerRef.current) clearTimeout(dismissTimerRef.current);
    dismissTimerRef.current = setTimeout(() => setMounted(false), 230);
  }, [progress]);

  const next = useCallback(() => {
    if (step >= STEPS.length - 1) {
      dismiss();
      return;
    }
    selectionFeedback();
    setStep((s) => s + 1);
  }, [dismiss, step]);

  const sheetStyle = useAnimatedStyle(() => ({
    opacity: progress.get(),
    transform: [{ translateY: (1 - progress.get()) * -140 }],
  }));

  if (!mounted) return null;

  const current = STEPS[step] ?? STEPS[0];
  const Icon = current.icon;
  const isLast = step >= STEPS.length - 1;

  return (
    <View
      pointerEvents="box-none"
      style={{
        position: 'absolute',
        top: 0,
        left: 0,
        right: 0,
        zIndex: 40,
        overflow: 'hidden',
        paddingBottom: u(24),
      }}
    >
      <Animated.View
        accessibilityRole="summary"
        style={[
          {
            width: '100%',
            maxWidth,
            alignSelf: 'center',
            backgroundColor: colors.surface,
            borderBottomLeftRadius: u(20),
            borderBottomRightRadius: u(20),
            borderBottomWidth: StyleSheet.hairlineWidth,
            borderLeftWidth: maxWidth ? StyleSheet.hairlineWidth : 0,
            borderRightWidth: maxWidth ? StyleSheet.hairlineWidth : 0,
            borderColor: colors.lineStrong,
            paddingHorizontal: u(16),
            paddingTop: u(12),
            paddingBottom: u(14),
            gap: u(10),
            shadowColor: colors.ink,
            shadowOpacity: 0.1,
            shadowRadius: u(14),
            shadowOffset: { width: 0, height: u(6) },
            elevation: 6,
          },
          sheetStyle,
        ]}
      >
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(10) }}>
          <View
            style={{
              width: u(34),
              height: u(34),
              borderRadius: u(10),
              backgroundColor: colors.brandSoft,
              alignItems: 'center',
              justifyContent: 'center',
            }}
          >
            <Icon size={u(18)} color={colors.brandInk} strokeWidth={2} />
          </View>
          <View style={{ flex: 1, minWidth: 0 }}>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[iosText(u, 'caption1'), { color: colors.inkMuted, fontWeight: '500' }]}
            >
              Hướng dẫn · {step + 1}/{STEPS.length}
            </Text>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              numberOfLines={1}
              style={[iosText(u, 'headline'), { color: colors.ink }]}
            >
              {current.title}
            </Text>
          </View>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel="Đóng hướng dẫn"
            hitSlop={10}
            onPress={dismiss}
            style={{
              width: 36,
              height: 36,
              borderRadius: 18,
              backgroundColor: colors.fill,
              alignItems: 'center',
              justifyContent: 'center',
            }}
          >
            <X size={u(16)} color={colors.inkMuted} strokeWidth={2.2} />
          </Pressable>
        </View>

        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[iosText(u, 'subheadline'), { color: colors.inkSoft }]}
        >
          {current.body}
        </Text>

        <View
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            justifyContent: 'space-between',
            paddingTop: u(2),
          }}
        >
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(5) }}>
            {STEPS.map((s, idx) => (
              <View
                key={s.title}
                style={{
                  width: idx === step ? u(18) : u(6),
                  height: u(6),
                  borderRadius: u(3),
                  backgroundColor: idx === step ? colors.brand : colors.lineStrong,
                }}
              />
            ))}
          </View>
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(8) }}>
            {!isLast ? (
              <Pressable
                accessibilityRole="button"
                onPress={dismiss}
                hitSlop={8}
                style={{
                  minHeight: 38,
                  paddingHorizontal: u(10),
                  alignItems: 'center',
                  justifyContent: 'center',
                }}
              >
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[iosText(u, 'subheadline'), { fontWeight: '500', color: colors.inkMuted }]}
                >
                  Bỏ qua
                </Text>
              </Pressable>
            ) : null}
            <Pressable
              accessibilityRole="button"
              onPress={next}
              android_ripple={{ color: 'rgba(255,255,255,0.18)', borderless: false }}
              style={{
                minHeight: 38,
                paddingHorizontal: u(16),
                borderRadius: u(12),
                backgroundColor: colors.brand,
                alignItems: 'center',
                justifyContent: 'center',
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[iosText(u, 'subheadline'), { fontWeight: '600', color: colors.surface }]}
              >
                {isLast ? 'Đã hiểu' : 'Tiếp theo'}
              </Text>
            </Pressable>
          </View>
        </View>
      </Animated.View>
    </View>
  );
}
