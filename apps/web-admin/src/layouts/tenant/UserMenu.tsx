import { msg } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { useEffect, useRef, useState } from 'react';
import { Fingerprint, KeyRound, LogOut } from 'lucide-react';
import { useNavigate } from 'react-router-dom';
import { useAuth } from '@/hooks/useAuth';
import { useFarmSession } from '@/hooks/useFarmSession';
import { ChangePasswordDialog } from './ChangePasswordDialog';
import { PasskeyDialog } from './PasskeyDialog';

const ROLE_LABEL = { FARM_OWNER: msg`Chủ trại`, FIELD_WORKER: msg`Nhân viên` } as const;

const initialsOf = (name: string) =>
  name
    .split(/\s+/)
    .filter(Boolean)
    .slice(-2)
    .map((w) => w[0])
    .join('')
    .toUpperCase();

/** The signed-in person at the right end of the top bar: their initials, opening who they are and Đăng xuất. */
export const UserMenu = () => {
  const { user, logout } = useAuth();
  const { role } = useFarmSession();
  const navigate = useNavigate();
  const { t } = useLingui();
  const [open, setOpen] = useState(false);
  const [passkeys, setPasskeys] = useState(false);
  const [changingPassword, setChangingPassword] = useState(false);
  const root = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    const onPointer = (e: PointerEvent) => {
      if (!root.current?.contains(e.target as Node)) setOpen(false);
    };
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && setOpen(false);
    document.addEventListener('pointerdown', onPointer);
    document.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('pointerdown', onPointer);
      document.removeEventListener('keydown', onKey);
    };
  }, [open]);

  if (!user) return null;
  const initials = initialsOf(user.fullName);
  const roleText = role ? t(ROLE_LABEL[role]) : '';
  const name = user.fullName;

  return (
    <div ref={root} className="relative">
      <button
        type="button"
        aria-haspopup="menu"
        aria-expanded={open}
        aria-label={t`Tài khoản của ${name}`}
        title={user.fullName}
        onClick={() => setOpen((v) => !v)}
        className="flex h-9 w-9 shrink-0 cursor-pointer items-center justify-center rounded-full border-0 bg-[#00875a] text-xs font-bold text-white shadow-[inset_0_0_0_1px_rgba(255,255,255,.22)] hover:brightness-110 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
      >
        {initials}
      </button>
      {open && (
        <div
          role="menu"
          aria-label={t`Tài khoản`}
          className="absolute right-0 top-[calc(100%+8px)] z-50 flex w-[264px] flex-col overflow-hidden rounded-xl border border-line bg-surface text-ink shadow-[0_18px_40px_-12px_rgba(0,0,0,0.38)]"
        >
          <div className="flex items-center gap-3 px-4 py-3.5">
            <span
              aria-hidden
              className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full bg-[#00875a] text-[13px] font-bold text-white"
            >
              {initials}
            </span>
            <span className="flex min-w-0 flex-col gap-0.5">
              <span className="truncate text-[14px] font-bold">{user.fullName}</span>
              <span className="truncate text-[12.5px] text-ink-muted">
                {[roleText, user.email].filter(Boolean).join(' · ')}
              </span>
            </span>
          </div>
          <button
            type="button"
            role="menuitem"
            onClick={() => {
              setOpen(false);
              setPasskeys(true);
            }}
            className="flex cursor-pointer items-center gap-2.5 border-0 border-t border-line bg-transparent px-4 py-3 text-left text-[14px] font-semibold text-ink hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus"
          >
            <Fingerprint className="h-4 w-4" aria-hidden />
            {t`Passkey`}
          </button>
          <button
            type="button"
            role="menuitem"
            onClick={() => {
              setOpen(false);
              setChangingPassword(true);
            }}
            className="flex cursor-pointer items-center gap-2.5 border-0 border-t border-line bg-transparent px-4 py-3 text-left text-[14px] font-semibold text-ink hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus"
          >
            <KeyRound className="h-4 w-4" aria-hidden />
            {t`Đổi mật khẩu`}
          </button>
          <button
            type="button"
            role="menuitem"
            onClick={async () => {
              setOpen(false);
              await logout();
              navigate('/login', { replace: true });
            }}
            className="flex cursor-pointer items-center gap-2.5 border-0 border-t border-line bg-transparent px-4 py-3 text-left text-[14px] font-semibold text-danger hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus"
          >
            <LogOut className="h-4 w-4" aria-hidden />
            {t`Đăng xuất`}
          </button>
        </div>
      )}
      {passkeys && <PasskeyDialog onClose={() => setPasskeys(false)} />}
      {changingPassword && <ChangePasswordDialog onClose={() => setChangingPassword(false)} />}
    </div>
  );
};
