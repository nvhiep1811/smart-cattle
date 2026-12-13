import { useLingui } from '@lingui/react/macro';
import { supportErrorText, type TicketSummary } from '@smartcattle/support-core';
import { useState } from 'react';
import { Text, View } from 'react-native';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { PrimaryButton, SecondaryButton, Sheet, Stars, TextField } from '@/components/ui';
import { successFeedback } from '@/utils/motion';
import { useAccept, useReopen } from '../hooks';

type Target = Pick<TicketSummary, 'id' | 'version' | 'title'>;

/** "Đã ổn": optional 1–5 stars and comment, then the ticket closes. The rating cannot change later. */
export function RateSheet({ ticket, onClose }: { ticket: Target | null; onClose: () => void }) {
  const { t: tr } = useLingui();
  const ratings = ['', tr`Rất tệ`, tr`Chưa tốt`, tr`Tạm được`, tr`Tốt`, tr`Tuyệt vời`];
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
      title={tr`Bạn đánh giá thế nào về hỗ trợ lần này?`}
      description={tr`Yêu cầu sẽ được đóng. Đánh giá không sửa được sau khi gửi.`}
    >
      <View style={{ alignItems: 'center', gap: u(4) }}>
        <Stars value={stars} onChange={setStars} size={34} labels={ratings} />
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[type(u, 15, 18), { minHeight: u(18), color: colors.inkMuted }]}
        >
          {ratings[stars]}
        </Text>
      </View>
      <TextField
        label={tr`Góp ý thêm (không bắt buộc)`}
        multiline
        maxLength={1000}
        value={comment}
        onChangeText={setComment}
        editable={stars > 0}
        placeholder={stars ? tr`Nhập nhận xét` : tr`Chọn số sao trước`}
      />
      {accept.error ? (
        <Text accessibilityRole="alert" style={[type(u, 13, 18), { color: colors.danger }]}>
          {supportErrorText(accept.error)}
        </Text>
      ) : null}
      <PrimaryButton
        label={tr`Gửi đánh giá và đóng yêu cầu`}
        disabled={!stars}
        loading={accept.isPending}
        onPress={() => send(true)}
      />
      <SecondaryButton
        label={tr`Đóng mà không đánh giá`}
        variant="ghost"
        disabled={accept.isPending}
        onPress={() => send(false)}
      />
    </Sheet>
  );
}

/** "Chưa ổn": the reason is posted as a visible message and support picks the ticket up again. */
export function ReopenSheet({ ticket, onClose }: { ticket: Target | null; onClose: () => void }) {
  const { t: tr } = useLingui();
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
      title={tr`Vấn đề vẫn còn?`}
      description={tr`Kể ngắn điều chưa ổn, SmartCattle sẽ xử lý tiếp.`}
    >
      <TextField
        label={tr`Điều chưa ổn`}
        multiline
        maxLength={1000}
        value={reason}
        onChangeText={setReason}
        placeholder={tr`Nhập mô tả thêm`}
        autoFocus
      />
      {reopen.error ? (
        <Text accessibilityRole="alert" style={[type(u, 13, 18), { color: colors.danger }]}>
          {supportErrorText(reopen.error)}
        </Text>
      ) : null}
      <PrimaryButton
        label={tr`Gửi và mở lại yêu cầu`}
        disabled={!reason.trim()}
        loading={reopen.isPending}
        onPress={() =>
          ticket && reopen.mutate({ ticket, reason: reason.trim() }, { onSuccess: close })
        }
      />
    </Sheet>
  );
}
