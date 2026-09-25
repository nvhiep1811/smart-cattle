import React, { useState } from 'react';
import { SendHorizontal } from 'lucide-react';
import { ApiError } from '@/api/http';
import { Button } from '@/components/ui/Button';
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
      className="flex flex-col gap-2 m-0"
      onSubmit={(e) => {
        e.preventDefault();
        submit();
      }}
    >
      <label htmlFor="reply" className="text-xs leading-4 text-ink-muted">
        <strong className="font-bold text-ink">Trả lời</strong> · {recipient}
      </label>
      <div className="flex flex-col gap-2 p-3 rounded-2xl border border-line-strong bg-surface focus-within:border-focus focus-within:ring-2 focus-within:ring-focus/20">
        <textarea
          id="reply"
          rows={3}
          maxLength={MAX_LENGTH}
          value={draft}
          onChange={(e) => setDraft(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === 'Enter' && (e.metaKey || e.ctrlKey)) {
              e.preventDefault();
              submit();
            }
          }}
          placeholder="Nhập nội dung trả lời…"
          className="w-full resize-none border-0 bg-transparent p-0 text-sm leading-6 text-ink placeholder:text-ink-muted focus:outline-none"
        />
        <div className="flex items-center justify-between gap-3">
          <span className="text-[11px] leading-4 text-ink-muted">
            {draft.length > MAX_LENGTH * 0.9 ? (
              `${draft.length}/${MAX_LENGTH} ký tự`
            ) : (
              <span className="hidden sm:inline">⌘/Ctrl + Enter để gửi</span>
            )}
          </span>
          <Button
            type="submit"
            size="sm"
            disabled={!content || send.isPending}
            icon={<SendHorizontal className="w-4 h-4" aria-hidden="true" />}
          >
            {send.isPending ? 'Đang gửi…' : 'Gửi'}
          </Button>
        </div>
      </div>
      {send.isError && (
        <p role="alert" className="m-0 text-xs leading-4 font-semibold text-danger">
          Chưa gửi được: {failureText(send.error)} Nội dung vẫn được giữ, bấm Gửi để thử lại.
        </p>
      )}
    </form>
  );
};
