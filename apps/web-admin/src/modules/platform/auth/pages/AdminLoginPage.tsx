import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React from 'react';
import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import { Building2, Layers, LifeBuoy, ScrollText } from 'lucide-react';
import heroImg from '../../../../assets/auth-smart-cattle-hero.webp';
import logoImg from '../../../../assets/cow-logo-square.png';
import { usePlatformSession } from '../../../../hooks/usePlatformSession';
import { AdminLoginForm } from '../components/AdminLoginForm';

const CONSOLE_SCOPE = [
  {
    icon: Building2,
    get title() {
      return t`Trang trại khách hàng`;
    },
    get detail() {
      return t`Tra cứu, tạm dừng và mở lại trang trại`;
    },
  },
  {
    icon: Layers,
    get title() {
      return t`Gói dịch vụ`;
    },
    get detail() {
      return t`Soạn, phát hành và ngừng cung cấp gói`;
    },
  },
  {
    icon: LifeBuoy,
    get title() {
      return t`Hỗ trợ`;
    },
    get detail() {
      return t`Ticket và hội thoại với chủ trại, nhân viên`;
    },
  },
  {
    icon: ScrollText,
    get title() {
      return t`Nhật ký nền tảng`;
    },
    get detail() {
      return t`Lịch sử thay đổi trạng thái, gói và hỗ trợ`;
    },
  },
];

// Design: "Chia đôi có ảnh · Sáng" — https://claude.ai/artifact/Moi2ooLGDRPQjo16ZzqxXx (SplitLight)
export const AdminLoginPage: React.FC = () => {
  const { t } = useLingui();
  const { status } = usePlatformSession();
  const navigate = useNavigate();
  const location = useLocation();
  const redirectTo =
    (location.state as { from?: { pathname?: string } } | null)?.from?.pathname || '/';

  if (status === 'authenticated') {
    return <Navigate to={redirectTo} replace />;
  }

  return (
    <div className="min-h-screen bg-ground text-ink font-sans grid lg:grid-cols-[600px_minmax(0,1fr)]">
      <main className="box-border min-h-screen py-12 px-6 sm:px-12 lg:px-20 flex flex-col justify-between gap-12 bg-surface lg:border-r border-line">
        <div className="flex items-center gap-3">
          <div className="w-10 h-10 rounded-xl overflow-hidden bg-white border border-line shadow-sm shrink-0">
            <img src={logoImg} alt="" className="w-10 h-10 object-cover block" />
          </div>
          <div className="flex flex-col gap-0.5">
            <span className="font-display text-lg leading-[22px] font-bold tracking-[-0.028em] text-ink">
              SmartCattle
            </span>
            <span className="text-[10px] leading-[14px] font-bold tracking-[0.05em] uppercase text-brand-ink">
              Super Admin
            </span>
          </div>
        </div>

        <div className="w-full max-w-[420px]">
          <AdminLoginForm onSuccess={() => navigate(redirectTo, { replace: true })} />
        </div>

        <div className="flex gap-4 text-xs leading-4 text-ink-muted">
          <span className="font-mono">{window.location.host}</span>
          <span aria-hidden="true">·</span>
          <span>© 2026 SmartCattle</span>
        </div>
      </main>

      <aside className="relative hidden lg:block overflow-hidden bg-night-950">
        <img
          src={heroImg}
          alt={t`Đàn bò trên đồng cỏ lúc bình minh, người chăn nuôi quét sức khỏe bằng máy tính bảng`}
          className="absolute inset-0 w-full h-full object-cover object-[center_35%]"
        />
        <div className="absolute inset-0 bg-[linear-gradient(180deg,rgba(6,12,8,0.10)_0%,rgba(6,12,8,0.35)_38%,rgba(6,12,8,0.94)_72%,rgba(6,12,8,0.98)_100%)]" />
        <div className="absolute left-14 right-14 bottom-14 flex flex-col gap-6 max-w-[520px]">
          <span className="text-[10px] leading-[14px] font-bold tracking-[0.05em] uppercase text-lime-400">
            <Trans>Cổng quản trị nền tảng</Trans>
          </span>
          <h2 className="m-0 font-display text-3xl leading-9 font-bold text-white text-balance">
            <Trans>Điều hành mọi trang trại trên SmartCattle từ một nơi</Trans>
          </h2>
          <ul className="m-0 p-0 list-none grid grid-cols-2 gap-x-6 gap-y-5">
            {CONSOLE_SCOPE.map(({ icon: Icon, title, detail }) => (
              <li key={title} className="flex gap-3 items-start">
                <span className="flex p-2 rounded-xl bg-lime-400/15 text-lime-400">
                  <Icon className="w-[18px] h-[18px]" aria-hidden="true" />
                </span>
                <span className="flex flex-col gap-0.5">
                  <strong className="text-sm leading-5 text-white">{title}</strong>
                  <span className="text-xs leading-4 text-[#f2f4f3]/80">{detail}</span>
                </span>
              </li>
            ))}
          </ul>
        </div>
      </aside>
    </div>
  );
};
