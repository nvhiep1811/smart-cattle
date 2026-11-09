import { useMemo } from 'react';
import { Text, View } from 'react-native';
import Svg, { Circle, Path } from 'react-native-svg';
import { colors, MAX_SCALE, useDesign } from '@/theme';

export type DialSegment = 'done' | 'active' | 'todo';

interface SegmentedTaskDialProps {
  /** One entry per task of the day, in time order (Today.dc.html: one arc per task). */
  segments: DialSegment[];
  centerNumber: number | string;
  centerLabel: string; // "còn lại" | "xong hết" | "hôm nay"
  isNight?: boolean;
  size?: number; // diameter in pixels (default 92)
}

const DAY_COLOR: Record<DialSegment, string> = {
  done: colors.brand,
  active: '#7ec4a5',
  todo: '#e6e8e6',
};

/**
 * The day's task ring from Today.dc.html: one flat-ended arc per task around a white disc,
 * small gaps between them, each arc coloured by that task's own status, with the count inside.
 */
export function SegmentedTaskDial({
  segments,
  centerNumber,
  centerLabel,
  isNight = false,
  size = 92,
}: SegmentedTaskDialProps) {
  const { u } = useDesign();
  const dialSize = u(size);
  const cx = dialSize / 2;
  const cy = dialSize / 2;
  const strokeWidth = u(8);
  const radius = cx - strokeWidth / 2 - u(4.2);
  const count = segments.length;

  const segmentPaths = useMemo(() => {
    if (count === 0) return [];
    const stepDeg = 360 / count;
    // A fixed gap would swallow the arcs on a very busy day, so it never takes more than 40% of a step.
    const gapDeg = count === 1 ? 3.6 : Math.min(3.6, stepDeg * 0.4);
    const toRad = (d: number) => (d * Math.PI) / 180;

    return Array.from({ length: count }, (_, i) => {
      // Start from 12 o'clock (-90 deg), sweeping clockwise
      const aStartDeg = -90 + i * stepDeg + gapDeg / 2;
      const aEndDeg = -90 + (i + 1) * stepDeg - gapDeg / 2;
      // Without the large-arc flag a single task (a ~356° arc) is drawn the short way: a tick.
      const largeArc = aEndDeg - aStartDeg > 180 ? 1 : 0;

      const x1 = +(cx + radius * Math.cos(toRad(aStartDeg))).toFixed(2);
      const y1 = +(cy + radius * Math.sin(toRad(aStartDeg))).toFixed(2);
      const x2 = +(cx + radius * Math.cos(toRad(aEndDeg))).toFixed(2);
      const y2 = +(cy + radius * Math.sin(toRad(aEndDeg))).toFixed(2);

      return `M ${x1},${y1} A ${radius} ${radius} 0 ${largeArc} 1 ${x2},${y2}`;
    });
  }, [count, cx, cy, radius]);

  const colorOf = (segment: DialSegment) => {
    if (isNight) return segment === 'todo' ? 'rgba(255, 255, 255, 0.2)' : '#f8fafc';
    return DAY_COLOR[segment];
  };

  return (
    <View
      style={{
        width: dialSize,
        height: dialSize,
        borderRadius: dialSize / 2,
        backgroundColor: isNight ? 'rgba(19, 32, 52, 0.94)' : '#ffffff',
        alignItems: 'center',
        justifyContent: 'center',
        shadowColor: '#000000',
        shadowOpacity: isNight ? 0.35 : 0.12,
        shadowRadius: u(10),
        shadowOffset: { width: 0, height: u(3) },
        elevation: 4,
        borderWidth: 1,
        borderColor: isNight ? 'rgba(255, 255, 255, 0.1)' : 'rgba(0, 0, 0, 0.03)',
      }}
    >
      <Svg
        width={dialSize}
        height={dialSize}
        viewBox={`0 0 ${dialSize} ${dialSize}`}
        style={{ position: 'absolute', top: 0, left: 0 }}
      >
        {count === 0 ? (
          // No task today: an empty track, not placeholder arcs that would read as tasks.
          <Circle
            cx={cx}
            cy={cy}
            r={radius}
            fill="none"
            stroke={colorOf('todo')}
            strokeWidth={strokeWidth}
          />
        ) : (
          segmentPaths.map((d, idx) => (
            <Path
              key={`seg-${idx}`}
              d={d}
              fill="none"
              stroke={colorOf(segments[idx])}
              strokeWidth={strokeWidth}
              strokeLinecap="butt"
            />
          ))
        )}
      </Svg>

      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{
          fontSize: u(30),
          fontWeight: '800',
          color: isNight ? '#ffffff' : '#111412',
          lineHeight: u(32),
          letterSpacing: -0.6,
        }}
      >
        {centerNumber}
      </Text>

      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{
          fontSize: u(11.5),
          fontWeight: '600',
          color: isNight ? '#94a3b8' : '#6b716d',
          marginTop: u(1),
          letterSpacing: -0.2,
        }}
      >
        {centerLabel}
      </Text>
    </View>
  );
}
