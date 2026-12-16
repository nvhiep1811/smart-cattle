import { readingNumber as num } from '@/i18n/fieldNumber';
import { useLingui } from '@lingui/react/macro';
import { ChevronRight, ShieldPlus } from 'lucide-react-native';
import { Pressable, Text, View } from 'react-native';
import type { CowPending } from '@/api/cattle.api';
import { Pulse } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { scoreTone, tempTone } from '../utils/cowView';

const STATE = { red: colors.danger, amber: colors.warning, blue: '#0b5cad' } as const;
const SCORE = {
  none: colors.faint,
  good: colors.brandInk,
  watch: colors.warning,
  bad: colors.danger,
} as const;

/** One cow of the barn: state dot, ear tag, its state (else weight), last temperature and health score. */
export function CowRow({
  code,
  weightKg,
  temp,
  score,
  state,
  pending = [],
  isolated = false,
  onPress,
}: {
  code: string;
  weightKg: number | null;
  temp: number | null;
  score: number | null;
  state: { text: string; tone: 'red' | 'amber' | 'blue' } | null;
  /** What urgent readings sent at once changed, waiting for the owner: the dot (and the temperature) blink red. */
  pending?: CowPending[];
  /** Kept apart: a small shield after the tag. */
  isolated?: boolean;
  onPress: () => void;
}) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const waiting = pending.length > 0;
  const t = tempTone(temp);
  const tColor =
    t === 'high'
      ? colors.danger
      : t === 'fever'
        ? colors.warning
        : t === 'ok'
          ? colors.ink
          : colors.faint;
  const dot = waiting
    ? colors.danger
    : state
      ? STATE[state.tone]
      : t === 'high'
        ? colors.danger
        : t === 'fever'
          ? colors.warning
          : colors.lineStrong;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={[
        code,
        isolated ? tr`đang cách ly` : null,
        waiting ? tr`chờ chủ trại duyệt` : null,
        state?.text,
        temp != null ? tr`${num(temp)} độ` : null,
      ]
        .filter(Boolean)
        .join(', ')}
      onPress={onPress}
      android_ripple={{ color: 'rgba(0,0,0,0.06)' }}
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
      <Pulse on={waiting} halo={u(8)}>
        <View style={{ width: u(8), height: u(8), borderRadius: u(4), backgroundColor: dot }} />
      </Pulse>
      <Text
        numberOfLines={1}
        maxFontSizeMultiplier={MAX_SCALE}
        style={{
          minWidth: u(84),
          fontSize: u(17),
          fontWeight: '600',
          color: colors.ink,
          fontVariant: ['tabular-nums'],
        }}
      >
        {code}
      </Text>
      {isolated ? <ShieldPlus size={u(15)} strokeWidth={2.2} color={colors.danger} /> : null}
      <Text
        numberOfLines={1}
        maxFontSizeMultiplier={MAX_SCALE}
        style={{
          flex: 1,
          fontSize: u(13),
          fontWeight: state ? '700' : '500',
          color: state ? STATE[state.tone] : colors.inkMuted,
        }}
      >
        {state?.text ?? (weightKg != null ? `${num(weightKg)} kg` : '')}
      </Text>
      <Pulse on={pending.includes('TEMPERATURE')}>
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            fontSize: u(15),
            fontWeight: '600',
            color: tColor,
            fontVariant: ['tabular-nums'],
          }}
        >
          {temp != null ? `${num(temp)}°` : '—'}
        </Text>
      </Pulse>
      {score != null && (
        <Text
          numberOfLines={1}
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            minWidth: u(34),
            textAlign: 'right',
            fontSize: u(15),
            fontWeight: '600',
            color: SCORE[scoreTone(score)],
            fontVariant: ['tabular-nums'],
          }}
        >
          {score}
        </Text>
      )}
      <ChevronRight size={u(16)} strokeWidth={2} color={colors.faint} />
    </Pressable>
  );
}
