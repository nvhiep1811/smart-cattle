import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useLayoutEffect, useRef, useState } from 'react';
import { SendHorizontal } from 'lucide-react';
import { useSupportFiles, type Scope } from './useSupportFiles';
import type { SupportReply } from '@smartcattle/support-core';
import { ApiError } from '@/api/http';

const MAX_LENGTH = 10_000;

const failureText = (error: unknown) => {
  if (error instanceof ApiError && error.status === 429)
    return t`Gửi quá nhanh, đợi một lát rồi thử lại.`;
  if (error instanceof ApiError && error.status === 404) return t`Mục này không còn tồn tại.`;
  if (error instanceof ApiError && error.status < 500) return error.message;
  return t`Không kết nối được máy chủ.`;
};

interface ChatComposerProps {
  recipient: string;
  scope: Scope;
  /** Resolves once the message is recorded; the draft is kept if it rejects. */
  onSend: (payload: SupportReply) => Promise<unknown>;
  /** Optional second action next to Send, e.g. "Gửi & giải quyết" on tickets. */
  secondary?: { label: string; onSend: (payload: SupportReply) => Promise<unknown> };
  /** Replaces the input with this note when replying is not allowed. */
  disabledReason?: string;
  /** Card variant: a switch that changes what Send does, e.g. "mark resolved when sending". */
  option?: { label: string; checked: boolean; onChange: (checked: boolean) => void };
  /** Card variant: a line explaining a side effect of sending (shown when there is no option). */
  hint?: string;
  /**
   * "pill": one growing line, Enter sends (chats). "card": a framed box for longer replies, where
   * Enter breaks the line and ⌘/Ctrl + Enter sends, with the option as a switch and a Send button.
   */
  variant?: 'pill' | 'card';
  placeholder?: string;
}

// Chat-style reply box: single line that grows, Enter sends, Shift+Enter breaks the line.
export const ChatComposer: React.FC<ChatComposerProps> = ({
  recipient,
  scope,
  onSend,
  secondary,
  disabledReason,
  option,
  hint,
  variant = 'pill',
  placeholder,
}) => {
  const { t } = useLingui();
  const [draft, setDraft] = useState('');
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const content = draft.trim();
  const length = draft.length;
  const files = useSupportFiles(scope, pending);
  const blocked = (!content && !files.hasFiles) || pending || files.busy;
  const textareaRef = useRef<HTMLTextAreaElement>(null);

  // Grow with the text up to max-h-40, then scroll inside.
  useLayoutEffect(() => {
    const el = textareaRef.current;
    if (!el) return;
    el.style.height = 'auto';
    el.style.height = `${el.scrollHeight}px`;
  }, [draft]);

  const submit = async (action = onSend) => {
    if (blocked) return;
    setPending(true);
    setError(null);
    try {
      const attached = await files.prepare();
      if (!attached) return;
      await action({ content, ...attached });
      files.clear();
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

  if (variant === 'card') {
    return (
      <form
        className="m-0 flex flex-col rounded-2xl border border-line-strong bg-surface focus-within:border-focus focus-within:ring-2 focus-within:ring-focus/20"
        onSubmit={(e) => {
          e.preventDefault();
          void submit();
        }}
      >
        <label htmlFor="reply" className="sr-only">
          <Trans>Trả lời {recipient}</Trans>
        </label>
        <textarea
          id="reply"
          ref={textareaRef}
          rows={2}
          maxLength={MAX_LENGTH}
          value={draft}
          readOnly={pending}
          onChange={(e) => setDraft(e.target.value)}
          onKeyDown={(e) => {
            // ⌘/Ctrl + Enter sends; Enter alone breaks the line. Skip while an IME is composing.
            if (e.key === 'Enter' && (e.metaKey || e.ctrlKey) && !e.nativeEvent.isComposing) {
              e.preventDefault();
              void submit();
            }
          }}
          placeholder={placeholder ?? t`Nhập tin nhắn`}
          className="min-h-[52px] max-h-40 resize-none border-0 bg-transparent px-4 pt-3 pb-1 text-sm leading-6 text-ink placeholder:text-ink-muted focus:outline-none"
        />
        <div className="px-3">{files.list}</div>
        <div className="flex flex-wrap items-center gap-2 px-3 pb-2.5 pt-1">
          {files.picker}
          {option ? (
            <label className="inline-flex cursor-pointer items-center gap-2 rounded-full border border-line px-2.5 py-1 text-xs font-semibold text-ink">
              <input
                type="checkbox"
                checked={option.checked}
                onChange={(e) => option.onChange(e.target.checked)}
                className="peer sr-only"
              />
              <span
                aria-hidden
                className="relative h-4 w-7 rounded-full bg-line-strong transition-colors after:absolute after:left-0.5 after:top-0.5 after:h-3 after:w-3 after:rounded-full after:bg-white after:transition-transform peer-checked:bg-brand peer-checked:after:translate-x-3 peer-focus-visible:ring-2 peer-focus-visible:ring-focus"
              />
              {option.label}
            </label>
          ) : (
            hint && <span className="text-xs text-ink-muted">{hint}</span>
          )}
          <span className="ml-auto hidden items-center gap-1 text-[11px] text-ink-muted sm:flex">
            {length > MAX_LENGTH * 0.9 ? (
              t`${length}/${MAX_LENGTH} ký tự`
            ) : (
              <>
                <kbd className="rounded border border-line bg-surface-sunken px-1.5 font-sans">
                  ⌘
                </kbd>
                <kbd className="rounded border border-line bg-surface-sunken px-1.5 font-sans">
                  Enter
                </kbd>

                <Trans>để gửi</Trans>
              </>
            )}
          </span>
          <button
            type="submit"
            disabled={blocked}
            className="inline-flex shrink-0 items-center gap-1.5 rounded-xl bg-brand px-4 py-2 text-sm font-bold text-on-brand cursor-pointer transition-colors hover:enabled:bg-brand-hover disabled:opacity-50 disabled:cursor-not-allowed focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
          >
            <SendHorizontal className="h-4 w-4" aria-hidden />
            {pending ? t`Đang gửi…` : t`Gửi`}
          </button>
        </div>
        {error != null && (
          <p role="alert" className="m-0 px-4 pb-2.5 text-xs leading-4 font-semibold text-danger">
            <Trans>Chưa gửi được:</Trans> {failureText(error)}{' '}
            <Trans>Nội dung vẫn được giữ, bấm Gửi để thử lại.</Trans>
          </p>
        )}
      </form>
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
      {files.list}
      <label htmlFor="reply" className="sr-only">
        <Trans>Trả lời {recipient}</Trans>
      </label>
      <div className="flex items-end gap-2 pl-4 pr-1.5 py-1.5 rounded-[24px] border border-line-strong bg-surface focus-within:border-focus focus-within:ring-2 focus-within:ring-focus/20">
        {files.picker}
        <textarea
          id="reply"
          ref={textareaRef}
          rows={1}
          maxLength={MAX_LENGTH}
          value={draft}
          readOnly={pending}
          onChange={(e) => setDraft(e.target.value)}
          onKeyDown={(e) => {
            // Enter sends, Shift+Enter breaks the line. Skip while an IME (Telex/VNI) is composing.
            if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) {
              e.preventDefault();
              void submit();
            }
          }}
          placeholder={t`Nhập tin nhắn`}
          className="flex-1 min-w-0 max-h-40 resize-none border-0 bg-transparent py-2 text-sm leading-6 text-ink placeholder:text-ink-muted focus:outline-none"
        />
        <button
          type="submit"
          disabled={blocked}
          aria-label={pending ? t`Đang gửi` : t`Gửi`}
          className="flex shrink-0 items-center justify-center w-10 h-10 rounded-full bg-brand text-on-brand cursor-pointer transition-colors hover:enabled:bg-brand-hover disabled:bg-surface-sunken disabled:text-ink-muted disabled:cursor-not-allowed focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
        >
          <SendHorizontal className="w-[18px] h-[18px]" aria-hidden="true" />
        </button>
      </div>
      <div className="flex items-center justify-between gap-3 px-4">
        <span className="text-[11px] leading-4 text-ink-muted">
          {length > MAX_LENGTH * 0.9
            ? t`${length}/${MAX_LENGTH} ký tự`
            : t`Enter để gửi · Shift + Enter để xuống dòng`}
        </span>
        {secondary && (
          <button
            type="button"
            disabled={blocked}
            onClick={() => void submit(secondary.onSend)}
            className="text-xs leading-4 font-bold text-brand-ink cursor-pointer hover:enabled:underline disabled:text-ink-muted disabled:cursor-not-allowed focus-visible:outline-2 focus-visible:outline-focus rounded"
          >
            {secondary.label}
          </button>
        )}
      </div>
      {error != null && (
        <p role="alert" className="m-0 px-4 text-xs leading-4 font-semibold text-danger">
          <Trans>Chưa gửi được:</Trans> {failureText(error)}{' '}
          <Trans>Nội dung vẫn được giữ, bấm Gửi để thử lại.</Trans>
        </p>
      )}
    </form>
  );
};
