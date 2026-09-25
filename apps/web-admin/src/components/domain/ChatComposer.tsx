import React, { useLayoutEffect, useRef, useState } from 'react';
import { SendHorizontal } from 'lucide-react';
import { ApiError } from '@/api/http';

const MAX_LENGTH = 10_000;

const failureText = (error: unknown) => {
  if (error instanceof ApiError && error.status === 429)
    return 'Gửi quá nhanh, đợi một lát rồi thử lại.';
  if (error instanceof ApiError && error.status === 404) return 'Mục này không còn tồn tại.';
  if (error instanceof ApiError && error.status < 500) return error.message;
  return 'Không kết nối được máy chủ.';
};

interface ChatComposerProps {
  recipient: string;
  /** Resolves once the message is recorded; the draft is kept if it rejects. */
  onSend: (content: string) => Promise<unknown>;
  /** Optional second action next to Send, e.g. "Gửi & giải quyết" on tickets. */
  secondary?: { label: string; onSend: (content: string) => Promise<unknown> };
  /** Replaces the input with this note when replying is not allowed. */
  disabledReason?: string;
}

// Chat-style reply box: single line that grows, Enter sends, Shift+Enter breaks the line.
export const ChatComposer: React.FC<ChatComposerProps> = ({
  recipient,
  onSend,
  secondary,
  disabledReason,
}) => {
  const [draft, setDraft] = useState('');
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const content = draft.trim();
  const textareaRef = useRef<HTMLTextAreaElement>(null);

  // Grow with the text up to max-h-40, then scroll inside.
  useLayoutEffect(() => {
    const el = textareaRef.current;
    if (!el) return;
    el.style.height = 'auto';
    el.style.height = `${el.scrollHeight}px`;
  }, [draft]);

  const submit = async (action = onSend) => {
    if (!content || pending) return;
    setPending(true);
    setError(null);
    try {
      await action(content);
      setDraft('');
    } catch (e) {
      setError(e);
    } finally {
      setPending(false);
    }
  };

  if (disabledReason) {
    return (
      <p className="m-0 px-4 py-3 rounded-2xl bg-surface-sunken text-xs leading-4 text-ink-muted text-center">
        {disabledReason}
      </p>
    );
  }

  return (
    <form
      className="flex flex-col gap-1.5 m-0"
      onSubmit={(e) => {
        e.preventDefault();
        void submit();
      }}
    >
      <label htmlFor="reply" className="sr-only">
        Trả lời {recipient}
      </label>
      <div className="flex items-end gap-2 pl-4 pr-1.5 py-1.5 rounded-[24px] border border-line-strong bg-surface focus-within:border-focus focus-within:ring-2 focus-within:ring-focus/20">
        <textarea
          id="reply"
          ref={textareaRef}
          rows={1}
          maxLength={MAX_LENGTH}
          value={draft}
          onChange={(e) => setDraft(e.target.value)}
          onKeyDown={(e) => {
            // Enter sends, Shift+Enter breaks the line. Skip while an IME (Telex/VNI) is composing.
            if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) {
              e.preventDefault();
              void submit();
            }
          }}
          placeholder={`Nhắn cho ${recipient}…`}
          className="flex-1 min-w-0 max-h-40 resize-none border-0 bg-transparent py-2 text-sm leading-6 text-ink placeholder:text-ink-muted focus:outline-none"
        />
        <button
          type="submit"
          disabled={!content || pending}
          aria-label={pending ? 'Đang gửi' : 'Gửi'}
          className="flex shrink-0 items-center justify-center w-10 h-10 rounded-full bg-brand text-on-brand cursor-pointer transition-colors hover:enabled:bg-brand-hover disabled:bg-surface-sunken disabled:text-ink-muted disabled:cursor-not-allowed focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
        >
          <SendHorizontal className="w-[18px] h-[18px]" aria-hidden="true" />
        </button>
      </div>
      <div className="flex items-center justify-between gap-3 px-4">
        <span className="text-[11px] leading-4 text-ink-muted">
          {draft.length > MAX_LENGTH * 0.9
            ? `${draft.length}/${MAX_LENGTH} ký tự`
            : 'Enter để gửi · Shift + Enter để xuống dòng'}
        </span>
        {secondary && (
          <button
            type="button"
            disabled={!content || pending}
            onClick={() => void submit(secondary.onSend)}
            className="text-xs leading-4 font-bold text-brand-ink cursor-pointer hover:enabled:underline disabled:text-ink-muted disabled:cursor-not-allowed focus-visible:outline-2 focus-visible:outline-focus rounded"
          >
            {secondary.label}
          </button>
        )}
      </div>
      {error != null && (
        <p role="alert" className="m-0 px-4 text-xs leading-4 font-semibold text-danger">
          Chưa gửi được: {failureText(error)} Nội dung vẫn được giữ, bấm Gửi để thử lại.
        </p>
      )}
    </form>
  );
};
