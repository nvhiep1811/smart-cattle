import {
  ArrowRight,
  Camera,
  ClipboardCheck,
  FileCheck2,
  Scale,
  Send,
} from 'lucide-react-native';
import { Pressable, Text, View } from 'react-native';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import type { FieldHandoff, HandoffKind } from '../utils/fieldHandoff';

const ACCENT: Record<HandoffKind, { bg: string; badgeBg: string; badgeText: string }> = {
  TASK: { bg: colors.brand, badgeBg: 'rgba(255,255,255,0.2)', badgeText: '#ffffff' },
  SCAN: { bg: colors.brand, badgeBg: 'rgba(255,255,255,0.2)', badgeText: '#ffffff' },
  READINGS: { bg: '#b45309', badgeBg: 'rgba(255,255,255,0.2)', badgeText: '#ffffff' },
  SELF_REPORT: { bg: '#b45309', badgeBg: 'rgba(255,255,255,0.2)', badgeText: '#ffffff' },
  FIELD_REQUEST: { bg: '#1d4ed8', badgeBg: 'rgba(255,255,255,0.2)', badgeText: '#ffffff' },
};

function KindIcon({ kind, size }: { kind: HandoffKind; size: number }) {
  switch (kind) {
    case 'TASK':
      return <ClipboardCheck size={size} color="#ffffff" />;
    case 'READINGS':
      return <Scale size={size} color="#ffffff" />;
    case 'SELF_REPORT':
      return <FileCheck2 size={size} color="#ffffff" />;
    case 'FIELD_REQUEST':
      return <Send size={size} color="#ffffff" />;
    case 'SCAN':
      return <Camera size={size} color="#ffffff" />;
  }
}

/**
 * Audited workflow handoff card: routes workers straight into the approved SmartCattle screen
 * (WorkTask, Readings, Self-Report, Field Request, or AI Skin Scan) with pre-filled parameters.
 */
export function HandoffCard({
  handoff,
  onOpen,
}: {
  handoff: FieldHandoff;
  onOpen: (handoff: FieldHandoff) => void;
}) {
  const { u } = useDesign();
  const tone = ACCENT[handoff.kind];

  return (
    <View
      accessibilityLabel={`${handoff.title} · ${handoff.badge}`}
      style={{
        borderRadius: u(14),
        overflow: 'hidden',
        backgroundColor: colors.surface,
        borderWidth: 1,
        borderColor: colors.line,
      }}
    >
      <View
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          gap: u(10),
          paddingHorizontal: u(14),
          paddingVertical: u(12),
          backgroundColor: tone.bg,
        }}
      >
        <View
          style={{
            width: u(34),
            height: u(34),
            borderRadius: u(9),
            backgroundColor: 'rgba(255,255,255,0.18)',
            alignItems: 'center',
            justifyContent: 'center',
          }}
        >
          <KindIcon kind={handoff.kind} size={u(18)} />
        </View>
        <View style={{ flex: 1, minWidth: 0, gap: u(2) }}>
          <Text
            numberOfLines={1}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'headline'), { color: '#ffffff' }]}
          >
            {handoff.title}
          </Text>
          <View
            style={{
              alignSelf: 'flex-start',
              paddingHorizontal: u(7),
              paddingVertical: u(2),
              borderRadius: u(6),
              backgroundColor: tone.badgeBg,
            }}
          >
            <Text
              numberOfLines={1}
              maxFontSizeMultiplier={MAX_SCALE}
              style={[iosText(u, 'caption2', '600'), { color: tone.badgeText }]}
            >
              {handoff.badge}
            </Text>
          </View>
        </View>
      </View>

      <View style={{ paddingHorizontal: u(14), paddingVertical: u(10), gap: u(8) }}>
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[iosText(u, 'footnote'), { color: colors.inkMuted }]}
        >
          {handoff.description}
        </Text>

        {handoff.facts.length > 0 && (
          <View
            style={{
              borderRadius: u(10),
              borderWidth: 1,
              borderColor: colors.line,
              backgroundColor: colors.ground,
              overflow: 'hidden',
            }}
          >
            {handoff.facts.map((f, i) => (
              <View
                key={`${f.label}-${i}`}
                style={{
                  flexDirection: 'row',
                  gap: u(10),
                  paddingHorizontal: u(10),
                  paddingVertical: u(7),
                  borderTopWidth: i === 0 ? 0 : 1,
                  borderTopColor: colors.line,
                }}
              >
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[iosText(u, 'footnote'), { color: colors.inkMuted, width: u(92) }]}
                >
                  {f.label}
                </Text>
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[iosText(u, 'footnote', '600'), { color: colors.ink, flex: 1 }]}
                >
                  {f.value}
                </Text>
              </View>
            ))}
          </View>
        )}

        <Pressable
          accessibilityRole="button"
          accessibilityLabel={handoff.ctaLabel}
          onPress={() => onOpen(handoff)}
          style={{
            minHeight: Math.max(44, u(44)),
            paddingHorizontal: u(14),
            borderRadius: u(10),
            backgroundColor: tone.bg,
            flexDirection: 'row',
            alignItems: 'center',
            justifyContent: 'center',
            gap: u(8),
          }}
        >
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'subheadline', '600'), { color: '#ffffff' }]}
          >
            {handoff.ctaLabel}
          </Text>
          <ArrowRight size={u(16)} color="#ffffff" strokeWidth={2.5} />
        </Pressable>
      </View>
    </View>
  );
}
