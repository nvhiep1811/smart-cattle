import { useFarmSession } from '@/hooks/useFarmSession';
import { useSupportFiles } from '@/components/domain/useSupportFiles';
import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { Input, Textarea } from '@/components/ui/Input';
import { Link, useNavigate } from 'react-router-dom';
import {
  Bell,
  ChevronLeft,
  ChevronRight,
  CircleHelp,
  CreditCard,
  Lightbulb,
  Send,
  UserRound,
  Wrench,
  type LucideIcon,
} from 'lucide-react';
import type { TicketCategory, TicketPriority } from '@/api/tickets';
import { Button } from '@/components/ui/Button';
import { TicketStatusBadge } from '@/components/domain/TicketBadges';
import { TICKET_IMPACT, ticketCode } from '@/components/domain/ticketLabels';
import {
  useCreateTicket,
  useMyTickets,
  useTicketQuota,
} from '@/hooks/queries/tenant/useSupportTickets';
import { ticketErrorText } from '../errors';

const CATEGORIES: { key: TicketCategory; label: string; hint: string; icon: LucideIcon }[] = [
  {
    key: 'TECHNICAL',
    get label() {
      return t`Kỹ thuật`;
    },
    get hint() {
      return t`Lỗi ứng dụng, đồng bộ, ảnh sàng lọc da AI`;
    },
    icon: Wrench,
  },
  {
    key: 'ACCOUNT',
    get label() {
      return t`Tài khoản`;
    },
    get hint() {
      return t`Đăng nhập, mật khẩu, tài khoản nhân viên`;
    },
    icon: UserRound,
  },
  {
    key: 'BILLING',
    get label() {
      return t`Thanh toán`;
    },
    get hint() {
      return t`Gói dịch vụ, PayOS, hoá đơn`;
    },
    icon: CreditCard,
  },
  {
    key: 'OTHER',
    get label() {
      return t`Khác`;
    },
    get hint() {
      return t`Góp ý hoặc câu hỏi chưa thuộc nhóm nào`;
    },
    icon: CircleHelp,
  },
];
const IMPACTS: TicketPriority[] = ['LOW', 'NORMAL', 'HIGH'];
const TITLE_MAX = 200;
const CONTENT_MAX = 10_000;

/** Create a ticket: points to an open ticket first, then category, impact, title and description. */
export const NewTicketPane: React.FC = () => {
  const { t } = useLingui();
  const navigate = useNavigate();
  const create = useCreateTicket();
  const files = useSupportFiles({ farmId: useFarmSession().currentFarmId ?? '' }, create.isPending);
  const { data: quota } = useTicketQuota();
  const { tickets } = useMyTickets();
  const [category, setCategory] = useState<TicketCategory | null>(null);
  const [priority, setPriority] = useState<TicketPriority>('NORMAL');
  const [title, setTitle] = useState('');
  const [content, setContent] = useState('');
  const [touched, setTouched] = useState(false);

  const openTickets = tickets.filter((t) => t.status !== 'CLOSED').slice(0, 3);
  const full =
    !!quota && (quota.activeCount >= quota.activeLimit || quota.createdToday >= quota.dailyLimit);
  const valid = !!category && title.trim().length > 0 && content.trim().length > 0;

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    setTouched(true);
    if (!valid || !category || full || files.busy || create.isPending) return;
    const attachments = await files.prepare();
    if (!attachments) return;
    const detail = await create.mutateAsync({
      title: title.trim(),
      content: content.trim(),
      category,
      priority,
      ...attachments,
    });
    navigate(`/app/support/${detail.id}`, { replace: true });
  };

  return (
    <form
      onSubmit={(e) => void submit(e).catch(() => undefined)}
      aria-label={t`Tạo yêu cầu`}
      className="flex h-full min-h-0 flex-col overflow-hidden bg-surface"
    >
      <div className="flex shrink-0 flex-col gap-0.5 px-6 pb-3 pt-3.5">
        <Link
          to="/app/support"
          className="mb-1 inline-flex items-center gap-1 text-xs font-semibold text-ink-muted no-underline lg:hidden"
        >
          <ChevronLeft className="h-4 w-4" aria-hidden />

          <Trans>Danh sách yêu cầu</Trans>
        </Link>
        <h2 className="m-0 text-lg font-extrabold tracking-[-0.01em] text-ink">
          <Trans>Tạo yêu cầu mới</Trans>
        </h2>
        <span className="text-xs text-ink-muted">
          <Trans>
            Mô tả càng rõ, hỗ trợ xử lý càng nhanh · thường phản hồi trong 2 giờ làm việc
          </Trans>
        </span>
      </div>

      {openTickets.length > 0 && (
        <div className="flex shrink-0 flex-col gap-2.5 border-t border-line bg-brand-soft/50 px-6 py-3">
          <div className="flex items-start gap-3">
            <Lightbulb className="mt-px h-5 w-5 shrink-0 text-brand-ink" aria-hidden />
            <div className="flex flex-col gap-0.5">
              <span className="text-[15px] font-bold text-ink">
                <Trans>Có phải bạn gặp lại vấn đề cũ?</Trans>
              </span>
              <span className="text-xs text-ink-muted">
                <Trans>
                  Nhắn thêm vào yêu cầu đang mở sẽ được xử lý nhanh hơn tạo yêu cầu mới.
                </Trans>
              </span>
            </div>
          </div>
          <ul className="m-0 ml-8 flex list-none flex-col gap-1.5 p-0">
            {openTickets.map((t) => (
              <li key={t.id}>
                <Link
                  to={`/app/support/${t.id}`}
                  className="flex items-center gap-2.5 rounded-[10px] border border-line bg-surface px-3 py-2 text-ink no-underline hover:bg-surface-sunken"
                >
                  <span className="font-mono text-xs font-bold text-ink-muted">
                    {ticketCode(t.id)}
                  </span>
                  <span className="min-w-0 flex-1 truncate text-[13px] font-semibold">
                    {t.title}
                  </span>
                  <TicketStatusBadge status={t.status} />
                  <ChevronRight className="h-4 w-4 text-ink-muted" aria-hidden />
                </Link>
              </li>
            ))}
          </ul>
        </div>
      )}

      <div className="min-h-0 flex-1 overflow-y-auto border-t border-line px-6 py-5">
        <div className="flex w-full max-w-[720px] flex-col gap-5">
          <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
            <legend className="mb-2 p-0 text-[13px] font-bold text-ink">
              <Trans>Vấn đề liên quan đến</Trans>
            </legend>
            <div className="grid grid-cols-2 gap-2 lg:grid-cols-4">
              {CATEGORIES.map(({ key, label, hint, icon: Icon }) => {
                const on = category === key;
                return (
                  <label
                    key={key}
                    className={`relative flex cursor-pointer flex-col gap-2 rounded-xl p-3 has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-focus ${
                      on
                        ? 'border-[1.5px] border-brand bg-brand-soft/60 shadow-[0_0_0_3px_color-mix(in_srgb,var(--color-brand)_14%,transparent)]'
                        : 'border border-line-strong bg-surface'
                    }`}
                  >
                    <input
                      type="radio"
                      name="category"
                      value={key}
                      checked={on}
                      onChange={() => setCategory(key)}
                      className="sr-only"
                    />
                    <span
                      className={`flex h-8 w-8 items-center justify-center rounded-[9px] ${on ? 'bg-brand text-on-brand' : 'bg-surface-sunken text-ink-muted'}`}
                    >
                      <Icon className="h-4 w-4" aria-hidden />
                    </span>
                    <span className="flex flex-col gap-0.5">
                      <span className="text-sm font-bold text-ink">{label}</span>
                      <span className="text-xs text-ink-muted">{hint}</span>
                    </span>
                  </label>
                );
              })}
            </div>
            {touched && !category && (
              <span className="text-xs font-medium text-danger">
                <Trans>Chọn loại vấn đề.</Trans>
              </span>
            )}
          </fieldset>

          <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
            <legend className="mb-2 p-0 text-[13px] font-bold text-ink">
              <Trans>Vấn đề ảnh hưởng thế nào?</Trans>
            </legend>
            <div className="flex gap-1 rounded-xl bg-surface-sunken p-1">
              {IMPACTS.map((p) => {
                const on = priority === p;
                return (
                  <label
                    key={p}
                    className={`flex min-w-0 flex-1 cursor-pointer flex-col items-center gap-0.5 rounded-[10px] px-2 py-2 text-center has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-focus ${
                      on
                        ? 'border border-brand/55 bg-surface shadow-sm'
                        : 'border border-transparent'
                    }`}
                  >
                    <input
                      type="radio"
                      name="priority"
                      value={p}
                      checked={on}
                      onChange={() => setPriority(p)}
                      className="sr-only"
                    />
                    <span
                      className={`truncate text-[13px] font-bold ${on ? 'text-ink' : 'text-ink-muted'}`}
                    >
                      {TICKET_IMPACT[p].label}
                    </span>
                    <span className="truncate text-[11px] text-ink-muted">
                      {TICKET_IMPACT[p].hint}
                    </span>
                  </label>
                );
              })}
            </div>
          </fieldset>

          <label className="flex flex-col gap-2">
            <span className="flex items-baseline justify-between text-[13px] font-bold text-ink">
              <Trans>Tiêu đề</Trans>
              <span className="text-xs font-medium tabular-nums text-ink-muted">
                {title.length}/{TITLE_MAX}
              </span>
            </span>
            <Input
              value={title}
              maxLength={TITLE_MAX}
              onChange={(e) => setTitle(e.target.value)}
              placeholder={t`Nhập tiêu đề`}
            />
            {touched && !title.trim() && (
              <span className="text-xs font-medium text-danger">
                <Trans>Nhập tiêu đề.</Trans>
              </span>
            )}
          </label>

          <label className="flex flex-col gap-2">
            <span className="flex items-baseline justify-between text-[13px] font-bold text-ink">
              <Trans>Mô tả chi tiết</Trans>
              <span className="text-xs font-medium tabular-nums text-ink-muted">
                {content.length}/{CONTENT_MAX}
              </span>
            </span>
            <Textarea
              rows={5}
              value={content}
              maxLength={CONTENT_MAX}
              onChange={(e) => setContent(e.target.value)}
              placeholder={t`Nhập mô tả`}
              className="resize-none"
            />
            {touched && !content.trim() && (
              <span className="text-xs font-medium text-danger">
                <Trans>Nhập mô tả.</Trans>
              </span>
            )}
          </label>
          <div>
            {files.picker}
            {files.list}
          </div>
        </div>
      </div>

      <div className="flex shrink-0 flex-wrap items-center justify-between gap-3 border-t border-line bg-surface px-6 py-3">
        <span className="inline-flex items-center gap-2 text-xs text-ink-muted">
          <Bell className="h-3.5 w-3.5" aria-hidden />
          {quota ? (
            <span>
              <Trans>Bạn sẽ nhận thông báo khi hỗ trợ phản hồi · còn</Trans>{' '}
              <strong className="tabular-nums text-ink">
                {Math.max(0, quota.dailyLimit - quota.createdToday)}/{quota.dailyLimit}
              </strong>{' '}
              <Trans>lượt tạo hôm nay</Trans>
            </span>
          ) : (
            t`Bạn sẽ nhận thông báo khi hỗ trợ phản hồi`
          )}
        </span>
        <div className="flex items-center gap-2">
          {create.error ? (
            <span role="alert" className="max-w-80 text-xs font-medium text-danger">
              {ticketErrorText(create.error)}
            </span>
          ) : full ? (
            <span className="max-w-80 text-xs font-medium text-danger">
              <Trans>Bạn đã đạt giới hạn tạo yêu cầu.</Trans>
            </span>
          ) : null}
          <Link
            to="/app/support"
            className="rounded-xl border border-line-strong bg-surface px-4 py-2.5 text-xs font-bold text-ink no-underline hover:bg-surface-sunken"
          >
            <Trans>Huỷ</Trans>
          </Link>
          <Button
            type="submit"
            variant="brand"
            size="sm"
            disabled={create.isPending || files.busy || full}
            icon={<Send className="h-3.5 w-3.5" />}
          >
            {create.isPending ? t`Đang gửi…` : t`Gửi yêu cầu`}
          </Button>
        </div>
      </div>
    </form>
  );
};
