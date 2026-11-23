import { t } from '@lingui/core/macro';
import { useLingui, Trans } from '@lingui/react/macro';
import React, { useState } from 'react';
import { Info } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { ticketErrorText } from '../errors';

// The chosen reason opens the reply the support desk reads, in the sender's language.
const reasons = () => [t`Vẫn lỗi như cũ`, t`Chỉ sửa được một phần`, t`Phát sinh lỗi mới`, t`Khác`];
const MAX = 1000;

interface ReopenReasonFormProps {
  onSubmit: (reason: string) => Promise<unknown>;
  onCancel: () => void;
}

/** "Chưa ổn" form at the bottom of the timeline; the reason becomes a visible message and reopens the ticket. */
export const ReopenReasonForm: React.FC<ReopenReasonFormProps> = ({ onSubmit, onCancel }) => {
  const { t } = useLingui();
  const REASONS = reasons();
  const [kind, setKind] = useState(REASONS[0]);
  const [detail, setDetail] = useState('');
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    setPending(true);
    setError(null);
    try {
      await onSubmit(detail.trim() ? `${kind}: ${detail.trim()}` : kind);
    } catch (err) {
      setError(err);
    } finally {
      setPending(false);
    }
  };

  return (
    <form onSubmit={submit} className="flex flex-col gap-2.5">
      <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
        <legend className="mb-2 flex items-center gap-2 p-0 text-[13px] font-bold text-ink">
          <Trans>
            Điều gì vẫn chưa ổn?
            <span className="rounded-md bg-surface-sunken px-1.5 text-[11px] font-semibold text-ink-muted">
              Bắt buộc
            </span>
          </Trans>
        </legend>
        <div className="flex flex-wrap gap-2">
          {REASONS.map((r) => (
            <label
              key={r}
              className={`inline-flex h-8 cursor-pointer items-center rounded-full border px-3 text-[13px] has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-focus ${
                kind === r
                  ? 'border-brand bg-brand-soft font-bold text-brand-ink'
                  : 'border-line-strong bg-surface text-ink'
              }`}
            >
              <input
                type="radio"
                name="reopen-kind"
                value={r}
                checked={kind === r}
                onChange={() => setKind(r)}
                className="sr-only"
              />
              {r}
            </label>
          ))}
        </div>
      </fieldset>
      <label className="relative">
        <span className="sr-only">
          <Trans>Mô tả thêm</Trans>
        </span>
        <textarea
          rows={2}
          maxLength={MAX}
          value={detail}
          onChange={(e) => setDetail(e.target.value)}
          placeholder={t`Mô tả thêm (không bắt buộc): bạn đã thử gì, thấy thông báo gì…`}
          className="block w-full resize-none rounded-xl border border-line-strong bg-field px-3 pb-6 pt-2 text-sm text-ink placeholder:text-ink-placeholder focus:outline-2 focus:outline-focus"
        />
        <span className="absolute bottom-2 right-3 text-[11px] tabular-nums text-ink-muted">
          {detail.length}/{MAX}
        </span>
      </label>
      {error ? (
        <p role="alert" className="m-0 text-xs font-medium text-danger">
          {ticketErrorText(error)}
        </p>
      ) : null}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <span className="inline-flex items-center gap-1.5 text-xs text-ink-muted">
          <Info className="h-3.5 w-3.5" aria-hidden />

          <Trans>Yêu cầu chuyển về Đang xử lý và báo bộ phận hỗ trợ</Trans>
        </span>
        <div className="flex gap-2">
          <Button type="button" variant="secondary" size="sm" onClick={onCancel}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="submit" variant="brand" size="sm" disabled={pending}>
            {pending ? t`Đang gửi…` : t`Gửi và mở lại`}
          </Button>
        </div>
      </div>
    </form>
  );
};
