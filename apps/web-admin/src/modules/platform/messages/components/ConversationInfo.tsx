import React from 'react';
import { CalendarDays, MapPin, Plus, Ticket, UserRound } from 'lucide-react';
import type { PlatformFarm } from '@/api/admin/farms';
import type { Conversation } from '@/api/admin/support';
import { FarmStatusBadge } from '@/components/domain/FarmStatusBadge';
import { Button } from '@/components/ui/Button';
import { formatDate, formatDateTime, formatInboxTime } from '@/utils/format';

const Section: React.FC<{ title: string; children: React.ReactNode }> = ({ title, children }) => (
  <section className="flex flex-col gap-3 pt-5 border-t border-line">
    <h2 className="m-0 text-sm leading-5 font-bold text-ink">{title}</h2>
    {children}
  </section>
);

const Row: React.FC<{ icon: React.ReactNode; label: string; children: React.ReactNode }> = ({
  icon,
  label,
  children,
}) => (
  <div className="grid grid-cols-[16px_88px_minmax(0,1fr)] gap-2 items-start text-[13px] leading-5">
    <span className="mt-0.5 text-ink-muted" aria-hidden="true">
      {icon}
    </span>
    <span className="text-ink-muted">{label}</span>
    <span className="text-ink font-medium break-words">{children}</span>
  </div>
);

interface ConversationInfoProps {
  conversation: Conversation;
  farm?: PlatformFarm;
}

export const ConversationInfo: React.FC<ConversationInfoProps> = ({ conversation, farm }) => {
  const icon = 'w-4 h-4';
  const stats = [
    { value: String(conversation.messageCount), label: 'Tin nhắn' },
    { value: formatDate(conversation.createdAt).slice(0, 5), label: 'Ngày mở' },
    { value: formatInboxTime(conversation.updatedAt), label: 'Cập nhật' },
  ];

  return (
    <div className="flex flex-col gap-5">
      <dl className="m-0 grid grid-cols-3 gap-2">
        {stats.map((s) => (
          <div
            key={s.label}
            className="flex flex-col-reverse gap-0.5 px-3 py-2.5 rounded-2xl bg-surface-sunken"
          >
            <dt className="text-[11px] leading-4 text-ink-muted">{s.label}</dt>
            <dd className="m-0 text-base leading-6 font-bold text-ink tabular-nums truncate">
              {s.value}
            </dd>
          </div>
        ))}
      </dl>

      <Section title="Trang trại">
        {farm ? (
          <div className="flex flex-col gap-2.5">
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-sm leading-5 font-bold text-ink">{farm.name}</span>
              <FarmStatusBadge status={farm.status} />
            </div>
            <Row icon={<MapPin className={icon} />} label="Địa chỉ">
              {farm.address ?? 'Chưa cập nhật'}
            </Row>
            <Row icon={<CalendarDays className={icon} />} label="Tham gia">
              {formatDate(farm.createdAt)}
            </Row>
          </div>
        ) : (
          <div className="h-16 rounded-2xl bg-surface-sunken animate-pulse" aria-label="Đang tải" />
        )}
      </Section>

      <Section title="Người gửi">
        <Row icon={<UserRound className={icon} />} label="Mở hội thoại">
          {formatDateTime(conversation.createdAt)}
        </Row>
        <p className="m-0 text-xs leading-4 text-ink-muted">
          Họ tên, số điện thoại và email người gửi chưa khả dụng: API hội thoại mới trả mã người
          dùng.
        </p>
      </Section>

      <Section title="Ticket liên quan">
        <p className="m-0 flex items-center gap-2 text-xs leading-4 text-ink-muted">
          <Ticket className="w-4 h-4 shrink-0" aria-hidden="true" />
          Chưa có ticket nào gắn với hội thoại này.
        </p>
        <Button
          variant="secondary"
          size="sm"
          className="self-start"
          disabled
          title="Chờ backend hỗ trợ chuyển hội thoại thành ticket"
          icon={<Plus className="w-4 h-4" aria-hidden="true" />}
        >
          Tạo ticket
        </Button>
      </Section>
    </div>
  );
};
