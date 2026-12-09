import { useLingui } from '@lingui/react/macro';
import { History } from 'lucide-react-native';
import { Pressable, Text, View } from 'react-native';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { EVIDENCE_ICONS } from '../utils/icons';
import type { DailyTaskItem } from '../types';

interface UpcomingTaskListProps {
  tasks: DailyTaskItem[];
  title?: string;
  /** The history link beside the title; none without it. */
  historyLabel?: string;
  /** Said when there is nothing; the list is left out when this is null and there is nothing. */
  emptyText?: string | null;
  onRetry?: () => void;
  onSelectTask?: (task: DailyTaskItem) => void;
  onViewHistory?: () => void;
}

/** A row's state once the work is taken up and still open: its words, in their colour (plain text, no chip). */
const STATE = {
  DOING: { color: colors.warning },
  WAITING: { color: colors.waiting },
} as const;

export function UpcomingTaskList({
  tasks,
  title,
  historyLabel,
  emptyText: providedEmptyText,
  onRetry,
  onSelectTask,
  onViewHistory,
}: UpcomingTaskListProps) {
  const { t } = useLingui();
  const { u } = useDesign();
  const emptyText =
    providedEmptyText === undefined
      ? t`Chưa có công việc kế tiếp trong ca trực này`
      : providedEmptyText;
  if (tasks.length === 0 && emptyText == null) return null;

  return (
    <View style={{ marginTop: u(8), paddingHorizontal: u(4) }}>
      {/* Section Header: Tiếp theo & Lịch sử */}
      <View
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          justifyContent: 'space-between',
          marginBottom: u(8),
        }}
      >
        <Text
          accessibilityRole="header"
          maxFontSizeMultiplier={MAX_SCALE}
          style={[
            type(u, 22, 28),
            {
              fontWeight: '600',
              color: colors.ink,
              letterSpacing: -0.5,
            },
          ]}
        >
          {title ?? t`Tiếp theo`}
        </Text>

        {historyLabel && (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={historyLabel}
            hitSlop={8}
            onPress={onViewHistory}
            style={{ flexDirection: 'row', alignItems: 'center', gap: u(4) }}
          >
            <History size={u(16)} color="#0f766e" strokeWidth={2.2} />
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(15),
                fontWeight: '600',
                color: '#0f766e',
              }}
            >
              {historyLabel}
            </Text>
          </Pressable>
        )}
      </View>

      {/* Task Rows or Clean Empty Feedback */}
      {tasks.length === 0 ? (
        <View
          style={{
            paddingVertical: u(18),
            paddingHorizontal: u(16),
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: '#ffffff',
            borderRadius: u(20),
            borderWidth: 1,
            borderColor: colors.line,
            marginTop: u(4),
          }}
        >
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              fontSize: u(14),
              fontWeight: '400',
              color: colors.inkMuted,
              textAlign: 'center',
            }}
          >
            {emptyText}
          </Text>
          {onRetry ? (
            <Pressable
              accessibilityRole="button"
              onPress={onRetry}
              style={{
                marginTop: u(10),
                minHeight: 40,
                paddingHorizontal: u(18),
                borderRadius: u(12),
                backgroundColor: colors.brandDeep,
                alignItems: 'center',
                justifyContent: 'center',
              }}
            >
              <Text
                style={{ fontSize: u(14), fontWeight: '600', color: '#fff' }}
              >{t`Thử lại`}</Text>
            </Pressable>
          ) : null}
        </View>
      ) : (
        <View>
          {tasks.map((task, index) => {
            return (
              <Pressable
                key={task.id}
                accessibilityRole="button"
                accessibilityLabel={`${task.timeStr}: ${task.title}`}
                android_ripple={{ color: 'rgba(0,0,0,0.06)' }}
                hitSlop={4}
                onPress={() => onSelectTask?.(task)}
                style={{
                  flexDirection: 'row',
                  alignItems: 'center',
                  paddingVertical: u(14),
                  borderTopWidth: index === 0 ? 0 : 1,
                  borderTopColor: colors.line,
                }}
              >
                {/* Left: Scheduled Time */}
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{
                    fontSize: u(17),
                    fontWeight: '600',
                    color: colors.ink,
                    width: u(64),
                  }}
                >
                  {task.timeStr}
                </Text>

                {/* Middle: Title + Metadata + Action Icons */}
                <View style={{ flex: 1, paddingRight: u(12) }}>
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    numberOfLines={1}
                    style={[
                      type(u, 17, 22),
                      {
                        fontWeight: '500',
                        color: colors.ink,
                      },
                    ]}
                  >
                    {task.title}
                  </Text>

                  {/* Subtitle with Badges and Checklist Action Icons */}
                  <View
                    style={{
                      flexDirection: 'row',
                      alignItems: 'center',
                      flexWrap: 'wrap',
                      marginTop: u(3),
                      gap: u(4),
                    }}
                  >
                    {task.isUrgent && (
                      <Text
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={{
                          fontSize: u(13),
                          fontWeight: '600',
                          color: colors.danger,
                        }}
                      >
                        {t`Khẩn`}
                      </Text>
                    )}

                    {task.isUrgent && (
                      <Text
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={{ fontSize: u(13), color: colors.inkSoft }}
                      >
                        ·
                      </Text>
                    )}

                    {task.assignedBy && (
                      <Text
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={{
                          fontSize: u(13),
                          fontWeight: '500',
                          color: colors.inkSoft,
                        }}
                      >
                        {task.assignedBy}
                      </Text>
                    )}

                    {!task.isUrgent && !task.assignedBy && task.description && (
                      <Text
                        maxFontSizeMultiplier={MAX_SCALE}
                        numberOfLines={1}
                        style={{
                          fontSize: u(13),
                          fontWeight: '500',
                          color: colors.inkSoft,
                        }}
                      >
                        {task.description}
                      </Text>
                    )}

                    {/* Checklist Action Icons (Camera, Check, Scale, Thermometer...) */}
                    <View
                      style={{
                        flexDirection: 'row',
                        alignItems: 'center',
                        gap: u(6),
                        marginLeft: u(4),
                      }}
                    >
                      {task.evidenceActions.map((action, aIdx) => {
                        const IconComponent = EVIDENCE_ICONS[action.kind];
                        if (!IconComponent) return null;
                        return (
                          <View
                            key={`${task.id}-action-${action.kind}-${aIdx}`}
                            accessibilityLabel={action.label}
                            style={{
                              alignItems: 'center',
                              justifyContent: 'center',
                            }}
                          >
                            <IconComponent size={u(15)} color="#64748b" strokeWidth={1.9} />
                          </View>
                        );
                      })}
                    </View>
                  </View>
                </View>

                {/* Right: where taken-up work stands (Đang làm, Chờ duyệt, Đạt, Xong). */}
                {task.state && (
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{
                      fontSize: u(14),
                      fontWeight: '600',
                      color: STATE[task.state].color,
                      marginRight: task.barnBadge ? u(10) : 0,
                    }}
                  >
                    {task.state === 'DOING' ? t`Đang làm` : t`Đã nộp`}
                  </Text>
                )}

                {/* Right: Barn Badge (A, C, D...) */}
                {task.barnBadge && (
                  <View
                    style={{
                      width: u(38),
                      height: u(38),
                      borderRadius: u(12),
                      borderWidth: 1.5,
                      borderColor: '#cbd5e1',
                      alignItems: 'center',
                      justifyContent: 'center',
                      backgroundColor: '#ffffff',
                    }}
                  >
                    <Text
                      maxFontSizeMultiplier={MAX_SCALE}
                      style={{
                        fontSize: u(17),
                        fontWeight: '600',
                        color: colors.ink,
                      }}
                    >
                      {task.barnBadge}
                    </Text>
                  </View>
                )}
              </Pressable>
            );
          })}
        </View>
      )}
    </View>
  );
}
