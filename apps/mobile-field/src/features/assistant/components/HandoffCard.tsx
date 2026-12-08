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

const ICON = {
  TASK: ClipboardCheck,
  READINGS: Scale,
  SELF_REPORT: FileCheck2,
  FIELD_REQUEST: Send,
  SCAN: Camera,
} satisfies Record<HandoffKind, typeof ArrowRight>;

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
  const Icon = ICON[handoff.kind];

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
          alignItems: 'flex-start',
          gap: u(10),
          paddingHorizontal: u(14),
          paddingVertical: u(12),
        }}
      >
        <View
          style={{
            width: u(34),
            height: u(34),
            borderRadius: u(9),
            backgroundColor: colors.brandSoft,
            alignItems: 'center',
            justifyContent: 'center',
          }}
        >
          <Icon size={u(18)} color={colors.brandInk} />
        </View>
        <View style={{ flex: 1, minWidth: 0, gap: u(2) }}>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'headline'), { color: colors.ink }]}
          >
            {handoff.title}
          </Text>
          <View
            style={{
              alignSelf: 'flex-start',
              paddingHorizontal: u(7),
              paddingVertical: u(2),
              borderRadius: u(6),
              backgroundColor: colors.fill,
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[iosText(u, 'caption2', '600'), { color: colors.ink }]}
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
          android_ripple={{ color: colors.lineStrong }}
          style={{
            minHeight: Math.max(48, u(48)),
            paddingHorizontal: u(14),
            paddingVertical: u(8),
            borderRadius: u(10),
            backgroundColor: colors.brandSoft,
            flexDirection: 'row',
            alignItems: 'center',
            justifyContent: 'center',
            gap: u(8),
          }}
        >
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'subheadline', '600'), { color: colors.brandInk, flexShrink: 1 }]}
          >
            {handoff.ctaLabel}
          </Text>
          <ArrowRight size={u(16)} color={colors.brandInk} strokeWidth={2.5} />
        </Pressable>
      </View>
    </View>
  );
}
