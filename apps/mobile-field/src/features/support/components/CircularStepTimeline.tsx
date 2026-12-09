import { Check, Hand, Send, Star, Wrench, type LucideIcon } from 'lucide-react-native';
import { Text, View } from 'react-native';
import { colors, MAX_SCALE, useDesign } from '@/constants';
import { TICKET_MILESTONE_DEFINITIONS } from '../utils/timelineMilestones';

export interface MilestoneStep {
  key: string;
  label: string;
  timestamp?: string;
  icon: LucideIcon;
}

const ICONS_BY_KEY: Record<string, LucideIcon> = {
  send: Send,
  processing: Wrench,
  resolved: Check,
  confirm: Hand,
  closed: Star,
};

export const DEFAULT_TICKET_MILESTONES: MilestoneStep[] = TICKET_MILESTONE_DEFINITIONS.map(
  (def) => ({
    key: def.key,
    label: def.label,
    timestamp: def.defaultTimestamp,
    icon: ICONS_BY_KEY[def.key] || Star,
  }),
);

interface CircularStepTimelineProps {
  currentStepIndex: number; // 0 to 4 (e.g. 3 = Bạn xác nhận)
  steps?: MilestoneStep[];
}

/**
 * 5-Step Circular Milestone Timeline:
 * Guarantees 100% horizontal alignment and straight baseline.
 * 1. Đã gửi (Paper plane)
 * 2. Đang xử lý (Wrench)
 * 3. Đã giải quyết (Checkmark)
 * 4. Xác nhận (Hand)
 * 5. Đã đóng (Star)
 */
export function CircularStepTimeline({
  currentStepIndex = 3,
  steps = DEFAULT_TICKET_MILESTONES,
}: CircularStepTimelineProps) {
  const { u } = useDesign();

  const nodeSize = u(32);
  const haloRingSize = nodeSize + u(8);
  const rowHeight = haloRingSize;

  return (
    <View style={{ marginVertical: u(4) }}>
      {/* 
        Row 1: Pure Node Row (Guaranteed 100% Horizontal Alignment)
        All 5 circles and the connecting line are centered on the exact same horizontal axis.
      */}
      <View
        style={{
          height: rowHeight,
          position: 'relative',
          justifyContent: 'center',
        }}
      >
        {/* Background Connecting Lines: Spans from 10% to 90% (Centers of 5 equal 20% columns) */}
        <View
          style={{
            position: 'absolute',
            top: '50%',
            marginTop: -1,
            left: '10%',
            right: '10%',
            height: 2,
            flexDirection: 'row',
            zIndex: 1,
          }}
        >
          {steps.slice(0, -1).map((_, idx) => {
            const isCompletedLine = idx < currentStepIndex;
            return (
              <View
                key={`line-${idx}`}
                style={{
                  flex: 1,
                  height: 2,
                  backgroundColor: isCompletedLine ? colors.brand : '#e5e7eb',
                }}
              />
            );
          })}
        </View>

        {/* 5 Milestone Circles */}
        <View
          style={{
            flexDirection: 'row',
            height: '100%',
            alignItems: 'center',
            zIndex: 2,
          }}
        >
          {steps.map((step, idx) => {
            const isDone = idx < currentStepIndex;
            const isActive = idx === currentStepIndex;
            const IconComponent = step.icon;

            return (
              <View
                key={step.key}
                style={{
                  flex: 1,
                  alignItems: 'center',
                  justifyContent: 'center',
                }}
              >
                {/* Active Halo Ring Background (centered, no offset shifts) */}
                {isActive && (
                  <View
                    pointerEvents="none"
                    style={{
                      position: 'absolute',
                      width: haloRingSize,
                      height: haloRingSize,
                      borderRadius: haloRingSize / 2,
                      backgroundColor: 'rgba(0, 135, 90, 0.14)',
                    }}
                  />
                )}

                {/* Node Circle */}
                <View
                  style={{
                    width: nodeSize,
                    height: nodeSize,
                    borderRadius: nodeSize / 2,
                    alignItems: 'center',
                    justifyContent: 'center',
                    backgroundColor: isActive ? colors.brand : '#ffffff',
                    borderWidth: 2,
                    borderColor: isActive ? colors.brand : isDone ? colors.brand : '#d1d5db',
                  }}
                >
                  <IconComponent
                    size={u(15)}
                    strokeWidth={isActive ? 2.2 : isDone ? 2 : 1.8}
                    color={isActive ? '#ffffff' : isDone ? colors.brand : '#9ca3af'}
                  />
                </View>
              </View>
            );
          })}
        </View>
      </View>

      {/* 
        Row 2: Pure Label & Timestamp Row
        Each column occupies flex: 1 matching the exact center of each circle above.
        Labels have locked minHeight so all 5 columns maintain identical vertical alignment.
      */}
      <View
        style={{
          flexDirection: 'row',
          marginTop: u(6),
          alignItems: 'flex-start',
        }}
      >
        {steps.map((step, idx) => {
          const isDone = idx < currentStepIndex;
          const isActive = idx === currentStepIndex;

          return (
            <View
              key={`label-${step.key}`}
              style={{
                flex: 1,
                minWidth: 0,
                alignItems: 'center',
                paddingHorizontal: u(2),
              }}
            >
              {/* Give Android an explicit column width so wrapped labels are measured in full. */}
              <View
                style={{
                  minHeight: u(28),
                  alignSelf: 'stretch',
                  justifyContent: 'flex-start',
                }}
              >
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{
                    fontSize: u(11),
                    lineHeight: u(14),
                    fontWeight: isActive ? '700' : isDone ? '600' : '500',
                    color: isActive ? colors.brand : isDone ? '#111827' : '#6b7280',
                    textAlign: 'center',
                  }}
                >
                  {step.label}
                </Text>
              </View>

              {/* Timestamp / Deadline Subtitle with aligned baseline */}
              <View style={{ minHeight: u(14), marginTop: u(2), justifyContent: 'flex-start' }}>
                {step.timestamp ? (
                  <Text
                    numberOfLines={1}
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{
                      fontSize: u(9.5),
                      lineHeight: u(12),
                      color: isActive ? colors.brand : '#6b7280',
                      fontWeight: isActive ? '600' : '400',
                      textAlign: 'center',
                    }}
                  >
                    {step.timestamp}
                  </Text>
                ) : null}
              </View>
            </View>
          );
        })}
      </View>
    </View>
  );
}
