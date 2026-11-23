import { useLingui } from '@lingui/react/macro';
import React, { useMemo } from 'react';
import { Inbox } from 'lucide-react';
import type { FieldRequest } from '@/api/tenant/fieldRequests';
import { EmptyState } from '@/components/ui/EmptyState';
import { GroupedListbox } from '@/components/ui/GroupedListbox';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { Avatar } from '@/modules/tenant/staff/components/StaffBits';
import { localOf, whenOf } from '../reviewLabels';
import { requestTitle, statusText, TYPE_LOOK } from '../fieldRequestLabels';
import { FieldRequestPanel } from './FieldRequestPanel';

// The "Yêu cầu" queue of Duyệt kết quả: what workers asked for, the ones waiting for the owner first (a move the
// worker already made on top, then the rest), then what was decided; the picked one on the right.

const GRID = 'md:grid-cols-[minmax(220px,1.6fr)_minmax(150px,1fr)_96px_minmax(120px,1fr)]';

const URGENCY_TONE: Record<FieldRequest['urgency'], string> = {
  NORMAL: 'text-ink-muted',
  HIGH: 'text-[#b45309] dark:text-[#fbbf24]',
  URGENT: 'text-danger',
};

export const FieldRequestList: React.FC<{
  requests: FieldRequest[];
  query: string;
  today: string;
  selectedId: string | undefined;
  onPick: (r: FieldRequest | undefined) => void;
}> = ({ requests, query, today, selectedId, onPick }) => {
  const { t } = useLingui();
  const shown = useMemo(() => {
    const q = query.trim().toLocaleLowerCase('vi');
    return requests.filter(
      (r) =>
        !q ||
        `${requestTitle(r)} ${r.requesterName} ${r.reason}`.toLocaleLowerCase('vi').includes(q),
    );
  }, [requests, query]);
  const waiting = shown.filter((r) => r.status === 'PENDING');
  const groups = [
    {
      key: 'MOVED',
      name: t`Đã chuyển rồi, chờ xác nhận`,
      color: '#dc2626',
      items: waiting.filter((r) => r.alreadyMovedAt),
    },
    {
      key: 'PENDING',
      name: t`Chờ bạn quyết`,
      color: '#b45309',
      items: waiting.filter((r) => !r.alreadyMovedAt),
    },
    {
      key: 'ASSIGNED',
      name: t`Đã giao việc`,
      color: '#0369a1',
      items: shown.filter((r) => r.status === 'ASSIGNED'),
    },
    {
      key: 'DONE',
      name: t`Đã xong`,
      color: '#64748b',
      items: shown.filter((r) => ['COMPLETED', 'REJECTED', 'CANCELLED'].includes(r.status)),
    },
  ];
  const oldest = waiting[waiting.length - 1];
  const count = waiting.length;
  const since = whenOf(localOf(oldest?.createdAt), today);
  const sub = count ? t`${count} yêu cầu chờ bạn · cũ nhất ${since}` : t`Không còn yêu cầu nào chờ`;

  return (
    <>
      <CarePanelHeader
        tile={<span className="text-[17px] tabular-nums">{waiting.length}</span>}
        title={t`Yêu cầu từ hiện trường`}
        sub={sub}
      />
      <GroupedListbox
        groups={groups}
        columns={[t`Yêu cầu`, t`Người gửi`, t`Gửi lúc`, t`Trạng thái`]}
        grid={GRID}
        getKey={(r) => r.id}
        selectedKey={selectedId}
        onPick={onPick}
        empty={
          <EmptyState
            icon={<Inbox className="h-6 w-6" />}
            title={t`Chưa có yêu cầu nào`}
            description={t`Nhân viên xin chuyển bò, cách ly hay vật tư từ app sẽ hiện ở đây.`}
          />
        }
        renderRow={(r) => {
          const look = TYPE_LOOK[r.type];
          const Icon = look.icon;
          return (
            <>
              <span className="flex min-w-0 items-center gap-3">
                <span
                  className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px]"
                  style={{
                    color: look.color,
                    background: `color-mix(in srgb, ${look.color} 13%, var(--color-surface))`,
                  }}
                >
                  <Icon className="h-[18px] w-[18px]" aria-hidden />
                </span>
                <span className="flex min-w-0 flex-col">
                  <span className="truncate text-[15px] font-bold text-ink">{requestTitle(r)}</span>
                  <span className="truncate text-[12.5px] text-ink-muted">{r.reason}</span>
                </span>
              </span>
              <span className="hidden min-w-0 items-center gap-2 md:flex">
                <Avatar name={r.requesterName} size={28} />
                <span className="truncate text-[14px] text-ink">{r.requesterName}</span>
              </span>
              <span className="hidden text-[14px] text-ink tabular-nums md:block">
                {whenOf(localOf(r.createdAt), today)}
              </span>
              <span
                className={`truncate text-[13px] font-semibold ${
                  r.status === 'PENDING' ? URGENCY_TONE[r.urgency] : 'text-ink-muted'
                }`}
              >
                {statusText(r)}
                {r.status === 'PENDING' && r.urgency !== 'NORMAL'
                  ? ` · ${r.urgency === 'URGENT' ? t`khẩn` : t`gấp`}`
                  : ''}
              </span>
            </>
          );
        }}
      />
    </>
  );
};

export const FieldRequestAside: React.FC<{
  request: FieldRequest | undefined;
  today: string;
  position: string;
  onDecided: () => void;
}> = ({ request, today, position, onDecided }) => {
  const { t } = useLingui();
  return request ? (
    <FieldRequestPanel
      key={request.id}
      request={request}
      today={today}
      position={position}
      onDecided={onDecided}
    />
  ) : (
    <div className="flex flex-1 items-center justify-center p-8">
      <EmptyState
        icon={<Inbox className="h-6 w-6" />}
        title={t`Chọn một yêu cầu`}
        description={t`Nội dung và nút quyết định hiện ở đây.`}
      />
    </div>
  );
};
