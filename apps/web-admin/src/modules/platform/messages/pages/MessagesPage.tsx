import React, { useEffect, useState } from 'react';
import { Link, useLocation, useParams, useSearchParams } from 'react-router-dom';
import { ArrowLeft, Info, MessageSquare, X } from 'lucide-react';
import { Avatar } from '@/components/ui/Avatar';
import { EmptyState } from '@/components/ui/EmptyState';
import { QueryState } from '@/components/ui/QueryState';
import { useFarm, useFarmOptions, useFarmsById } from '@/hooks/queries/admin/useFarms';
import {
  useConversation,
  useConversationMessages,
  useConversations,
} from '@/hooks/queries/admin/useSupportConversations';
import { usePlatformSession } from '@/hooks/usePlatformSession';
import { ConversationInfo } from '../components/ConversationInfo';
import { ConversationList } from '../components/ConversationList';
import { MessageComposer } from '../components/MessageComposer';
import { MessageThread } from '../components/MessageThread';

// Design: "Tin nhắn · Góp ý, khiếu nại, hỏi đáp" — https://claude.ai/artifact/B7xvqgUidP2a3RNhjZHMXW
// Three panes on wide screens (inbox · thread · info); one pane at a time on phones.

const iconButton =
  'flex p-2 rounded-xl border border-line text-ink-muted hover:text-ink hover:bg-surface-sunken cursor-pointer focus-visible:outline-2 focus-visible:outline-focus';

const ConversationPane: React.FC<{ id: string }> = ({ id }) => {
  const { user } = usePlatformSession();
  const { search } = useLocation();
  const conversation = useConversation(id);
  const farm = useFarm(conversation.data?.farmId);
  const thread = useConversationMessages(conversation.data);
  const [infoOpen, setInfoOpen] = useState(false);
  const [sentCount, setSentCount] = useState(0);
  const farmName = farm.data?.name ?? 'Trang trại';

  useEffect(() => {
    if (!infoOpen) return;
    const close = (e: KeyboardEvent) => e.key === 'Escape' && setInfoOpen(false);
    window.addEventListener('keydown', close);
    return () => window.removeEventListener('keydown', close);
  }, [infoOpen]);

  return (
    <div className="flex flex-1 min-w-0 min-h-0">
      <section className="flex flex-1 min-w-0 flex-col bg-surface">
        <header className="flex items-center gap-3 px-4 py-3.5 sm:px-6 border-b border-line bg-surface">
          <Link
            to={`/messages${search}`}
            className={`${iconButton} md:hidden`}
            aria-label="Về hộp thư"
          >
            <ArrowLeft className="w-4 h-4" />
          </Link>
          <Avatar name={farmName} size={40} />
          <div className="flex flex-col min-w-0 flex-1">
            <h2 className="m-0 text-base leading-6 font-bold text-ink truncate">{farmName}</h2>
            <span className="text-xs leading-4 text-ink-muted truncate">
              {farm.data?.address ?? 'Hội thoại hỗ trợ'}
            </span>
          </div>
          <button
            type="button"
            onClick={() => setInfoOpen(true)}
            className={`${iconButton} xl:hidden`}
            aria-label="Thông tin hội thoại"
          >
            <Info className="w-4 h-4" />
          </button>
        </header>

        <QueryState
          isLoading={conversation.isLoading || thread.isLoading}
          error={conversation.error ?? thread.error}
          onRetry={() => {
            void conversation.refetch();
            void thread.refetch();
          }}
        >
          {conversation.data && (
            <MessageThread
              conversation={conversation.data}
              messages={thread.messages}
              customerName={farmName}
              currentUserId={user?.id}
              hasOlder={thread.hasPreviousPage}
              isLoadingOlder={thread.isFetchingPreviousPage}
              onLoadOlder={() => void thread.fetchPreviousPage()}
              stickToBottom={sentCount}
            />
          )}
        </QueryState>

        <div className="px-4 pt-3 pb-4 sm:px-6 border-t border-line bg-surface">
          <MessageComposer
            conversationId={id}
            recipient={farmName}
            onSent={() => setSentCount((n) => n + 1)}
          />
        </div>
      </section>

      {conversation.data && (
        <aside className="relative hidden xl:block w-[320px] shrink-0 overflow-y-auto border-l border-line bg-surface px-5 py-6">
          <ConversationInfo conversation={conversation.data} farm={farm.data} />
        </aside>
      )}

      {infoOpen && conversation.data && (
        <div
          className="fixed inset-0 z-40 flex justify-end xl:hidden"
          role="dialog"
          aria-modal="true"
          aria-label="Thông tin hội thoại"
        >
          <button
            type="button"
            className="absolute inset-0 bg-ink/30 cursor-default"
            aria-label="Đóng"
            onClick={() => setInfoOpen(false)}
          />
          <div className="relative w-[340px] max-w-[90%] h-full overflow-y-auto bg-surface px-5 py-5 shadow-xl">
            <div className="flex items-center justify-between pb-4">
              <span className="text-base leading-6 font-bold text-ink">Thông tin hội thoại</span>
              <button
                type="button"
                onClick={() => setInfoOpen(false)}
                className={iconButton}
                aria-label="Đóng"
              >
                <X className="w-4 h-4" />
              </button>
            </div>
            <ConversationInfo conversation={conversation.data} farm={farm.data} />
          </div>
        </div>
      )}
    </div>
  );
};

export const MessagesPage: React.FC = () => {
  const { conversationId } = useParams();
  const { search } = useLocation();
  const [searchParams, setSearchParams] = useSearchParams();
  const farmFilter = searchParams.get('farm') ?? undefined;
  const farmOptions = useFarmOptions();
  const inbox = useConversations(farmFilter);
  const farms = useFarmsById(inbox.conversations.map((c) => c.farmId));

  return (
    <div className="h-full flex min-h-0">
      <aside
        className={`${conversationId ? 'hidden md:flex' : 'flex'} w-full md:w-[320px] xl:w-[340px] shrink-0 flex-col border-r border-line bg-surface`}
      >
        <ConversationList
          farmOptions={farmOptions.data ?? []}
          farmFilter={farmFilter}
          onFarmFilterChange={(farmId) =>
            setSearchParams(farmId ? { farm: farmId } : {}, { replace: true })
          }
          linkSearch={search}
          conversations={inbox.conversations}
          total={inbox.total}
          farms={farms}
          selectedId={conversationId}
          isLoading={inbox.isLoading}
          error={inbox.error}
          onRetry={() => void inbox.refetch()}
          hasNextPage={inbox.hasNextPage}
          isFetchingNextPage={inbox.isFetchingNextPage}
          onLoadMore={() => void inbox.fetchNextPage()}
        />
      </aside>

      {conversationId ? (
        <ConversationPane key={conversationId} id={conversationId} />
      ) : (
        <div className="hidden md:flex flex-1 items-center justify-center p-8 bg-ground">
          <EmptyState
            icon={<MessageSquare className="w-6 h-6" aria-hidden="true" />}
            title="Chọn một hội thoại"
            description="Câu hỏi, góp ý và khiếu nại từ chủ trại, nhân viên sẽ mở ở đây."
          />
        </div>
      )}
    </div>
  );
};

export default MessagesPage;
