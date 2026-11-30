import { useLingui } from '@lingui/react/macro';
import React, { useState, useEffect } from 'react';
import { useLocation, useNavigate, Link } from 'react-router-dom';
import { Sun, Moon } from 'lucide-react';
import { authPhotoSrc, preloadAuthPhoto } from '../assets/authPhoto';
import { BrandLogo } from '../components/ui/BrandLogo';
import { websiteOrigin } from '../config/hosts';
import { AgritechGlobalNetworkBackground } from '../components/ui/AgritechGlobalNetworkBackground';
import { LanguageSwitcher } from '../components/ui/LanguageSwitcher';
import { LoginForm } from '../modules/auth/components/LoginForm';
import { RegisterFarmForm } from '../modules/auth/components/RegisterFarmForm';

export const AuthLayout: React.FC = () => {
  const location = useLocation();
  const navigate = useNavigate();
  const { t } = useLingui();
  const site = websiteOrigin();

  // Khởi tạo trạng thái Sáng / Tối (Mặc định Sáng)
  // The photo appears once, decoded, over a deep green ground; never painted half-loaded.
  const [photoReady, setPhotoReady] = useState(false);
  useEffect(() => {
    let live = true;
    void preloadAuthPhoto().then(() => live && setPhotoReady(true));
    return () => {
      live = false;
    };
  }, []);

  const [isDark, setIsDark] = useState<boolean>(() => {
    const saved = localStorage.getItem('smartcattle_theme');
    return saved !== null ? saved === 'dark' : false;
  });

  useEffect(() => {
    localStorage.setItem('smartcattle_theme', isDark ? 'dark' : 'light');
  }, [isDark]);

  const toggleTheme = () => setIsDark((prev) => !prev);

  // Kiểm tra route hiện tại là Đăng ký hay Đăng nhập
  const isRegister = location.pathname.includes('/register');

  const switchToRegister = () => navigate('/register');
  const switchToLogin = () => navigate('/login');

  return (
    <div
      // `dark` scopes Tailwind's dark: variants (the card, footers, logo text) to this page's own toggle.
      className={`min-h-screen w-full flex items-center justify-center p-3 sm:p-5 lg:p-7 relative transition-colors duration-500 select-none overflow-hidden ${
        isDark ? 'dark bg-[#06110c] text-zinc-100' : 'bg-[#eef8f2] text-[#111827]'
      }`}
    >
      {/* NỀN MẠNG LƯỚI TOÀN CẦU, NÔNG TRẠI BÒ & ĐỒNG CỎ TOÀN THẾ GIỚI */}
      <AgritechGlobalNetworkBackground isDark={isDark} />

      {/* ========================================================================= */}
      {/* THẺ CHÍNH (CARD CHÍNH THEO BỐ CỤC: FORM TRÁI - ẢNH PHẢI CÓ KÍNH MỜ)       */}
      {/* ========================================================================= */}
      <div className="w-full max-w-6xl h-[92vh] max-h-[820px] min-h-[640px] rounded-[36px] lg:rounded-[40px] bg-white dark:bg-[#0c1411] shadow-2xl shadow-emerald-950/10 dark:shadow-black/60 border border-emerald-900/10 dark:border-white/10 overflow-hidden relative flex flex-col lg:flex-row">
        {/* ======================================================================= */}
        {/* BỐ CỤC DESKTOP: 2 CỘT FORM NẰM CỐ ĐỊNH, TẤM ẢNH SLIDE TRƯỢT PHÍA TRÊN  */}
        {/* ======================================================================= */}
        <div className="hidden lg:grid lg:grid-cols-2 relative w-full h-full">
          {/* CỘT TRÁI: FORM ĐĂNG NHẬP (HIỆN DIỆN MẶC ĐỊNH CHO TRANG /login) */}
          <div className="w-full h-full flex flex-col justify-between p-8 xl:p-12 overflow-y-auto [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
            {/* Top Bar: Logo SmartCattle & Language + Theme toggles */}
            <div className="flex items-center justify-between">
              {site ? (
                <a
                  href={site}
                  className="inline-flex items-center gap-2.5 group transition-transform hover:scale-105"
                  title={t`Quay về Trang chủ`}
                >
                  <BrandLogo textClassName="text-[#111827] dark:text-white" />
                </a>
              ) : (
                <Link
                  to="/"
                  className="inline-flex items-center gap-2.5 group transition-transform hover:scale-105"
                  title={t`Quay về Trang chủ`}
                >
                  <BrandLogo textClassName="text-[#111827] dark:text-white" />
                </Link>
              )}

              {/* Nút chuyển ngôn ngữ & sáng tối tinh gọn */}
              <div className="flex items-center gap-2">
                <LanguageSwitcher isDark={isDark} />
                <button
                  type="button"
                  onClick={toggleTheme}
                  className={`p-2 rounded-full border transition-all cursor-pointer ${
                    isDark
                      ? 'bg-zinc-800 border-zinc-700 text-amber-300 hover:bg-zinc-700'
                      : 'bg-zinc-100 border-zinc-200 text-zinc-700 hover:bg-zinc-200'
                  }`}
                  title={isDark ? t`Chuyển sang Chế độ Sáng` : t`Chuyển sang Chế độ Tối`}
                >
                  {isDark ? (
                    <Sun className="w-4 h-4 text-amber-300" />
                  ) : (
                    <Moon className="w-4 h-4 text-zinc-700" />
                  )}
                </button>
              </div>
            </div>

            {/* Nội dung Form Đăng Nhập */}
            <div className="my-auto py-6">
              <LoginForm onSwitchToRegister={switchToRegister} isDark={isDark} />
            </div>

            {/* Footer bản quyền & hỗ trợ */}
            <div className="flex items-center justify-between text-[11px] text-zinc-400 dark:text-zinc-600 pt-2 border-t border-zinc-100 dark:border-zinc-800/60">
              <span>{t`Hỗ trợ: support@smartcattle.vn`}</span>
              <span>{t`© 2026 SmartCattle Inc.`}</span>
            </div>
          </div>

          {/* CỘT PHẢI: FORM ĐĂNG KÝ (HIỆN DIỆN KHI ẢNH TRƯỢT SANG TRÁI /register) */}
          <div className="w-full h-full flex flex-col justify-between p-8 xl:p-12 overflow-y-auto [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
            {/* Top Bar: Logo SmartCattle & Language + Theme toggles */}
            <div className="flex items-center justify-between">
              {site ? (
                <a
                  href={site}
                  className="inline-flex items-center gap-2.5 group transition-transform hover:scale-105"
                  title={t`Quay về Trang chủ`}
                >
                  <BrandLogo textClassName="text-[#111827] dark:text-white" />
                </a>
              ) : (
                <Link
                  to="/"
                  className="inline-flex items-center gap-2.5 group transition-transform hover:scale-105"
                  title={t`Quay về Trang chủ`}
                >
                  <BrandLogo textClassName="text-[#111827] dark:text-white" />
                </Link>
              )}

              {/* Nút chuyển ngôn ngữ & sáng tối tinh gọn */}
              <div className="flex items-center gap-2">
                <LanguageSwitcher isDark={isDark} />
                <button
                  type="button"
                  onClick={toggleTheme}
                  className={`p-2 rounded-full border transition-all cursor-pointer ${
                    isDark
                      ? 'bg-zinc-800 border-zinc-700 text-amber-300 hover:bg-zinc-700'
                      : 'bg-zinc-100 border-zinc-200 text-zinc-700 hover:bg-zinc-200'
                  }`}
                  title={isDark ? t`Chuyển sang Chế độ Sáng` : t`Chuyển sang Chế độ Tối`}
                >
                  {isDark ? (
                    <Sun className="w-4 h-4 text-amber-300" />
                  ) : (
                    <Moon className="w-4 h-4 text-zinc-700" />
                  )}
                </button>
              </div>
            </div>

            {/* Nội dung Form Đăng Ký */}
            <div className="my-auto py-6">
              <RegisterFarmForm onSwitchToLogin={switchToLogin} isDark={isDark} />
            </div>

            {/* Footer bản quyền & hỗ trợ */}
            <div className="flex items-center justify-between text-[11px] text-zinc-400 dark:text-zinc-600 pt-2 border-t border-zinc-100 dark:border-zinc-800/60">
              <span>{t`Hỗ trợ: support@smartcattle.vn`}</span>
              <span>{t`© 2026 SmartCattle Inc.`}</span>
            </div>
          </div>

          {/* ===================================================================== */}
          {/* TẤM ẢNH TOÀN MÀN HÌNH TRƯỢT (SLIDING PANEL 50%)                       */}
          {/* Khi Đăng Nhập: Nằm bên PHẢI (translate-x-full)                         */}
          {/* Khi Đăng Ký: Nằm bên TRÁI (translate-x-0)                              */}
          {/* ===================================================================== */}
          <div
            className={`w-1/2 h-full absolute top-0 bottom-0 left-0 z-20 transition-transform duration-700 ease-[cubic-bezier(0.4,0,0.2,1)] will-change-transform ${
              isRegister ? 'translate-x-0' : 'translate-x-full'
            }`}
          >
            <div className="w-full h-full relative overflow-hidden select-none flex flex-col justify-end p-8 lg:p-12 bg-[#173327]">
              {/* Ảnh nền tư liệu thực tế (Không bị che khuất) */}
              <div
                className="absolute inset-0 scale-105 bg-cover bg-center transition-[opacity,transform] duration-700 ease-out"
                style={{
                  backgroundImage: photoReady ? `url(${authPhotoSrc})` : undefined,
                  opacity: photoReady ? 1 : 0,
                }}
              />
              {/* Gradient tinh tế ở đáy để chữ rõ ràng mà không che mặt người */}
              <div className="absolute inset-0 bg-gradient-to-t from-black/85 via-black/20 to-transparent" />

              {/* Thông điệp thương hiệu tinh tế ở đáy ảnh, hoàn toàn không che mặt nông dân */}
              <div className="relative z-10 text-white">
                <div className="inline-flex items-center gap-2 px-3 py-1 rounded-full bg-black/40 backdrop-blur-md border border-white/20 text-xs font-bold text-white mb-3">
                  <span className="w-2 h-2 rounded-full bg-emerald-400 animate-pulse" />
                  <span>{t`SmartCattle Community`}</span>
                </div>
                <h2 className="text-2xl xl:text-3xl font-black uppercase tracking-tight leading-snug drop-shadow-md">
                  {t`Quản lý Thông minh.`} <br />
                  <span className="text-[#34d399]">{t`Chuẩn hóa từng cá thể.`}</span>
                </h2>
                <p className="text-xs sm:text-sm text-white/90 font-medium mt-1.5 drop-shadow-sm max-w-md">
                  {t`Cộng đồng số hóa trang trại • Đồng hành cùng chủ trại & nhân viên chuồng`}
                </p>
              </div>
            </div>
          </div>
        </div>

        {/* ======================================================================= */}
        {/* BỐ CỤC MOBILE (SCREENS NHỎ HƠN LG)                                      */}
        {/* ======================================================================= */}
        <div className="lg:hidden flex flex-col w-full h-full overflow-y-auto p-4 sm:p-6 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
          {/* Top Bar Mobile */}
          <div className="flex items-center justify-between mb-4">
            {site ? (
              <a
                href={site}
                className="inline-flex items-center gap-2"
                title={t`Quay về Trang chủ`}
              >
                <BrandLogo size="sm" textClassName="text-[#111827] dark:text-white" />
              </a>
            ) : (
              <Link to="/" className="inline-flex items-center gap-2" title={t`Quay về Trang chủ`}>
                <BrandLogo size="sm" textClassName="text-[#111827] dark:text-white" />
              </Link>
            )}

            <div className="flex items-center gap-2">
              <LanguageSwitcher isDark={isDark} />
              <button
                type="button"
                onClick={toggleTheme}
                className={`p-2 rounded-full border transition-all cursor-pointer ${
                  isDark
                    ? 'bg-zinc-800 border-zinc-700 text-amber-300'
                    : 'bg-zinc-100 border-zinc-200 text-zinc-700'
                }`}
                title={isDark ? t`Chuyển sang Chế độ Sáng` : t`Chuyển sang Chế độ Tối`}
              >
                {isDark ? (
                  <Sun className="w-4 h-4 text-amber-300" />
                ) : (
                  <Moon className="w-4 h-4 text-zinc-700" />
                )}
              </button>
            </div>
          </div>

          {/* Banner ảnh thu nhỏ không che mặt người */}
          <div className="w-full h-44 sm:h-52 rounded-3xl overflow-hidden relative mb-5 shadow-lg shrink-0 flex flex-col justify-end p-4 bg-[#173327]">
            <div
              className="absolute inset-0 bg-cover bg-center transition-opacity duration-700 ease-out"
              style={{
                backgroundImage: photoReady ? `url(${authPhotoSrc})` : undefined,
                opacity: photoReady ? 1 : 0,
              }}
            />
            <div className="absolute inset-0 bg-gradient-to-t from-black/85 via-black/20 to-transparent" />

            <div className="relative z-10 text-white">
              <h4 className="text-sm sm:text-base font-black leading-tight drop-shadow-sm">
                {t`Quản lý Thông minh.`}{' '}
                <span className="text-[#34d399]">{t`Chuẩn hóa từng cá thể.`}</span>
              </h4>
            </div>
          </div>

          {/* Thanh chuyển Tab Đăng Nhập / Đăng Ký trên mobile */}
          <div
            className={`grid grid-cols-2 p-1 rounded-2xl border mb-5 shrink-0 ${
              isDark ? 'bg-zinc-900 border-zinc-800' : 'bg-zinc-100 border-zinc-200'
            }`}
          >
            <button
              type="button"
              onClick={switchToLogin}
              className={`py-2.5 text-xs font-bold rounded-xl transition-all cursor-pointer ${
                !isRegister
                  ? 'bg-[#111827] text-white shadow-xs'
                  : isDark
                    ? 'text-zinc-400 hover:text-white'
                    : 'text-zinc-600 hover:text-[#111827]'
              }`}
            >
              {t`Đăng Nhập`}
            </button>
            <button
              type="button"
              onClick={switchToRegister}
              className={`py-2.5 text-xs font-bold rounded-xl transition-all cursor-pointer ${
                isRegister
                  ? 'bg-[#00875a] text-white shadow-xs'
                  : isDark
                    ? 'text-zinc-400 hover:text-white'
                    : 'text-zinc-600 hover:text-[#111827]'
              }`}
            >
              {t`Tạo Trang Trại Mới`}
            </button>
          </div>

          {/* Form Card trên Mobile */}
          <div className="flex-1 pb-6">
            {isRegister ? (
              <RegisterFarmForm onSwitchToLogin={switchToLogin} isDark={isDark} />
            ) : (
              <LoginForm onSwitchToRegister={switchToRegister} isDark={isDark} />
            )}
          </div>
        </div>
      </div>
    </div>
  );
};
