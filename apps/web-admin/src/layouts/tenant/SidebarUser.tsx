import { msg } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { LogOut } from 'lucide-react';
import { useNavigate } from 'react-router-dom';
import { useAuth } from '@/hooks/useAuth';
import { useFarmSession } from '@/hooks/useFarmSession';

const ROLE_LABEL = { FARM_OWNER: msg`Chủ trại`, FIELD_WORKER: msg`Nhân viên` } as const;

export const SidebarUser = () => {
  const { user, logout } = useAuth();
  const { role } = useFarmSession();
  const navigate = useNavigate();
  const { t } = useLingui();
  if (!user) return null;
  const initials = user.fullName
    .split(/\s+/)
    .filter(Boolean)
    .slice(-2)
    .map((w) => w[0])
    .join('')
    .toUpperCase();

  return (
    <div className="flex h-16 items-center gap-3 border-t border-white/14 px-4">
      <span
        aria-hidden
        className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-white/18 text-xs font-bold text-white shadow-[inset_0_0_0_1px_rgba(255,255,255,0.22)]"
      >
        {initials}
      </span>
      <span className="flex min-w-0 flex-1 flex-col gap-0.5">
        <span className="truncate text-[13px] font-semibold leading-[18px] text-white">
          {user.fullName}
        </span>
        <span className="text-[11px] leading-[14px] text-white/78">
          {role ? t(ROLE_LABEL[role]) : ''}
        </span>
      </span>
      <button
        type="button"
        aria-label={t`Đăng xuất`}
        title={t`Đăng xuất`}
        onClick={async () => {
          await logout();
          navigate('/login', { replace: true });
        }}
        className="flex h-8 w-8 shrink-0 items-center justify-center bg-white/8 text-white/78 hover:bg-white/14 hover:text-white"
      >
        <LogOut className="h-4 w-4" aria-hidden />
      </button>
    </div>
  );
};
