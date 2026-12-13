import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { useLocation, useParams } from 'react-router-dom';
import { LifeBuoy } from 'lucide-react';
import { EmptyState } from '@/components/ui/EmptyState';
import { useFarmSession } from '@/hooks/useFarmSession';
import { NewTicketPane } from '../components/NewTicketPane';
import { TicketDetailPane } from '../components/TicketDetailPane';
import { TicketListPane } from '../components/TicketListPane';

/** Farm portal support: ticket list on the left, the open ticket (or the create form) on the right. */
const SupportPage: React.FC = () => {
  const { t } = useLingui();
  const { ticketId } = useParams();
  const { pathname } = useLocation();
  const { currentFarmId, isLoading } = useFarmSession();
  const creating = pathname.endsWith('/support/new');
  const paneOpen = creating || !!ticketId;

  if (!isLoading && !currentFarmId) {
    return (
      <div className="flex h-full items-center justify-center bg-surface p-8">
        <EmptyState
          icon={<LifeBuoy className="h-6 w-6" />}
          title={t`Tài khoản chưa thuộc trang trại nào`}
          description={t`Hỗ trợ theo từng trang trại. Nhờ chủ trại mời bạn vào trang trại, hoặc đăng ký trang trại mới.`}
        />
      </div>
    );
  }

  return (
    <div className="grid h-full min-h-0 grid-cols-1 lg:grid-cols-[clamp(300px,30vw,400px)_minmax(0,1fr)]">
      <div className={`${paneOpen ? 'hidden lg:block' : 'block'} min-h-0`}>
        <TicketListPane selectedId={ticketId} />
      </div>
      <div className={`${paneOpen ? 'block' : 'hidden lg:block'} min-h-0`}>
        {creating ? (
          <NewTicketPane key={currentFarmId} />
        ) : ticketId ? (
          <TicketDetailPane key={ticketId} ticketId={ticketId} />
        ) : (
          <div className="flex h-full items-center justify-center bg-surface p-8">
            <EmptyState
              icon={<LifeBuoy className="h-6 w-6" />}
              title={t`Chọn một yêu cầu để xem`}
              description={t`Theo dõi tiến trình, trao đổi với bộ phận hỗ trợ và xác nhận khi vấn đề đã được giải quyết.`}
            />
          </div>
        )}
      </div>
    </div>
  );
};

export default SupportPage;
