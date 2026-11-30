import { t } from '@lingui/core/macro';
import type { PlatformFarmStatus } from '@/api/admin/farms';

// Words and dot colours shared by the account and farm panes. Status reads as a coloured dot plus coloured text,
// never a tinted chip.

type FarmStatusLook = { label: () => string; dot: string; text: string };

/** Also PENDING_ACTIVATION: a farm created after the first one, waiting for its first payment. */
export const FARM_STATUS: Record<PlatformFarmStatus | 'PENDING_ACTIVATION', FarmStatusLook> = {
  ACTIVE: { label: () => t`Đang hoạt động`, dot: 'bg-success', text: 'text-success' },
  PENDING_ACTIVATION: { label: () => t`Chờ kích hoạt`, dot: 'bg-warning', text: 'text-warning' },
  SUSPENDED: { label: () => t`Tạm ngưng`, dot: 'bg-warning', text: 'text-warning' },
  CLOSED: { label: () => t`Đã đóng`, dot: 'bg-ink-muted', text: 'text-ink-muted' },
};

export const accountState = (enabled: boolean) =>
  enabled
    ? { label: t`Đang hoạt động`, dot: 'bg-success', text: 'text-success' }
    : { label: t`Đã khoá`, dot: 'bg-danger', text: 'text-danger' };

export const roleLabel = (role: string) => (role === 'FARM_OWNER' ? t`Chủ trại` : t`Nhân viên`);

/** A membership that is no longer active says so; an active one says nothing. */
export const membershipNote = (status: string) =>
  status === 'ACTIVE' ? '' : status === 'LEFT' ? t`đã nghỉ` : t`đã ngừng`;

export const planText = (name: string | null | undefined, paid: boolean) =>
  name ? (paid ? name : t`${name} · miễn phí`) : t`Chưa có gói`;

/** "Chủ 1 trại · làm ở 2 trại", leaving out the zero side. */
export const farmsSummary = (owned: number, worker: number) => {
  const parts = [owned ? t`Chủ ${owned} trại` : '', worker ? t`Làm ở ${worker} trại` : ''].filter(
    Boolean,
  );
  return parts.length ? parts.join(' · ') : t`Chưa thuộc trại nào`;
};

/** The look of a farm status; a status this build does not know yet shows by its name instead of breaking the page. */
export const farmStatusLook = (status: string): FarmStatusLook =>
  FARM_STATUS[status as keyof typeof FARM_STATUS] ?? {
    label: () => status,
    dot: 'bg-ink-muted',
    text: 'text-ink-muted',
  };
