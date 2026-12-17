import { useLingui } from '@lingui/react/macro';
import { ChevronLeft } from 'lucide-react-native';
import { Pressable, Text, View } from 'react-native';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';

/** Up to this many steps show as segments; more (a big herd) as one bar. */
const SEGMENTS = 12;

/**
 * The head of every run screen (design: App hiện trường · Nộp việc): the work, its time and place on a small line, the
 * step or cow being done as the title, where the worker is ("3/4") on the right, and one bar of segments under it —
 * the last segment is always Xem lại.
 */
export function RunHeader({
  caption,
  title,
  at,
  total,
  onBack,
  backLabel,
  onPick,
}: {
  caption: string;
  title: string;
  /** The step being done, from 1; segments up to it are green. */
  at: number;
  total: number;
  onBack: () => void;
  backLabel?: string;
  /** Optional segment picker (0-based step index) when jumping between steps is supported. */
  onPick?: (index: number) => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const tappable = !!onPick && total <= SEGMENTS;
  return (
    <View>
      <View
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          gap: u(6),
          paddingTop: u(14),
          paddingBottom: u(4),
          paddingHorizontal: u(16),
        }}
      >
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={backLabel ?? t`Quay lại`}
          hitSlop={8}
          onPress={onBack}
          style={{
            width: Math.max(44, u(36)),
            height: Math.max(44, u(40)),
            justifyContent: 'center',
          }}
        >
          <ChevronLeft size={u(26)} strokeWidth={2} color={colors.ink} />
        </Pressable>
        <View style={{ flex: 1, minWidth: 0 }}>
          <Text
            numberOfLines={1}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'footnote'), { color: colors.inkMuted }]}
          >
            {caption}
          </Text>
          <Text
            accessibilityRole="header"
            numberOfLines={1}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'title3', '700'), { letterSpacing: -0.3, color: colors.ink }]}
          >
            {title}
          </Text>
        </View>
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[
            iosText(u, 'subheadline', '600'),
            { color: colors.inkMuted, fontVariant: ['tabular-nums'] },
          ]}
        >
          {Math.min(at, total)}/{total}
        </Text>
      </View>
      <View
        accessibilityRole="progressbar"
        accessibilityValue={{ min: 0, max: total, now: at }}
        style={{
          flexDirection: 'row',
          gap: u(4),
          paddingTop: tappable ? 0 : u(6),
          paddingBottom: tappable ? u(6) : u(12),
          paddingHorizontal: u(16),
        }}
      >
        {total > SEGMENTS ? (
          // Many cows: one bar filling up, rather than segments too thin to see.
          <View
            style={{
              flex: 1,
              height: u(4),
              borderRadius: u(2),
              backgroundColor: colors.line,
              overflow: 'hidden',
            }}
          >
            <View
              style={{
                width: `${(Math.min(at, total) / total) * 100}%`,
                height: '100%',
                backgroundColor: colors.brand,
              }}
            />
          </View>
        ) : tappable ? (
          Array.from({ length: total }, (_, i) => {
            const stepNumber = i + 1;
            return (
              <Pressable
                key={i}
                accessibilityRole="button"
                accessibilityLabel={t`Bước ${stepNumber}`}
                hitSlop={8}
                onPress={() => onPick(i)}
                style={{ flex: 1, paddingVertical: u(6), justifyContent: 'center' }}
              >
                <View
                  style={{
                    height: u(4),
                    borderRadius: u(2),
                    backgroundColor: i < at ? colors.brand : colors.line,
                  }}
                />
              </Pressable>
            );
          })
        ) : (
          Array.from({ length: total }, (_, i) => (
            <View
              key={i}
              style={{
                flex: 1,
                height: u(4),
                borderRadius: u(2),
                backgroundColor: i < at ? colors.brand : colors.line,
              }}
            />
          ))
        )}
      </View>
    </View>
  );
}
