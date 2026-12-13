import { TicketAttachments } from './TicketAttachments';
import type { TicketAttachment } from '@/api/tickets';
import { useLingui } from '@lingui/react/macro';
import React, { useLayoutEffect, useRef } from 'react';
import { Avatar } from '@/components/ui/Avatar';
import { Button } from '@/components/ui/Button';
import { formatDayLabel, formatTime } from '@/utils/format';

// Consecutive messages from one sender within this gap stack as one group, chat-app style.
const GROUP_GAP_MS = 5 * 60_000;

/** Shape shared by support-conversation messages and ticket replies. */
export interface ChatMessage {
  id: string;
  senderUserId: string;
  content: string;
  attachments?: TicketAttachment[];
  createdAt: string;
}

const sameGroup = (a: ChatMessage, b: ChatMessage) =>
  a.senderUserId === b.senderUserId &&
  Date.parse(b.createdAt) - Date.parse(a.createdAt) < GROUP_GAP_MS;

/** Rounded bubble whose corners on the sender's side tighten where it joins its neighbours. */
const bubbleShape = (side: 'left' | 'right', joinsPrev: boolean, joinsNext: boolean) => {
  const top = side === 'left' ? 'rounded-tl-md' : 'rounded-tr-md';
  const bottom = side === 'left' ? 'rounded-bl-md' : 'rounded-br-md';
  return `rounded-[20px] ${joinsPrev ? top : ''} ${joinsNext ? bottom : ''}`;
};

interface ChatThreadProps {
  messages: ChatMessage[];
  /** The customer's user id: their messages sit on the left, everyone else's on the right. */
  customerId: string;
  customerName: string;
  currentUserId?: string;
  hasOlder: boolean;
  isLoadingOlder: boolean;
  onLoadOlder: () => void;
  /** Bumped by the parent after the admin sends, to jump to the newest message. */
  stickToBottom: number;
}

// Chat-app style thread (support inbox, ticket replies): own messages right, customer left.
export const ChatThread: React.FC<ChatThreadProps> = ({
  messages,
  customerId,
  customerName,
  currentUserId,
  hasOlder,
  isLoadingOlder,
  onLoadOlder,
  stickToBottom,
}) => {
  const { t } = useLingui();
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
      className="relative flex-1 min-h-0 overflow-y-auto px-4 py-5 sm:px-6"
      role="log"
      aria-label={t`Tin nhắn với ${customerName}`}
    >
      {hasOlder && (
        <div className="flex justify-center pb-4">
          <Button variant="secondary" size="sm" onClick={onLoadOlder} disabled={isLoadingOlder}>
            {isLoadingOlder ? t`Đang tải…` : t`Xem tin nhắn cũ hơn`}
          </Button>
        </div>
      )}
      <ol className="m-0 p-0 list-none flex flex-col">
        {messages.map((m, i) => {
          const prev = messages[i - 1];
          const next = messages[i + 1];
          const newDay = !prev || formatDayLabel(prev.createdAt) !== formatDayLabel(m.createdAt);
          const joinsPrev = !newDay && sameGroup(prev, m);
          const joinsNext =
            !!next &&
            formatDayLabel(next.createdAt) === formatDayLabel(m.createdAt) &&
            sameGroup(m, next);
          const fromCustomer = m.senderUserId === customerId;
          const mine = !fromCustomer && m.senderUserId === currentUserId;
          const sender = fromCustomer ? customerName : mine ? t`Bạn` : t`Quản trị viên khác`;
          return (
            <li key={m.id} className="flex flex-col">
              {newDay && (
                <div className="flex justify-center pt-4 pb-2">
                  <span className="text-[11px] leading-4 font-semibold text-ink-muted">
                    {formatDayLabel(m.createdAt)}
                  </span>
                </div>
              )}
              {/* Your own messages carry no name; another admin's are labelled once per group. */}
              {!joinsPrev && !fromCustomer && !mine && (
                <span className="self-end mt-3 mb-1 mr-3 text-[11px] leading-4 text-ink-muted">
                  {sender}
                </span>
              )}
              <div
                className={`flex items-end gap-2 max-w-[min(520px,80%)] ${
                  fromCustomer ? 'self-start' : 'self-end'
                } ${joinsPrev ? 'mt-0.5' : fromCustomer || mine ? 'mt-3' : ''}`}
              >
                {fromCustomer &&
                  (joinsNext ? (
                    <span className="w-7 shrink-0" aria-hidden="true" />
                  ) : (
                    <Avatar name={customerName} size={28} />
                  ))}
                <div className="min-w-0 space-y-1">
                  {m.content && (
                    <p
                      className={`m-0 px-3.5 py-2 text-sm leading-[22px] whitespace-pre-wrap break-words ${bubbleShape(
                        fromCustomer ? 'left' : 'right',
                        joinsPrev,
                        joinsNext,
                      )} ${
                        fromCustomer
                          ? 'bg-surface-sunken text-ink'
                          : mine
                            ? 'bg-brand text-on-brand'
                            : 'bg-brand-soft text-ink'
                      }`}
                    >
                      <span className="sr-only">{sender}: </span>
                      {m.content}
                    </p>
                  )}
                  <TicketAttachments items={m.attachments} />
                </div>
              </div>
              {!joinsNext && (
                <time
                  dateTime={m.createdAt}
                  className={`mt-1 text-[11px] leading-4 text-ink-muted ${
                    fromCustomer ? 'self-start ml-9' : 'self-end mr-1'
                  }`}
                >
                  {formatTime(m.createdAt)}
                </time>
              )}
            </li>
          );
        })}
      </ol>
    </div>
  );
};
