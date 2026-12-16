import { t as ui } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import {
  ArrowUp,
  Check,
  ChevronDown,
  ChevronRight,
  CircleAlert,
  RotateCcw,
  Sparkles,
  type LucideIcon,
} from 'lucide-react-native';
import { Fragment, useState } from 'react';
import { Pressable, Text, View } from 'react-native';
import type { HistoryEntry } from '@/api/acceptance.api';
import { GroupTitle, Rows } from '@/components/ui';
import { shortDate } from '@/i18n/fieldDate';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { useStepFiles } from '../hooks/useStepFiles';
import { stepSummary } from '../utils/stepSummary';
import { PhotoSheet } from './PhotoSheet';
import { SummaryRows } from './SummaryRows';

type SpecLike = Parameters<typeof stepSummary>[0] & { workTaskId?: string };

const pad = (n: number) => String(n).padStart(2, '0');
/** "29/11 17:36" in the phone's time. */
const when = (iso: string) => {
  const d = new Date(iso);
  return `${shortDate(pad(d.getDate()), pad(d.getMonth() + 1))} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
};

const LOOK: Record<HistoryEntry['event'], { icon: LucideIcon; fg: string; bg: string }> = {
  HAND_IN: { icon: ArrowUp, fg: colors.ink, bg: '#e9eceb' },
  RETURN: { icon: RotateCcw, fg: colors.danger, bg: colors.dangerSoft },
  ACCEPT: { icon: Check, fg: colors.brand, bg: colors.brandSoft },
  ACCEPT_ANYWAY: { icon: Check, fg: colors.brand, bg: colors.brandSoft },
  AUTO_ACCEPT: { icon: Check, fg: colors.brand, bg: colors.brandSoft },
  SELF_REPORT: { icon: Sparkles, fg: colors.brand, bg: colors.brandSoft },
  BLOCKED: { icon: CircleAlert, fg: colors.danger, bg: colors.dangerSoft },
};

const what = (e: HistoryEntry) => {
  switch (e.event) {
    case 'HAND_IN':
      return ui`Nộp lần ${e.attempt}`;
    case 'RETURN':
      return ui`Trả lại`;
    case 'SELF_REPORT':
      return ui`Tự báo việc`;
    case 'BLOCKED':
      return ui`Không làm được`;
    case 'ACCEPT':
    case 'ACCEPT_ANYWAY':
    case 'AUTO_ACCEPT':
      return ui`Đạt`;
    default:
      return ui`Cập nhật`;
  }
};

/**
 * Lịch sử of a task (design: App hiện trường · Nộp việc, màn việc): every hand-in and decision, newest first, as a plain
 * log — what and when on the first line, who on the second, their words on their own line. A hand-in opens what was
 * handed in that time.
 */
export function TaskHistory({
  entries,
  spec,
  taskId,
}: {
  entries: HistoryEntry[];
  spec?: SpecLike;
  taskId?: string;
}) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const [open, setOpen] = useState<number | null>(null);
  const [viewing, setViewing] = useState<{ title: string; paths: string[] } | null>(null);
  const resolvedTaskId = taskId ?? spec?.workTaskId ?? '';
  const hasHandIn = entries.some((e) => e.event === 'HAND_IN');
  const files = useStepFiles(resolvedTaskId, !!resolvedTaskId && hasHandIn);
  if (entries.length === 0) return null;
  return (
    <View>
      <GroupTitle>{tr`LỊCH SỬ`}</GroupTitle>
      <Rows>
        {entries.map((e, i) => {
          const look = LOOK[e.event] ?? LOOK.HAND_IN;
          const Icon = look.icon;
          const canOpen = e.event === 'HAND_IN' && !!spec && !!e.submitted;
          const Chevron = open === i ? ChevronDown : ChevronRight;
          const body = (
            <View
              style={{
                flexDirection: 'row',
                gap: u(12),
                paddingVertical: u(14),
                paddingLeft: u(14),
                paddingRight: u(12),
              }}
            >
              <View
                style={{
                  width: u(28),
                  height: u(28),
                  borderRadius: u(8),
                  backgroundColor: look.bg,
                  alignItems: 'center',
                  justifyContent: 'center',
                }}
              >
                <Icon size={u(16)} strokeWidth={2.2} color={look.fg} />
              </View>
              <View style={{ flex: 1, minWidth: 0 }}>
                <View
                  style={{
                    flexDirection: 'row',
                    alignItems: 'center',
                    minHeight: u(28),
                    gap: u(8),
                  }}
                >
                  <Text
                    numberOfLines={1}
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={[iosText(u, 'subheadline', '600'), { flex: 1, color: colors.ink }]}
                  >
                    {what(e)}
                  </Text>
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={[
                      iosText(u, 'footnote'),
                      { color: colors.inkMuted, fontVariant: ['tabular-nums'] },
                    ]}
                  >
                    {when(e.at)}
                  </Text>
                </View>
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[iosText(u, 'footnote'), { color: colors.inkMuted }]}
                >
                  {e.actorName ?? tr`Tự động`}
                </Text>
                {e.note ? (
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={[iosText(u, 'subheadline'), { marginTop: u(6), color: colors.ink }]}
                  >
                    “{e.note}”
                  </Text>
                ) : null}
              </View>
              <View style={{ width: u(16), height: u(28), justifyContent: 'center' }}>
                {canOpen ? <Chevron size={u(16)} strokeWidth={2} color={colors.faint} /> : null}
              </View>
            </View>
          );
          return (
            <Fragment key={`${e.event}-${e.at}`}>
              {canOpen ? (
                <Pressable
                  accessibilityRole="button"
                  accessibilityLabel={`${what(e)}, ${when(e.at)}`}
                  accessibilityState={{ expanded: open === i }}
                  onPress={() => setOpen(open === i ? null : i)}
                >
                  {body}
                </Pressable>
              ) : (
                body
              )}
              {canOpen && open === i ? (
                <View style={{ paddingHorizontal: u(12), paddingBottom: u(12) }}>
                  <SummaryRows
                    tone="white"
                    lines={stepSummary({ ...spec!, submitted: e.submitted ?? [] }, {}, files.data)}
                    photosLoading={files.isLoading}
                    onOpenPhotos={(line) => {
                      if (line.serverPaths?.length) {
                        setViewing({ title: line.label, paths: line.serverPaths });
                      }
                    }}
                  />
                </View>
              ) : null}
            </Fragment>
          );
        })}
      </Rows>
      <PhotoSheet
        uri={null}
        paths={viewing?.paths}
        title={viewing?.title ?? ''}
        onClose={() => setViewing(null)}
      />
    </View>
  );
}
