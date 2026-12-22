import { PreviewRecovery, ReportPhotoRecovery, releaseObservationPhotos } from '@/features/health';
import { ConflictReview } from './ProgressEditor';
import { queuedRequestLabel } from '@/features/requests';
import { useLingui } from '@lingui/react/macro';
import { CircleAlert, CloudUpload } from 'lucide-react-native';
import { useState } from 'react';
import { Alert, View } from 'react-native';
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
    'task-progress': t`Cập nhật tiến độ`,
    'task-start': t`Bắt đầu việc`,
    'step-photo': t`Gửi ảnh minh chứng`,
    'cow-photo': t`Gửi ảnh bò`,
    'step-evidence': t`Gửi số liệu công việc`,
    'cow-record': t`Ghi bò`,
    'hand-in': t`Nộp việc`,
    'health-report': t`Báo sức khỏe`,
    'field-request': t`Gửi yêu cầu`,
  };
  const waiting = items.filter((i) => i.state === 'waiting').length;
  const storageError = () =>
    Alert.alert(t`Chưa lưu được thay đổi trên máy. Kiểm tra bộ nhớ rồi thử lại.`);
  const send = async () => {
    setSending(true);
    try {
      await flushOutbox();
    } catch {
      storageError();
    } finally {
      setSending(false);
    }
  };
  return (
    <Sheet
      open={open}
      onClose={onClose}
      title={t`Chờ gửi`}
      description={t`Dữ liệu trên máy chưa được máy chủ xác nhận.`}
    >
      <Group>
        {items.map((i) => {
          const detail =
            i.kind === 'field-request' ? queuedRequestLabel(i.request.body, i.label) : i.label;
          const label = detail ? `${what[i.kind]} · ${detail}` : what[i.kind];
          const received = i.observation?.receipt;
          const at = hhmm(i.createdAt);
          const reason =
            i.issue === 'preview'
              ? t`Cần quét lại ảnh cận da. Thao tác này dùng lượt AI.`
              : i.issue === 'access'
                ? t`Không còn quyền hoặc không tìm thấy việc.`
                : i.issue === 'version'
                  ? t`Công việc đã thay đổi trên máy chủ.`
                  : i.issue === 'dependency'
                    ? t`Cần xử lý mục trước của việc này.`
                    : i.issue === 'key'
                      ? t`Mã gửi đã được dùng cho nội dung khác.`
                      : i.issue === 'conflict'
                        ? t`Dữ liệu không còn phù hợp. Kiểm tra lại công việc.`
                        : undefined;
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
                : (reason ?? i.error ?? '');
          return (
            <View key={i.id}>
              <GroupRow
                icon={i.state === 'failed' ? CircleAlert : CloudUpload}
                tone={i.state === 'failed' ? 'danger' : 'warning'}
                title={
                  received
                    ? label +
                      ' · ' +
                      (received.kind === 'late' ? t`Chờ đối chiếu` : t`Đã gửi phiếu`)
                    : label
                }
                sub={
                  i.state === 'failed'
                    ? t`${at} · Không gửi được: ${why}`
                    : i.issue === 'uncertain'
                      ? t`Chưa rõ máy chủ đã nhận. Sẽ gửi lại cùng mã.`
                      : t`${at} · Đã lưu trên máy, chờ gửi`
                }
                subColor={i.state === 'failed' ? colors.danger : colors.inkMuted}
              />
              {i.issue === 'version' && <ConflictReview item={i} />}
              {i.state === 'failed' && (
                <View
                  style={{
                    flexDirection: 'row',
                    gap: u(8),
                    paddingHorizontal: u(14),
                    paddingBottom: u(10),
                  }}
                >
                  <SecondaryButton
                    label={t`Bỏ`}
                    grow
                    onPress={() =>
                      Alert.alert(t`Bỏ dữ liệu chưa gửi?`, undefined, [
                        { text: t`Hủy`, style: 'cancel' },
                        {
                          text: t`Bỏ`,
                          style: 'destructive',
                          onPress: () =>
                            void outbox
                              .discard(i.id)
                              .then(() => {
                                if (i.kind === 'health-report')
                                  releaseObservationPhotos(i.cowPhoto);
                              })
                              .catch(storageError),
                        },
                      ])
                    }
                  />
                  {i.issue === 'preview' && !received && <PreviewRecovery item={i} />}
                  {i.retake && received && <ReportPhotoRecovery item={i} />}
                  {!i.retake && (!i.issue || (i.issue === 'dependency' && !outbox.blocked(i))) && (
                    <SecondaryButton
                      label={t`Gửi lại`}
                      variant="primary"
                      grow
                      onPress={() => void outbox.retry(i.id).then(send).catch(storageError)}
                    />
                  )}
                </View>
              )}
            </View>
          );
        })}
      </Group>
      {waiting > 0 && (
        <PrimaryButton label={t`Gửi ngay`} loading={sending} onPress={() => void send()} />
      )}
    </Sheet>
  );
}
