import { useLingui } from '@lingui/react/macro';
import { ArrowRightLeft, CloudUpload, Package, ShieldAlert } from 'lucide-react-native';
import { ActivityIndicator, Text, View } from 'react-native';
import { Group, GroupRow } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { useProfile } from '@/hooks/useAuth';
import { listReadState } from '@/lib/listReadState';
import { useOutbox } from '@/sync';
import type { useMyRequests } from '../hooks/useRequests';
import { queuedRequestLabel, requestTitle, statusLook, type StatusTone } from '../utils/requests';

const TONE: Record<StatusTone, string> = {
  wait: colors.waiting,
  brand: colors.brandInk,
  danger: colors.danger,
  muted: colors.inkMuted,
};

/** The worker's own requests and what the owner decided, newest first. */
export function MyRequests({ query: q }: { query: ReturnType<typeof useMyRequests> }) {
  const { t } = useLingui();
  const { u } = useDesign();
  const { farmId } = useProfile();
  // Asked with no signal: kept on the phone, sent by itself once back online.
  const queued = useOutbox(farmId).items.filter((i) => i.kind === 'field-request');
  const status = listReadState(q);
  const requests = q.data ?? [];
  if (status === 'loading' && !queued.length)
    return <ActivityIndicator color={colors.brand} style={{ marginTop: u(32) }} />;
  const notice =
    status === 'offline'
      ? t`Kết nối mạng để tải yêu cầu đã gửi.`
      : status === 'error'
        ? t`Chưa tải được. Kéo xuống để thử lại.`
        : status === 'ready' && !requests.length && !queued.length
          ? t`Chưa có yêu cầu nào`
          : null;
  return (
    <View>
      {queued.length || requests.length ? (
        <Group>
          {queued.map(({ id, state, request, label, error }) => (
            <GroupRow
              key={id}
              wrapText
              icon={CloudUpload}
              tone={state === 'failed' ? 'danger' : 'warning'}
              title={queuedRequestLabel(request.body, label)}
              sub={
                state === 'failed'
                  ? error
                    ? t`Không gửi được · ${error}`
                    : t`Không gửi được`
                  : t`Chờ có mạng · tự gửi`
              }
              subColor={state === 'failed' ? colors.danger : colors.warning}
            />
          ))}
          {requests.map((r) => {
            const look = statusLook(r.status);
            const note = r.status === 'REJECTED' && r.decisionNote ? ` · ${r.decisionNote}` : '';
            return (
              <GroupRow
                key={r.id}
                wrapText
                icon={
                  r.type === 'SUPPLY'
                    ? Package
                    : r.type === 'ISOLATION'
                      ? ShieldAlert
                      : ArrowRightLeft
                }
                tone={look.tone === 'danger' ? 'danger' : look.tone === 'brand' ? 'brand' : 'plain'}
                title={requestTitle(r)}
                sub={`${look.label}${note}`}
                subColor={TONE[look.tone]}
              />
            );
          })}
        </Group>
      ) : null}
      {notice ? (
        <Text
          accessibilityLiveRegion="polite"
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            textAlign: 'center',
            marginTop: u(queued.length ? 16 : 40),
            fontSize: u(15),
            color: colors.inkMuted,
          }}
        >
          {notice}
        </Text>
      ) : null}
    </View>
  );
}
