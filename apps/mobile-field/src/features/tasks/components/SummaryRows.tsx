import { useLingui } from '@lingui/react/macro';
import { RotateCcw } from 'lucide-react-native';
import { ActivityIndicator, Text, View } from 'react-native';
import { PhotoPile, Rows, ValueRow } from '@/components/ui';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import type { SummaryLine } from '../utils/stepSummary';
import { ServerPhoto } from './ServerPhoto';

/**
 * What a hand-in held, one line a step (Lịch sử · Nộp lần n): a value, or the step's photos as one pile, every line the
 * same height.
 */
export function SummaryRows({
  lines,
  onOpen,
  onOpenPhotos,
  photosLoading,
  tone,
}: {
  lines: SummaryLine[];
  onOpen?: (index: number) => void;
  /** Opens a photo step's submitted images when tapped (used in TaskHistory). */
  onOpenPhotos?: (line: SummaryLine) => void;
  photosLoading?: boolean;
  tone?: 'fill' | 'white';
}) {
  return (
    <Rows tone={tone}>
      {lines.map((l) => {
        const topServerPath = l.serverPaths?.at(-1);
        const canOpenPhotos =
          !!onOpenPhotos && ((l.uris?.length ?? 0) > 0 || (l.serverPaths?.length ?? 0) > 0);
        const onPress = onOpen
          ? () => onOpen(l.index)
          : canOpenPhotos
            ? () => onOpenPhotos(l)
            : undefined;
        return (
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
                    cover={
                      topServerPath ? (
                        <ServerPhoto path={topServerPath} />
                      ) : photosLoading ? (
                        <ActivityIndicator size="small" color={colors.brand} />
                      ) : undefined
                    }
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
            onPress={onPress}
          />
        );
      })}
    </Rows>
  );
}

/** The owner's words on work sent back, as one line over Xem lại. */
export function ReturnedLine({ note }: { note?: string | null }) {
  const { t: tr } = useLingui();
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
          {note ? `“${note}”` : tr`Không đạt · cần làm lại`}
        </Text>
      </View>
    </Rows>
  );
}
