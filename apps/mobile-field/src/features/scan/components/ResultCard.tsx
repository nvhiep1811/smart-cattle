import { ActivityIndicator, Pressable, Text, View } from 'react-native';
import Animated from 'react-native-reanimated';
import Svg, { Circle } from 'react-native-svg';
import { colors, serif, mono, MAX_SCALE, type, useDesign } from '@/theme';
import { PrimaryButton } from '@/components/ui';
import { rise } from '@/utils/motion';
import type { Preview } from '@/api/scan.api';
import { resultCopy } from '../utils/labels';

const GLASS = 'rgba(12,54,38,0.94)';
const TONE = { ok: colors.mint, alert: '#f5b45a' } as const;

/** Dark card over the photo: the model's verdict, how sure it is, and what to do next. */
export function ResultCard({
  preview,
  cowCode,
  saving,
  saved,
  onRetake,
  onSave,
}: {
  preview: Preview;
  cowCode: string;
  saving: boolean;
  saved: boolean;
  onRetake: () => void;
  onSave: () => void;
}) {
  const { u } = useDesign();
  const { result } = preview;
  const copy = resultCopy(result);
  const tone = TONE[copy.tone];

  return (
    <Animated.View entering={rise(0)} style={card(u)}>
      <View
        style={{
          alignSelf: 'flex-start',
          paddingHorizontal: u(10),
          height: u(24),
          borderRadius: u(12),
          justifyContent: 'center',
          backgroundColor: tone,
        }}
      >
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ fontSize: u(12), fontWeight: '700', color: colors.forest }}
        >
          {copy.tag}
        </Text>
      </View>

      <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(14), marginTop: u(12) }}>
        <View style={{ flex: 1 }}>
          <Text
            accessibilityRole="header"
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 26, 30, -0.02), { fontFamily: serif, color: '#fff' }]}
          >
            {copy.title}
          </Text>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 13, 18), { marginTop: u(4), color: 'rgba(255,255,255,0.72)' }]}
          >
            Bò {cowCode}
          </Text>
        </View>
        <ConfidenceRing value={result.confidence} color={tone} size={u(64)} />
      </View>

      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={[type(u, 14, 20), { marginTop: u(12), color: 'rgba(255,255,255,0.9)' }]}
      >
        {copy.advice}
      </Text>
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{
          marginTop: u(10),
          fontFamily: mono,
          fontSize: u(11),
          color: 'rgba(255,255,255,0.55)',
        }}
      >
        {result.modelVersion} · {Math.round(result.processingTimeMs)} ms
      </Text>

      <View style={{ flexDirection: 'row', gap: u(10), marginTop: u(16) }}>
        <GhostButton label="Chụp lại" onPress={onRetake} />
        {preview.canSave ? (
          <PrimaryButton
            label={saved ? 'Đã lưu vào hồ sơ' : 'Lưu vào hồ sơ bò'}
            loading={saving}
            disabled={saved}
            onPress={onSave}
            style={{ flex: 1.5, backgroundColor: colors.brand }}
          />
        ) : null}
      </View>
      {!preview.canSave && (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[type(u, 12, 17), { marginTop: u(8), color: 'rgba(255,255,255,0.6)' }]}
        >
          Tài khoản này chỉ xem thử, không lưu được vào hồ sơ.
        </Text>
      )}
    </Animated.View>
  );
}

/** Shown while the photo is on its way to the model. */
export function PendingCard() {
  const { u } = useDesign();
  return (
    <Animated.View
      entering={rise(0)}
      style={[card(u), { flexDirection: 'row', alignItems: 'center', gap: u(14) }]}
    >
      <ActivityIndicator color={colors.mint} />
      <Text maxFontSizeMultiplier={MAX_SCALE} style={[type(u, 16, 22), { color: '#fff' }]}>
        Đang xem da…
      </Text>
    </Animated.View>
  );
}

export function ErrorCard({
  message,
  onRetry,
  onRetake,
}: {
  message: string;
  onRetry: () => void;
  onRetake: () => void;
}) {
  const { u } = useDesign();
  return (
    <Animated.View entering={rise(0)} style={card(u)}>
      <Text maxFontSizeMultiplier={MAX_SCALE} style={[type(u, 16, 22), { color: '#fff' }]}>
        {message}
      </Text>
      <View style={{ flexDirection: 'row', gap: u(10), marginTop: u(16) }}>
        <GhostButton label="Chụp lại" onPress={onRetake} />
        <PrimaryButton
          label="Gửi lại"
          onPress={onRetry}
          style={{ flex: 1.5, backgroundColor: colors.brand }}
        />
      </View>
    </Animated.View>
  );
}

function card(u: (n: number) => number) {
  return {
    marginHorizontal: u(14),
    padding: u(18),
    borderRadius: u(24),
    backgroundColor: GLASS,
  } as const;
}

function GhostButton({ label, onPress }: { label: string; onPress: () => void }) {
  const { u } = useDesign();
  return (
    <Pressable
      accessibilityRole="button"
      onPress={onPress}
      style={{
        flex: 1,
        minHeight: Math.max(48, u(56)),
        borderRadius: u(16),
        alignItems: 'center',
        justifyContent: 'center',
        borderWidth: 1,
        borderColor: 'rgba(255,255,255,0.35)',
      }}
    >
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ color: '#fff', fontSize: u(16), fontWeight: '600' }}
      >
        {label}
      </Text>
    </Pressable>
  );
}

/** Confidence 0–100 as a ring with the number in its middle. */
function ConfidenceRing({ value, color, size }: { value: number; color: string; size: number }) {
  const stroke = Math.max(4, size * 0.08);
  const r = (size - stroke) / 2;
  const length = 2 * Math.PI * r;
  const pct = Math.max(0, Math.min(100, value));
  return (
    <View
      accessibilityLabel={`Độ tin cậy ${pct.toFixed(0)} phần trăm`}
      style={{ width: size, height: size, alignItems: 'center', justifyContent: 'center' }}
    >
      <Svg width={size} height={size} style={{ position: 'absolute' }}>
        <Circle
          cx={size / 2}
          cy={size / 2}
          r={r}
          stroke="rgba(255,255,255,0.16)"
          strokeWidth={stroke}
          fill="none"
        />
        <Circle
          cx={size / 2}
          cy={size / 2}
          r={r}
          stroke={color}
          strokeWidth={stroke}
          strokeLinecap="round"
          fill="none"
          strokeDasharray={`${length} ${length}`}
          strokeDashoffset={length * (1 - pct / 100)}
          transform={`rotate(-90 ${size / 2} ${size / 2})`}
        />
      </Svg>
      <Text
        maxFontSizeMultiplier={1}
        style={{ color: '#fff', fontSize: size * 0.26, fontWeight: '700' }}
      >
        {pct.toFixed(0)}%
      </Text>
    </View>
  );
}
