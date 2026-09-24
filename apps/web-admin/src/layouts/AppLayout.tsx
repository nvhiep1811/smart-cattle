import React, { useState } from 'react';
import { Outlet, NavLink, Link, useNavigate } from 'react-router-dom';
import {
  LayoutDashboard,
  ClipboardCheck,
  Layers,
  BarChart3,
  Camera,
  Smartphone,
  CreditCard,
  LogOut,
  Menu,
  X,
  Building2,
  ExternalLink,
  Crown,
} from 'lucide-react';
import { CowHeadIcon } from '../components/ui/CowHeadIcon';
import { useAuth } from '../hooks/useAuth';
import { useTenant } from '../hooks/useTenant';
import { QuotaBadge } from '../components/ui/QuotaBadge';

export const AppLayout: React.FC = () => {
  const { user, logout, switchRole } = useAuth();
  const { currentFarm, subscription } = useTenant();
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);
  const navigate = useNavigate();

  const navItems = [
    { to: '/app', label: 'Bảng Điều Khiển', icon: LayoutDashboard, end: true },
    { to: '/app/approvals', label: 'Duyệt Dữ Liệu Thực Địa', icon: ClipboardCheck, badge: '4 Chờ Duyệt', badgeColor: 'bg-amber-500/20 text-amber-300' },
    { to: '/app/cattle', label: 'Hồ Sơ Đàn Bò', icon: Layers },
    { to: '/app/reports', label: 'Báo Cáo & Tăng Trọng', icon: BarChart3 },
    { to: '/app/ai-scan', label: 'AI Chẩn Đoán Bệnh', icon: Camera, badge: 'Thị Giác AI' },
    { to: '/app/staff', label: 'Cấp Tài Khoản Mobile', icon: Smartphone, highlight: true },
    { to: '/app/billing', label: 'Gói Cước & Hạn Mức', icon: CreditCard },
  ];

  return (
    <div className="min-h-screen overflow-x-hidden bg-[#090d0b] text-zinc-100 flex flex-col md:flex-row font-sans">
      {/* SIDEBAR (Desktop) */}
      <aside className="hidden md:flex md:w-64 flex-col bg-[#0d1310] border-r border-emerald-950/60 justify-between shrink-0">
        <div>
          {/* Logo & Farm switcher */}
          <div className="p-4 border-b border-zinc-800/60">
            <Link to="/app" className="flex items-center gap-2.5 mb-3">
              <div className="w-8 h-8 rounded-xl overflow-hidden border border-emerald-600/40 shadow-md shadow-emerald-700/20 bg-white flex items-center justify-center">
                <CowHeadIcon className="w-full h-full object-cover" />
              </div>
              <span className="font-bold text-base tracking-tight text-white">SmartCattle</span>
              <span className="text-[10px] font-semibold uppercase tracking-wider bg-emerald-500/10 text-emerald-400 px-1.5 py-0.5 rounded border border-emerald-500/20">
                Tenant
              </span>
            </Link>

            {/* Farm Info Card */}
            <div className="bg-zinc-900/80 border border-zinc-800 rounded-xl p-2.5 flex items-center gap-2.5">
              <div className="w-8 h-8 rounded-lg bg-emerald-950 text-emerald-400 flex items-center justify-center shrink-0 border border-emerald-800/40">
                <Building2 className="w-4 h-4" />
              </div>
              <div className="min-w-0 flex-1">
                <div className="text-xs font-semibold text-white truncate">{currentFarm?.name}</div>
                <div className="text-[10px] text-zinc-400 truncate">{currentFarm?.code} • {currentFarm?.province}</div>
              </div>
            </div>
          </div>

          {/* Navigation Links */}
          <nav className="p-3 space-y-1">
            <div className="text-[10px] font-bold uppercase tracking-wider text-zinc-400 px-3 py-1.5">
              Quản Trị Trang Trại
            </div>
            {navItems.map((item) => {
              const Icon = item.icon;
              return (
                <NavLink
                  key={item.to}
                  to={item.to}
                  end={item.end}
                  className={({ isActive }) =>
                    `flex items-center justify-between px-3 py-2 rounded-xl text-xs font-medium transition-all ${
                      isActive
                        ? 'bg-emerald-500/15 text-emerald-400 border border-emerald-500/30 shadow-sm'
                        : 'text-zinc-400 hover:text-zinc-200 hover:bg-zinc-800/50'
                    }`
                  }
                >
                  <div className="flex items-center gap-2.5">
                    <Icon className="w-4 h-4" />
                    <span>{item.label}</span>
                  </div>
                  {item.badge && (
                    <span className={`text-[9px] font-bold px-1.5 py-0.5 rounded ${item.badgeColor || 'bg-emerald-500/20 text-emerald-300'}`}>
                      {item.badge}
                    </span>
                  )}
                  {item.highlight && (
                    <span className="text-[9px] font-bold bg-amber-500/20 text-amber-300 px-1.5 py-0.5 rounded">
                      500k/tháng
                    </span>
                  )}
                </NavLink>
              );
            })}
          </nav>
        </div>

        {/* Sidebar Footer / Subscription Quota Card */}
        <div className="p-3 border-t border-zinc-800/60 space-y-3">
          {/* Quick Plan Info */}
          <div className="bg-gradient-to-br from-emerald-950/40 to-zinc-900/60 border border-emerald-800/30 rounded-xl p-3">
            <div className="flex items-center justify-between text-[11px] font-semibold text-emerald-300 mb-1.5">
              <div className="flex items-center gap-1.5">
                <Crown className="w-3.5 h-3.5 text-amber-400" />
                <span>Gói 500.000 đ</span>
              </div>
              <Link to="/app/billing" className="text-[10px] text-emerald-400 hover:underline">
                Chi tiết
              </Link>
            </div>
            <div className="text-[10px] text-zinc-400 mb-2">
              Hạn mức: <strong>{subscription?.usage.userCount}/{subscription?.limits.maxUsers}</strong> tài khoản
            </div>
            <div className="w-full bg-zinc-800 h-1.5 rounded-full overflow-hidden">
              <div
                className="bg-emerald-500 h-full rounded-full"
                style={{
                  width: `${Math.min(100, ((subscription?.usage.userCount || 0) / (subscription?.limits.maxUsers || 10)) * 100)}%`,
                }}
              />
            </div>
          </div>

          {/* User profile & Logout */}
          <div className="flex items-center justify-between px-2 py-1">
            <div className="flex items-center gap-2 min-w-0">
              <div className="w-7 h-7 rounded-full bg-emerald-700/50 text-white font-bold flex items-center justify-center text-xs shrink-0">
                {user?.fullName.charAt(0)}
              </div>
              <div className="min-w-0">
                <div className="text-xs font-medium text-zinc-200 truncate">{user?.fullName}</div>
                <div className="text-[10px] text-zinc-400 truncate">{user?.role}</div>
              </div>
            </div>
            <button
              onClick={() => logout()}
              title="Đăng xuất"
              className="text-zinc-400 hover:text-rose-400 p-1.5 rounded-lg hover:bg-rose-500/10 transition-colors"
            >
              <LogOut className="w-4 h-4" />
            </button>
          </div>
        </div>
      </aside>

      {/* MAIN CONTENT AREA */}
      <div className="flex-1 flex flex-col min-w-0">
        {/* TOPBAR */}
        <header className="min-h-16 bg-[#0d1310]/80 backdrop-blur-md border-b border-zinc-800/80 px-3 sm:px-6 py-2 flex items-center justify-between gap-3 sticky top-0 z-30">
          {/* Left: Mobile hamburger & current route info */}
          <div className="flex items-center gap-3">
            <button
              onClick={() => setMobileMenuOpen(!mobileMenuOpen)}
              className="md:hidden p-2 rounded-lg bg-zinc-800 text-zinc-300"
            >
              {mobileMenuOpen ? <X className="w-5 h-5" /> : <Menu className="w-5 h-5" />}
            </button>
            <div className="hidden min-w-0 sm:block">
              <h2 className="text-sm font-bold text-white flex items-center gap-2 min-w-0">
                <span className="truncate">{currentFarm?.name}</span>
                <span className="hidden shrink-0 text-xs font-normal text-zinc-400 lg:inline">| Trang Quản Trị</span>
              </h2>
            </div>
          </div>

          {/* Right: Quota Badge, Role switcher for demo, Quick links */}
          <div className="flex min-w-0 items-center gap-1.5 sm:gap-3">
            {/* Quota Badge (Thanh đo 8/10 tài khoản) */}
            <div className="hidden sm:block">
              <QuotaBadge />
            </div>

            {/* Quick Link to Landing Page */}
            <Link
              to="/"
              className="hidden lg:flex items-center gap-1.5 text-xs text-zinc-400 hover:text-emerald-400 px-2.5 py-1.5 rounded-lg bg-zinc-800/40 hover:bg-zinc-800 border border-zinc-700/40 transition-colors"
            >
              <span>Landing Page</span>
              <ExternalLink className="w-3 h-3" />
            </Link>

            {/* Quick Role Switcher for Demo Testing */}
            <div className="hidden sm:flex items-center gap-1 bg-zinc-900 border border-zinc-800 rounded-lg p-1 text-[11px]">
              <button
                onClick={() => switchRole('FARM_OWNER')}
                className={`px-2 py-0.5 rounded ${user?.role === 'FARM_OWNER' ? 'bg-emerald-500/20 text-emerald-400 font-semibold' : 'text-zinc-400 hover:text-white'}`}
              >
                Chủ Trại
              </button>
              <button
                onClick={() => {
                  switchRole('SUPER_ADMIN');
                  navigate('/platform/tenants');
                }}
                className={`px-2 py-0.5 rounded ${user?.role === 'SUPER_ADMIN' ? 'bg-purple-500/20 text-purple-400 font-semibold' : 'text-zinc-400 hover:text-white'}`}
              >
                Super Admin
              </button>
            </div>
          </div>
        </header>

        {/* MOBILE MENU DROPDOWN */}
        {mobileMenuOpen && (
          <div className="md:hidden bg-zinc-900 border-b border-zinc-800 p-3 space-y-1.5 shadow-xl">
            {navItems.map((item) => (
              <NavLink
                key={item.to}
                to={item.to}
                onClick={() => setMobileMenuOpen(false)}
                className="flex items-center gap-3 px-3 py-2 rounded-lg text-sm text-zinc-300 hover:bg-zinc-800"
              >
                <item.icon className="w-4 h-4" />
                <span>{item.label}</span>
              </NavLink>
            ))}
            <Link
              to="/"
              className="flex items-center gap-3 px-3 py-2 rounded-lg text-sm text-emerald-400 hover:bg-zinc-800"
            >
              <ExternalLink className="w-4 h-4" />
              <span>Xem Landing Page</span>
            </Link>
          </div>
        )}

        {/* PAGE CONTENT */}
        <main className="flex-1 overflow-y-auto p-3 sm:p-6 lg:p-8">
          <div className="mx-auto w-full max-w-[1600px]">
            <Outlet />
          </div>
        </main>
      </div>
    </div>
  );
};
