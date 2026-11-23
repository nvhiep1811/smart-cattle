import { useMemo } from 'react';
import { Circle, ClipPath, Defs, Ellipse, G, Path, RadialGradient, Stop } from 'react-native-svg';
import { litMoonPath, moonPhase } from '../utils/moonPhase';

interface BodyProps {
  /** Unique per page: SVG ids are global on web, and both domes draw a body. */
  id: string;
  x: number;
  y: number;
}

const SUN_R = 9;
const MOON_R = 10;

/**
 * A photographic sun for the arc: a white-hot centre darkening to orange at the limb, a soft bloom and
 * a wide warm corona. No cartoon rays.
 */
export function SunBody({ id, x, y }: BodyProps) {
  return (
    <G>
      <Defs>
        <RadialGradient id={`${id}-corona`} cx="50%" cy="50%" r="50%">
          <Stop offset="0%" stopColor="#fff6d5" stopOpacity={0.8} />
          <Stop offset="16%" stopColor="#ffe28a" stopOpacity={0.5} />
          <Stop offset="42%" stopColor="#ffc24d" stopOpacity={0.18} />
          <Stop offset="70%" stopColor="#ffab2e" stopOpacity={0.05} />
          <Stop offset="100%" stopColor="#ff9f1a" stopOpacity={0} />
        </RadialGradient>
        <RadialGradient id={`${id}-bloom`} cx="50%" cy="50%" r="50%">
          <Stop offset="0%" stopColor="#ffffff" stopOpacity={0.95} />
          <Stop offset="45%" stopColor="#fff4c2" stopOpacity={0.55} />
          <Stop offset="100%" stopColor="#ffd56b" stopOpacity={0} />
        </RadialGradient>
        {/* Limb darkening: a near-white disc that only warms at the edge and melts into the bloom. */}
        <RadialGradient id={`${id}-disc`} cx="50%" cy="50%" r="50%">
          <Stop offset="0%" stopColor="#fffffa" />
          <Stop offset="60%" stopColor="#fff7dc" />
          <Stop offset="88%" stopColor="#ffe7a6" />
          <Stop offset="100%" stopColor="#ffd98a" stopOpacity={0.85} />
        </RadialGradient>
      </Defs>
      <Circle cx={x} cy={y} r={62} fill={`url(#${id}-corona)`} />
      <Circle cx={x} cy={y} r={SUN_R * 2.1} fill={`url(#${id}-bloom)`} />
      <Circle cx={x} cy={y} r={SUN_R} fill={`url(#${id}-disc)`} />
    </G>
  );
}

// Near-side maria in disc units (-1..1), roughly where they are on the real moon.
const MARIA = [
  { cx: -0.42, cy: 0.02, rx: 0.3, ry: 0.5, o: 0.26 }, // Oceanus Procellarum
  { cx: -0.2, cy: -0.36, rx: 0.27, ry: 0.21, o: 0.32 }, // Imbrium
  { cx: 0.17, cy: -0.33, rx: 0.17, ry: 0.15, o: 0.3 }, // Serenitatis
  { cx: 0.3, cy: -0.03, rx: 0.21, ry: 0.17, o: 0.3 }, // Tranquillitatis
  { cx: 0.55, cy: 0.2, rx: 0.12, ry: 0.17, o: 0.24 }, // Fecunditatis
  { cx: 0.68, cy: -0.24, rx: 0.1, ry: 0.08, o: 0.34 }, // Crisium
  { cx: -0.14, cy: 0.42, rx: 0.18, ry: 0.13, o: 0.22 }, // Nubium
];

/**
 * The moon in tonight's real phase: a grey-ivory disc with its maria and Tycho, only the sunlit part
 * drawn (the dark side shows the sky, with a faint earthshine), inside a warm moonlight wash.
 */
export function MoonBody({ id, x, y, date }: BodyProps & { date: Date }) {
  // Never thinner than a 6% sliver around new moon, so the time marker stays visible.
  const phase = useMemo(() => {
    const p = moonPhase(date);
    return Math.min(Math.max(p, 0.06), 0.94);
  }, [date]);
  const lit = useMemo(() => litMoonPath(x, y, MOON_R, phase), [x, y, phase]);

  return (
    <G>
      <Defs>
        <RadialGradient id={`${id}-glow`} cx="50%" cy="50%" r="50%">
          {/* Today.dc.html moonlight: a warm wash that is gone by 70%. */}
          <Stop offset="0%" stopColor="#f3ecd2" stopOpacity={0.4} />
          <Stop offset="70%" stopColor="#f3ecd2" stopOpacity={0} />
        </RadialGradient>
        <RadialGradient id={`${id}-disc`} cx="50%" cy="50%" r="50%" fx="58%" fy="40%">
          <Stop offset="0%" stopColor="#fbf8ef" />
          <Stop offset="70%" stopColor="#e9e4d6" />
          <Stop offset="100%" stopColor="#cfc8b6" />
        </RadialGradient>
        <ClipPath id={`${id}-lit`}>
          <Path d={lit} />
        </ClipPath>
      </Defs>
      <Circle cx={x} cy={y} r={36} fill={`url(#${id}-glow)`} />
      {/* Earthshine: the unlit side shows the sky with only a faint hint of the full disc. */}
      <Circle cx={x} cy={y} r={MOON_R} fill="#c9d3e6" fillOpacity={0.08} />
      <G clipPath={`url(#${id}-lit)`}>
        <Circle cx={x} cy={y} r={MOON_R} fill={`url(#${id}-disc)`} />
        {MARIA.map((m, i) => (
          <Ellipse
            key={i}
            cx={x + m.cx * MOON_R}
            cy={y + m.cy * MOON_R}
            rx={m.rx * MOON_R}
            ry={m.ry * MOON_R}
            fill="#8d887b"
            fillOpacity={m.o * 0.7}
          />
        ))}
        {/* Tycho and its bright rays' centre. */}
        <Circle
          cx={x - 0.12 * MOON_R}
          cy={y + 0.72 * MOON_R}
          r={0.07 * MOON_R}
          fill="#ffffff"
          fillOpacity={0.75}
        />
      </G>
    </G>
  );
}
