import { useLingui } from '@lingui/react/macro';
import { ArrowLeft, ArrowRight, X } from 'lucide-react-native';
import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import {
  BackHandler,
  Pressable,
  Text,
  View,
  type LayoutChangeEvent,
  type StyleProp,
  type ViewInstance,
  type ViewStyle,
} from 'react-native';
import Svg, { Path } from 'react-native-svg';
import { colors, iosText, MAX_SCALE, useDesign } from '@/constants';
import {
  placeGuideCard,
  sameGuideBox,
  visibleGuideBox,
  type GuideBox,
} from '@/utils/guidePlacement';
import { selectionFeedback, tapFeedback } from '@/utils/motion';

/** A guide points at controls by name; each control hands its own view over with `ref={guideRef('tab.herd')}`. */
type GuideRefFor = (name: string) => (node: ViewInstance | null) => (() => void) | void;

interface Registry {
  ref: GuideRefFor;
  get: (name: string) => ViewInstance | undefined;
}

const NONE: Registry = { ref: () => () => undefined, get: () => undefined };
const GuideRegistryContext = createContext<Registry>(NONE);

/** Holds the views guides can point at. Outside it, `useGuideRef` hands out refs that do nothing. */
export function GuideRegistryProvider({ children }: { children: ReactNode }) {
  const nodes = useRef(new Map<string, ViewInstance>());
  const refs = useRef(new Map<string, ReturnType<GuideRefFor>>());
  const value = useMemo<Registry>(
    () => ({
      ref: (name) => {
        let ref = refs.current.get(name);
        if (!ref) {
          ref = (node: ViewInstance | null) => {
            if (!node) return;
            nodes.current.set(name, node);
            // Forget it only if no newer view took the name meanwhile.
            return () => {
              if (nodes.current.get(name) === node) nodes.current.delete(name);
            };
          };
          refs.current.set(name, ref);
        }
        return ref;
      },
      get: (name) => nodes.current.get(name),
    }),
    [],
  );
  return <GuideRegistryContext.Provider value={value}>{children}</GuideRegistryContext.Provider>;
}

/** `ref={guideRef('home.arc')}` on a View or Pressable lets a guide light it. */
export const useGuideRef = (): GuideRefFor => useContext(GuideRegistryContext).ref;

/** Wraps a block that takes no ref (a whole card, a list) so a guide can light it. Adds no layout of its own. */
export function GuideTarget({
  name,
  style,
  children,
}: {
  name: string;
  style?: StyleProp<ViewStyle>;
  children: ReactNode;
}) {
  const guideRef = useGuideRef();
  return (
    <View ref={guideRef(name)} collapsable={false} style={style}>
      {children}
    </View>
  );
}

export interface GuideCardStep {
  /** The registered control to light; none centres the card on a plain dim. */
  target?: string;
  title: string;
  body: string;
}

/** How long a stop waits for its control (a screen still opening) before the card shows on its own. */
const WAIT_MS = 2500;
const LOOK_MS = 120;
const PAD = 6;
const RADIUS = 14;
const DIM = 'rgba(8,14,11,0.62)';

/** Outer screen plus a rounded hole; even-odd fill leaves the hole clear. */
const dimPath = (w: number, h: number, b: GuideBox | null) => {
  const outer = `M0 0H${w}V${h}H0Z`;
  if (!b) return outer;
  const r = Math.min(RADIUS, b.width / 2, b.height / 2);
  const { left: x, top: y, width: bw, height: bh } = b;
  return (
    `${outer}M${x + r} ${y}H${x + bw - r}A${r} ${r} 0 0 1 ${x + bw} ${y + r}V${y + bh - r}` +
    `A${r} ${r} 0 0 1 ${x + bw - r} ${y + bh}H${x + r}A${r} ${r} 0 0 1 ${x} ${y + bh - r}` +
    `V${y + r}A${r} ${r} 0 0 1 ${x + r} ${y}Z`
  );
};

/**
 * Game-style guide over the whole app: the screen dims, the step's control stays lit and a short card beside it walks
 * on. The lit window is measured from the control itself every few frames, so it follows scrolling and layout.
 * Touches never reach the app underneath; "Bỏ qua", ✕ and the Android back key close it.
 */
export function GuideOverlay({
  step,
  stepKey,
  index,
  total,
  lastLabel,
  onNext,
  onBack,
  onClose,
}: {
  step: GuideCardStep;
  /** Changes with every stop, so a new stop never reuses the last one's lit window. */
  stepKey: string;
  index: number;
  total: number;
  lastLabel: string;
  onNext: () => void;
  onBack: () => void;
  onClose: () => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const registry = useContext(GuideRegistryContext);
  const root = useRef<ViewInstance>(null);
  const [view, setView] = useState({ width: 0, height: 0 });
  const [cardH, setCardH] = useState(0);
  const [found, setFound] = useState<{ key: string; box: GuideBox | null } | null>(null);
  const box = found?.key === stepKey ? found.box : null;
  const searching = !!step.target && found?.key !== stepKey;
  const last = index === total - 1;

  useEffect(() => {
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      onClose();
      return true;
    });
    return () => sub.remove();
  }, [onClose]);

  // Measure the control itself, again and again, relative to this layer.
  useEffect(() => {
    const name = step.target;
    if (!name || view.width === 0) return;
    const began = Date.now();
    let alive = true;
    const show = (b: GuideBox | null) =>
      setFound((prev) =>
        prev?.key === stepKey && sameGuideBox(prev.box, b) ? prev : { key: stepKey, box: b },
      );
    const tick = () => {
      const node = registry.get(name);
      const layer = root.current;
      const late = Date.now() - began > WAIT_MS;
      if (!node || !layer) {
        if (late) show(null);
        return;
      }
      layer.measureInWindow((lx, ly) => {
        node.measureInWindow((x, y, w, h) => {
          if (!alive) return;
          const b = visibleGuideBox({ top: y - ly, left: x - lx, width: w, height: h }, view);
          if (b) show(b);
          else if (late) show(null);
        });
      });
    };
    tick();
    const id = setInterval(tick, LOOK_MS);
    return () => {
      alive = false;
      clearInterval(id);
    };
  }, [registry, step.target, stepKey, view]);

  const onLayout = useCallback((e: LayoutChangeEvent) => {
    const { width, height } = e.nativeEvent.layout;
    setView((prev) => (prev.width === width && prev.height === height ? prev : { width, height }));
  }, []);

  const lit = box
    ? {
        top: box.top - PAD,
        left: box.left - PAD,
        width: box.width + PAD * 2,
        height: box.height + PAD * 2,
      }
    : null;
  const cardW = Math.min(view.width - 32, 440);
  const at = placeGuideCard(lit, view, { width: cardW, height: cardH });
  const stepNo = index + 1;

  return (
    <View
      ref={root}
      onLayout={onLayout}
      onStartShouldSetResponder={() => true}
      accessibilityViewIsModal
      style={{
        position: 'absolute',
        top: 0,
        left: 0,
        right: 0,
        bottom: 0,
        zIndex: 1000,
        elevation: 1000,
      }}
    >
      {view.width > 0 ? (
        <Svg
          width={view.width}
          height={view.height}
          style={{ position: 'absolute', top: 0, left: 0 }}
        >
          <Path d={dimPath(view.width, view.height, lit)} fill={DIM} fillRule="evenodd" />
        </Svg>
      ) : null}
      {lit ? (
        <View
          pointerEvents="none"
          style={{
            position: 'absolute',
            ...lit,
            borderRadius: Math.min(RADIUS, lit.width / 2, lit.height / 2),
            borderWidth: 2,
            borderColor: 'rgba(255,255,255,0.92)',
          }}
        />
      ) : null}

      {view.width > 0 ? (
        <View
          onLayout={(e) => setCardH(Math.round(e.nativeEvent.layout.height))}
          accessibilityLiveRegion="polite"
          pointerEvents={searching ? 'none' : 'auto'}
          style={{
            position: 'absolute',
            top: at.top,
            left: at.left,
            width: cardW,
            opacity: searching || cardH === 0 ? 0 : 1,
            backgroundColor: colors.surface,
            borderRadius: u(16),
            paddingHorizontal: u(16),
            paddingTop: u(14),
            paddingBottom: u(14),
            gap: u(8),
            shadowColor: '#000',
            shadowOpacity: 0.22,
            shadowRadius: u(18),
            shadowOffset: { width: 0, height: u(8) },
            elevation: 12,
          }}
        >
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(10) }}>
            <View
              accessibilityRole="progressbar"
              accessibilityLabel={t`Bước ${stepNo} trên ${total}`}
              style={{
                flex: 1,
                height: 4,
                borderRadius: 2,
                backgroundColor: colors.fill,
                overflow: 'hidden',
              }}
            >
              <View
                style={{
                  width: `${(stepNo / total) * 100}%`,
                  height: 4,
                  backgroundColor: colors.brand,
                }}
              />
            </View>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[
                iosText(u, 'caption1', '600'),
                { color: colors.inkMuted, fontVariant: ['tabular-nums'] },
              ]}
            >
              {`${stepNo}/${total}`}
            </Text>
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={t`Đóng hướng dẫn`}
              hitSlop={10}
              onPress={() => {
                tapFeedback();
                onClose();
              }}
              style={{
                width: 32,
                height: 32,
                borderRadius: 16,
                backgroundColor: colors.fill,
                alignItems: 'center',
                justifyContent: 'center',
              }}
            >
              <X size={u(15)} color={colors.inkMuted} strokeWidth={2.2} />
            </Pressable>
          </View>

          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'headline'), { color: colors.ink }]}
          >
            {step.title}
          </Text>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'subheadline'), { color: colors.inkSoft }]}
          >
            {step.body}
          </Text>

          <View
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              justifyContent: 'flex-end',
              gap: u(8),
              paddingTop: u(4),
            }}
          >
            {!last ? (
              <Pressable
                accessibilityRole="button"
                hitSlop={8}
                onPress={() => {
                  tapFeedback();
                  onClose();
                }}
                style={{
                  minHeight: 40,
                  paddingHorizontal: u(4),
                  justifyContent: 'center',
                  marginRight: 'auto',
                }}
              >
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[iosText(u, 'subheadline', '500'), { color: colors.inkMuted }]}
                >
                  {t`Bỏ qua`}
                </Text>
              </Pressable>
            ) : null}
            {index > 0 ? (
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={t`Quay lại`}
                onPress={() => {
                  selectionFeedback();
                  onBack();
                }}
                style={{
                  width: 40,
                  height: 40,
                  borderRadius: u(12),
                  borderWidth: 1,
                  borderColor: colors.lineStrong,
                  alignItems: 'center',
                  justifyContent: 'center',
                }}
              >
                <ArrowLeft size={u(17)} color={colors.ink} strokeWidth={2} />
              </Pressable>
            ) : null}
            <Pressable
              accessibilityRole="button"
              onPress={() => {
                selectionFeedback();
                onNext();
              }}
              style={{
                minHeight: 40,
                paddingHorizontal: u(16),
                borderRadius: u(12),
                backgroundColor: colors.brand,
                flexDirection: 'row',
                alignItems: 'center',
                gap: u(6),
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[iosText(u, 'subheadline', '600'), { color: colors.surface }]}
              >
                {last ? lastLabel : t`Tiếp`}
              </Text>
              {!last ? <ArrowRight size={u(16)} color={colors.surface} strokeWidth={2.2} /> : null}
            </Pressable>
          </View>
        </View>
      ) : null}
    </View>
  );
}
