import { useReadNoticeSubject } from '@/hooks/queries/admin/usePlatformNotices';
import { subjectToRead } from '@/layouts/platform/noticeLinks';
import { useLingui } from '@lingui/react/macro';
import React, { useState } from 'react';
import { Link, useLocation, useParams, useSearchParams } from 'react-router-dom';
import { ArrowLeft, Info, MessageSquare } from 'lucide-react';
import { ChatComposer } from '@/components/domain/ChatComposer';
import { ChatThread } from '@/components/domain/ChatThread';
import { Avatar } from '@/components/ui/Avatar';
import { EmptyState } from '@/components/ui/EmptyState';
import { QueryState } from '@/components/ui/QueryState';
import { SideSheet } from '@/components/ui/SideSheet';
import { panelClass } from '@/components/ui/classes';
import { PlatformCanvas } from '@/layouts/platform/PlatformCanvas';
import { useFarm, useFarmOptions, useFarmsById } from '@/hooks/queries/admin/useFarms';
import {
  useConversation,
  useConversationMessages,
  useConversations,
  useSendConversationMessage,
} from '@/hooks/queries/admin/useSupportConversations';
import { usePlatformSession } from '@/hooks/usePlatformSession';
import { ConversationInfo } from '../components/ConversationInfo';
import { ConversationList } from '../components/ConversationList';

// Design: "Tin nhắn · Góp ý, khiếu nại, hỏi đáp" — https://claude.ai/artifact/B7xvqgUidP2a3RNhjZHMXW
// Three panes on wide screens (inbox · thread · info); one pane at a time on phones.

const iconButton =
  'flex p-2 rounded-xl border border-line text-ink-muted hover:text-ink hover:bg-surface-sunken cursor-pointer focus-visible:outline-2 focus-visible:outline-focus';

const ConversationPane: React.FC<{ id: string }> = ({ id }) => {
  const { t } = useLingui();
  const { user } = usePlatformSession();
  const { search, pathname } = useLocation();
  const conversation = useConversation(id);
  const farm = useFarm(conversation.data?.farmId);
  const thread = useConversationMessages(conversation.data);
  useReadNoticeSubject(conversation.isSuccess && thread.isSuccess ? subjectToRead(pathname) : null);
  const send = useSendConversationMessage(id);
  const [infoOpen, setInfoOpen] = useState(false);
  const [sentCount, setSentCount] = useState(0);
  const farmName = farm.data?.name ?? t`Trang trại`;

  return (
    <div className="flex flex-1 min-w-0 min-h-0">
      <section className="flex flex-1 min-w-0 flex-col bg-surface">
        <header className="flex items-center gap-3 px-4 py-3.5 sm:px-6 border-b border-line bg-surface">
          <Link
            to={`/messages${search}`}
            className={`${iconButton} lg:hidden`}
            aria-label={t`Về hộp thư`}
          >
            <ArrowLeft className="w-4 h-4" />
          </Link>
          <Avatar name={farmName} size={40} />
          <div className="flex flex-col min-w-0 flex-1">
            <h2 className="m-0 text-base leading-6 font-bold text-ink truncate">{farmName}</h2>
            <span className="text-xs leading-4 text-ink-muted truncate">
              {farm.data?.address ?? t`Hội thoại hỗ trợ`}
            </span>
          </div>
          <button
            type="button"
            onClick={() => setInfoOpen(true)}
            className={`${iconButton} min-[1400px]:hidden`}
            aria-label={t`Thông tin hội thoại`}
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
            <ChatThread
              customerId={conversation.data.openedBy}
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
          <ChatComposer
            scope={{ admin: true, conversationId: id }}
            recipient={farmName}
            onSend={async (content) => {
              await send.mutateAsync(content);
              setSentCount((n) => n + 1);
            }}
          />
        </div>
      </section>

      {conversation.data && (
        <aside className="relative hidden min-[1400px]:block w-[320px] shrink-0 overflow-y-auto border-l border-line bg-surface px-5 py-6">
          <ConversationInfo conversation={conversation.data} farm={farm.data} />
        </aside>
      )}

      {conversation.data && (
        <SideSheet
          open={infoOpen}
          onClose={() => setInfoOpen(false)}
          title={t`Thông tin hội thoại`}
          className="min-[1400px]:hidden"
        >
          <ConversationInfo conversation={conversation.data} farm={farm.data} />
        </SideSheet>
      )}
    </div>
  );
};

export const MessagesPage: React.FC = () => {
  const { t } = useLingui();
  const { conversationId } = useParams();
  const { search } = useLocation();
  const [searchParams, setSearchParams] = useSearchParams();
  const farmFilter = searchParams.get('farm') ?? undefined;
  const farmOptions = useFarmOptions();
  const inbox = useConversations(farmFilter);
  const farms = useFarmsById(inbox.conversations.map((c) => c.farmId));

  return (
    <PlatformCanvas label={t`Tin nhắn`} className="flex-row!">
      <aside
        className={`${conversationId ? 'hidden lg:flex' : 'flex'} ${panelClass} w-full shrink-0 flex-col bg-surface lg:w-[320px] xl:w-[340px]`}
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
        <div className={`${panelClass} flex min-h-0 min-w-0 flex-1 bg-surface`}>
          <ConversationPane key={conversationId} id={conversationId} />
        </div>
      ) : (
        <div
          className={`${panelClass} hidden flex-1 items-center justify-center bg-surface p-8 lg:flex`}
        >
          <EmptyState
            icon={<MessageSquare className="w-6 h-6" aria-hidden="true" />}
            title={t`Chọn một hội thoại`}
            description={t`Câu hỏi, góp ý và khiếu nại từ chủ trại, nhân viên sẽ mở ở đây.`}
          />
        </div>
      )}
    </PlatformCanvas>
  );
};

export default MessagesPage;
