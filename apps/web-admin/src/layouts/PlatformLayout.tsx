import React, { useState } from 'react';
import { NavLink, Outlet, useNavigate } from 'react-router-dom';
import { LogOut, Menu, X } from 'lucide-react';
import logoImg from '@/assets/cow-logo-square.png';
import { Avatar } from '@/components/ui/Avatar';
import { Button } from '@/components/ui/Button';
import { usePlatformSession } from '@/hooks/usePlatformSession';
import { platformNav } from './platformNav';

// Design: SmartCattle Super Admin Console — light sidebar, content column scrolls on its own.
// https://claude.ai/artifact/B7xvqgUidP2a3RNhjZHMXW
const Brand: React.FC = () => (
  <div className="flex items-center gap-3 px-5 py-5">
    <div className="w-9 h-9 rounded-xl overflow-hidden bg-white border border-line shadow-sm shrink-0">
      <img src={logoImg} alt="" className="w-9 h-9 object-cover block" />
    </div>
    <div className="flex flex-col gap-0.5">
      <span className="font-display text-base leading-5 font-bold tracking-[-0.028em] text-ink">
        SmartCattle
      </span>
      <span className="text-[10px] leading-[14px] font-bold tracking-[0.05em] uppercase text-brand-ink">
        Super Admin
      </span>
    </div>
  </div>
);

const Navigation: React.FC<{ onNavigate?: () => void }> = ({ onNavigate }) => (
  <nav aria-label="Điều hướng quản trị" className="flex flex-col gap-1 px-3 py-1">
    {platformNav.map((section) => (
      <div key={section.label} className="flex flex-col gap-1">
        <span className="px-3 pt-3 pb-1 text-[10px] leading-[14px] font-bold tracking-[0.05em] uppercase text-ink-muted">
          {section.label}
        </span>
        {section.items.map(({ path, label, icon: Icon }) => (
          <NavLink
            key={path}
            to={`/${path}`}
            onClick={onNavigate}
            className={({ isActive }) =>
              `flex items-center gap-2.5 px-3 py-2 rounded-xl border text-xs leading-4 font-medium transition-colors focus-visible:outline-2 focus-visible:outline-focus ${
                isActive
                  ? 'bg-brand-soft text-brand-ink border-brand/30 shadow-sm'
                  : 'border-transparent text-ink-muted hover:text-ink hover:bg-surface-sunken'
              }`
            }
          >
            <Icon className="w-4 h-4" aria-hidden="true" />
            <span>{label}</span>
          </NavLink>
        ))}
      </div>
    ))}
  </nav>
);

export const PlatformLayout: React.FC = () => {
  const { user, signOut } = usePlatformSession();
  const navigate = useNavigate();
  const [menuOpen, setMenuOpen] = useState(false);
  const displayName = user?.displayName || user?.username || 'Super Admin';

  const handleSignOut = async () => {
    await signOut();
    navigate('/login', { replace: true });
  };

  const account = (
    <div className="flex flex-col gap-3 p-4 border-t border-line">
      <div className="flex items-center gap-2.5 min-w-0">
        <Avatar name={displayName} size={32} />
        <div className="flex flex-col min-w-0">
          <span className="text-xs leading-4 font-bold text-ink truncate">{displayName}</span>
          <span
            className="font-mono text-[11px] leading-[14px] text-ink-muted truncate"
            title={user?.email}
          >
            {user?.email}
          </span>
        </div>
      </div>
      <Button
        variant="secondary"
        size="sm"
        block
        onClick={handleSignOut}
        icon={<LogOut className="w-3.5 h-3.5" />}
      >
        Đăng xuất
      </Button>
    </div>
  );

  return (
    <div className="h-screen flex bg-ground text-ink font-sans">
      <aside className="hidden md:flex w-64 shrink-0 flex-col justify-between bg-surface border-r border-line">
        <div className="flex flex-col min-h-0 overflow-y-auto">
          <Brand />
          <Navigation />
        </div>
        {account}
      </aside>

      {menuOpen && (
        <div className="md:hidden fixed inset-0 z-40 flex">
          <button
            type="button"
            aria-label="Đóng menu"
            className="absolute inset-0 bg-night-950/40"
            onClick={() => setMenuOpen(false)}
          />
          <aside className="relative w-72 max-w-[85%] flex flex-col justify-between bg-surface shadow-xl">
            <div className="flex flex-col min-h-0 overflow-y-auto">
              <Brand />
              <Navigation onNavigate={() => setMenuOpen(false)} />
            </div>
            {account}
          </aside>
        </div>
      )}

      <div className="flex-1 min-w-0 flex flex-col">
        <header className="md:hidden flex items-center justify-between bg-surface border-b border-line pr-3">
          <Brand />
          <button
            type="button"
            aria-label={menuOpen ? 'Đóng menu' : 'Mở menu'}
            onClick={() => setMenuOpen((v) => !v)}
            className="w-11 h-11 flex items-center justify-center rounded-xl border border-line text-ink cursor-pointer"
          >
            {menuOpen ? <X className="w-5 h-5" /> : <Menu className="w-5 h-5" />}
          </button>
        </header>
        <main className="relative flex-1 min-h-0 overflow-y-auto">
          <Outlet />
        </main>
      </div>
    </div>
  );
};
