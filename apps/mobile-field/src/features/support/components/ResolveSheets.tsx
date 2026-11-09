import { supportErrorText, type TicketSummary } from '@smartcattle/support-core';
import { useState } from 'react';
import { Text, View } from 'react-native';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { PrimaryButton, SecondaryButton, Sheet, Stars, TextField } from '@/components/ui';
import { successFeedback } from '@/utils/motion';
import { useAccept, useReopen } from '../hooks';

const RATING_LABELS = ['', 'Rất tệ', 'Chưa tốt', 'Tạm được', 'Tốt', 'Tuyệt vời'];

type Target = Pick<TicketSummary, 'id' | 'version' | 'title'>;

/** "Đã ổn": optional 1–5 stars and comment, then the ticket closes. The rating cannot change later. */
export function RateSheet({ ticket, onClose }: { ticket: Target | null; onClose: () => void }) {
  const { u } = useDesign();
  const accept = useAccept();
  const [stars, setStars] = useState(0);
  const [comment, setComment] = useState('');
  const close = () => {
    setStars(0);
    setComment('');
    accept.reset();
    onClose();
  };
  const send = (withRating: boolean) => {
    if (!ticket) return;
    accept.mutate(
      {
        ticket,
        rating: withRating && stars ? stars : undefined,
        comment: withRating && stars && comment.trim() ? comment.trim() : undefined,
      },
      {
        onSuccess: () => {
          successFeedback();
          close();
        },
      },
    );
  };
  return (
    <Sheet
      open={!!ticket}
      onClose={close}
      title="Bạn đánh giá thế nào về hỗ trợ lần này?"
      description="Yêu cầu sẽ được đóng. Đánh giá không sửa được sau khi gửi."
    >
      <View style={{ alignItems: 'center', gap: u(4) }}>
        <Stars value={stars} onChange={setStars} size={34} labels={RATING_LABELS} />
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[type(u, 14, 18), { minHeight: u(18), color: colors.inkMuted }]}
        >
          {RATING_LABELS[stars]}
        </Text>
      </View>
      <TextField
        label="Góp ý thêm (không bắt buộc)"
        multiline
        maxLength={1000}
        value={comment}
        onChangeText={setComment}
        editable={stars > 0}
        placeholder={stars ? 'Điều bạn hài lòng hoặc mong hỗ trợ làm tốt hơn' : 'Chọn số sao trước'}
      />
      {accept.error ? (
        <Text accessibilityRole="alert" style={[type(u, 13, 18), { color: colors.danger }]}>
          {supportErrorText(accept.error)}
        </Text>
      ) : null}
      <PrimaryButton
        label="Gửi đánh giá và đóng yêu cầu"
        disabled={!stars}
        loading={accept.isPending}
        onPress={() => send(true)}
      />
      <SecondaryButton
        label="Đóng mà không đánh giá"
        variant="ghost"
        disabled={accept.isPending}
        onPress={() => send(false)}
      />
    </Sheet>
  );
}

/** "Chưa ổn": the reason is posted as a visible message and support picks the ticket up again. */
export function ReopenSheet({ ticket, onClose }: { ticket: Target | null; onClose: () => void }) {
  const { u } = useDesign();
  const reopen = useReopen();
  const [reason, setReason] = useState('');
  const close = () => {
    setReason('');
    reopen.reset();
    onClose();
  };
  return (
    <Sheet
      open={!!ticket}
      onClose={close}
      title="Vấn đề vẫn còn?"
      description="Kể ngắn điều chưa ổn, SmartCattle sẽ xử lý tiếp."
    >
      <TextField
        label="Điều chưa ổn"
        multiline
        maxLength={1000}
        value={reason}
        onChangeText={setReason}
        placeholder="Ví dụ: vẫn không mở được bằng Face ID sau khi cập nhật"
        autoFocus
      />
      {reopen.error ? (
        <Text accessibilityRole="alert" style={[type(u, 13, 18), { color: colors.danger }]}>
          {supportErrorText(reopen.error)}
        </Text>
      ) : null}
      <PrimaryButton
        label="Gửi và mở lại yêu cầu"
        disabled={!reason.trim()}
        loading={reopen.isPending}
        onPress={() =>
          ticket && reopen.mutate({ ticket, reason: reason.trim() }, { onSuccess: close })
        }
      />
    </Sheet>
  );
}
