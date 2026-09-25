import React from 'react';
import type { PlatformFarm } from '@/api/admin/farms';
import type { TicketCategory, TicketDetail, TicketPriority } from '@/api/admin/tickets';
import { FarmStatusBadge } from '@/components/domain/FarmStatusBadge';
import { TicketStatusBadge } from '@/components/domain/TicketBadges';
import { TICKET_CATEGORY, TICKET_PRIORITY } from '@/components/domain/ticketLabels';
import { Button } from '@/components/ui/Button';
import type { useTicketActions } from '@/hooks/queries/admin/useSupportTickets';
import { formatDate, formatDateTime } from '@/utils/format';
import { actionErrorText } from '../errors';

const Section: React.FC<{ title: string; children: React.ReactNode }> = ({ title, children }) => (
  <section className="flex flex-col gap-3 pt-5 first:pt-0 border-t first:border-t-0 border-line">
    <h2 className="m-0 text-sm leading-5 font-bold text-ink">{title}</h2>
    {children}
  </section>
);

const Row: React.FC<{ label: string; children: React.ReactNode }> = ({ label, children }) => (
  <div className="grid grid-cols-[92px_minmax(0,1fr)] gap-2 items-center text-[13px] leading-5">
    <span className="text-ink-muted">{label}</span>
    <div className="min-w-0 text-ink font-medium break-words">{children}</div>
  </div>
);

const inlineSelect =
  'w-full px-2.5 py-1.5 rounded-lg border border-line-strong bg-surface text-[13px] leading-5 font-medium text-ink disabled:opacity-60 focus-visible:outline-2 focus-visible:outline-focus';

interface TicketAttributesProps {
  ticket: TicketDetail;
  farm?: PlatformFarm;
  currentUserId?: string;
  actions: ReturnType<typeof useTicketActions>;
}

export const TicketAttributes: React.FC<TicketAttributesProps> = ({
  ticket,
  farm,
  currentUserId,
  actions,
}) => {
  const { assign, classify } = actions;
  const closed = ticket.status === 'CLOSED';
  const mine = ticket.assignedAdminId != null && ticket.assignedAdminId === currentUserId;
  const reclassify = (next: { category?: TicketCategory; priority?: TicketPriority }) =>
    classify.mutate({
      category: next.category ?? ticket.category,
      priority: next.priority ?? ticket.priority,
      version: ticket.version,
    });
  const error = assign.error ?? classify.error;

  return (
    <div className="flex flex-col gap-5">
      <Section title="Thuộc tính">
        <Row label="Trạng thái">
          <TicketStatusBadge status={ticket.status} />
        </Row>
        <Row label="Ưu tiên">
          <select
            aria-label="Mức ưu tiên"
            value={ticket.priority}
            disabled={closed || classify.isPending}
            onChange={(e) => reclassify({ priority: e.target.value as TicketPriority })}
            className={inlineSelect}
          >
            {(Object.keys(TICKET_PRIORITY) as TicketPriority[]).map((p) => (
              <option key={p} value={p}>
                {TICKET_PRIORITY[p]}
              </option>
            ))}
          </select>
        </Row>
        <Row label="Loại">
          <select
            aria-label="Loại ticket"
            value={ticket.category}
            disabled={closed || classify.isPending}
            onChange={(e) => reclassify({ category: e.target.value as TicketCategory })}
            className={inlineSelect}
          >
            {(Object.keys(TICKET_CATEGORY) as TicketCategory[]).map((c) => (
              <option key={c} value={c}>
                {TICKET_CATEGORY[c]}
              </option>
            ))}
          </select>
        </Row>
        <Row label="Phụ trách">
          <div className="flex flex-wrap items-center gap-2">
            <span className={ticket.assignedAdminId ? '' : 'text-ink-muted italic'}>
              {mine ? 'Bạn' : ticket.assignedAdminId ? 'Quản trị viên khác' : 'Chưa phân công'}
            </span>
            {!mine && !closed && currentUserId && (
              <Button
                variant="secondary"
                size="sm"
                disabled={assign.isPending}
                onClick={() => assign.mutate({ adminId: currentUserId, version: ticket.version })}
              >
                {assign.isPending ? 'Đang nhận…' : 'Nhận phụ trách'}
              </Button>
            )}
          </div>
        </Row>
        <Row label="Tạo lúc">{formatDateTime(ticket.createdAt)}</Row>
        <Row label="Cập nhật">{formatDateTime(ticket.updatedAt)}</Row>
        {error != null && (
          <p role="alert" className="m-0 text-xs leading-4 font-semibold text-danger">
            {actionErrorText(error)}
          </p>
        )}
      </Section>

      <Section title="Trang trại">
        {farm ? (
          <>
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-sm leading-5 font-bold text-ink">{farm.name}</span>
              <FarmStatusBadge status={farm.status} />
            </div>
            <Row label="Địa chỉ">{farm.address ?? 'Chưa cập nhật'}</Row>
            <Row label="Tham gia">{formatDate(farm.createdAt)}</Row>
          </>
        ) : (
          <div className="h-16 rounded-2xl bg-surface-sunken animate-pulse" aria-label="Đang tải" />
        )}
      </Section>

      <Section title="Người gửi">
        <p className="m-0 text-xs leading-4 text-ink-muted">
          Họ tên, số điện thoại và email người gửi chưa khả dụng: API ticket mới trả mã người dùng.
        </p>
      </Section>
    </div>
  );
};
