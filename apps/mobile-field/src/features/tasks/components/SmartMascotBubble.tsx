import * as Haptics from 'expo-haptics';
import { Image } from 'expo-image';
import {
  useCallback,
  useEffect,
  useImperativeHandle,
  useMemo,
  useRef,
  useState,
  type Ref,
} from 'react';
import { Platform, Pressable, Text, View, type LayoutChangeEvent } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import Animated, {
  useAnimatedStyle,
  useSharedValue,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { scheduleOnRN } from 'react-native-worklets';
import { kvStorage } from '@/sync';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { subscribeMascotCollapse } from '../utils/mascotBridge';
import {
  bubblePlacement,
  clampNumber,
  defaultMascotDock,
  MASCOT_BUBBLE_AUTO_HIDE_MS,
  MASCOT_DOCK_STORAGE_KEY,
  mascotBounds,
  parseMascotDock,
  resolveMascotPosition,
  serializeMascotDock,
  snapMascotDock,
  type DockSide,
  type MascotDock,
} from '../utils/mascotDock';

/** Firm magnetic edge snap: settles fast without bouncy wobble. */
const SNAP_SPRING = { damping: 24, stiffness: 260, mass: 0.85 } as const;
const PRESS_SPRING = { damping: 20, stiffness: 320, mass: 0.7 } as const;
const BUBBLE_TIMING = { duration: 180 } as const;
/** iPhone AssistiveTouch idle translucency: unobtrusive at rest, full opacity immediately on touch. */
const IDLE_DIM_OPACITY = 0.42;
const IDLE_DIM_DELAY_MS = 2800;

let memoryDock: MascotDock | null = null;

function nudgeHaptic() {
  if (Platform.OS === 'web') return;
  void Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light).catch(() => undefined);
}

interface DockState {
  dock: MascotDock;
  /** True when updated by a UI-thread spring release so layout sync does not cancel the spring. */
  fromDrag: boolean;
}

export interface SmartMascotBubbleHandle {
  /** Collapse the active speech bubble immediately (e.g. when the parent list starts scrolling). */
  collapseBubble: () => void;
}

interface SmartMascotBubbleProps {
  ref?: Ref<SmartMascotBubbleHandle>;
  /** Hide smoothly (non-interactive) on screens with cameras, task runs, or bottom inputs. */
  visible?: boolean;
  /** Top bar height to keep the draggable mascot strictly below the persistent header. */
  insetTop?: number;
  /** Bottom tab bar height to keep the draggable mascot strictly above the tab bar. */
  insetBottom?: number;
  message?: string;
  badgeCount?: number;
  /** Suppress showing the speech bubble (e.g. while loading, on non-Home tabs, or while sheet is open). */
  suppressBubble?: boolean;
  /** Storage key used to remember the worker's preferred docked side and height. */
  storageKey?: string;
  onPressMascot?: () => void;
  onPressBubble?: () => void;
}

export function SmartMascotBubble({
  ref,
  visible = true,
  insetTop = 0,
  insetBottom = 0,
  message,
  badgeCount = 0,
  suppressBubble = false,
  storageKey = MASCOT_DOCK_STORAGE_KEY,
  onPressMascot,
  onPressBubble,
}: SmartMascotBubbleProps) {
  const { u } = useDesign();
  const mascotSize = u(56);
  const marginX = u(8);
  const marginTop = insetTop + u(12);
  const marginBottom = insetBottom + u(12);
  const bubbleGap = u(10);

  const [box, setBox] = useState({ width: 0, height: 0 });
  const [dockState, setDockState] = useState<DockState>(() => ({
    dock: memoryDock ?? defaultMascotDock(),
    fromDrag: false,
  }));
  const [dragging, setDragging] = useState(false);
  const [idleTick, setIdleTick] = useState(0);
  const [dismissedMessage, setDismissedMessage] = useState<string | null>(null);

  const lastBoundsRef = useRef({ minX: 0, maxX: 0, minY: 0, maxY: 0 });

  const posX = useSharedValue(0);
  const posY = useSharedValue(0);
  const startX = useSharedValue(0);
  const startY = useSharedValue(0);
  const scale = useSharedValue(1);
  const ready = useSharedValue(0);
  const settled = useSharedValue(1);
  const visibility = useSharedValue(visible ? 1 : 0);
  const idleOpacity = useSharedValue(1);
  const bubbleOpacity = useSharedValue(0);
  const bubbleShift = useSharedValue(0);

  const { dock } = dockState;
  const bubbleVisible =
    visible && !!message && !suppressBubble && !dragging && dismissedMessage !== message;

  useEffect(() => {
    visibility.set(withTiming(visible ? 1 : 0, { duration: 130 }));
  }, [visible, visibility]);

  // iPhone AssistiveTouch behavior: stay crisp while active/dragging/speaking, dim to translucent when idle.
  useEffect(() => {
    if (!visible) return;
    idleOpacity.set(withTiming(1, { duration: 150 }));
    if (dragging || bubbleVisible) return;
    const timer = setTimeout(() => {
      idleOpacity.set(withTiming(IDLE_DIM_OPACITY, { duration: 420 }));
    }, IDLE_DIM_DELAY_MS);
    return () => clearTimeout(timer);
  }, [visible, dragging, bubbleVisible, idleTick, idleOpacity]);

  useEffect(() => {
    return subscribeMascotCollapse(() => {
      if (message) setDismissedMessage(message);
    });
  }, [message]);

  useImperativeHandle(
    ref,
    () => ({
      collapseBubble: () => {
        if (message) setDismissedMessage(message);
      },
    }),
    [message],
  );

  const bounds = useMemo(
    () =>
      mascotBounds({
        width: box.width,
        height: box.height,
        size: mascotSize,
        marginX,
        marginTop,
        marginBottom,
      }),
    [box.width, box.height, mascotSize, marginX, marginTop, marginBottom],
  );

  const boundsSV = useSharedValue(bounds);
  useEffect(() => {
    boundsSV.set(bounds);
  }, [bounds, boundsSV]);

  // Restore saved dock position once per mount (memory cache keeps tab switches instant).
  useEffect(() => {
    let active = true;
    void Promise.resolve(kvStorage.getItem(storageKey))
      .then((raw) => {
        if (!active) return;
        const parsed = parseMascotDock(raw);
        if (parsed) {
          memoryDock = parsed;
          setDockState({ dock: parsed, fromDrag: false });
        }
      })
      .catch(() => {
        // Non-critical UI preference: fall back to the default bottom-right dock.
      });
    return () => {
      active = false;
    };
  }, [storageKey]);

  // Sync pixel coordinates on initial measurement, safe-bound resize, or restored persisted dock.
  useEffect(() => {
    if (box.width <= 0 || box.height <= 0 || dragging) return;
    const prev = lastBoundsRef.current;
    const boundsChanged =
      prev.minX !== bounds.minX ||
      prev.maxX !== bounds.maxX ||
      prev.minY !== bounds.minY ||
      prev.maxY !== bounds.maxY;
    lastBoundsRef.current = {
      minX: bounds.minX,
      maxX: bounds.maxX,
      minY: bounds.minY,
      maxY: bounds.maxY,
    };
    if (dockState.fromDrag && !boundsChanged) {
      if (ready.get() === 0) ready.set(1);
      return;
    }
    const target = resolveMascotPosition(dockState.dock, bounds);
    posX.set(target.x);
    posY.set(target.y);
    if (ready.get() === 0) ready.set(1);
  }, [box.width, box.height, dockState, dragging, bounds, posX, posY, ready]);

  // Auto-collapse the speech bubble after a short glance so it never blocks the list behind it.
  useEffect(() => {
    if (!bubbleVisible || !message) return;
    const timer = setTimeout(() => {
      setDismissedMessage(message);
    }, MASCOT_BUBBLE_AUTO_HIDE_MS);
    return () => clearTimeout(timer);
  }, [bubbleVisible, message]);

  // Animate speech bubble appearance/disappearance smoothly along the inward edge.
  useEffect(() => {
    const inwardOffset = dock.side === 'right' ? u(8) : -u(8);
    if (bubbleVisible) {
      bubbleShift.set(inwardOffset);
      bubbleOpacity.set(withTiming(1, BUBBLE_TIMING));
      bubbleShift.set(withTiming(0, BUBBLE_TIMING));
    } else {
      bubbleOpacity.set(withTiming(0, { duration: 140 }));
      bubbleShift.set(withTiming(inwardOffset, { duration: 140 }));
    }
  }, [bubbleVisible, dock.side, bubbleOpacity, bubbleShift, u]);

  const onDragBegin = useCallback(() => {
    setDragging(true);
    if (message) setDismissedMessage(message);
    nudgeHaptic();
  }, [message]);

  const onDragCommit = useCallback(
    (side: DockSide, yRatio: number) => {
      setDragging(false);
      const next: MascotDock = { side, yRatio };
      memoryDock = next;
      setDockState({ dock: next, fromDrag: true });
      nudgeHaptic();
      void Promise.resolve(kvStorage.setItem(storageKey, serializeMascotDock(next))).catch(() => {
        // Non-critical UI preference: position stays in memory for this session.
      });
    },
    [storageKey],
  );

  const handleTapMascot = useCallback(() => {
    setIdleTick((n) => n + 1);
    if (message) setDismissedMessage(message);
    onPressMascot?.();
  }, [message, onPressMascot]);

  const handlePressBubble = useCallback(() => {
    setIdleTick((n) => n + 1);
    if (message) setDismissedMessage(message);
    (onPressBubble ?? onPressMascot)?.();
  }, [message, onPressBubble, onPressMascot]);

  const gesture = useMemo(() => {
    const pan = Gesture.Pan()
      .enabled(visible)
      .minDistance(6)
      .onBegin(() => {
        'worklet';
        idleOpacity.set(withTiming(1, { duration: 120 }));
      })
      .onStart(() => {
        'worklet';
        settled.set(0);
        startX.set(posX.get());
        startY.set(posY.get());
        scale.set(withSpring(1.06, PRESS_SPRING));
        scheduleOnRN(onDragBegin);
      })
      .onUpdate((e) => {
        'worklet';
        const b = boundsSV.get();
        posX.set(clampNumber(startX.get() + e.translationX, b.minX, b.maxX));
        posY.set(clampNumber(startY.get() + e.translationY, b.minY, b.maxY));
      })
      .onEnd((e) => {
        'worklet';
        settled.set(1);
        const b = boundsSV.get();
        const snapped = snapMascotDock(posX.get(), posY.get(), e.velocityX, e.velocityY, b);
        posX.set(withSpring(snapped.x, SNAP_SPRING));
        posY.set(withSpring(snapped.y, SNAP_SPRING));
        scale.set(withSpring(1, PRESS_SPRING));
        scheduleOnRN(onDragCommit, snapped.side, snapped.yRatio);
      })
      .onFinalize(() => {
        'worklet';
        scale.set(withSpring(1, PRESS_SPRING));
        if (settled.get() === 0) {
          settled.set(1);
          const b = boundsSV.get();
          const snapped = snapMascotDock(posX.get(), posY.get(), 0, 0, b);
          posX.set(withSpring(snapped.x, SNAP_SPRING));
          posY.set(withSpring(snapped.y, SNAP_SPRING));
          scheduleOnRN(onDragCommit, snapped.side, snapped.yRatio);
        }
      });

    const tap = Gesture.Tap()
      .enabled(visible)
      .maxDistance(8)
      .onBegin(() => {
        'worklet';
        idleOpacity.set(withTiming(1, { duration: 120 }));
      })
      .onEnd((_e, success) => {
        'worklet';
        if (success) scheduleOnRN(handleTapMascot);
      });

    return Gesture.Exclusive(pan, tap);
  }, [
    boundsSV,
    handleTapMascot,
    idleOpacity,
    onDragBegin,
    onDragCommit,
    posX,
    posY,
    scale,
    settled,
    startX,
    startY,
    visible,
  ]);

  const mascotAnimatedStyle = useAnimatedStyle(() => {
    const v = visibility.get();
    return {
      opacity: ready.get() * v * idleOpacity.get(),
      transform: [
        { translateX: posX.get() },
        { translateY: posY.get() },
        { scale: scale.get() * (0.85 + 0.15 * v) },
      ],
    };
  });

  const bubbleAnimatedStyle = useAnimatedStyle(() => ({
    opacity: bubbleOpacity.get(),
    transform: [{ translateX: bubbleShift.get() }],
  }));

  const onOverlayLayout = useCallback((e: LayoutChangeEvent) => {
    const { width, height } = e.nativeEvent.layout;
    if (width <= 0 || height <= 0) return;
    setBox((prev) => (prev.width === width && prev.height === height ? prev : { width, height }));
  }, []);

  const measured = box.width > 0 && box.height > 0;
  const resolved = measured ? resolveMascotPosition(dock, bounds) : { x: 0, y: 0 };
  const placement = bubblePlacement({
    side: dock.side,
    width: box.width,
    size: mascotSize,
    marginX,
    gap: bubbleGap,
    maxWidth: u(220),
  });
  const anchorBottom = dock.yRatio >= 0.5;
  const bubbleAnchor =
    placement.bubbleSide === 'left'
      ? { right: marginX + mascotSize + bubbleGap }
      : { left: marginX + mascotSize + bubbleGap };
  const bubbleVertical = anchorBottom
    ? { bottom: Math.max(marginBottom, box.height - (resolved.y + mascotSize)) }
    : { top: Math.max(marginTop, resolved.y) };

  return (
    <View
      pointerEvents={visible ? 'box-none' : 'none'}
      onLayout={onOverlayLayout}
      style={{
        position: 'absolute',
        top: 0,
        right: 0,
        bottom: 0,
        left: 0,
        zIndex: 50,
      }}
    >
      {/* Contextual Speech Bubble: flips inward from the docked edge and auto-collapses out of the way. */}
      {measured && !!message && placement.maxWidth > 80 && (
        <Animated.View
          pointerEvents={bubbleVisible ? 'auto' : 'none'}
          style={[
            {
              position: 'absolute',
              ...bubbleAnchor,
              ...bubbleVertical,
              minHeight: mascotSize,
              justifyContent: 'center',
              maxWidth: placement.maxWidth,
            },
            bubbleAnimatedStyle,
          ]}
        >
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={`Gợi ý: ${message}`}
            hitSlop={6}
            onPress={handlePressBubble}
            style={{
              backgroundColor: '#ffffff',
              borderRadius: u(18),
              borderBottomRightRadius: placement.bubbleSide === 'left' ? u(6) : u(18),
              borderBottomLeftRadius: placement.bubbleSide === 'right' ? u(6) : u(18),
              paddingHorizontal: u(14),
              paddingVertical: u(10),
              shadowColor: '#000000',
              shadowOpacity: 0.12,
              shadowRadius: u(10),
              shadowOffset: { width: 0, height: u(3) },
              elevation: 5,
              borderWidth: 1,
              borderColor: '#f1f5f9',
            }}
          >
            <Text
              numberOfLines={3}
              maxFontSizeMultiplier={MAX_SCALE}
              style={[
                type(u, 13, 18),
                {
                  fontWeight: '400',
                  color: colors.ink,
                },
              ]}
            >
              {message}
            </Text>
          </Pressable>
        </Animated.View>
      )}

      {/* Draggable Floating Mascot Avatar with Magnetic Edge Snap */}
      <GestureDetector gesture={gesture}>
        <Animated.View
          pointerEvents={visible ? 'auto' : 'none'}
          accessible={visible}
          accessibilityElementsHidden={!visible}
          importantForAccessibility={visible ? 'yes' : 'no-hide-descendants'}
          accessibilityRole="button"
          accessibilityLabel="Trợ lý thông minh SmartCattle"
          accessibilityHint="Chạm để mở trợ lý, kéo để di chuyển nút sang cạnh khác"
          onAccessibilityTap={handleTapMascot}
          style={[
            {
              position: 'absolute',
              top: 0,
              left: 0,
              width: mascotSize,
              height: mascotSize,
              borderRadius: mascotSize / 2,
              backgroundColor: '#0c4a34',
              alignItems: 'center',
              justifyContent: 'center',
              shadowColor: '#000000',
              shadowOpacity: 0.22,
              shadowRadius: u(10),
              shadowOffset: { width: 0, height: u(4) },
              elevation: 6,
              borderWidth: 2.5,
              borderColor: '#ffffff',
              overflow: 'visible',
            },
            mascotAnimatedStyle,
          ]}
        >
          <Image
            source={require('@/assets/images/onboarding/cow-sketch.png')}
            contentFit="cover"
            style={{
              width: mascotSize - u(6),
              height: mascotSize - u(6),
              borderRadius: (mascotSize - u(6)) / 2,
            }}
          />
          {badgeCount > 0 && (
            <View
              pointerEvents="none"
              style={{
                position: 'absolute',
                top: -u(2),
                right: -u(2),
                minWidth: u(18),
                height: u(18),
                borderRadius: u(9),
                backgroundColor: '#ef4444',
                alignItems: 'center',
                justifyContent: 'center',
                paddingHorizontal: u(4),
                borderWidth: 1.5,
                borderColor: '#ffffff',
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{
                  fontSize: u(10),
                  fontWeight: '600',
                  color: '#ffffff',
                }}
              >
                {badgeCount}
              </Text>
            </View>
          )}
        </Animated.View>
      </GestureDetector>
    </View>
  );
}
