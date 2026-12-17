import { queuedRequestLabel } from '@/features/requests';
import { useLingui } from '@lingui/react/macro';
import { CircleAlert, CloudUpload } from 'lucide-react-native';
import { useState } from 'react';
import { ScrollView, View } from 'react-native';
import { Group, GroupRow, PrimaryButton, SecondaryButton, Sheet } from '@/components/ui';
import { flushOutbox, outbox, type OutboxItem, type OutboxKind } from '@/sync';
import { colors } from '@/theme/colors';
import { useDesign } from '@/theme/responsive';

const hhmm = (iso: string) => {
  const d = new Date(iso);
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
};

/**
 * Work done with no signal, waiting on the phone: what, when, and whether the server refused it. It goes out by itself
 * once online; "Gửi ngay" tries at once. A refused item can be tried again or dropped.
 */
export function OutboxSheet({
  open,
  onClose,
  items,
}: {
  open: boolean;
  onClose: () => void;
  items: OutboxItem[];
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const [sending, setSending] = useState(false);
  const what: Record<OutboxKind, string> = {
    'task-start': t`Bắt đầu việc`,
    'step-photo': t`Gửi ảnh minh chứng`,
    'cow-photo': t`Gửi ảnh bò`,
    'step-evidence': t`Gửi số liệu công việc`,
    'cow-record': t`Ghi bò`,
    'hand-in': t`Nộp việc`,
    'field-request': t`Gửi yêu cầu`,
  };
  const waiting = items.filter((i) => i.state === 'waiting').length;
  const send = async () => {
    setSending(true);
    try {
      await flushOutbox();
    } finally {
      setSending(false);
    }
  };
  return (
    <Sheet
      open={open}
      onClose={onClose}
      title={t`Chờ gửi`}
      description={t`Làm lúc mất mạng, tự gửi khi có mạng.`}
    >
      <ScrollView style={{ maxHeight: u(360) }} showsVerticalScrollIndicator={false}>
        <Group>
          {items.map((i) => {
            const detail =
              i.kind === 'field-request' ? queuedRequestLabel(i.request.body, i.label) : i.label;
            const label = detail ? `${what[i.kind]} · ${detail}` : what[i.kind];
            const at = hhmm(i.createdAt);
            const why =
              i.retake === 'PHOTO_REJECTED'
                ? t({
                    id: 'field.stepPhotoUpload.invalid',
                    message: 'Ảnh không hợp lệ, cần chụp lại.',
                  })
                : i.retake === 'LOCAL_FILE_MISSING'
                  ? t({
                      id: 'field.stepPhotoUpload.missing',
                      message: 'Ảnh tạm trên máy không còn, cần chụp lại.',
                    })
                  : (i.error ?? '');
            return (
              <View key={i.id}>
                <GroupRow
                  icon={i.state === 'failed' ? CircleAlert : CloudUpload}
                  tone={i.state === 'failed' ? 'danger' : 'warning'}
                  title={label}
                  sub={
                    i.state === 'failed'
                      ? t`${at} · Không gửi được: ${why}`
                      : t`${at} · Chờ có mạng`
                  }
                  subColor={i.state === 'failed' ? colors.danger : colors.inkMuted}
                />
                {i.state === 'failed' && (
                  <View
                    style={{
                      flexDirection: 'row',
                      gap: u(8),
                      paddingHorizontal: u(14),
                      paddingBottom: u(10),
                    }}
                  >
                    <SecondaryButton label={t`Bỏ`} grow onPress={() => void outbox.discard(i.id)} />
                    {!i.retake && (
                      <SecondaryButton
                        label={t`Gửi lại`}
                        variant="primary"
                        grow
                        onPress={() => void outbox.retry(i.id).then(send)}
                      />
                    )}
                  </View>
                )}
              </View>
            );
          })}
        </Group>
      </ScrollView>
      {waiting > 0 && (
        <PrimaryButton label={t`Gửi ngay`} loading={sending} onPress={() => void send()} />
      )}
    </Sheet>
  );
}
