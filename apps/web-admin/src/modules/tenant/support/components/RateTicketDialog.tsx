import { t } from '@lingui/core/macro';
import { useLingui, Trans } from '@lingui/react/macro';
import React, { useState } from 'react';
import { Star } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Textarea } from '@/components/ui/Input';
import { ticketErrorText } from '../errors';
import { useDialogDraft } from '@/hooks/useDialogDraft';

const ratingLabel = (n: number) =>
  ['', t`Rất tệ`, t`Chưa tốt`, t`Tạm được`, t`Tốt`, t`Tuyệt vời`][n];

interface RateTicketDialogProps {
  onConfirm: (rating?: number, comment?: string) => Promise<unknown>;
  onClose: () => void;
}

/** Confirm "Đã ổn": optional 1–5 stars and comment, then the ticket closes. The rating cannot be changed later. */
export const RateTicketDialog: React.FC<RateTicketDialogProps> = ({ onConfirm, onClose }) => {
  const { t } = useLingui();
  const draft = useDialogDraft('rate-ticket');
  const [rating, setRating] = draft.useField('rating', 0);
  const [comment, setComment] = draft.useField('comment', '');
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);

  const confirm = async (withRating: boolean) => {
    setPending(true);
    setError(null);
    try {
      await onConfirm(
        withRating && rating ? rating : undefined,
        withRating && rating && comment.trim() ? comment.trim() : undefined,
      );
      draft.clear();
      onClose();
    } catch (err) {
      setError(err);
      setPending(false);
    }
  };

  return (
    <Dialog
      title={t`Đánh giá hỗ trợ`}
      description={t`Yêu cầu sẽ được đóng. Đánh giá giúp SmartCattle hỗ trợ tốt hơn.`}
      onClose={onClose}
      size="sm"
      bodyClassName="flex flex-col gap-4"
      footer={
        <div className="flex w-full flex-col gap-2">
          <Button
            variant="brand"
            block
            disabled={!rating || pending}
            onClick={() => void confirm(true)}
          >
            {pending ? t`Đang đóng…` : t`Gửi đánh giá và đóng yêu cầu`}
          </Button>
          <Button
            variant="ghost"
            size="sm"
            disabled={pending}
            onClick={() => void confirm(false)}
            className="self-center"
          >
            <Trans>Đóng yêu cầu, không đánh giá</Trans>
          </Button>
        </div>
      }
    >
      <p className="m-0 text-[15px] font-semibold text-ink">
        <Trans>Bạn đánh giá thế nào về hỗ trợ lần này?</Trans>
      </p>
      <fieldset className="m-0 flex flex-col items-center gap-1 border-0 p-0">
        <legend className="sr-only">
          <Trans>Số sao</Trans>
        </legend>
        <div className="flex gap-1">
          {[1, 2, 3, 4, 5].map((n) => (
            <label
              key={n}
              className="cursor-pointer rounded-md p-1 has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-focus"
            >
              <input
                type="radio"
                name="rating"
                value={n}
                checked={rating === n}
                onChange={() => setRating(n)}
                className="sr-only"
              />
              <span className="sr-only">{t`${n} sao, ${ratingLabel(n)}`}</span>
              <Star
                className={`h-8 w-8 ${n <= rating ? 'fill-amber-400 text-amber-400' : 'text-line-strong'}`}
                aria-hidden
              />
            </label>
          ))}
        </div>
        <span className="min-h-4 text-xs font-semibold text-ink-muted">{ratingLabel(rating)}</span>
      </fieldset>
      <label className="flex flex-col gap-1.5">
        <span className="text-[13px] font-bold">
          <Trans>Góp ý thêm (không bắt buộc)</Trans>
        </span>
        <Textarea
          rows={3}
          maxLength={1000}
          disabled={!rating}
          value={comment}
          onChange={(e) => setComment(e.target.value)}
          placeholder={
            rating ? t`Nhập nhận xét` : t`Chọn số sao trước`
          }
        />
      </label>
      {error ? (
        <p role="alert" className="m-0 text-xs font-medium text-danger">
          {ticketErrorText(error)}
        </p>
      ) : null}
    </Dialog>
  );
};
