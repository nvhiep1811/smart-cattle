import { useLingui } from '@lingui/react/macro';
import { plural } from '@lingui/core/macro';
import { useQuery } from '@tanstack/react-query';
import React, { useState } from 'react';
import { ChevronRight, Fingerprint, KeyRound, MonitorSmartphone } from 'lucide-react';
import { saveMyDisplayName } from '@/api/authApi';
import { listPasskeys } from '@/api/passkeyApi';
import { SESSIONS_KEY, listSessions } from '@/api/sessionApi';
import { ChangePasswordDialog } from '@/components/domain/ChangePasswordDialog';
import { DisplayNameRow } from '@/components/domain/DisplayNameRow';
import { PasskeyDialog } from '@/components/domain/PasskeyDialog';
import { SessionsDialog } from '@/components/domain/SessionsDialog';
import { IosRow, IosSection, actionRowClass } from '@/components/ui/IosPanel';
import { PageHeader } from '@/components/ui/PageHeader';
import { panelClass } from '@/components/ui/classes';
import { usePlatformSession } from '@/hooks/usePlatformSession';
import { PlatformCanvas } from '@/layouts/platform/PlatformCanvas';

/** Same key as the Passkey dialog, so adding or removing a key refreshes the count here. */
const PASSKEYS_KEY = ['account', 'passkeys'] as const;

/** Super Admin account settings: who is signed in, and the account's sign-in security. */
export const SettingsPage: React.FC = () => {
  const { t } = useLingui();
  const { user, reloadUser, completePasswordChange } = usePlatformSession();
  const [changingPassword, setChangingPassword] = useState(false);
  const [passkeysOpen, setPasskeysOpen] = useState(false);
  const passkeys = useQuery({ queryKey: PASSKEYS_KEY, queryFn: listPasskeys });
  const [sessionsOpen, setSessionsOpen] = useState(false);
  const sessions = useQuery({ queryKey: SESSIONS_KEY, queryFn: listSessions });
  const sessionValue = sessions.isLoading
    ? '…'
    : sessions.isError
      ? t`Không tải được`
      : plural(sessions.data?.length ?? 0, { other: '# thiết bị' });

  const count = passkeys.data?.length ?? 0;
  const passkeyValue = passkeys.isLoading
    ? '…'
    : passkeys.isError
      ? t`Không tải được`
      : count === 0
        ? t`Chưa có`
        : plural(count, { other: '# Passkey' });

  return (
    <PlatformCanvas label={t`Cài đặt`}>
      <div className={`${panelClass} flex min-h-0 flex-1 flex-col overflow-y-auto bg-surface p-6`}>
        <PageHeader title={t`Cài đặt`} description={t`Tài khoản quản trị và bảo mật đăng nhập.`} />
        <div className="mx-auto flex w-full max-w-[640px] flex-col gap-6 py-4">
          <IosSection title={t`Tài khoản`}>
            <DisplayNameRow
              name={user?.displayName || user?.username || '—'}
              onSave={async (name) => {
                await saveMyDisplayName(name);
                await reloadUser();
              }}
            />
            <IosRow label={t`Tên đăng nhập`}>{user?.username ?? '—'}</IosRow>
            <IosRow label={t`Email`}>
              <span className="[overflow-wrap:anywhere]">{user?.email || '—'}</span>
            </IosRow>
          </IosSection>
          <IosSection title={t`Bảo mật`}>
            <button type="button" onClick={() => setPasskeysOpen(true)} className={actionRowClass}>
              <span className="flex items-center gap-2.5 text-[14.5px] font-semibold">
                <Fingerprint className="h-[17px] w-[17px]" aria-hidden />
                {t`Passkey`}
              </span>
              <span className="flex items-center gap-1.5 text-[14px] text-ink-muted">
                {passkeyValue}
                <ChevronRight className="h-4 w-4" aria-hidden />
              </span>
            </button>
            <button
              type="button"
              onClick={() => setChangingPassword(true)}
              className={actionRowClass}
            >
              <span className="flex items-center gap-2.5 text-[14.5px] font-semibold">
                <KeyRound className="h-[17px] w-[17px]" aria-hidden />
                {t`Đổi mật khẩu`}
              </span>
              <ChevronRight className="h-4 w-4 text-ink-muted" aria-hidden />
            </button>
            <button type="button" onClick={() => setSessionsOpen(true)} className={actionRowClass}>
              <span className="flex items-center gap-2.5 text-[14.5px] font-semibold">
                <MonitorSmartphone className="h-[17px] w-[17px]" aria-hidden />
                {t`Phiên đăng nhập`}
              </span>
              <span className="flex items-center gap-1.5 text-[14px] text-ink-muted">
                {sessionValue}
                <ChevronRight className="h-4 w-4" aria-hidden />
              </span>
            </button>
          </IosSection>
        </div>
      </div>
      {passkeysOpen && (
        <PasskeyDialog onClose={() => setPasskeysOpen(false)} onChanged={reloadUser} />
      )}
      {sessionsOpen && <SessionsDialog onClose={() => setSessionsOpen(false)} />}
      {changingPassword && (
        <ChangePasswordDialog
          account={user}
          onChanged={completePasswordChange}
          onClose={() => setChangingPassword(false)}
        />
      )}
    </PlatformCanvas>
  );
};

export default SettingsPage;
