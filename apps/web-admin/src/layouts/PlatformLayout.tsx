import React from 'react';
import { Outlet, NavLink, useNavigate } from 'react-router-dom';
import { ShieldAlert, Building2, LogOut } from 'lucide-react';
import { usePlatformSession } from '../hooks/usePlatformSession';

export const PlatformLayout: React.FC = () => {
  const { user, signOut } = usePlatformSession();
  const navigate = useNavigate();

  const handleSignOut = async () => {
    await signOut();
    navigate('/login', { replace: true });
  };

  return (
    <div className="min-h-screen overflow-x-hidden bg-[#08070d] text-zinc-100 flex flex-col md:flex-row font-sans">
      {/* SIDEBAR SUPER ADMIN */}
      <aside className="hidden md:flex md:w-64 flex-col bg-[#0f0c18] border-r border-purple-950/60 justify-between shrink-0">
        <div>
          {/* Logo & Platform info */}
          <div className="p-4 border-b border-purple-900/30">
            <div className="flex items-center gap-2.5 mb-2">
              <div className="w-8 h-8 rounded-lg bg-gradient-to-tr from-purple-600 to-indigo-400 flex items-center justify-center text-white font-bold shadow-md shadow-purple-500/20">
                <ShieldAlert className="w-4 h-4" />
              </div>
              <div>
                <span className="font-bold text-base tracking-tight text-white">SmartCattle</span>
                <span className="block text-[10px] font-bold text-purple-400 uppercase tracking-wider">
                  Super Admin
                </span>
              </div>
            </div>
            <div className="text-[11px] text-zinc-400">
              Quản trị toàn bộ nền tảng & Khách hàng SaaS
            </div>
          </div>

          {/* Nav items */}
          <nav className="p-3 space-y-1">
            <NavLink
              to="/tenants"
              className={({ isActive }) =>
                `flex items-center gap-2.5 px-3 py-2 rounded-xl text-xs font-medium transition-all ${
                  isActive
                    ? 'bg-purple-500/15 text-purple-300 border border-purple-500/30'
                    : 'text-zinc-400 hover:text-zinc-200 hover:bg-zinc-800/50'
                }`
              }
            >
              <Building2 className="w-4 h-4" />
              <span>Danh Sách Trang Trại (Tenants)</span>
            </NavLink>
          </nav>
        </div>

        <div className="p-3 border-t border-purple-900/30 space-y-2">
          <div className="px-1 text-[11px] text-zinc-400 truncate" title={user?.email}>
            {user?.displayName || user?.username}
          </div>
          <button
            onClick={handleSignOut}
            className="w-full flex items-center justify-center gap-2 px-3 py-2 rounded-xl text-xs font-medium text-zinc-300 bg-zinc-900 hover:bg-zinc-800 border border-zinc-800 transition-colors cursor-pointer"
          >
            <LogOut className="w-3.5 h-3.5" />
            <span>Đăng xuất</span>
          </button>
        </div>
      </aside>

      {/* MAIN CONTENT */}
      <div className="flex-1 flex flex-col min-w-0">
        <header className="min-h-16 bg-[#0f0c18]/80 backdrop-blur-md border-b border-purple-950/60 px-3 sm:px-6 py-2 flex items-center justify-between gap-3 sticky top-0 z-30">
          <div className="min-w-0 flex items-center gap-2">
            <h2 className="truncate text-xs sm:text-sm font-bold text-white">
              Bảng Quản Trị Hệ Thống SaaS (Platform Admin)
            </h2>
          </div>
          <button
            onClick={handleSignOut}
            aria-label="Đăng xuất"
            className="md:hidden flex p-2 rounded-lg text-zinc-300 hover:bg-zinc-800 cursor-pointer"
          >
            <LogOut className="w-4 h-4" />
          </button>
        </header>

        <main className="flex-1 overflow-y-auto p-3 sm:p-6">
          <div className="mx-auto w-full max-w-[1600px]">
            <Outlet />
          </div>
        </main>
      </div>
    </div>
  );
};
