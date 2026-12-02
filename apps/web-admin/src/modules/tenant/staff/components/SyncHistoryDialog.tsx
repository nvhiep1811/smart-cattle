import { Trans, useLingui } from '@lingui/react/macro';
import React, { useMemo, useState } from 'react';
import {
  ChevronDown,
  ChevronUp,
  Clock,
  Download,
  LogOut,
  RefreshCw,
  Smartphone,
  UploadCloud,
  Wifi,
  type LucideIcon,
} from 'lucide-react';
import type { Worker, WorkerDevice, WorkerSyncEventKind } from '@/api/tenant/workers';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { QueryState } from '@/components/ui/QueryState';
import { closeDialog } from '@/components/ui/dialogActions';
import { useWorkerSyncHistory } from '@/hooks/queries/tenant/useWorkers';
import { formatInboxTime } from '@/utils/format';
import { nameOf } from '../staffLabels';
import {
  formatSyncClockTime,
  groupSyncEventsByDay,
  syncEventPresentation,
} from '../syncHistoryFormat';

const KIND_STYLE: Record<WorkerSyncEventKind, { icon: LucideIcon; bg: string; fg: string }> = {
  INITIAL_SYNC: {
    icon: Download,
    bg: 'bg-[color-mix(in_srgb,var(--color-brand)_14%,var(--color-surface))]',
    fg: 'text-brand-ink',
  },
  APP_OPEN: {
    icon: Smartphone,
    bg: 'bg-[#0891b2]/12 dark:bg-[#22d3ee]/15',
    fg: 'text-[#0e7490] dark:text-[#67e8f9]',
  },
  ONLINE_RECOVERY: {
    icon: Wifi,
    bg: 'bg-[#047857]/12 dark:bg-[#34d399]/15',
    fg: 'text-[#047857] dark:text-[#34d399]',
  },
  OUTBOX_FLUSH: {
    icon: UploadCloud,
    bg: 'bg-[#d97706]/12 dark:bg-[#fbbf24]/15',
    fg: 'text-[#b45309] dark:text-[#fbbf24]',
  },
  MANUAL_REFRESH: {
    icon: RefreshCw,
    bg: 'bg-[#2563eb]/12 dark:bg-[#60a5fa]/15',
    fg: 'text-[#1d4ed8] dark:text-[#93c5fd]',
  },
};

const DeviceRow: React.FC<{ device: WorkerDevice }> = ({ device }) => {
  const { t } = useLingui();
  const active = device.status === 'ACTIVE';
  const version = device.appVersion;
  const lastTime = device.lastSyncAt ? formatInboxTime(device.lastSyncAt) : '';
  return (
    <li className="flex items-center gap-3 rounded-xl border border-line bg-surface-sunken px-3.5 py-2.5">
      <span className="relative flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-surface text-ink">
        <Smartphone className="h-4 w-4" aria-hidden />
        {active && (
          <span className="absolute -right-0.5 -top-0.5 h-2.5 w-2.5 rounded-full border-2 border-surface bg-brand" />
        )}
      </span>
      <span className="flex min-w-0 flex-1 flex-col">
        <span className="truncate text-sm font-bold text-ink">
          {device.platform === 'IOS' ? 'iPhone' : 'Android'} · {t`Phiên bản ${version}`}
        </span>
        <span className="text-xs text-ink-muted">
          {lastTime ? t`Cập nhật lần cuối: ${lastTime}` : t`Chưa cập nhật dữ liệu`}
        </span>
      </span>
      <span
        className={`shrink-0 rounded-full px-2.5 py-0.5 text-xs font-bold ${
          active
            ? 'bg-[color-mix(in_srgb,var(--color-brand)_14%,var(--color-surface))] text-brand-ink'
            : 'bg-surface text-ink-muted'
        }`}
      >
        {active ? t`Đang kết nối` : t`Đã đăng xuất`}
      </span>
    </li>
  );
};

export const SyncHistoryDialog: React.FC<{
  worker: Worker;
  onSignOut?: () => void;
  onClose: () => void;
}> = ({ worker, onSignOut, onClose }) => {
  const { t } = useLingui();
  const history = useWorkerSyncHistory(worker.id, true, 30);
  const [showRevoked, setShowRevoked] = useState(false);
  const name = nameOf(worker);

  const labelForEvent = (kind: WorkerSyncEventKind, itemsSent: number) => {
    const { labelKey, count } = syncEventPresentation(kind, itemsSent);
    switch (labelKey) {
      case 'initial_sync':
        return t`Đăng nhập và tải dữ liệu ban đầu`;
      case 'app_open':
        return t`Mở ứng dụng kiểm tra dữ liệu mới`;
      case 'online_recovery':
        return t`Có mạng trở lại, tự động cập nhật dữ liệu`;
      case 'outbox_flush_count':
        return t`Gửi ${count} bản ghi đã làm khi mất mạng`;
      case 'outbox_flush_generic':
        return t`Gửi dữ liệu đã ghi khi mất mạng`;
      case 'manual_refresh':
        return t`Chủ động làm mới dữ liệu trên máy`;
    }
  };

  const groups = useMemo(
    () => groupSyncEventsByDay(history.data?.events ?? []),
    [history.data?.events],
  );

  const devices = history.data?.devices ?? [];
  const activeDevices = devices.filter((d) => d.status === 'ACTIVE');
  const revokedDevices = devices.filter((d) => d.status !== 'ACTIVE');
  const revokedCount = revokedDevices.length;
  const latestSyncLabel = history.data?.lastSyncAt ? formatInboxTime(history.data.lastSyncAt) : '';

  return (
    <Dialog
      title={t`Lịch sử cập nhật · ${name}`}
      width="560px"
      height="min(620px, calc(100dvh - 40px))"
      bodyFlush
      onClose={onClose}
      footer={
        <>
          {worker.state === 'ACTIVE' && activeDevices.length > 0 && onSignOut && (
            <Button type="button" variant="secondary" size="compact" onClick={onSignOut}>
              <LogOut className="h-4 w-4" aria-hidden />
              <Trans>Đăng xuất điện thoại</Trans>
            </Button>
          )}
          <span className="flex-1" />
          <Button type="button" variant="brand" size="compact" onClick={closeDialog}>
            <Trans>Đóng</Trans>
          </Button>
        </>
      }
    >
      <div className="flex min-h-0 flex-1 flex-col">
        <QueryState
          isLoading={history.isLoading}
          error={history.error}
          onRetry={() => void history.refetch()}
        >
          {/* Pinned device summary: bounded height so many old revoked devices never stretch the modal. */}
          <section
            aria-label={t`Thiết bị đã kết nối`}
            className="flex shrink-0 flex-col gap-2.5 border-b border-line px-7 py-4"
          >
            <div className="flex items-center justify-between gap-2">
              <h3 className="m-0 text-xs font-bold uppercase tracking-[0.07em] text-ink-muted">
                <Trans>Thiết bị đang dùng</Trans>
              </h3>
              {revokedCount > 0 && (
                <button
                  type="button"
                  onClick={() => setShowRevoked((v) => !v)}
                  className="inline-flex cursor-pointer items-center gap-1 rounded-full bg-surface-sunken px-2.5 py-1 text-xs font-semibold text-ink-muted transition-colors hover:text-ink focus-visible:outline-2 focus-visible:outline-focus"
                >
                  {showRevoked
                    ? t`Ẩn thiết bị cũ (${revokedCount})`
                    : t`Thiết bị đã đăng xuất (${revokedCount})`}
                  {showRevoked ? (
                    <ChevronUp className="h-3.5 w-3.5" aria-hidden />
                  ) : (
                    <ChevronDown className="h-3.5 w-3.5" aria-hidden />
                  )}
                </button>
              )}
            </div>

            {activeDevices.length === 0 ? (
              <p className="m-0 rounded-xl bg-surface-sunken px-4 py-2.5 text-sm text-ink-muted">
                {devices.length === 0 ? (
                  <Trans>Nhân viên chưa đăng nhập trên ứng dụng điện thoại.</Trans>
                ) : (
                  <Trans>Hiện không có điện thoại nào đang kết nối.</Trans>
                )}
              </p>
            ) : (
              <ul className="m-0 flex max-h-[126px] list-none flex-col gap-2 overflow-y-auto p-0 pr-0.5">
                {activeDevices.map((d) => (
                  <DeviceRow key={d.id} device={d} />
                ))}
              </ul>
            )}

            {showRevoked && revokedCount > 0 && (
              <ul className="m-0 flex max-h-[126px] list-none flex-col gap-2 overflow-y-auto p-0 pr-0.5">
                {revokedDevices.map((d) => (
                  <DeviceRow key={d.id} device={d} />
                ))}
              </ul>
            )}
          </section>

          {/* Independently scrollable 30-day activity timeline filling the remaining fixed dialog height. */}
          <section
            aria-label={t`Hoạt động trong 30 ngày qua`}
            className="flex min-h-0 flex-1 flex-col gap-3 px-7 py-4"
          >
            <h3 className="m-0 shrink-0 text-xs font-bold uppercase tracking-[0.07em] text-ink-muted">
              <Trans>Hoạt động trong 30 ngày qua</Trans>
            </h3>
            {groups.length === 0 ? (
              <div className="flex items-start gap-3 rounded-xl bg-surface-sunken px-4 py-4 text-sm text-ink-muted">
                <Clock className="mt-0.5 h-4 w-4 shrink-0" aria-hidden />
                <p className="m-0 leading-5">
                  {latestSyncLabel ? (
                    t`Lần cập nhật gần nhất vào ${latestSyncLabel}. Lịch sử chi tiết sẽ được ghi lại từ các lần cập nhật tiếp theo.`
                  ) : (
                    <Trans>Chưa có hoạt động cập nhật nào trong 30 ngày qua.</Trans>
                  )}
                </p>
              </div>
            ) : (
              <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto pr-1">
                {groups.map((group) => {
                  const dayLabel = group.dayLabel;
                  const heading =
                    group.bucket === 'today'
                      ? t`Hôm nay`
                      : group.bucket === 'yesterday'
                        ? t`Hôm qua`
                        : t`Ngày ${dayLabel}`;
                  return (
                    <div key={group.key} className="flex flex-col gap-2">
                      <span className="text-xs font-bold text-ink-muted">{heading}</span>
                      <ul className="m-0 flex list-none flex-col divide-y divide-line rounded-xl border border-line bg-surface p-0">
                        {group.items.map((ev) => {
                          const style = KIND_STYLE[ev.eventKind];
                          const Icon = style.icon;
                          const version = ev.appVersion;
                          return (
                            <li
                              key={ev.id}
                              className="flex items-center gap-3 px-3.5 py-2.5"
                            >
                              <span
                                className={`flex h-8 w-8 shrink-0 items-center justify-center rounded-lg ${style.bg} ${style.fg}`}
                              >
                                <Icon className="h-4 w-4" aria-hidden />
                              </span>
                              <span className="flex min-w-0 flex-1 flex-col">
                                <span className="text-sm font-semibold text-ink">
                                  {labelForEvent(ev.eventKind, ev.itemsSent)}
                                </span>
                                <span className="text-xs text-ink-muted">
                                  {ev.platform === 'IOS' ? 'iPhone' : 'Android'} ·{' '}
                                  {t`Phiên bản ${version}`}
                                </span>
                              </span>
                              <span className="shrink-0 font-mono text-xs font-semibold text-ink-muted tabular-nums">
                                {formatSyncClockTime(ev.occurredAt)}
                              </span>
                            </li>
                          );
                        })}
                      </ul>
                    </div>
                  );
                })}
              </div>
            )}
          </section>
        </QueryState>
      </div>
    </Dialog>
  );
};
