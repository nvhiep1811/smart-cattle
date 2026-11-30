import { useCallback, useEffect, useMemo, useState } from 'react';
import { Image } from 'expo-image';
import { CheckCircle2 } from 'lucide-react-native';
import { GestureResponderEvent, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import Svg, {
  Circle,
  Defs,
  G,
  LinearGradient,
  Path,
  Rect,
  Stop,
  Text as SvgText,
} from 'react-native-svg';
import { MAX_SCALE, useDesign } from '@/theme';
import { selectionFeedback } from '@/utils/motion';
import {
  MASTER_ARC_P0,
  MASTER_ARC_P1,
  MASTER_ARC_P2,
  MASTER_ARC_P3,
  MASTER_ARC_SVG_PATH,
  arcDotsOf,
  bezierPointsToSvgPath,
  calculateEveningShiftProgress,
  calculateMorningShiftProgress,
  calculateSkyAtmosphere,
  splitBezier,
  timeStringToMinutes,
  type ArcDot,
} from '../utils/skyAtmosphere';
import type { ActiveShiftTask } from '../types';
import { ActiveTaskCard } from './ActiveTaskCard';
import { MoonBody, SunBody } from './CelestialBodies';
import { DEFAULT_SUN, toSolarMinutes, type SunTimes } from '../utils/sunTimes';
import { SegmentedTaskDial, type DialSegment } from './SegmentedTaskDial';
import { WorkStatusPill, type WorkStatusView } from './WorkStatusPill';

const DOT_GREEN = '#1b7340';

/**
 * One task on the arc. Next: a solid green dot in a white ring, readable on day and night skies.
 * Done: green with a tick. Waiting (handed in): a green ring. Late, or returned: orange. Several at once: amber.
 */
function ArcTaskDot({ dot, selected }: { dot: ArcDot; selected: boolean }) {
  const { x, y } = splitBezier(
    MASTER_ARC_P0,
    MASTER_ARC_P1,
    MASTER_ARC_P2,
    MASTER_ARC_P3,
    dot.t,
  ).point;
  return (
    <G>
      {selected && (
        <Circle
          cx={x}
          cy={y}
          r={13}
          fill="rgba(255, 255, 255, 0.4)"
          stroke="#ffffff"
          strokeWidth={1.5}
        />
      )}
      {dot.state === 'done' ? (
        <>
          <Circle cx={x} cy={y} r={8.5} fill={DOT_GREEN} stroke="#ffffff" strokeWidth={1.5} />
          <Path
            d={`M ${x - 3.5},${y + 0.2} L ${x - 1},${y + 2.8} L ${x + 3.8},${y - 2.5}`}
            fill="none"
            stroke="#ffffff"
            strokeWidth={2.2}
            strokeLinecap="round"
            strokeLinejoin="round"
          />
        </>
      ) : dot.state === 'waiting' ? (
        <Circle cx={x} cy={y} r={6.5} fill="#ffffff" stroke={DOT_GREEN} strokeWidth={3} />
      ) : dot.state === 'group' ? (
        <>
          <Circle cx={x} cy={y} r={9} fill="#b45309" stroke="#ffffff" strokeWidth={1.5} />
          <SvgText
            x={x}
            y={y + 3.8}
            textAnchor="middle"
            fontSize={10.5}
            fontWeight="800"
            fill="#ffffff"
          >
            {dot.count}
          </SvgText>
        </>
      ) : (
        <Circle
          cx={x}
          cy={y}
          r={6.5}
          fill={dot.state === 'late' ? '#c2410c' : DOT_GREEN}
          stroke="#ffffff"
          strokeWidth={2.2}
        />
      )}
    </G>
  );
}

export type ShiftMode = 'DAY' | 'NIGHT';

// Arc parameter left open on each side of the sun/moon (about its radius plus a hair), so the arc
// stops at the body instead of running through it; a moon's unlit side then simply shows the sky.
const BODY_GAP_T = 0.028;

/** The day arc split at progress t into the stretch behind and ahead of the sun/moon. */
function arcAroundBody(t: number) {
  if (t >= 0.99)
    return {
      passedArcPath: MASTER_ARC_SVG_PATH,
      remainingArcPath: '',
      celestialPos: MASTER_ARC_P3,
    };
  if (t <= 0.01)
    return {
      passedArcPath: '',
      remainingArcPath: MASTER_ARC_SVG_PATH,
      celestialPos: MASTER_ARC_P0,
    };
  const at = (u: number) =>
    splitBezier(MASTER_ARC_P0, MASTER_ARC_P1, MASTER_ARC_P2, MASTER_ARC_P3, u);
  return {
    passedArcPath: t - BODY_GAP_T > 0.01 ? bezierPointsToSvgPath(at(t - BODY_GAP_T).left) : '',
    remainingArcPath: t + BODY_GAP_T < 0.99 ? bezierPointsToSvgPath(at(t + BODY_GAP_T).right) : '',
    celestialPos: at(t).point,
  };
}

export interface TimelineShiftItem {
  id: string;
  t: number;
  timeStr: string;
  title: string;
  subtitle: string;
  progressStr: string;
  statusLabel: string;
  isCompleted: boolean;
  isUrgent?: boolean;
  barnBadge?: string;
  badgeCount?: number;
  /** The owner's review: handed in and waiting, or sent back for a redo. */
  review?: 'SUBMITTED' | 'RETURNED';
}

interface SolarShiftArcProps {
  remainingTasksCount?: number;
  remainingLabel?: string;
  allDoneLabel?: string;
  activeTask?: ActiveShiftTask | null;
  items?: TimelineShiftItem[];
  currentTimeStr?: string; // "realtime" or static like "09:40"
  shiftStartStr?: string;
  shiftEndStr?: string;
  onPressActiveTask?: () => void;
  onPressDot?: (item: TimelineShiftItem) => void;
  /** Real sunrise/sunset for the farm today; the moon and sun swap there. Defaults to 06:00/18:00. */
  sun?: SunTimes;
  /** Work/break status for the current minute of the day; null hides it. */
  workStatus?: (nowMinutes: number) => WorkStatusView | null;
  /** True while the initial day fetch is in flight and no cached tasks exist yet. */
  isLoading?: boolean;
}

export function SolarShiftArc({
  remainingTasksCount = 0,
  remainingLabel = 'còn lại',
  allDoneLabel = 'xong hết',
  activeTask,
  items = [],
  currentTimeStr = 'realtime',
  shiftStartStr = '6:00',
  shiftEndStr = '18:00',
  onPressActiveTask,
  onPressDot,
  workStatus,
  sun = DEFAULT_SUN,
  isLoading = false,
}: SolarShiftArcProps) {
  const { u, width } = useDesign();

  const cardWidth = Math.min(width - u(32), 480);
  const cardHeight = u(370);
  // The arc layer sits at top u(8), u(215) tall, viewBox 370×215 with "meet": find where the arc feet
  // (y = 194) land on screen so the hour labels sit just below them instead of on the stroke.
  const arcScale = Math.min(cardWidth / 370, u(215) / 215);
  const arcLabelTop = u(8) + (u(215) - 215 * arcScale) / 2 + MASTER_ARC_P0.y * arcScale + u(6);
  // The status pill (top u(12), u(30) tall) in arc viewBox units. Near the apex the time label above
  // the sun/moon would run into it, so there the label moves beside the body, on the side already passed.
  const pillBottomInArc = (u(12) + u(30) - u(8) - (u(215) - 215 * arcScale) / 2) / arcScale;
  const bodyLabel = (pos: { x: number; y: number }) =>
    pos.y - 19 - 12 < pillBottomInArc + 4
      ? { x: pos.x - 16, y: pos.y - 7, anchor: 'end' as const }
      : { x: pos.x, y: pos.y - 19, anchor: 'middle' as const };

  // Determine initial shift mode from current real time (< 12:00 is DAY / Vòm 1, >= 12:00 is NIGHT / Vòm 2)
  const initialMode = useMemo<ShiftMode>(() => {
    if (currentTimeStr && currentTimeStr !== 'realtime') {
      const m = timeStringToMinutes(currentTimeStr);
      return m < 720 ? 'DAY' : 'NIGHT';
    }
    const now = new Date();
    const h = now.getHours();
    return h < 12 ? 'DAY' : 'NIGHT';
  }, [currentTimeStr]);

  const [shiftMode, setShiftMode] = useState<ShiftMode>(initialMode);
  const initialPage = initialMode === 'NIGHT' ? 1 : 0;

  // Real-time clock minutes, updates once every 30 seconds
  const [liveMinutes, setLiveMinutes] = useState<number>(() => {
    const now = new Date();
    return now.getHours() * 60 + now.getMinutes();
  });

  useEffect(() => {
    const timer = setInterval(() => {
      const now = new Date();
      setLiveMinutes(now.getHours() * 60 + now.getMinutes());
    }, 30000);
    return () => clearInterval(timer);
  }, []);

  // Tonight's moon phase; it changes too slowly to follow the 30 s clock.
  const moonDate = useMemo(() => new Date(), []);

  // Currently inspected dot when user touches / taps a dot on the arc
  const [selectedDotId, setSelectedDotId] = useState<string | null>(null);

  // Real database items only - NO fake mock items
  const currentItems = useMemo(() => items ?? [], [items]);

  // Selected dot item
  const selectedItem = useMemo(() => {
    if (!selectedDotId) return null;
    return currentItems.find((item) => item.id === selectedDotId) || null;
  }, [selectedDotId, currentItems]);

  // Active or Inspected task formatted for card layout
  const displayTask: ActiveShiftTask | null = useMemo(() => {
    if (!selectedItem) return activeTask ?? null;

    const isDone = selectedItem.isCompleted;
    return {
      id: selectedItem.id,
      title: selectedItem.title,
      targetInfo: selectedItem.subtitle,
      completedCount: isDone ? 1 : 0,
      totalCount: 1,
      progressPercent: isDone ? 100 : 0,
      startTimeStr: selectedItem.timeStr,
      endTimeStr: selectedItem.timeStr,
      badgeText: selectedItem.statusLabel,
      ratioText: selectedItem.progressStr,
      badgeColor: isDone ? '#166534' : selectedItem.isUrgent ? '#b91c1c' : '#854d0e',
      isUrgent: selectedItem.isUrgent,
    };
  }, [selectedItem, activeTask]);

  const handleSelectDot = useCallback(
    (id: string) => {
      const nextId = selectedDotId === id ? null : id;
      setSelectedDotId(nextId);
      if (nextId) {
        const item = currentItems.find((i) => i.id === nextId);
        if (item) onPressDot?.(item);
      }
    },
    [selectedDotId, currentItems, onPressDot],
  );

  // ==========================================
  // VÒM 1 - CA SÁNG (00:00 - 12:00 trưa)
  // Continuous scaling across morning
  // ==========================================
  const dayProgress = useMemo(
    () => calculateMorningShiftProgress(liveMinutes, currentTimeStr, sun),
    [liveMinutes, currentTimeStr, sun],
  );
  const dayT = dayProgress.t;
  const dayTimeStr = dayProgress.timeStr;
  const dayEffectiveM = dayProgress.effectiveM;

  const daySky = useMemo(
    () => calculateSkyAtmosphere(toSolarMinutes(dayEffectiveM, sun)),
    [dayEffectiveM, sun],
  );

  const {
    passedArcPath: dayPassedArcPath,
    remainingArcPath: dayRemainingArcPath,
    celestialPos: dayCelestialPos,
  } = useMemo(() => arcAroundBody(dayT), [dayT]);

  // ==========================================
  // VÒM 2 - CA CHIỀU & TỐI (12:00 trưa - 24:00 đêm)
  // Continuous scaling across evening & night
  // ==========================================
  const nightProgress = useMemo(
    () => calculateEveningShiftProgress(liveMinutes, currentTimeStr, sun),
    [liveMinutes, currentTimeStr, sun],
  );
  const nightT = nightProgress.t;
  const nightTimeStr = nightProgress.timeStr;

  const {
    passedArcPath: nightPassedArcPath,
    remainingArcPath: nightRemainingArcPath,
    celestialPos: nightCelestialPos,
  } = useMemo(() => arcAroundBody(nightT), [nightT]);

  // Each arc's tasks as dots on the sun's own 720-minute scale, with done / late / group / next.
  const morningItems = useMemo(() => {
    const byId = new Map(currentItems.map((i) => [i.id, i]));
    return arcDotsOf(currentItems, 'morning', dayT).map((d) => ({ ...byId.get(d.id)!, ...d }));
  }, [currentItems, dayT]);
  const eveningItems = useMemo(() => {
    const byId = new Map(currentItems.map((i) => [i.id, i]));
    return arcDotsOf(currentItems, 'evening', nightT).map((d) => ({ ...byId.get(d.id)!, ...d }));
  }, [currentItems, nightT]);

  // Background Image Selection:
  // - Vòm 1: 00:00 - 06:00 dùng dawn; 06:00 - 12:00 dùng daylight cinematic
  // - Vòm 2: 12:00 - 18:00 dùng daylight cinematic; 18:00 - 24:00 dùng night cinematic
  const dayBgSource = useMemo(() => {
    if (dayProgress.bgPeriod === 'dawn') {
      return require('@/assets/images/task-timeline-bg-dawn-cinematic.jpg');
    }
    return require('@/assets/images/task-timeline-bg-cinematic.jpg');
  }, [dayProgress.bgPeriod]);

  const nightBgSource = useMemo(() => {
    if (nightProgress.bgPeriod === 'night') {
      return require('@/assets/images/task-timeline-bg-night-cinematic.jpg');
    }
    return require('@/assets/images/task-timeline-bg-cinematic.jpg');
  }, [nightProgress.bgPeriod]);

  // ==========================================
  // NATIVE iOS HORIZONTAL PAGING & MORPHING
  // ==========================================
  // Work/break status where the page dashes used to be; re-read on each 30 s clock tick.
  const nowMinutes =
    currentTimeStr !== 'realtime' ? timeStringToMinutes(currentTimeStr) : liveMinutes;
  const workStatusView = workStatus ? workStatus(nowMinutes) : null;

  const handleTouchArc = (evt: GestureResponderEvent) => {
    const { locationX, locationY } = evt.nativeEvent;
    const svgX = (locationX / cardWidth) * 370;
    const svgY = (locationY / u(215)) * 215;

    let nearestItem: TimelineShiftItem | null = null;
    let minDist = Infinity;

    for (const item of currentItems) {
      const split = splitBezier(MASTER_ARC_P0, MASTER_ARC_P1, MASTER_ARC_P2, MASTER_ARC_P3, item.t);
      const dist = Math.hypot(split.point.x - svgX, split.point.y - svgY);
      if (dist < minDist) {
        minDist = dist;
        nearestItem = item;
      }
    }

    if (nearestItem && minDist < 58) {
      handleSelectDot(nearestItem.id);
    }
  };

  // Shared ring for both domes: one arc per task of the day, in time order, each its own status.
  const total = currentItems.length;
  const completed = currentItems.filter((i) => i.isCompleted).length;
  const dialSegments = useMemo<DialSegment[]>(
    () =>
      currentItems
        .slice()
        .sort((a, b) => timeStringToMinutes(a.timeStr) - timeStringToMinutes(b.timeStr))
        .map((i) =>
          i.isCompleted || i.review === 'SUBMITTED'
            ? 'done'
            : i.statusLabel === 'ĐANG LÀM'
              ? 'active'
              : 'todo',
        ),
    [currentItems],
  );
  const dialNumber =
    remainingTasksCount === 0 && total > 0 ? completed || total : remainingTasksCount;
  const dialLabel =
    isLoading && total === 0
      ? 'đang tải'
      : total === 0
        ? 'hôm nay'
        : remainingTasksCount === 0
          ? allDoneLabel
          : remainingLabel;

  return (
    <View
      style={{
        width: cardWidth,
        height: cardHeight,
        borderRadius: u(32),
        overflow: 'hidden',
        alignSelf: 'center',
        marginTop: u(10),
        marginBottom: u(16),
        backgroundColor: '#0a101d',
        position: 'relative',
        shadowColor: '#000000',
        shadowOpacity: 0.25,
        shadowRadius: u(16),
        shadowOffset: { width: 0, height: u(6) },
        elevation: 6,
      }}
    >
      {/* 1. Work/break status, where the page dashes used to be (the swipe stays). */}
      {workStatusView ? (
        <View
          pointerEvents="none"
          style={{ position: 'absolute', top: u(12), alignSelf: 'center', zIndex: 50 }}
        >
          <WorkStatusPill status={workStatusView} />
        </View>
      ) : null}

      {/* 2. Native iOS Horizontal Paging ScrollView (120Hz ProMotion Hardware Paging) */}
      <ScrollView
        horizontal
        pagingEnabled
        showsHorizontalScrollIndicator={false}
        bounces
        nestedScrollEnabled
        decelerationRate="fast"
        contentOffset={{ x: initialPage * cardWidth, y: 0 }}
        onMomentumScrollEnd={(e) => {
          const page = Math.round(e.nativeEvent.contentOffset.x / cardWidth);
          const newMode = page === 0 ? 'DAY' : 'NIGHT';
          if (newMode !== shiftMode) {
            selectionFeedback();
            setShiftMode(newMode);
            setSelectedDotId(null);
          }
        }}
      >
        {/* ========================================================= */}
        {/* PAGE 0: VÒM 1 - CA SÁNG (00:00 - 12:00)                   */}
        {/* ========================================================= */}
        <View style={{ width: cardWidth, height: cardHeight, position: 'relative' }}>
          {/* Day / Dawn Background Image */}
          <Image source={dayBgSource} contentFit="cover" style={StyleSheet.absoluteFill} />

          {/* Twilight Overlay if afternoon/sunset */}
          {daySky.twilightTint.opacity > 0 && (
            <View pointerEvents="none" style={StyleSheet.absoluteFill}>
              <Svg width="100%" height="100%" viewBox="0 0 370 370" preserveAspectRatio="none">
                <Defs>
                  <LinearGradient id="dayTwilightGrad" x1="0" y1="0" x2="0" y2="1">
                    <Stop
                      offset="0"
                      stopColor={daySky.twilightTint.top}
                      stopOpacity={daySky.twilightTint.opacity}
                    />
                    <Stop
                      offset="0.65"
                      stopColor={daySky.twilightTint.bottom}
                      stopOpacity={daySky.twilightTint.opacity * 0.75}
                    />
                    <Stop offset="1" stopColor="transparent" stopOpacity={0} />
                  </LinearGradient>
                </Defs>
                <Rect x="0" y="0" width="370" height="370" fill="url(#dayTwilightGrad)" />
              </Svg>
            </View>
          )}

          {/* Day Solar Arc & Celestial Layer */}
          <View
            onTouchStart={handleTouchArc}
            onTouchMove={handleTouchArc}
            style={{
              position: 'absolute',
              top: u(8),
              left: 0,
              right: 0,
              height: u(215),
            }}
          >
            <Svg
              width="100%"
              height="100%"
              viewBox="0 0 370 215"
              preserveAspectRatio="xMidYMid meet"
              style={{ position: 'absolute', top: 0, left: 0 }}
            >
              {/* Passed Arc (Solid Emerald) */}
              {dayPassedArcPath ? (
                <Path
                  d={dayPassedArcPath}
                  fill="none"
                  stroke="#1b7340"
                  strokeWidth={3.5}
                  strokeLinecap="round"
                />
              ) : null}

              {/* Remaining Arc (Dashed White) */}
              {dayRemainingArcPath ? (
                <Path
                  d={dayRemainingArcPath}
                  fill="none"
                  stroke="rgba(255, 255, 255, 0.85)"
                  strokeWidth={2.8}
                  strokeDasharray="4,6"
                  strokeLinecap="round"
                />
              ) : null}

              {/* Celestial Body: Sun or Moon depending on 0h-6h vs 6h-12h (Active in-progress shift only) */}
              {dayProgress.showCelestial ? (
                <G>
                  {dayProgress.celestialType === 'moon' ? (
                    <MoonBody
                      id="day-moon"
                      x={dayCelestialPos.x}
                      y={dayCelestialPos.y}
                      date={moonDate}
                    />
                  ) : (
                    <SunBody id="day-sun" x={dayCelestialPos.x} y={dayCelestialPos.y} />
                  )}
                  <SvgText
                    x={bodyLabel(dayCelestialPos).x}
                    y={bodyLabel(dayCelestialPos).y}
                    textAnchor={bodyLabel(dayCelestialPos).anchor}
                    fontSize={12}
                    fontWeight="800"
                    fill={dayProgress.celestialType === 'moon' ? '#ffffff' : '#262927'}
                  >
                    {dayTimeStr}
                  </SvgText>
                </G>
              ) : null}

              {/* Task dots last, so neither the sun nor its time label hides one. */}
              {morningItems.map((item) => (
                <ArcTaskDot
                  key={`day-${item.id}`}
                  dot={item}
                  selected={selectedDotId === item.id}
                />
              ))}
            </Svg>

            {/* Day Central Segmented Task Dial */}
            <View
              pointerEvents="none"
              style={{
                position: 'absolute',
                alignSelf: 'center',
                top: u(74),
              }}
            >
              <SegmentedTaskDial
                segments={dialSegments}
                centerNumber={dialNumber}
                centerLabel={dialLabel}
                isNight={dayProgress.bgPeriod === 'dawn'}
                size={92}
              />
            </View>

            {/* Touch Target Pressables for Morning Dots */}
            {morningItems.map((item) => {
              const nodeSplit = splitBezier(
                MASTER_ARC_P0,
                MASTER_ARC_P1,
                MASTER_ARC_P2,
                MASTER_ARC_P3,
                item.t,
              );
              const { x: nx, y: ny } = nodeSplit.point;
              const leftPx = (nx / 370) * cardWidth - u(18);
              const topPx = (ny / 215) * u(215) - u(18);

              return (
                <Pressable
                  key={`day-press-${item.id}`}
                  accessibilityRole="button"
                  accessibilityLabel={`${item.timeStr}: ${item.title}`}
                  hitSlop={10}
                  onPress={() => handleSelectDot(item.id)}
                  style={{
                    position: 'absolute',
                    left: leftPx,
                    top: topPx,
                    width: u(36),
                    height: u(36),
                    borderRadius: u(18),
                    zIndex: 40,
                  }}
                />
              );
            })}
          </View>

          {/* Shift Time Labels: (0:00 - 12:00 for Morning) */}
          <View
            pointerEvents="none"
            style={{
              position: 'absolute',
              top: arcLabelTop,
              left: u(14),
              right: u(14),
              flexDirection: 'row',
              justifyContent: 'space-between',
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(14),
                fontWeight: '700',
                color: '#ffffff',
                textShadowColor: 'rgba(0,0,0,0.5)',
                textShadowOffset: { width: 0, height: 1 },
                textShadowRadius: 3,
              }}
            >
              0:00
            </Text>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(14),
                fontWeight: '700',
                color: '#ffffff',
                textShadowColor: 'rgba(0,0,0,0.5)',
                textShadowOffset: { width: 0, height: 1 },
                textShadowRadius: 3,
              }}
            >
              12:00
            </Text>
          </View>

          {/* Bottom Card for Day */}
          <View
            style={{
              position: 'absolute',
              bottom: u(12),
              left: u(10),
              right: u(10),
              zIndex: 45,
            }}
          >
            {displayTask ? (
              <ActiveTaskCard
                task={displayTask}
                onPressAction={() => {
                  if (selectedItem) setSelectedDotId(null);
                  onPressActiveTask?.();
                }}
              />
            ) : (
              <View
                style={{
                  flexDirection: 'row',
                  alignItems: 'center',
                  backgroundColor: '#eff2eb',
                  borderRadius: u(24),
                  paddingHorizontal: u(18),
                  paddingVertical: u(14),
                  borderWidth: 1,
                  borderColor: 'rgba(0, 0, 0, 0.04)',
                  shadowColor: '#000000',
                  shadowOpacity: 0.08,
                  shadowRadius: u(10),
                  shadowOffset: { width: 0, height: u(3) },
                  elevation: 3,
                }}
              >
                <View
                  style={{
                    width: u(38),
                    height: u(38),
                    borderRadius: u(19),
                    backgroundColor: '#d8e4db',
                    alignItems: 'center',
                    justifyContent: 'center',
                    marginRight: u(12),
                  }}
                >
                  <CheckCircle2 size={u(20)} color="#1b7340" />
                </View>
                <View style={{ flex: 1 }}>
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{
                      fontSize: u(15),
                      fontWeight: '600',
                      color: '#111827',
                      letterSpacing: -0.2,
                    }}
                  >
                    {isLoading
                      ? 'Đang tải lịch hôm nay…'
                      : currentItems.length > 0
                        ? 'Đã xong việc trong ngày'
                        : 'Chưa có lịch công việc hôm nay'}
                  </Text>
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{
                      fontSize: u(12),
                      fontWeight: '500',
                      color: '#6b7280',
                      marginTop: u(1),
                    }}
                  >
                    {isLoading
                      ? 'Đang đồng bộ danh sách công việc'
                      : currentItems.length > 0
                        ? `${currentItems.length} việc · xem ở Lịch sử`
                        : 'Tất cả ca trực hiện trường đang ở trạng thái sẵn sàng'}
                  </Text>
                </View>
              </View>
            )}
          </View>
        </View>

        {/* ========================================================= */}
        {/* PAGE 1: VÒM 2 - CA CHIỀU & TỐI (12:00 - 24:00)            */}
        {/* ========================================================= */}
        <View style={{ width: cardWidth, height: cardHeight, position: 'relative' }}>
          {/* Night / Afternoon Background Image depending on 12h-18h vs 18h-24h */}
          <Image source={nightBgSource} contentFit="cover" style={StyleSheet.absoluteFill} />

          {/* Evening Arc & Celestial Layer */}
          <View
            onTouchStart={handleTouchArc}
            onTouchMove={handleTouchArc}
            style={{
              position: 'absolute',
              top: u(8),
              left: 0,
              right: 0,
              height: u(215),
            }}
          >
            <Svg
              width="100%"
              height="100%"
              viewBox="0 0 370 215"
              preserveAspectRatio="xMidYMid meet"
              style={{ position: 'absolute', top: 0, left: 0 }}
            >
              {/* Passed Arc (Moonlit Glowing White / Emerald) */}
              {nightPassedArcPath ? (
                <Path
                  d={nightPassedArcPath}
                  fill="none"
                  stroke={
                    nightProgress.bgPeriod === 'night' ? 'rgba(255, 255, 255, 0.92)' : '#1b7340'
                  }
                  strokeWidth={3.5}
                  strokeLinecap="round"
                />
              ) : null}

              {/* Remaining Arc (Dashed White) */}
              {nightRemainingArcPath ? (
                <Path
                  d={nightRemainingArcPath}
                  fill="none"
                  stroke="rgba(255, 255, 255, 0.85)"
                  strokeWidth={2.8}
                  strokeDasharray="4,6"
                  strokeLinecap="round"
                />
              ) : null}

              {/* Celestial Body: Sun during 12h-18h or Moon during 18h-24h (Active in-progress shift only) */}
              {nightProgress.showCelestial ? (
                <G>
                  {nightProgress.celestialType === 'moon' ? (
                    <MoonBody
                      id="night-moon"
                      x={nightCelestialPos.x}
                      y={nightCelestialPos.y}
                      date={moonDate}
                    />
                  ) : (
                    <SunBody id="night-sun" x={nightCelestialPos.x} y={nightCelestialPos.y} />
                  )}
                  <SvgText
                    x={bodyLabel(nightCelestialPos).x}
                    y={bodyLabel(nightCelestialPos).y}
                    textAnchor={bodyLabel(nightCelestialPos).anchor}
                    fontSize={12}
                    fontWeight="800"
                    fill={nightProgress.celestialType === 'moon' ? '#ffffff' : '#262927'}
                  >
                    {nightTimeStr}
                  </SvgText>
                </G>
              ) : null}

              {eveningItems.map((item) => (
                <ArcTaskDot
                  key={`night-${item.id}`}
                  dot={item}
                  selected={selectedDotId === item.id}
                />
              ))}
            </Svg>

            {/* Night Central Segmented Task Dial */}
            <View
              pointerEvents="none"
              style={{
                position: 'absolute',
                alignSelf: 'center',
                top: u(74),
              }}
            >
              <SegmentedTaskDial
                segments={dialSegments}
                centerNumber={dialNumber}
                centerLabel={dialLabel}
                isNight={nightProgress.bgPeriod === 'night'}
                size={92}
              />
            </View>

            {/* Touch Target Pressables for Evening Dots */}
            {eveningItems.map((item) => {
              const nodeSplit = splitBezier(
                MASTER_ARC_P0,
                MASTER_ARC_P1,
                MASTER_ARC_P2,
                MASTER_ARC_P3,
                item.t,
              );
              const { x: nx, y: ny } = nodeSplit.point;
              const leftPx = (nx / 370) * cardWidth - u(18);
              const topPx = (ny / 215) * u(215) - u(18);

              return (
                <Pressable
                  key={`night-press-${item.id}`}
                  accessibilityRole="button"
                  accessibilityLabel={`${item.timeStr}: ${item.title}`}
                  hitSlop={10}
                  onPress={() => handleSelectDot(item.id)}
                  style={{
                    position: 'absolute',
                    left: leftPx,
                    top: topPx,
                    width: u(36),
                    height: u(36),
                    borderRadius: u(18),
                    zIndex: 40,
                  }}
                />
              );
            })}
          </View>

          {/* Shift Time Labels: (12:00 - 24:00 for Evening) */}
          <View
            pointerEvents="none"
            style={{
              position: 'absolute',
              top: arcLabelTop,
              left: u(14),
              right: u(14),
              flexDirection: 'row',
              justifyContent: 'space-between',
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(14),
                fontWeight: '700',
                color: '#ffffff',
                textShadowColor: 'rgba(0,0,0,0.5)',
                textShadowOffset: { width: 0, height: 1 },
                textShadowRadius: 3,
              }}
            >
              12:00
            </Text>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(14),
                fontWeight: '700',
                color: '#ffffff',
                textShadowColor: 'rgba(0,0,0,0.5)',
                textShadowOffset: { width: 0, height: 1 },
                textShadowRadius: 3,
              }}
            >
              24:00
            </Text>
          </View>

          {/* Bottom Card for Night */}
          <View
            style={{
              position: 'absolute',
              bottom: u(12),
              left: u(10),
              right: u(10),
              zIndex: 45,
            }}
          >
            {displayTask ? (
              <ActiveTaskCard
                task={displayTask}
                onPressAction={() => {
                  if (selectedItem) setSelectedDotId(null);
                  onPressActiveTask?.();
                }}
              />
            ) : (
              <View
                style={{
                  flexDirection: 'row',
                  alignItems: 'center',
                  backgroundColor: '#eff2eb',
                  borderRadius: u(24),
                  paddingHorizontal: u(18),
                  paddingVertical: u(14),
                  borderWidth: 1,
                  borderColor: 'rgba(0, 0, 0, 0.04)',
                  shadowColor: '#000000',
                  shadowOpacity: 0.08,
                  shadowRadius: u(10),
                  shadowOffset: { width: 0, height: u(3) },
                  elevation: 3,
                }}
              >
                <View
                  style={{
                    width: u(38),
                    height: u(38),
                    borderRadius: u(19),
                    backgroundColor: '#d8e4db',
                    alignItems: 'center',
                    justifyContent: 'center',
                    marginRight: u(12),
                  }}
                >
                  <CheckCircle2 size={u(20)} color="#1b7340" />
                </View>
                <View style={{ flex: 1 }}>
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{
                      fontSize: u(15),
                      fontWeight: '600',
                      color: '#111827',
                      letterSpacing: -0.2,
                    }}
                  >
                    {isLoading
                      ? 'Đang tải lịch hôm nay…'
                      : nightProgress.status === 'upcoming'
                        ? 'Ca Chiều & Tối (12:00 - 24:00)'
                        : 'Chưa có lịch công việc ca tối'}
                  </Text>
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{
                      fontSize: u(12),
                      fontWeight: '500',
                      color: '#6b7280',
                      marginTop: u(1),
                    }}
                  >
                    {isLoading
                      ? 'Đang đồng bộ danh sách công việc'
                      : nightProgress.status === 'upcoming'
                        ? 'Sẵn sàng nhận lịch công việc ca tiếp theo'
                        : 'Tất cả ca trực hiện trường đang ở trạng thái sẵn sàng'}
                  </Text>
                </View>
              </View>
            )}
          </View>
        </View>
      </ScrollView>
    </View>
  );
}
