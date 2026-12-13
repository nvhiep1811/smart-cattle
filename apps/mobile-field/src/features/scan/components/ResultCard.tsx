import { useLingui } from '@lingui/react/macro';
import { ActivityIndicator, Pressable, Text, View, type ViewStyle } from 'react-native';
import Animated from 'react-native-reanimated';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { ConfidenceRing, PrimaryButton } from '@/components/ui';
import { rise } from '@/utils/motion';
import type { Preview } from '@/api/scan.api';
import { resultCopy } from '../utils/labels';

const GLASS = 'rgba(12,54,38,0.94)';
const TONE = { ok: colors.mint, alert: '#f5b45a' } as const;

/** Dark card over the photo: the model's verdict, how sure it is, and what to do next. */
export function ResultCard({
  preview,
  cowCode,
  onRetake,
  onNext,
}: {
  preview: Preview;
  cowCode: string;
  onRetake: () => void;
  /** Opens the cow's full check (Cập nhật thông số) with this scan in it. */
  onNext: () => void;
}) {
  const { u } = useDesign();
  const { t } = useLingui();
  const { result } = preview;
  const copy = resultCopy(result);
  const tone = TONE[copy.tone];

  return (
    <Animated.View entering={rise(0)} style={card(u)}>
      <View
        style={{
          alignSelf: 'flex-start',
          paddingHorizontal: u(10),
          minHeight: u(24),
          borderRadius: u(12),
          justifyContent: 'center',
          backgroundColor: tone,
        }}
      >
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ fontSize: u(12), fontWeight: '600', color: colors.forest }}
        >
          {copy.tag}
        </Text>
      </View>

      <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(14), marginTop: u(12) }}>
        <View style={{ flex: 1 }}>
          <Text
            accessibilityRole="header"
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 28, 30, -0.02), { color: '#fff' }]}
          >
            {copy.title}
          </Text>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 13, 18), { marginTop: u(4), color: 'rgba(255,255,255,0.72)' }]}
          >
            {t`Bò ${cowCode}`}
          </Text>
        </View>
        <ConfidenceRing value={result.confidence} color={tone} size={u(64)} />
      </View>

      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={[type(u, 15, 20), { marginTop: u(12), color: 'rgba(255,255,255,0.9)' }]}
      >
        {copy.advice}
      </Text>
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{
          marginTop: u(10),
          fontVariant: ['tabular-nums'],
          fontSize: u(11),
          color: 'rgba(255,255,255,0.55)',
        }}
      >
        {result.modelVersion} · {Math.round(result.processingTimeMs)} ms
      </Text>

      <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: u(10), marginTop: u(16) }}>
        <GhostButton
          label={t({ message: 'Chụp lại', context: 'Vision result action' })}
          onPress={onRetake}
          style={{
            flexBasis: 'auto',
            flexGrow: 1,
            flexShrink: 1,
            minWidth: 48,
            paddingHorizontal: u(12),
            paddingVertical: u(8),
          }}
        />
        {preview.canSave ? (
          <PrimaryButton
            label={t({ message: 'Cập nhật thông số', context: 'Vision result action' })}
            onPress={onNext}
            labelStyle={{ alignSelf: 'stretch', textAlign: 'center' }}
            style={{
              // Natural label widths decide when to wrap; do not divide the row in fixed shares.
              flexGrow: 1.5,
              flexShrink: 1,
              minWidth: 48,
              paddingHorizontal: u(12),
              paddingVertical: u(8),
              backgroundColor: colors.brand,
            }}
          />
        ) : null}
      </View>
      {!preview.canSave && (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[type(u, 12, 17), { marginTop: u(8), color: 'rgba(255,255,255,0.6)' }]}
        >
          {t`Tài khoản này chỉ xem thử, không lưu được vào hồ sơ.`}
        </Text>
      )}
    </Animated.View>
  );
}

/** Shown while the photo is on its way to the model. */
export function PendingCard() {
  const { u } = useDesign();
  const { t } = useLingui();
  return (
    <Animated.View
      entering={rise(0)}
      style={[card(u), { flexDirection: 'row', alignItems: 'center', gap: u(14) }]}
    >
      <ActivityIndicator color={colors.mint} />
      <Text maxFontSizeMultiplier={MAX_SCALE} style={[type(u, 17, 22), { color: '#fff' }]}>
        {t`Đang xem da…`}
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
  onRetry?: () => void;
  onRetake: () => void;
}) {
  const { u } = useDesign();
  const { t } = useLingui();
  const retakeLabel = t({ message: 'Chụp lại', context: 'Vision result action' });
  return (
    <Animated.View entering={rise(0)} style={card(u)}>
      <Text maxFontSizeMultiplier={MAX_SCALE} style={[type(u, 17, 22), { color: '#fff' }]}>
        {message}
      </Text>
      {onRetry ? (
        <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: u(10), marginTop: u(16) }}>
          <GhostButton
            label={retakeLabel}
            onPress={onRetake}
            style={{
              flexBasis: 'auto',
              flexGrow: 1,
              flexShrink: 1,
              minWidth: 48,
              paddingHorizontal: u(12),
              paddingVertical: u(8),
            }}
          />
          <PrimaryButton
            label={t`Thử lại`}
            onPress={onRetry}
            labelStyle={{ alignSelf: 'stretch', textAlign: 'center' }}
            style={{
              flexGrow: 1.5,
              flexShrink: 1,
              minWidth: 48,
              paddingHorizontal: u(12),
              paddingVertical: u(8),
            }}
          />
        </View>
      ) : (
        <PrimaryButton
          label={retakeLabel}
          onPress={onRetake}
          labelStyle={{ alignSelf: 'stretch', textAlign: 'center' }}
          style={{ marginTop: u(16), paddingHorizontal: u(12), paddingVertical: u(8) }}
        />
      )}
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

function GhostButton({
  label,
  onPress,
  style,
}: {
  label: string;
  onPress: () => void;
  style?: ViewStyle;
}) {
  const { u } = useDesign();
  return (
    <Pressable
      accessibilityRole="button"
      onPress={onPress}
      style={{
        minHeight: Math.max(48, u(56)),
        borderRadius: u(16),
        alignItems: 'center',
        justifyContent: 'center',
        borderWidth: 1,
        borderColor: 'rgba(255,255,255,0.35)',
        ...style,
      }}
    >
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        textBreakStrategy="simple"
        style={{
          alignSelf: 'stretch',
          color: '#fff',
          fontSize: u(17),
          fontWeight: '400',
          textAlign: 'center',
        }}
      >
        {label}
      </Text>
    </Pressable>
  );
}
