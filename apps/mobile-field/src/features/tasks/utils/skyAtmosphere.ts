/**
 * SmartCattle Mobile Field - Sky Atmospheric Engine
 * Computes real-time sky colors, day-to-night crossfade opacity,
 * twilight gradients, celestial body states (Sun/Moon), and shift arc progress.
 */
import { DEFAULT_SUN, type SunTimes } from './sunTimes.ts';

export type SkyPhase = 'dawn' | 'day' | 'golden_hour' | 'sunset' | 'dusk' | 'night';

export interface TwilightTint {
  top: string;
  bottom: string;
  opacity: number;
}

export interface CelestialState {
  type: 'sun' | 'moon';
  timeStr: string;
  coreColor: string;
  strokeColor: string;
  auraColor: string;
  raysColor?: string;
  labelColor: string;
}

export interface SkyAtmosphere {
  minutesOfDay: number;
  timeStr: string;
  phase: SkyPhase;
  phaseLabel: string;
  nightOpacity: number; // 0.0 (full day) to 1.0 (full night)
  twilightTint: TwilightTint;
  celestial: CelestialState;
  tArc: number; // 0.03 to 0.97 along shift arc
  isNight: boolean;
  gaugeTheme: {
    cardBg: string;
    trackStroke: string;
    progressStroke: string;
    numberColor: string;
    labelColor: string;
  };
}

export interface BezierPoint {
  x: number;
  y: number;
}

export interface BezierSplitResult {
  left: [BezierPoint, BezierPoint, BezierPoint, BezierPoint];
  right: [BezierPoint, BezierPoint, BezierPoint, BezierPoint];
  point: BezierPoint;
}

/**
 * Master curve anchor points:
 * Arc starts at (14, 194), arches up over apex (185, 57.5), and ends at (356, 194).
 * Spans wide (342px) across the 370px viewBox, landing naturally beside 6:00 and 18:00 labels.
 */
export const MASTER_ARC_P0: BezierPoint = { x: 14, y: 194 };
export const MASTER_ARC_P1: BezierPoint = { x: 64, y: 12 };
export const MASTER_ARC_P2: BezierPoint = { x: 306, y: 12 };
export const MASTER_ARC_P3: BezierPoint = { x: 356, y: 194 };

function clamp(val: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, val));
}

function lerpPoint(a: BezierPoint, b: BezierPoint, t: number): BezierPoint {
  return {
    x: +(a.x + (b.x - a.x) * t).toFixed(2),
    y: +(a.y + (b.y - a.y) * t).toFixed(2),
  };
}

/**
 * Split a cubic Bezier at parameter t in [0, 1] using de Casteljau's algorithm.
 */
export function splitBezier(
  p0: BezierPoint,
  p1: BezierPoint,
  p2: BezierPoint,
  p3: BezierPoint,
  t: number,
): BezierSplitResult {
  const safeT = clamp(t, 0.01, 0.99);

  const p01 = lerpPoint(p0, p1, safeT);
  const p12 = lerpPoint(p1, p2, safeT);
  const p23 = lerpPoint(p2, p3, safeT);

  const p012 = lerpPoint(p01, p12, safeT);
  const p123 = lerpPoint(p12, p23, safeT);

  const p0123 = lerpPoint(p012, p123, safeT);

  return {
    left: [p0, p01, p012, p0123],
    right: [p0123, p123, p23, p3],
    point: p0123,
  };
}

/**
 * Convert 4 cubic Bezier points into an SVG path command string.
 */
export function bezierPointsToSvgPath(
  pts: [BezierPoint, BezierPoint, BezierPoint, BezierPoint],
): string {
  return `M ${pts[0].x.toFixed(1)},${pts[0].y.toFixed(1)} C ${pts[1].x.toFixed(1)},${pts[1].y.toFixed(1)} ${pts[2].x.toFixed(1)},${pts[2].y.toFixed(1)} ${pts[3].x.toFixed(1)},${pts[3].y.toFixed(1)}`;
}

export const MASTER_ARC_SVG_PATH = bezierPointsToSvgPath([
  MASTER_ARC_P0,
  MASTER_ARC_P1,
  MASTER_ARC_P2,
  MASTER_ARC_P3,
]);

/**
 * 3 Continuous Shift Time Periods in a 24-hour Cattle Farm Day:
 * 1) dawn_new_day: 00:00 - 05:59 (12h đêm tới 6h sáng) - Ca Đêm tiếp diễn qua ngày mới, trời tờ mờ sáng
 * 2) day_shift:    06:00 - 17:59 (6h sáng tới 6h chiều) - Ca Ngày chính
 * 3) night_shift:  18:00 - 23:59 (6h chiều tới 12h đêm) - Ca Đêm nửa đầu
 */
export type ShiftTimePeriod = 'dawn_new_day' | 'day_shift' | 'night_shift_evening';

export function getShiftTimePeriod(minutesOfDay: number): ShiftTimePeriod {
  const m = ((Math.round(minutesOfDay) % 1440) + 1440) % 1440;
  if (m < 360) return 'dawn_new_day';
  if (m < 1080) return 'day_shift';
  return 'night_shift_evening';
}

export interface ShiftProgressState {
  t: number; // 0.0 to 1.0 (clamped parameter for arc)
  timeStr: string; // e.g. "06:00", "08:37", "12:00", "18:00", "22:33"
  effectiveM: number;
  status: 'upcoming' | 'in_progress' | 'completed';
  celestialType: 'sun' | 'moon';
  showCelestial: boolean; // Only true when shift is currently in_progress
  bgPeriod: 'dawn' | 'day' | 'night';
}

/**
 * VÒM 1 - CA SÁNG (00:00 - 12:00 trưa):
 * Span 720 phút của nửa ngày đầu.
 * - 00:00 - 05:59: Nửa đêm tới tờ mờ sáng (Mặt Trăng di chuyển 0:00 -> 6:00, nền rạng đông / đêm).
 * - 06:00 - 11:59: Sáng sớm tới trưa (Mặt Trời di chuyển 6:00 -> 12:00, nền trời sáng đồng cỏ).
 * - >= 12:00: Ca sáng đã hoàn thành -> Dừng ở điểm cuối 12:00 (t=1.0). Mặt Trời chuyển sang Vòm 2.
 */
export function calculateMorningShiftProgress(
  liveMinutes: number,
  currentTimeStr?: string,
  sun: SunTimes = DEFAULT_SUN,
): ShiftProgressState {
  const m =
    currentTimeStr && currentTimeStr !== 'realtime'
      ? timeStringToMinutes(currentTimeStr)
      : ((Math.round(liveMinutes) % 1440) + 1440) % 1440;

  // >= 12:00 (720 min): Ca sáng ĐÃ HOÀN TẤT -> 100% tiến độ, thiên thể đã chuyển sang Vòm 2
  if (m >= 720) {
    return {
      t: 1.0,
      timeStr: '12:00',
      effectiveM: 720,
      status: 'completed',
      celestialType: 'sun',
      showCelestial: false,
      bgPeriod: 'day',
    };
  }

  // 00:00 - 11:59: Ca sáng ĐANG DIỄN RA
  const t = Math.max(0.005, Math.min(0.995, m / 720));
  const isNightDawn = m < sun.sunrise; // moon until the real sunrise
  return {
    t,
    timeStr: minutesToTimeString(m),
    effectiveM: m,
    status: 'in_progress',
    celestialType: isNightDawn ? 'moon' : 'sun',
    showCelestial: true,
    bgPeriod: isNightDawn ? 'dawn' : 'day',
  };
}

/**
 * VÒM 2 - CA CHIỀU & TỐI (12:00 trưa - 24:00 đêm):
 * Span 720 phút của nửa ngày sau.
 * - < 12:00: Buổi sáng, Ca chiều/tối CHƯA BẮT ĐẦU (Upcoming) -> Toàn bộ cung là nét đứt trắng,
 *   KHÔNG hiển thị Mặt Trời hay Mặt Trăng đậu sẵn ở 12:00!
 * - 12:00 - 17:59: Chiều nắng xế tới hoàng hôn (Mặt Trời di chuyển 12:00 -> 18:00, nền trời ban ngày/hoàng hôn).
 * - 18:00 - 23:59: Tối muộn tới nửa đêm (Mặt Trăng di chuyển 18:00 -> 24:00, nền trời đêm đầy sao).
 */
export function calculateEveningShiftProgress(
  liveMinutes: number,
  currentTimeStr?: string,
  sun: SunTimes = DEFAULT_SUN,
): ShiftProgressState {
  const m =
    currentTimeStr && currentTimeStr !== 'realtime'
      ? timeStringToMinutes(currentTimeStr)
      : ((Math.round(liveMinutes) % 1440) + 1440) % 1440;

  // < 12:00 (buổi sáng): Ca chiều/tối CHƯA BẮT ĐẦU -> Trạng thái upcoming, KHÔNG đậu sẵn thiên thể
  if (m < 720) {
    return {
      t: 0.0,
      timeStr: '12:00',
      effectiveM: 720,
      status: 'upcoming',
      celestialType: 'sun',
      showCelestial: false,
      bgPeriod: 'day',
    };
  }

  // 12:00 - 23:59: Ca chiều & tối ĐANG DIỄN RA
  const eveningMins = m - 720;
  const t = Math.max(0.005, Math.min(0.995, eveningMins / 720));
  const isNightStars = m >= sun.sunset; // moon from the real sunset
  return {
    t,
    timeStr: minutesToTimeString(m),
    effectiveM: m,
    status: 'in_progress',
    celestialType: isNightStars ? 'moon' : 'sun',
    showCelestial: true,
    bgPeriod: isNightStars ? 'night' : 'day',
  };
}

/**
 * Backward-compatible wrappers for Day Shift (Vòm 1) and Night Shift (Vòm 2)
 */
export function calculateDayShiftProgress(
  liveMinutes: number,
  currentTimeStr?: string,
): ShiftProgressState {
  return calculateMorningShiftProgress(liveMinutes, currentTimeStr);
}

export function calculateNightShiftProgress(
  liveMinutes: number,
  currentTimeStr?: string,
): ShiftProgressState {
  return calculateEveningShiftProgress(liveMinutes, currentTimeStr);
}

/**
 * Maps a task's scheduled time ("HH:mm") to the appropriate shift arc and parameter t.
 * - Tasks < 12:00 map to Morning Arc (Vòm 1) with t = minutes / 720.
 * - Tasks >= 12:00 map to Evening Arc (Vòm 2) with t = (minutes - 720) / 720.
 */
export function mapTaskTimeToArc(timeStr: string): {
  shift: 'MORNING' | 'EVENING';
  t: number;
} {
  const m = timeStringToMinutes(timeStr);
  if (m < 720) {
    return {
      shift: 'MORNING',
      t: Math.max(0.06, Math.min(0.94, +(m / 720).toFixed(3))),
    };
  }
  return {
    shift: 'EVENING',
    t: Math.max(0.06, Math.min(0.94, +((m - 720) / 720).toFixed(3))),
  };
}

/**
 * Parse "HH:mm" to minutes from midnight (0 to 1439).
 */
export function timeStringToMinutes(timeStr: string): number {
  const [hStr, mStr] = timeStr.split(':');
  const h = parseInt(hStr || '0', 10);
  const m = parseInt(mStr || '0', 10);
  return clamp(h * 60 + m, 0, 1439);
}

/**
 * Format minutes from midnight to "HH:mm".
 */
export function minutesToTimeString(totalMinutes: number): string {
  const safe = Math.floor(clamp(totalMinutes, 0, 1439));
  const h = Math.floor(safe / 60);
  const m = safe % 60;
  return `${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}`;
}

/**
 * Calculate comprehensive sky atmosphere parameters from minutes of day.
 * Standard shift is 06:00 (360m) to 18:00 (1080m).
 */
export function calculateSkyAtmosphere(minutesOfDay: number): SkyAtmosphere {
  const m = clamp(minutesOfDay, 0, 1439);
  const timeStr = minutesToTimeString(m);

  let phase: SkyPhase = 'day';
  let phaseLabel = 'Ban ngày';
  let nightOpacity = 0;
  let twilightTint: TwilightTint = { top: '#000000', bottom: '#000000', opacity: 0 };
  let celestialType: 'sun' | 'moon' = 'sun';
  let celestialCore = '#fde047';
  let celestialStroke = '#ca8a04';
  let celestialAura = 'rgba(253, 224, 71, 0.35)';
  let celestialRays = '#ca8a04';
  let labelColor = '#262927';

  // 1. Dawn: 05:00 (300) to 06:30 (390)
  if (m >= 300 && m < 390) {
    phase = 'dawn';
    phaseLabel = 'Bình minh';
    const progress = (m - 300) / 90;
    nightOpacity = +(1.0 - progress).toFixed(2);
    twilightTint = {
      top: '#f43f5e',
      bottom: '#fbbf24',
      opacity: +(0.32 * Math.sin(progress * Math.PI)).toFixed(2),
    };
    celestialType = progress >= 0.5 ? 'sun' : 'moon';
    if (celestialType === 'sun') {
      celestialCore = '#fef08a';
      celestialStroke = '#d97706';
      celestialAura = 'rgba(254, 240, 138, 0.4)';
      celestialRays = '#d97706';
      labelColor = '#374151';
    } else {
      celestialCore = '#f1f5f9';
      celestialStroke = '#94a3b8';
      celestialAura = 'rgba(226, 232, 240, 0.35)';
      labelColor = '#f8fafc';
    }
  }
  // 2. Full Daylight: 06:30 (390) to 15:45 (945)
  else if (m >= 390 && m < 945) {
    phase = 'day';
    phaseLabel = 'Ban ngày';
    nightOpacity = 0;
    twilightTint = { top: '#38bdf8', bottom: '#bae6fd', opacity: 0 };
    celestialType = 'sun';
    celestialCore = '#fde047';
    celestialStroke = '#ca8a04';
    celestialAura = 'rgba(253, 224, 71, 0.35)';
    celestialRays = '#ca8a04';
    labelColor = '#262927';
  }
  // 3. Golden Hour / Late Afternoon: 15:45 (945) to 17:15 (1035)
  else if (m >= 945 && m < 1035) {
    phase = 'golden_hour';
    phaseLabel = 'Nắng chiều';
    const progress = (m - 945) / 90; // 0 -> 1
    nightOpacity = +(progress * 0.22).toFixed(2);
    twilightTint = {
      top: '#f59e0b',
      bottom: '#ea580c',
      opacity: +(progress * 0.32).toFixed(2),
    };
    celestialType = 'sun';
    celestialCore = '#fb923c';
    celestialStroke = '#c2410c';
    celestialAura = 'rgba(251, 146, 60, 0.42)';
    celestialRays = '#ea580c';
    labelColor = '#1f2937';
  }
  // 4. Sunset / Transition to Night: 17:15 (1035) to 18:45 (1125)
  else if (m >= 1035 && m < 1125) {
    phase = 'sunset';
    phaseLabel = 'Hoàng hôn';
    const progress = (m - 1035) / 90; // 0 -> 1
    nightOpacity = +(0.22 + progress * 0.58).toFixed(2); // 0.22 -> 0.80
    twilightTint = {
      top: '#6366f1',
      bottom: '#e11d48',
      opacity: +(0.45 * Math.sin(progress * Math.PI) + 0.1).toFixed(2),
    };
    celestialType = progress < 0.75 ? 'sun' : 'moon';
    if (celestialType === 'sun') {
      celestialCore = '#f97316';
      celestialStroke = '#9a3412';
      celestialAura = 'rgba(249, 115, 22, 0.5)';
      celestialRays = '#c2410c';
      labelColor = '#1e1b4b';
    } else {
      celestialCore = '#f8fafc';
      celestialStroke = '#cbd5e1';
      celestialAura = 'rgba(186, 230, 253, 0.4)';
      labelColor = '#ffffff';
    }
  }
  // 5. Dusk / Twilight into Night: 18:45 (1125) to 20:00 (1200)
  else if (m >= 1125 && m < 1200) {
    phase = 'dusk';
    phaseLabel = 'Chạng vạng';
    const progress = (m - 1125) / 75; // 0 -> 1
    nightOpacity = +(0.8 + progress * 0.2).toFixed(2); // 0.80 -> 1.00
    twilightTint = {
      top: '#0f172a',
      bottom: '#312e81',
      opacity: +(0.35 * (1 - progress)).toFixed(2),
    };
    celestialType = 'moon';
    celestialCore = '#f8fafc';
    celestialStroke = '#94a3b8';
    celestialAura = 'rgba(186, 230, 253, 0.45)';
    labelColor = '#ffffff';
  }
  // 6. Full Night: 20:00 to 05:00
  else {
    phase = 'night';
    phaseLabel = 'Trời đêm';
    nightOpacity = 1.0;
    twilightTint = { top: '#020617', bottom: '#0f172a', opacity: 0 };
    celestialType = 'moon';
    celestialCore = '#f8fafc';
    celestialStroke = '#94a3b8';
    celestialAura = 'rgba(186, 230, 253, 0.45)';
    labelColor = '#ffffff';
  }

  // Calculate arc progress parameter t in [0.03, 0.97]
  // Shift is 06:00 (360) to 18:00 (1080)
  let tArc = 0.5;
  if (m >= 360 && m <= 1080) {
    tArc = (m - 360) / 720;
  } else if (m > 1080) {
    tArc = 0.97; // shift completed
  } else {
    tArc = 0.03; // before shift
  }
  tArc = +clamp(tArc, 0.03, 0.97).toFixed(3);

  const isNight = nightOpacity >= 0.55;

  return {
    minutesOfDay: m,
    timeStr,
    phase,
    phaseLabel,
    nightOpacity,
    twilightTint,
    celestial: {
      type: celestialType,
      timeStr,
      coreColor: celestialCore,
      strokeColor: celestialStroke,
      auraColor: celestialAura,
      raysColor: celestialRays,
      labelColor,
    },
    tArc,
    isNight,
    gaugeTheme: {
      cardBg: isNight ? 'rgba(23, 37, 56, 0.88)' : 'rgba(255, 255, 255, 0.90)',
      trackStroke: isNight ? 'rgba(255, 255, 255, 0.16)' : '#e2e8f0',
      progressStroke: isNight ? '#2dd4bf' : '#0f766e',
      numberColor: isNight ? '#f8fafc' : '#1e293b',
      labelColor: isNight ? 'rgba(226, 232, 240, 0.85)' : '#64748b',
    },
  };
}

/**
 * Standard Shift Time Presets for Interactive Scrubber & Demonstrations
 */
export const SHIFT_TIME_PRESETS = [
  { id: 'auto', label: 'Tự động (Realtime)', minutes: -1 },
  { id: 'morning', label: '09:40 · Sáng', minutes: 580 },
  { id: 'noon', label: '12:00 · Trưa', minutes: 720 },
  { id: 'afternoon', label: '16:30 · Nắng chiều', minutes: 990 },
  { id: 'sunset', label: '17:45 · Hoàng hôn', minutes: 1065 },
  { id: 'dusk', label: '18:35 · Chạng vạng', minutes: 1115 },
  { id: 'night', label: '21:00 · Trời đêm', minutes: 1260 },
] as const;

/**
 * How a task reads on the arc: done (green tick), waiting (handed in, the owner has not decided), late (passed and
 * not done, or returned for a redo), several at once, or next.
 */
export type ArcDotState = 'done' | 'waiting' | 'late' | 'group' | 'next';

export interface ArcDot {
  id: string;
  t: number;
  state: ArcDotState;
  /** Tasks sharing the slot, for a group dot. */
  count?: number;
}

/**
 * The tasks of one arc (morning 00:00–12:00 or evening 12:00–24:00) as dots: position on the same
 * linear 720-minute scale the sun uses, kept just off the arc feet, and a state against the sun's t.
 */
export function arcDotsOf(
  items: readonly {
    id: string;
    timeStr: string;
    isCompleted: boolean;
    badgeCount?: number;
    review?: 'SUBMITTED' | 'RETURNED';
  }[],
  half: 'morning' | 'evening',
  nowT: number,
): ArcDot[] {
  const from = half === 'morning' ? 0 : 720;
  return items.flatMap((item) => {
    const m = timeStringToMinutes(item.timeStr) - from;
    if (m < 0 || m >= 720) return [];
    const t = Math.max(0.02, Math.min(0.98, +(m / 720).toFixed(3)));
    const state: ArcDotState = item.isCompleted
      ? 'done'
      : item.review === 'SUBMITTED'
        ? 'waiting'
        : item.review === 'RETURNED' || t <= nowT
          ? 'late'
          : (item.badgeCount ?? 0) > 1
            ? 'group'
            : 'next';
    return [{ id: item.id, t, state, ...(state === 'group' ? { count: item.badgeCount } : {}) }];
  });
}
