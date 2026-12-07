import { t } from '@lingui/core/macro';
import type { DirectoryEvent } from '@/api/admin/activity';
import { formatVnd } from '@/utils/format';
import { roleLabel } from './labels';

type Look = { label: () => string; text: string; dot: string };

/** The kind of a log event as a coloured dot and word (never a tinted chip). */
export const EVENT_KIND: Record<DirectoryEvent['kind'], Look> = {
  ACCOUNT_CREATED: { label: () => t`Có tài khoản`, text: 'text-ink-muted', dot: 'bg-line-strong' },
  ACCOUNT_REGISTERED: { label: () => t`Đăng ký`, text: 'text-brand-ink', dot: 'bg-brand' },
  ACCOUNT_PROVISIONED: { label: () => t`Chủ trại tạo`, text: 'text-brand-ink', dot: 'bg-brand' },
  ACCOUNT_LOCKED: { label: () => t`Khoá tài khoản`, text: 'text-danger', dot: 'bg-danger' },
  ACCOUNT_UNLOCKED: { label: () => t`Mở khoá`, text: 'text-success', dot: 'bg-success' },
  FARM_CREATED: { label: () => t`Lập trại`, text: 'text-brand-ink', dot: 'bg-brand' },
  MEMBER_JOINED: { label: () => t`Vào trại`, text: 'text-info', dot: 'bg-info' },
  MEMBER_LEFT: { label: () => t`Rời trại`, text: 'text-warning', dot: 'bg-warning' },
  MEMBER_REJOINED: { label: () => t`Quay lại trại`, text: 'text-info', dot: 'bg-info' },
  ROLE_CHANGED: { label: () => t`Đổi vai trò`, text: 'text-info', dot: 'bg-info' },
  FARM_SUSPENDED: { label: () => t`Tạm ngưng trại`, text: 'text-warning', dot: 'bg-warning' },
  FARM_REACTIVATED: { label: () => t`Mở lại trại`, text: 'text-success', dot: 'bg-success' },
  PLAN_PAID: { label: () => t`Thanh toán gói`, text: 'text-info', dot: 'bg-info' },
};

/** One readable line: who did what to whom. */
export const eventSentence = (e: DirectoryEvent) => {
  const user = e.userName ?? t`Một tài khoản`;
  const farm = e.farmName ?? t`một trại`;
  const actor = e.actorName ?? t`Quản trị`;
  switch (e.kind) {
    case 'ACCOUNT_CREATED':
      return t`${user} có tài khoản`;
    case 'ACCOUNT_REGISTERED':
      return t`${user} đăng ký tài khoản`;
    case 'ACCOUNT_PROVISIONED':
      return t`Chủ trại tạo tài khoản cho ${user}`;
    case 'ACCOUNT_LOCKED':
      return t`${actor} khoá tài khoản ${user}`;
    case 'ACCOUNT_UNLOCKED':
      return t`${actor} mở khoá tài khoản ${user}`;
    case 'FARM_CREATED':
      return t`${user} lập ${farm}`;
    case 'MEMBER_JOINED': {
      const role = roleLabel(e.detail ?? 'FIELD_WORKER').toLowerCase();
      return t`${user} vào ${farm} làm ${role}`;
    }
    case 'MEMBER_LEFT':
      return t`${user} rời ${farm}`;
    case 'MEMBER_REJOINED':
      return t`${user} quay lại ${farm}`;
    case 'ROLE_CHANGED': {
      const role = roleLabel(e.detail ?? 'FIELD_WORKER').toLowerCase();
      return t`${user} thành ${role} ở ${farm}`;
    }
    case 'FARM_SUSPENDED':
      return t`${actor} tạm ngưng ${farm}`;
    case 'FARM_REACTIVATED':
      return t`${actor} mở lại ${farm}`;
    case 'PLAN_PAID': {
      const plan = e.detail ?? t`gói`;
      const amount = e.amount != null ? ` · ${formatVnd(e.amount)}` : '';
      return t`${farm} thanh toán ${plan}` + amount;
    }
  }
};

/** Day header of the log, Vietnam calendar: "Hôm nay", "Hôm qua", else the date. */
export const eventDay = (iso: string, now = new Date()) => {
  const day = (d: Date) =>
    new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' }).format(d);
  const at = day(new Date(iso));
  if (at === day(now)) return t`Hôm nay`;
  if (at === day(new Date(now.getTime() - 86_400_000))) return t`Hôm qua`;
  return new Intl.DateTimeFormat('vi-VN', {
    timeZone: 'Asia/Ho_Chi_Minh',
    weekday: 'long',
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
  }).format(new Date(iso));
};
