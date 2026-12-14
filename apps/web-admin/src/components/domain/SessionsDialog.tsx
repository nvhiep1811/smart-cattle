import { Trans, useLingui } from '@lingui/react/macro';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { HelpCircle, LogOut, Monitor, Smartphone, TabletSmartphone } from 'lucide-react';
import {
  SESSIONS_KEY,
  listSessions,
  revokeOtherSessions,
  revokeSession,
  type AccountSession,
} from '@/api/sessionApi';
import { Button } from '@/components/ui/Button';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { Dialog } from '@/components/ui/Dialog';
import { IconButton } from '@/components/ui/IconButton';
import { describeUserAgent, type DeviceKind } from '@/utils/userAgent';

const KIND_ICON: Record<DeviceKind, typeof Monitor> = {
  desktop: Monitor,
  phone: Smartphone,
  app: TabletSmartphone,
  unknown: HelpCircle,
};

/**
 * The signed-in account's devices (owner portal and Super Admin console): each one's browser, coarse network and
 * last activity. Signing a device out ends its access at once; this device stays signed in.
 */
export const SessionsDialog = ({ onClose }: { onClose: () => void }) => {
  const { t, i18n } = useLingui();
  const client = useQueryClient();
  const sessions = useQuery({ queryKey: SESSIONS_KEY, queryFn: listSessions });
  const [ending, setEnding] = useState<AccountSession | null>(null);
  const [endingOthers, setEndingOthers] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const refresh = () => client.invalidateQueries({ queryKey: SESSIONS_KEY });
  const failed = () => setError(t`Không đăng xuất được. Thử lại sau.`);
  const endOne = useMutation({ mutationFn: revokeSession, onSuccess: refresh, onError: failed });
  const endOthers = useMutation({
    mutationFn: revokeOtherSessions,
    onSuccess: refresh,
    onError: failed,
  });

  const list = sessions.data ?? [];
  const others = list.filter((s) => !s.current).length;
  const when = (iso: string) => i18n.date(iso, { dateStyle: 'medium', timeStyle: 'short' });
  const nameOf = (s: AccountSession) => {
    const device = describeUserAgent(s.userAgent);
    return device.kind === 'app' ? t`Ứng dụng hiện trường` : (device.name ?? t`Thiết bị khác`);
  };
  const endingName = ending ? nameOf(ending) : '';

  return (
    <>
      <Dialog
        title={t`Phiên đăng nhập`}
        description={t`Các thiết bị đang đăng nhập tài khoản này.`}
        onClose={onClose}
        width="520px"
        footer={
          <>
            {error && (
              <p role="alert" className="m-0 text-sm font-semibold text-danger">
                {error}
              </p>
            )}
            <span className="flex-1" />
            <Button
              type="button"
              variant="secondary"
              size="compact"
              disabled={others === 0 || endOthers.isPending}
              onClick={() => setEndingOthers(true)}
              icon={<LogOut className="h-[18px] w-[18px]" aria-hidden />}
            >
              {endOthers.isPending ? t`Đang đăng xuất…` : t`Đăng xuất thiết bị khác`}
            </Button>
          </>
        }
      >
        {sessions.isLoading ? (
          <p className="m-0 text-sm text-ink-muted">
            <Trans>Đang tải…</Trans>
          </p>
        ) : sessions.isError ? (
          <p role="alert" className="m-0 text-sm text-danger">
            <Trans>Không tải được danh sách thiết bị.</Trans>
          </p>
        ) : (
          <ul className="m-0 flex list-none flex-col p-0">
            {list.map((s) => {
              const Icon = KIND_ICON[describeUserAgent(s.userAgent).kind];
              const name = nameOf(s);
              return (
                <li
                  key={s.id}
                  className="flex items-center gap-3 border-b border-line py-2.5 last:border-b-0"
                >
                  <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-[#00875a]/10 text-[#00875a]">
                    <Icon className="h-[18px] w-[18px]" aria-hidden />
                  </span>
                  <span className="flex min-w-0 flex-1 flex-col">
                    <span className="flex items-center gap-2 truncate text-[14px] font-semibold">
                      {name}
                      {s.current && (
                        <span className="flex items-center gap-1 text-[12.5px] font-semibold text-[#00875a]">
                          <span aria-hidden className="h-1.5 w-1.5 rounded-full bg-[#00875a]" />
                          <Trans>Thiết bị này</Trans>
                        </span>
                      )}
                    </span>
                    <span className="truncate text-[12.5px] text-ink-muted">
                      {[s.ipPrefix, when(s.lastUsedAt)].filter(Boolean).join(' · ')}
                    </span>
                  </span>
                  {!s.current && (
                    <IconButton
                      label={t`Đăng xuất ${name}`}
                      disabled={endOne.isPending}
                      onClick={() => {
                        setError(null);
                        setEnding(s);
                      }}
                    >
                      <LogOut className="h-4 w-4" aria-hidden />
                    </IconButton>
                  )}
                </li>
              );
            })}
          </ul>
        )}
      </Dialog>
      {ending && (
        <ConfirmDialog
          title={t`Đăng xuất thiết bị`}
          body={t`"${endingName}" sẽ phải đăng nhập lại.`}
          confirm={t`Đăng xuất`}
          icon={LogOut}
          danger
          onConfirm={() => endOne.mutate(ending.id)}
          onClose={() => setEnding(null)}
        />
      )}
      {endingOthers && (
        <ConfirmDialog
          title={t`Đăng xuất thiết bị khác`}
          body={t`Mọi thiết bị khác sẽ phải đăng nhập lại. Thiết bị này vẫn giữ đăng nhập.`}
          confirm={t`Đăng xuất`}
          icon={LogOut}
          danger
          onConfirm={() => {
            setError(null);
            endOthers.mutate();
          }}
          onClose={() => setEndingOthers(false)}
        />
      )}
    </>
  );
};
