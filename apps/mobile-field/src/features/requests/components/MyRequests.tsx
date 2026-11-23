import { ArrowRightLeft, CloudUpload, Package, ShieldAlert } from 'lucide-react-native';
import { ActivityIndicator, Text, View } from 'react-native';
import { Group, GroupRow } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { useProfile } from '@/hooks/useAuth';
import { useOutbox } from '@/sync';
import { useMyRequests } from '../hooks/useRequests';
import { requestTitle, statusLook, type StatusTone } from '../utils/requests';

const TONE: Record<StatusTone, string> = {
  wait: colors.warning,
  brand: colors.brandInk,
  danger: colors.danger,
  muted: colors.inkMuted,
};

/** The worker's own requests and what the owner decided, newest first. */
export function MyRequests() {
  const { u } = useDesign();
  const q = useMyRequests();
  const { farmId } = useProfile();
  // Asked with no signal: kept on the phone, sent by itself once back online.
  const queued = useOutbox(farmId).items.filter((i) => i.kind === 'field-request');
  if (q.isLoading && !queued.length)
    return <ActivityIndicator color={colors.brand} style={{ marginTop: u(32) }} />;
  if (!queued.length && (q.isError || !q.data?.length))
    return (
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ textAlign: 'center', marginTop: u(40), fontSize: u(15), color: colors.inkMuted }}
      >
        {q.isError ? 'Chưa tải được. Kéo xuống để thử lại.' : 'Chưa xin việc nào'}
      </Text>
    );
  return (
    <View>
      <Group>
        {queued.map((i) => (
          <GroupRow
            key={i.id}
            icon={CloudUpload}
            tone={i.state === 'failed' ? 'danger' : 'warning'}
            title={i.label}
            sub={
              i.state === 'failed' ? `Không gửi được · ${i.error ?? ''}` : 'Chờ có mạng · tự gửi'
            }
            subColor={i.state === 'failed' ? colors.danger : colors.warning}
          />
        ))}
        {(q.data ?? []).map((r) => {
          const look = statusLook(r.status);
          const note = r.status === 'REJECTED' && r.decisionNote ? ` · ${r.decisionNote}` : '';
          return (
            <GroupRow
              key={r.id}
              icon={
                r.type === 'SUPPLY'
                  ? Package
                  : r.type === 'ISOLATION'
                    ? ShieldAlert
                    : ArrowRightLeft
              }
              tone={
                r.status === 'REJECTED' ? 'danger' : r.status === 'PENDING' ? 'warning' : 'brand'
              }
              title={requestTitle(r)}
              sub={`${look.label}${note}`}
              subColor={TONE[look.tone]}
            />
          );
        })}
      </Group>
    </View>
  );
}
