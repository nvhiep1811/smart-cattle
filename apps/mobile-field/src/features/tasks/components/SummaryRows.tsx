import { RotateCcw } from 'lucide-react-native';
import { Text, View } from 'react-native';
import { PhotoPile, Rows, ValueRow } from '@/components/ui';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import type { SummaryLine } from '../utils/stepSummary';

/**
 * What a hand-in held, one line a step (Lịch sử · Nộp lần n): a value, or the step's photos as one pile, every line the
 * same height.
 */
export function SummaryRows({
  lines,
  onOpen,
  tone,
}: {
  lines: SummaryLine[];
  onOpen?: (index: number) => void;
  tone?: 'fill' | 'white';
}) {
  return (
    <Rows tone={tone}>
      {lines.map((l) => (
        <ValueRow
          key={l.index}
          label={l.label}
          value={l.value}
          tone={l.tone}
          photos={
            l.uris ? (
              l.count ? (
                <PhotoPile
                  uris={l.uris}
                  count={l.pending ? l.pending : l.count}
                  badgeTone={l.pending ? 'warning' : 'ink'}
                />
              ) : (
                <Text maxFontSizeMultiplier={MAX_SCALE} style={{ color: colors.inkMuted }}>
                  —
                </Text>
              )
            ) : undefined
          }
          onPress={onOpen ? () => onOpen(l.index) : undefined}
        />
      ))}
    </Rows>
  );
}

/** The owner's words on work sent back, as one line over Xem lại. */
export function ReturnedLine({ note }: { note?: string | null }) {
  const { u } = useDesign();
  return (
    <Rows>
      <View
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          gap: u(12),
          minHeight: u(56),
          paddingHorizontal: u(14),
        }}
      >
        <View
          style={{
            width: u(28),
            height: u(28),
            borderRadius: u(8),
            backgroundColor: colors.dangerSoft,
            alignItems: 'center',
            justifyContent: 'center',
          }}
        >
          <RotateCcw size={u(16)} strokeWidth={2.2} color={colors.danger} />
        </View>
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[iosText(u, 'subheadline'), { flex: 1, color: colors.ink }]}
        >
          {note ? `“${note}”` : 'Không đạt · cần làm lại'}
        </Text>
      </View>
    </Rows>
  );
}
