import React, { useEffect, useRef, useState } from 'react';
import { Star } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { ticketErrorText } from '../errors';

const LABELS = ['', 'Rất tệ', 'Chưa tốt', 'Tạm được', 'Tốt', 'Tuyệt vời'];

interface RateTicketDialogProps {
  onConfirm: (rating?: number, comment?: string) => Promise<unknown>;
  onClose: () => void;
}

/** Confirm "Đã ổn": optional 1–5 stars and comment, then the ticket closes. The rating cannot be changed later. */
export const RateTicketDialog: React.FC<RateTicketDialogProps> = ({ onConfirm, onClose }) => {
  const dialog = useRef<HTMLDialogElement>(null);
  const [rating, setRating] = useState(0);
  const [comment, setComment] = useState('');
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);

  useEffect(() => {
    dialog.current?.showModal();
  }, []);

  const confirm = async (withRating: boolean) => {
    setPending(true);
    setError(null);
    try {
      await onConfirm(
        withRating && rating ? rating : undefined,
        withRating && rating && comment.trim() ? comment.trim() : undefined,
      );
      onClose();
    } catch (err) {
      setError(err);
      setPending(false);
    }
  };

  return (
    <dialog
      ref={dialog}
      onClose={onClose}
      aria-labelledby="rate-h"
      className="m-auto w-[min(420px,calc(100vw-32px))] rounded-2xl border border-line bg-surface p-0 text-ink shadow-2xl backdrop:bg-black/40"
    >
      <div className="flex flex-col gap-4 p-6">
        <div className="flex flex-col gap-1">
          <h2 id="rate-h" className="m-0 text-lg font-extrabold">
            Bạn đánh giá thế nào về hỗ trợ lần này?
          </h2>
          <p className="m-0 text-xs text-ink-muted">
            Yêu cầu sẽ được đóng. Đánh giá giúp SmartCattle hỗ trợ tốt hơn.
          </p>
        </div>
        <fieldset className="m-0 flex flex-col items-center gap-1 border-0 p-0">
          <legend className="sr-only">Số sao</legend>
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
                <span className="sr-only">{`${n} sao, ${LABELS[n]}`}</span>
                <Star
                  className={`h-8 w-8 ${n <= rating ? 'fill-amber-400 text-amber-400' : 'text-line-strong'}`}
                  aria-hidden
                />
              </label>
            ))}
          </div>
          <span className="min-h-4 text-xs font-semibold text-ink-muted">{LABELS[rating]}</span>
        </fieldset>
        <label className="flex flex-col gap-1.5">
          <span className="text-[13px] font-bold">Góp ý thêm (không bắt buộc)</span>
          <textarea
            rows={3}
            maxLength={1000}
            disabled={!rating}
            value={comment}
            onChange={(e) => setComment(e.target.value)}
            placeholder={
              rating ? 'Điều bạn hài lòng hoặc mong hỗ trợ làm tốt hơn…' : 'Chọn số sao trước'
            }
            className="resize-none rounded-xl border border-line-strong bg-field px-3 py-2 text-sm text-ink placeholder:text-ink-placeholder disabled:opacity-60"
          />
        </label>
        {error ? (
          <p role="alert" className="m-0 text-xs font-medium text-danger">
            {ticketErrorText(error)}
          </p>
        ) : null}
        <div className="flex flex-col gap-2">
          <Button
            variant="brand"
            block
            disabled={!rating || pending}
            onClick={() => void confirm(true)}
          >
            {pending ? 'Đang đóng…' : 'Gửi đánh giá và đóng yêu cầu'}
          </Button>
          <Button
            variant="ghost"
            size="sm"
            disabled={pending}
            onClick={() => void confirm(false)}
            className="self-center"
          >
            Đóng yêu cầu, không đánh giá
          </Button>
        </div>
      </div>
    </dialog>
  );
};
