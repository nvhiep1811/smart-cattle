import { ChevronRight } from 'lucide-react-native';
import { Pressable, Text, View } from 'react-native';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { scoreTone, tempTone } from '../utils/cowView';

const STATE = { red: colors.danger, amber: colors.warning, blue: '#0b5cad' } as const;
const SCORE = { none: colors.faint, good: colors.brandInk, watch: colors.warning, bad: colors.danger } as const;

const num = (n: number) => `${Math.round(n * 10) / 10}`.replace('.', ',');

/** One cow of the barn: state dot, ear tag, its state (else weight), last temperature and health score. */
export function CowRow({
  code,
  weightKg,
  temp,
  score,
  state,
  onPress,
}: {
  code: string;
  weightKg: number | null;
  temp: number | null;
  score: number | null;
  state: { text: string; tone: 'red' | 'amber' | 'blue' } | null;
  onPress: () => void;
}) {
  const { u } = useDesign();
  const t = tempTone(temp);
  const tColor = t === 'high' ? colors.danger : t === 'fever' ? colors.warning : t === 'ok' ? colors.ink : colors.faint;
  const dot = state ? STATE[state.tone] : t === 'high' ? colors.danger : t === 'fever' ? colors.warning : colors.lineStrong;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={[code, state?.text, temp != null ? `${num(temp)} độ` : null].filter(Boolean).join(', ')}
      onPress={onPress}
      // NativeWind wraps every Pressable on native and drops a function style; opt out.
      cssInterop={false}
      style={({ pressed }) => ({
        flexDirection: 'row',
        alignItems: 'center',
        gap: u(12),
        minHeight: Math.max(52, u(56)),
        borderBottomWidth: 1,
        borderBottomColor: colors.line,
        backgroundColor: pressed ? colors.fill : 'transparent',
      })}
    >
      <View style={{ width: u(8), height: u(8), borderRadius: u(4), backgroundColor: dot }} />
      <Text
        numberOfLines={1}
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ minWidth: u(84), fontSize: u(16), fontWeight: '800', color: colors.ink, fontVariant: ['tabular-nums'] }}
      >
        {code}
      </Text>
      <Text
        numberOfLines={1}
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ flex: 1, fontSize: u(13.5), fontWeight: state ? '700' : '500', color: state ? STATE[state.tone] : colors.inkMuted }}
      >
        {state?.text ?? (weightKg != null ? `${num(weightKg)} kg` : '')}
      </Text>
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ fontSize: u(15), fontWeight: '700', color: tColor, fontVariant: ['tabular-nums'] }}
      >
        {temp != null ? `${num(temp)}°` : '—'}
      </Text>
      {score != null && (
        <Text
          numberOfLines={1}
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ minWidth: u(34), textAlign: 'right', fontSize: u(15), fontWeight: '800', color: SCORE[scoreTone(score)], fontVariant: ['tabular-nums'] }}
        >
          {score}
        </Text>
      )}
      <ChevronRight size={u(16)} strokeWidth={2} color={colors.faint} />
    </Pressable>
  );
}
