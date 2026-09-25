import React, { useLayoutEffect, useRef } from 'react';
import type { Conversation, ConversationMessage } from '@/api/admin/support';
import { Avatar } from '@/components/ui/Avatar';
import { Button } from '@/components/ui/Button';
import { formatDayLabel, formatTime } from '@/utils/format';

// Consecutive messages from one sender within this gap share a single name/time header.
const GROUP_GAP_MS = 5 * 60_000;

interface MessageThreadProps {
  conversation: Conversation;
  messages: ConversationMessage[];
  customerName: string;
  currentUserId?: string;
  hasOlder: boolean;
  isLoadingOlder: boolean;
  onLoadOlder: () => void;
  /** Bumped by the parent after the admin sends, to jump to the newest message. */
  stickToBottom: number;
}

export const MessageThread: React.FC<MessageThreadProps> = ({
  conversation,
  messages,
  customerName,
  currentUserId,
  hasOlder,
  isLoadingOlder,
  onLoadOlder,
  stickToBottom,
}) => {
  const scrollRef = useRef<HTMLDivElement>(null);
  const firstId = messages[0]?.id;
  const lastId = messages[messages.length - 1]?.id;
  const snapshot = useRef({ firstId, lastId, height: 0, nearBottom: true });

  // Opening or receiving a message scrolls to the end only if the reader was already there;
  // loading older messages keeps the visible message in place.
  useLayoutEffect(() => {
    const el = scrollRef.current;
    if (!el) return;
    const prev = snapshot.current;
    if (prev.lastId && lastId === prev.lastId && firstId !== prev.firstId) {
      el.scrollTop += el.scrollHeight - prev.height;
    } else if (!prev.lastId || prev.nearBottom) {
      el.scrollTop = el.scrollHeight;
    }
    snapshot.current = { ...prev, firstId, lastId, height: el.scrollHeight };
  }, [firstId, lastId]);

  useLayoutEffect(() => {
    const el = scrollRef.current;
    if (!el || stickToBottom === 0) return;
    snapshot.current.nearBottom = true;
    el.scrollTop = el.scrollHeight;
  }, [stickToBottom]);

  const onScroll = () => {
    const el = scrollRef.current;
    if (el) snapshot.current.nearBottom = el.scrollHeight - el.scrollTop - el.clientHeight < 96;
  };

  return (
    <div
      ref={scrollRef}
      onScroll={onScroll}
      className="flex-1 min-h-0 overflow-y-auto px-4 py-5 sm:px-6"
      role="log"
      aria-label={`Tin nhắn với ${customerName}`}
    >
      {hasOlder && (
        <div className="flex justify-center pb-4">
          <Button variant="secondary" size="sm" onClick={onLoadOlder} disabled={isLoadingOlder}>
            {isLoadingOlder ? 'Đang tải…' : 'Xem tin nhắn cũ hơn'}
          </Button>
        </div>
      )}
      <ol className="m-0 p-0 list-none flex flex-col">
        {messages.map((m, i) => {
          const prev = messages[i - 1];
          const newDay = !prev || formatDayLabel(prev.createdAt) !== formatDayLabel(m.createdAt);
          const fromCustomer = m.senderUserId === conversation.openedBy;
          const grouped =
            !newDay &&
            prev?.senderUserId === m.senderUserId &&
            Date.parse(m.createdAt) - Date.parse(prev.createdAt) < GROUP_GAP_MS;
          const sender = fromCustomer
            ? customerName
            : m.senderUserId === currentUserId
              ? 'Bạn'
              : 'Quản trị viên';
          return (
            <li key={m.id} className="flex flex-col">
              {newDay && (
                <div className="flex justify-center py-3">
                  <span className="px-3 py-1 rounded-full border border-line bg-surface text-[11px] leading-4 font-bold text-ink-muted">
                    {formatDayLabel(m.createdAt)}
                  </span>
                </div>
              )}
              <div
                className={`flex gap-2.5 max-w-[min(560px,88%)] ${fromCustomer ? 'self-start' : 'self-end flex-row-reverse'} ${grouped ? 'mt-1' : 'mt-4'}`}
              >
                {fromCustomer ? (
                  <Avatar name={customerName} size={32} className={grouped ? 'invisible' : ''} />
                ) : null}
                <div className={`flex flex-col gap-1 min-w-0 ${fromCustomer ? '' : 'items-end'}`}>
                  {!grouped && (
                    <span className="text-xs leading-4 text-ink-muted">
                      <strong className="font-bold text-ink">{sender}</strong>{' '}
                      <time dateTime={m.createdAt}>{formatTime(m.createdAt)}</time>
                    </span>
                  )}
                  <p
                    className={`m-0 px-4 py-2.5 text-sm leading-6 whitespace-pre-wrap break-words ${
                      fromCustomer
                        ? 'bg-surface border border-line text-ink rounded-2xl rounded-tl-md'
                        : 'bg-brand-soft text-ink rounded-2xl rounded-tr-md'
                    }`}
                  >
                    {m.content}
                  </p>
                </div>
              </div>
            </li>
          );
        })}
      </ol>
    </div>
  );
};
