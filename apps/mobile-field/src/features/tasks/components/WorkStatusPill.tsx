import { GlassView, isLiquidGlassAvailable } from 'expo-glass-effect';
import { AlarmClock, Coffee, Moon, Timer, type LucideIcon } from 'lucide-react-native';
import { Text, View } from 'react-native';
import { MAX_SCALE, useDesign } from '@/theme';
import type { WorkClock } from '../utils/workClock';

export interface WorkStatusView {
  kind: WorkClock['kind'];
  title: string;
  /** Time left, shown apart like a Live Activity, e.g. "còn 8 phút". */
  detail?: string;
}

// iOS system colours on a dark capsule.
const ICON: Record<Exclude<WorkClock['kind'], 'working'>, { icon: LucideIcon; color: string }> = {
  beforeWork: { icon: AlarmClock, color: '#ffffff' },
  soonWork: { icon: Timer, color: '#ff9f0a' },
  soonBreak: { icon: Timer, color: '#ff9f0a' },
  soonEnd: { icon: Timer, color: '#ff9f0a' },
  onBreak: { icon: Coffee, color: '#ffd60a' },
  afterWork: { icon: Moon, color: '#bf9fff' },
};

const glass = isLiquidGlassAvailable();

/**
 * Work/break status at the top of the day card, styled like an iOS Live Activity: a dark glass capsule
 * (real Liquid Glass on iOS 26, a translucent fill elsewhere), a status glyph, the state, then the time left.
 */
export function WorkStatusPill({ status }: { status: WorkStatusView }) {
  const { u } = useDesign();
  const glyph = status.kind === 'working' ? null : ICON[status.kind];
  const Icon = glyph?.icon;

  const content = (
    <>
      {Icon ? (
        <Icon size={u(15)} color={glyph.color} strokeWidth={2.2} />
      ) : (
        // On shift: a lit green dot, the "live" mark of an iOS activity.
        <View
          style={{
            width: u(8),
            height: u(8),
            marginHorizontal: u(3.5),
            borderRadius: u(4),
            backgroundColor: '#30d158',
            shadowColor: '#30d158',
            shadowOpacity: 0.9,
            shadowRadius: u(4),
            shadowOffset: { width: 0, height: 0 },
          }}
        />
      )}
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        numberOfLines={1}
        style={{ fontSize: u(13), fontWeight: '400', color: '#ffffff', letterSpacing: -0.1 }}
      >
        {status.title}
      </Text>
      {status.detail ? (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          numberOfLines={1}
          style={{
            fontSize: u(13),
            fontWeight: '400',
            color: glyph?.color === '#ff9f0a' ? '#ff9f0a' : 'rgba(255, 255, 255, 0.62)',
            fontVariant: ['tabular-nums'],
            letterSpacing: -0.1,
          }}
        >
          {status.detail}
        </Text>
      ) : null}
    </>
  );

  const baseStyle = {
    flexDirection: 'row' as const,
    alignItems: 'center' as const,
    gap: u(7),
    height: u(30),
    paddingLeft: u(10),
    paddingRight: u(13),
    borderRadius: u(15),
    overflow: 'hidden' as const,
    shadowColor: '#000000',
    shadowOpacity: 0.22,
    shadowRadius: u(10),
    shadowOffset: { width: 0, height: u(4) },
  };

  if (!glass) {
    return (
      <View
        pointerEvents="none"
        accessibilityLabel={status.detail ? `${status.title}, ${status.detail}` : status.title}
        style={[
          baseStyle,
          {
            backgroundColor: 'rgba(12, 14, 13, 0.78)',
            borderWidth: 0.5,
            borderColor: 'rgba(255, 255, 255, 0.22)',
          },
        ]}
      >
        {content}
      </View>
    );
  }

  return (
    <GlassView
      glassEffectStyle="regular"
      colorScheme="dark"
      tintColor="rgba(0, 0, 0, 0.35)"
      pointerEvents="none"
      accessibilityLabel={status.detail ? `${status.title}, ${status.detail}` : status.title}
      style={baseStyle}
    >
      {content}
    </GlassView>
  );
}
