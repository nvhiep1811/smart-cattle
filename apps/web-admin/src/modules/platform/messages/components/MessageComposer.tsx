import React, { useLayoutEffect, useRef, useState } from 'react';
import { SendHorizontal } from 'lucide-react';
import { ApiError } from '@/api/http';
import { useSendConversationMessage } from '@/hooks/queries/admin/useSupportConversations';

const MAX_LENGTH = 10_000;

const failureText = (error: unknown) => {
  if (error instanceof ApiError && error.status === 429)
    return 'Gửi quá nhanh, đợi một lát rồi thử lại.';
  if (error instanceof ApiError && error.status === 404) return 'Hội thoại không còn tồn tại.';
  if (error instanceof ApiError && error.status < 500) return error.message;
  return 'Không kết nối được máy chủ.';
};

interface MessageComposerProps {
  conversationId: string;
  recipient: string;
  onSent: () => void;
}

export const MessageComposer: React.FC<MessageComposerProps> = ({
  conversationId,
  recipient,
  onSent,
}) => {
  const [draft, setDraft] = useState('');
  const send = useSendConversationMessage(conversationId);
  const content = draft.trim();
  const textareaRef = useRef<HTMLTextAreaElement>(null);

  // Grow with the text up to max-h-40, then scroll inside.
  useLayoutEffect(() => {
    const el = textareaRef.current;
    if (!el) return;
    el.style.height = 'auto';
    el.style.height = `${el.scrollHeight}px`;
  }, [draft]);

  const submit = () => {
    if (!content || send.isPending) return;
    send.mutate(content, {
      onSuccess: () => {
        setDraft('');
        onSent();
      },
    });
  };

  return (
    <form
      className="flex flex-col gap-1.5 m-0"
      onSubmit={(e) => {
        e.preventDefault();
        submit();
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
              submit();
            }
          }}
          placeholder={`Nhắn cho ${recipient}…`}
          className="flex-1 min-w-0 max-h-40 resize-none border-0 bg-transparent py-2 text-sm leading-6 text-ink placeholder:text-ink-muted focus:outline-none"
        />
        <button
          type="submit"
          disabled={!content || send.isPending}
          aria-label={send.isPending ? 'Đang gửi' : 'Gửi'}
          className="flex shrink-0 items-center justify-center w-10 h-10 rounded-full bg-brand text-on-brand cursor-pointer transition-colors hover:enabled:bg-brand-hover disabled:bg-surface-sunken disabled:text-ink-muted disabled:cursor-not-allowed focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
        >
          <SendHorizontal className="w-[18px] h-[18px]" aria-hidden="true" />
        </button>
      </div>
      <span className="px-4 text-[11px] leading-4 text-ink-muted">
        {draft.length > MAX_LENGTH * 0.9
          ? `${draft.length}/${MAX_LENGTH} ký tự`
          : 'Enter để gửi · Shift + Enter để xuống dòng'}
      </span>
      {send.isError && (
        <p role="alert" className="m-0 text-xs leading-4 font-semibold text-danger">
          Chưa gửi được: {failureText(send.error)} Nội dung vẫn được giữ, bấm Gửi để thử lại.
        </p>
      )}
    </form>
  );
};
