import React, { useState, useEffect, useRef } from 'react';
import { Link } from 'react-router-dom';
import { useLingui } from '@lingui/react/macro';
import {
  ArrowRight,
  Menu,
  X,
  Check,
  Camera,
  Mail,
  Phone,
  Sparkles,
  Sun,
  Moon,
  Play,
  FileCheck,
  Users,
  WifiOff,
} from 'lucide-react';
import { CowHeadIcon } from '../../../components/ui/CowHeadIcon';
import { LanguageSwitcher } from '../../../components/ui/LanguageSwitcher';

import heroLightImg from '../../../assets/hero-light-cattle-farmer.jpg';
import heroDarkImg from '../../../assets/hero-farmer-cattle.jpg';
import pastureAiScanImg from '../../../assets/pasture-ai-lumpy-normal-scan.jpg';
import farmerIphoneScanImg from '../../../assets/farmer-iphone-scan-cow.jpg';

import bentoCowScanImg from '../../../assets/bento-cow-ai-scan.jpg';
import bentoRfidTagImg from '../../../assets/bento-rfid-ear-tag.jpg';
import bentoStaffManagementImg from '../../../assets/bento-staff-management.jpg';
import bentoProfitCurveImg from '../../../assets/bento-weight-profit-curve.jpg';

/* Robust React-State Driven Reveal Component (Immune to theme toggle / re-renders) */
function Reveal({
  children,
  direction = 'left',
  className = '',
  delay = 0,
}: {
  children: React.ReactNode;
  direction?: 'left' | 'right' | 'bottom' | 'scale';
  className?: string;
  delay?: number;
}) {
  const [isVisible, setIsVisible] = useState(false);
  const ref = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const observer = new IntersectionObserver(
      ([entry]) => {
        if (entry.isIntersecting) {
          setIsVisible(true);
          observer.disconnect();
        }
      },
      { threshold: 0.05, rootMargin: '0px 0px -20px 0px' },
    );

    if (ref.current) {
      observer.observe(ref.current);
    }
    return () => observer.disconnect();
  }, []);

  const getTransform = () => {
    if (isVisible) return 'opacity-100 translate-x-0 translate-y-0 scale-100';
    if (direction === 'left') return 'opacity-0 -translate-x-12 sm:-translate-x-16';
    if (direction === 'right') return 'opacity-0 translate-x-12 sm:translate-x-16';
    if (direction === 'bottom') return 'opacity-0 translate-y-10 sm:translate-y-14';
    return 'opacity-0 scale-95';
  };

  return (
    <div
      ref={ref}
      style={{ transitionDelay: `${delay}ms` }}
      className={`transition-all duration-700 ease-[cubic-bezier(0.16,1,0.3,1)] ${getTransform()} ${className}`}
    >
      {children}
    </div>
  );
}

export default function SmartCattleLanding() {
  const { t } = useLingui();
  const [mobileOpen, setMobileOpen] = useState(false);
  const [scrolled, setScrolled] = useState(false);
  const [isDark, setIsDark] = useState(false);

  /* Growth Simulator */
  const [growthDays, setGrowthDays] = useState(105);
  const [activeBreed, setActiveBreed] = useState<'angus' | 'bbb' | 'brahman'>('angus');

  useEffect(() => {
    const onScroll = () => setScrolled(window.scrollY > 20);
    window.addEventListener('scroll', onScroll);
    return () => window.removeEventListener('scroll', onScroll);
  }, []);

  // Economic simulator specs
  const breeds = {
    angus: { name: t`Bò Black Angus (F1)`, base: 330, adg: 1.6, fcr: 6.3, price: 89000 },
    bbb: { name: t`Bò 3B (Blanc-Bleu-Belge)`, base: 340, adg: 1.65, fcr: 6.2, price: 88000 },
    brahman: { name: t`Brahman lai Sind`, base: 290, adg: 1.25, fcr: 6.9, price: 84000 },
  };

  const curBreed = breeds[activeBreed];
  const estWeight = Math.round(curBreed.base + growthDays * curBreed.adg);
  const totalGain = (growthDays * curBreed.adg).toFixed(1);
  const totalRev = (estWeight * curBreed.price).toLocaleString('vi-VN') + ' ₫';
  const estFeedCost =
    Math.round(growthDays * curBreed.adg * curBreed.fcr * 5800).toLocaleString('vi-VN') + ' ₫';
  const estNetProfit =
    (
      estWeight * curBreed.price -
      (curBreed.base * curBreed.price * 0.68 + growthDays * curBreed.adg * curBreed.fcr * 5800)
    ).toLocaleString('vi-VN') + ' ₫';

  return (
    <div
      className={`min-h-screen font-sans transition-colors duration-700 overflow-x-hidden ${
        isDark
          ? 'bg-night-900 text-mkt-snow selection:bg-mkt-lime selection:text-black'
          : 'bg-mkt-mist text-mkt-ink selection:bg-mkt-green selection:text-white'
      }`}
    >
      <style>{`
        /* Authentic Apple Optical Typography */
        .apple-headline {
          font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", "Inter", sans-serif;
          letter-spacing: -0.04em;
          line-height: 1.08;
        }
        .apple-subhead {
          font-family: -apple-system, BlinkMacSystemFont, "SF Pro Text", "Inter", sans-serif;
          letter-spacing: -0.015em;
          line-height: 1.5;
        }
        
        /* Masterclass Apple Bento Cards */
        .apple-card {
          background: white;
          border: 1px solid rgba(0, 0, 0, 0.08);
          border-radius: 32px;
          overflow: hidden;
          box-shadow: 0 4px 20px -2px rgba(0, 0, 0, 0.04);
          transition: all 0.45s cubic-bezier(0.16, 1, 0.3, 1);
        }
        .apple-card:hover {
          transform: translateY(-4px);
          box-shadow: 0 24px 48px -12px rgba(0, 0, 0, 0.12), 0 0 30px rgba(0, 135, 90, 0.12);
          border-color: rgba(0, 135, 90, 0.3);
        }

        .apple-card-dark {
          background: rgba(14, 28, 20, 0.75);
          backdrop-filter: blur(24px);
          border: 1px solid rgba(255, 255, 255, 0.09);
          border-radius: 32px;
          overflow: hidden;
          box-shadow: 0 10px 30px -5px rgba(0, 0, 0, 0.5);
          transition: all 0.45s cubic-bezier(0.16, 1, 0.3, 1);
        }
        .apple-card-dark:hover {
          border-color: rgba(163, 230, 53, 0.4);
          background: rgba(18, 38, 28, 0.9);
          transform: translateY(-4px);
          box-shadow: 0 25px 50px -10px rgba(0,0,0,0.7), 0 0 35px rgba(163, 230, 53, 0.2);
        }

        .glass-card-clean {
          background: rgba(255, 255, 255, 0.92);
          backdrop-filter: blur(20px);
          border: 1px solid rgba(255, 255, 255, 0.95);
          box-shadow: 0 15px 35px -5px rgba(0, 0, 0, 0.08);
        }
        .glass-forest {
          background: rgba(9, 21, 15, 0.78);
          backdrop-filter: blur(28px) saturate(190%);
          border: 1px solid rgba(255, 255, 255, 0.09);
        }

        /* Keyframes */
        @keyframes heroFadeInUp {
          0% {
            opacity: 0;
            transform: translateY(24px) scale(0.98);
          }
          100% {
            opacity: 1;
            transform: translateY(0) scale(1);
          }
        }
        @keyframes slowZoomKenBurns {
          0% { transform: scale(1); }
          50% { transform: scale(1.03) translate(-0.5%, -0.5%); }
          100% { transform: scale(1); }
        }
        @keyframes pulseGlowBlack {
          0%, 100% { box-shadow: 0 4px 14px rgba(0, 0, 0, 0.2); }
          50% { box-shadow: 0 8px 25px rgba(0, 0, 0, 0.35); }
        }
        @keyframes pulseGlowDark {
          0%, 100% { box-shadow: 0 0 20px rgba(163, 230, 53, 0.25); }
          50% { box-shadow: 0 0 45px rgba(163, 230, 53, 0.6); }
        }

        .animate-hero-bg {
          animation: slowZoomKenBurns 32s ease-in-out infinite;
        }
        .animate-entrance-1 {
          animation: heroFadeInUp 0.8s cubic-bezier(0.16, 1, 0.3, 1) both 0.05s;
        }
        .animate-entrance-2 {
          animation: heroFadeInUp 0.9s cubic-bezier(0.16, 1, 0.3, 1) both 0.2s;
        }
        .animate-entrance-3 {
          animation: heroFadeInUp 0.95s cubic-bezier(0.16, 1, 0.3, 1) both 0.35s;
        }
        .animate-entrance-4 {
          animation: heroFadeInUp 1.0s cubic-bezier(0.16, 1, 0.3, 1) both 0.5s;
        }
        .animate-entrance-5 {
          animation: heroFadeInUp 1.1s cubic-bezier(0.16, 1, 0.3, 1) both 0.65s;
        }
        .btn-black-glow {
          animation: pulseGlowBlack 3s ease-in-out infinite;
        }
        .btn-lime-glow {
          animation: pulseGlowDark 3s ease-in-out infinite;
        }
      `}</style>

      {/* ============ 1. TRANSLUCENT APPLE GLASS HEADER NAVBAR ============ */}
      <header
        className={`fixed top-0 left-0 w-full z-50 h-16 flex items-center border-b transition-[background-color,border-color,box-shadow,backdrop-filter] duration-500 ease-out ${
          scrolled
            ? isDark
              ? 'bg-night-900/85 backdrop-blur-2xl border-white/10 shadow-2xl shadow-black/40'
              : 'bg-white/80 backdrop-blur-2xl border-neutral-200/80 shadow-sm'
            : isDark
              ? 'bg-transparent backdrop-blur-none border-transparent shadow-none'
              : 'bg-transparent backdrop-blur-none border-transparent shadow-none'
        }`}
      >
        <div className="mx-auto flex w-full max-w-[1600px] items-center justify-between gap-6 px-4 sm:px-6 lg:px-8">
          {/* Brand Logo */}
          <a href="#overview" className="flex items-center gap-3 group cursor-pointer">
            <div
              className={`w-9 h-9 rounded-xl overflow-hidden flex items-center justify-center transition-transform group-hover:scale-105 shadow-md bg-white border ${
                isDark
                  ? 'border-mkt-lime/40 shadow-mkt-lime/20'
                  : 'border-mkt-green/30 shadow-emerald-600/20'
              }`}
            >
              <CowHeadIcon className="w-full h-full object-cover" />
            </div>
            <div>
              <span
                className={`font-bold text-[17px] tracking-tight ${isDark ? 'text-white' : 'text-white md:text-mkt-ink'}`}
              >
                SmartCattle
              </span>
              <span
                className={`block text-[9.5px] font-mono -mt-1 font-semibold tracking-wider ${
                  isDark ? 'text-mkt-lime' : 'text-mkt-green'
                }`}
              >
                AGRITECH OS
              </span>
            </div>
          </a>

          {/* Navigation Links (Apple Style Clean Typography & Smooth Transitions) */}
          <nav
            className={`hidden min-w-0 flex-1 items-center justify-center gap-4 text-[13px] font-medium transition-colors lg:gap-5 xl:flex 2xl:gap-7 ${
              isDark ? 'text-neutral-300' : 'text-neutral-800 font-semibold'
            }`}
          >
            <a
              href="#overview"
              className={`whitespace-nowrap rounded-full px-3 py-1 transition-all duration-300 ${
                isDark
                  ? 'text-mkt-lime bg-white/5 font-semibold'
                  : 'text-mkt-green bg-emerald-500/10 font-bold'
              }`}
            >
              {t`Trang chủ`}
            </a>
            <a
              href="#solutions"
              className={`whitespace-nowrap px-2 py-1 transition-colors ${isDark ? 'hover:text-mkt-lime' : 'hover:text-mkt-green'}`}
            >
              {t`Giải pháp`}
            </a>
            <a
              href="#technology"
              className={`whitespace-nowrap px-2 py-1 transition-colors ${isDark ? 'hover:text-mkt-lime' : 'hover:text-mkt-green'}`}
            >
              {t`Công nghệ AI`}
            </a>
            <a
              href="#simulator"
              className={`whitespace-nowrap px-2 py-1 transition-colors ${isDark ? 'hover:text-mkt-lime' : 'hover:text-mkt-green'}`}
            >
              {t`Dự toán tăng trọng`}
            </a>
            <a
              href="#field-app"
              className={`whitespace-nowrap px-2 py-1 transition-colors ${isDark ? 'hover:text-mkt-lime' : 'hover:text-mkt-green'}`}
            >
              {t`App thực địa`}
            </a>
            <a
              href="#pricing"
              className={`whitespace-nowrap px-2 py-1 transition-colors ${isDark ? 'hover:text-mkt-lime' : 'hover:text-mkt-green'}`}
            >
              {t`Bảng giá`}
            </a>
          </nav>

          {/* Right Actions: Theme Toggle + Login + CTA */}
          <div className="hidden shrink-0 items-center gap-2 xl:flex 2xl:gap-3">
            <LanguageSwitcher variant="landing" isDark={isDark} />

            {/* Theme Toggle Button */}
            <button
              onClick={() => setIsDark(!isDark)}
              className={`p-2 rounded-full border transition-all flex items-center justify-center ${
                isDark
                  ? 'bg-white/10 border-white/20 text-yellow-300 hover:bg-white/20'
                  : 'bg-white border-neutral-300 text-neutral-800 hover:bg-neutral-100 shadow-sm'
              }`}
              aria-label={isDark ? t`Chuyển sang giao diện sáng` : t`Chuyển sang giao diện tối`}
              title={isDark ? t`Chuyển sang giao diện sáng` : t`Chuyển sang giao diện tối`}
            >
              {isDark ? <Sun className="w-4 h-4" /> : <Moon className="w-4 h-4" />}
            </button>

            <Link
              to="/login"
              className={`text-[13px] font-semibold px-3 py-2 transition-colors ${
                isDark ? 'text-zinc-300 hover:text-white' : 'text-zinc-700 hover:text-black'
              }`}
            >
              {t`Đăng nhập`}
            </Link>

            <a
              href="#pricing"
              className={`text-[13px] font-bold rounded-full px-5 py-2.5 transition-all flex items-center gap-1.5 shadow-lg hover:scale-105 active:scale-95 ${
                isDark
                  ? 'bg-mkt-lime hover:bg-mkt-lime-soft text-night-900 shadow-mkt-lime/25'
                  : 'bg-black hover:bg-neutral-800 text-white shadow-black/20'
              }`}
            >
              {t`Dùng thử ngay`} <ArrowRight className="w-3.5 h-3.5" />
            </a>
          </div>

          {/* Mobile Menu Button */}
          <div className="flex items-center gap-2 xl:hidden">
            <LanguageSwitcher variant="landing" isDark={isDark} />
            <button
              onClick={() => setIsDark(!isDark)}
              aria-label={isDark ? t`Chuyển sang giao diện sáng` : t`Chuyển sang giao diện tối`}
              className="p-1.5 rounded-full border border-neutral-300 text-neutral-800 bg-white"
            >
              {isDark ? (
                <Sun className="w-4 h-4 text-yellow-400" />
              ) : (
                <Moon className="w-4 h-4 text-neutral-800" />
              )}
            </button>
            <button
              onClick={() => setMobileOpen(!mobileOpen)}
              aria-label={mobileOpen ? t`Đóng menu` : t`Mở menu`}
              aria-expanded={mobileOpen}
              className={`p-2 ${isDark ? 'text-white' : 'text-black'}`}
            >
              {mobileOpen ? <X className="w-6 h-6" /> : <Menu className="w-6 h-6" />}
            </button>
          </div>
        </div>

        {mobileOpen && (
          <div
            className={`absolute left-2 right-2 top-[calc(100%+0.75rem)] rounded-[28px] border p-3 text-sm shadow-2xl shadow-black/20 backdrop-blur-3xl backdrop-saturate-150 xl:hidden sm:left-4 sm:right-4 ${
              isDark
                ? 'border-white/10 bg-night-850/95 text-white shadow-black/50'
                : 'border-white/80 bg-white/[0.96] text-neutral-800 shadow-neutral-900/15'
            }`}
          >
            <div
              className={`px-3 pb-2 pt-1 text-[10px] font-bold uppercase tracking-[0.18em] ${isDark ? 'text-emerald-300/70' : 'text-emerald-700/70'}`}
            >
              {t`Điều hướng`}
            </div>
            <div className="space-y-1">
              <a
                href="#overview"
                onClick={() => setMobileOpen(false)}
                className={`block rounded-2xl px-3.5 py-3 font-semibold transition-colors ${isDark ? 'bg-white/10 text-white' : 'bg-emerald-500/10 text-emerald-800'}`}
              >
                {t`Trang chủ`}
              </a>
              <a
                href="#solutions"
                onClick={() => setMobileOpen(false)}
                className="block rounded-2xl px-3.5 py-3 transition-colors hover:bg-black/5 dark:hover:bg-white/10"
              >
                {t`Giải pháp`}
              </a>
              <a
                href="#technology"
                onClick={() => setMobileOpen(false)}
                className="block rounded-2xl px-3.5 py-3 transition-colors hover:bg-black/5 dark:hover:bg-white/10"
              >
                {t`Công nghệ AI`}
              </a>
              <a
                href="#simulator"
                onClick={() => setMobileOpen(false)}
                className="block rounded-2xl px-3.5 py-3 transition-colors hover:bg-black/5 dark:hover:bg-white/10"
              >
                {t`Dự toán tăng trọng`}
              </a>
              <a
                href="#field-app"
                onClick={() => setMobileOpen(false)}
                className="block rounded-2xl px-3.5 py-3 transition-colors hover:bg-black/5 dark:hover:bg-white/10"
              >
                {t`App thực địa`}
              </a>
              <a
                href="#pricing"
                onClick={() => setMobileOpen(false)}
                className="block rounded-2xl px-3.5 py-3 transition-colors hover:bg-black/5 dark:hover:bg-white/10"
              >
                {t`Bảng giá`}
              </a>
            </div>
            <div
              className={`mt-2 flex flex-col gap-2 border-t px-1 pt-3 sm:flex-row sm:items-center sm:justify-between ${isDark ? 'border-white/10' : 'border-black/10'}`}
            >
              <Link
                to="/login"
                onClick={() => setMobileOpen(false)}
                className={`rounded-2xl px-3.5 py-3 font-semibold transition-colors ${isDark ? 'text-emerald-300 hover:bg-white/10' : 'text-emerald-700 hover:bg-emerald-500/10'}`}
              >
                {t`Đăng nhập`}
              </Link>
              <Link
                to="/register"
                onClick={() => setMobileOpen(false)}
                className={`flex items-center justify-center gap-2 rounded-2xl px-4 py-3 font-bold shadow-lg transition-transform active:scale-[0.98] ${isDark ? 'bg-mkt-lime text-night-900 shadow-mkt-lime/20' : 'bg-black text-white shadow-black/15'}`}
              >
                {t`Tạo trang trại`} <ArrowRight className="h-4 w-4" />
              </Link>
            </div>
          </div>
        )}
      </header>

      {/* ============ 2. HERO SECTION ============ */}
      <section
        id="overview"
        className="relative min-h-[100svh] flex flex-col justify-between pt-28 sm:pt-36 pb-8 sm:pb-12 px-6 overflow-hidden isolate"
      >
        {/* Full-Bleed Background Images */}
        <div className="absolute inset-0 z-0 overflow-hidden pointer-events-none">
          {/* Light Mode Photo (Daylight Morning Ranch, Crisp, Engineer on Right) */}
          <img
            src={heroLightImg}
            alt={t`Kỹ sư nông nghiệp quản lý trang trại bò thịt ban ngày`}
            className={`absolute inset-0 hidden w-full h-full object-cover object-center animate-hero-bg will-change-transform transition-opacity duration-700 md:block ${
              isDark ? 'opacity-0' : 'opacity-100'
            }`}
          />

          {/* Dark Mode Photo (Sunset Ranch, Deep Forest Shadows) */}
          <img
            src={heroDarkImg}
            alt={t`Kỹ sư nông nghiệp quản lý trang trại bò thịt hoàng hôn`}
            className={`absolute inset-0 hidden w-full h-full object-cover object-center animate-hero-bg will-change-transform transition-opacity duration-700 md:block ${
              isDark ? 'opacity-100' : 'opacity-0'
            }`}
          />

          <img
            src={heroDarkImg}
            alt={t`Toàn cảnh trang trại bò thịt lúc hoàng hôn`}
            className="absolute inset-0 block h-full w-full object-cover object-[68%_center] md:hidden"
          />

          {/* Dark Mode Shadow Overlay */}
          <div
            className={`absolute inset-0 transition-opacity duration-700 pointer-events-none ${
              isDark ? 'opacity-100' : 'opacity-0'
            }`}
          >
            <div className="absolute inset-0 bg-gradient-to-r from-night-900 via-night-900/85 to-transparent lg:w-[60%]" />
            <div className="absolute inset-0 bg-gradient-to-t from-night-900 via-transparent to-black/40" />
          </div>

          {/* Mobile reading veil keeps hero copy legible over the photo crop. */}
          <div className="absolute inset-0 pointer-events-none bg-gradient-to-r from-night-900/90 via-night-900/55 to-transparent md:hidden" />
        </div>

        {/* Hero Content Container — Placed on the Left */}
        <div className="max-w-[1240px] mx-auto w-full my-auto relative z-20">
          <div className="max-w-[22rem] sm:max-w-2xl">
            {/* Eyebrow Tag */}
            <div
              className={`animate-entrance-1 inline-flex max-w-full items-center gap-2 rounded-full px-3 py-1.5 text-[10px] font-semibold uppercase tracking-[0.12em] shadow-sm border transition-colors sm:px-3.5 sm:text-xs sm:tracking-wider mb-4 sm:mb-6 ${
                isDark
                  ? 'bg-night-650/90 border-night-500 text-mkt-lime'
                  : 'bg-white/90 border-emerald-200 text-mkt-green shadow-md backdrop-blur-md'
              }`}
            >
              <Sparkles
                className={`h-3.5 w-3.5 shrink-0 animate-pulse ${isDark ? 'text-mkt-lime' : 'text-mkt-green'}`}
              />
              <span className="truncate sm:whitespace-normal">
                {t`GIẢI PHÁP SỐ HÓA TRANG TRẠI BÒ THỊT TOÀN DIỆN`}
              </span>
            </div>

            {/* Master Heading */}
            <h1 className="animate-entrance-2 apple-headline mb-4 text-[2.75rem] leading-[0.98] tracking-tight sm:mb-6 sm:text-6xl md:text-7xl">
              <span
                className={`block ${isDark ? 'text-white drop-shadow-2xl' : 'text-white drop-shadow-2xl md:text-mkt-black md:drop-shadow-sm'}`}
              >
                {t`Nuôi bò thịt.`}
              </span>
              <span
                className={`block ${
                  isDark
                    ? 'text-mkt-lime drop-shadow-[0_0_35px_rgba(163,230,53,0.4)]'
                    : 'text-mkt-green font-extrabold drop-shadow-sm'
                }`}
              >
                {t`Nghĩ ít hơn.`}
              </span>
            </h1>

            {/* Subheading */}
            <p
              className={`animate-entrance-3 apple-subhead mb-6 max-w-xl text-[15px] leading-relaxed sm:mb-9 sm:text-lg ${
                isDark
                  ? 'text-neutral-200 drop-shadow'
                  : 'text-white font-semibold drop-shadow-2xl md:text-neutral-900 md:drop-shadow-sm'
              }`}
            >
              {t`Quản lý toàn bộ đàn, từng khu chuồng, từng con bò — với AI phát hiện bệnh da chính xác 98.2%, ngay trên điện thoại của bạn.`}
            </p>

            {/* Action Buttons */}
            <div className="animate-entrance-4 mb-7 flex flex-wrap items-center gap-3 sm:mb-12 sm:gap-4">
              <a
                href="#pricing"
                className={`flex items-center gap-2 rounded-full px-6 py-3 text-[13px] font-bold shadow-xl transition-all hover:scale-105 active:scale-95 sm:px-8 sm:py-3.5 sm:text-sm ${
                  isDark
                    ? 'btn-lime-glow bg-mkt-lime hover:bg-mkt-lime-soft text-night-900 shadow-mkt-lime/30'
                    : 'btn-black-glow bg-black hover:bg-neutral-800 text-white shadow-black/30'
                }`}
              >
                {t`Khám phá giải pháp`} <ArrowRight className="w-4 h-4" />
              </a>
              <a
                href="#technology"
                className={`flex items-center gap-2 rounded-full border px-5 py-3 text-[13px] font-semibold backdrop-blur-md transition-all hover:scale-105 active:scale-95 sm:px-6 sm:py-3.5 sm:text-sm ${
                  isDark
                    ? 'text-white hover:bg-white/15 bg-white/10 border-white/20'
                    : 'text-neutral-900 hover:bg-white bg-white/90 border-neutral-300 shadow-md'
                }`}
              >
                <Play
                  className={`w-4 h-4 ${isDark ? 'fill-white text-white' : 'fill-neutral-900 text-neutral-900'}`}
                />{' '}
                {t`Xem video giới thiệu`}
              </a>
            </div>

            {/* 4-Column Stat Glass Bar */}
            <div
              className={`animate-entrance-5 max-w-xl rounded-3xl p-4 transition-all sm:p-6 ${
                isDark
                  ? 'glass-forest border border-white/10 shadow-2xl'
                  : 'glass-card-clean shadow-xl'
              }`}
            >
              <div className="grid grid-cols-2 gap-x-4 gap-y-3 sm:grid-cols-4 sm:gap-4">
                <div className="transition-transform hover:scale-105">
                  <div
                    className={`text-xl sm:text-2xl font-bold font-display ${isDark ? 'text-white' : 'text-mkt-black'}`}
                  >
                    25K+
                  </div>
                  <div
                    className={`text-[11px] mt-0.5 ${isDark ? 'text-neutral-300' : 'text-neutral-600 font-semibold'}`}
                  >
                    {t`Đầu bò quản lý`}
                  </div>
                </div>
                <div className="transition-transform hover:scale-105">
                  <div
                    className={`text-xl sm:text-2xl font-bold font-display ${isDark ? 'text-white' : 'text-mkt-black'}`}
                  >
                    1.2M+
                  </div>
                  <div
                    className={`text-[11px] mt-0.5 ${isDark ? 'text-neutral-300' : 'text-neutral-600 font-semibold'}`}
                  >
                    {t`Kg thịt xuất bán`}
                  </div>
                </div>
                <div className="transition-transform hover:scale-105">
                  <div
                    className={`text-xl sm:text-2xl font-bold font-display ${
                      isDark ? 'text-mkt-lime' : 'text-mkt-green'
                    }`}
                  >
                    +1.60kg
                  </div>
                  <div
                    className={`text-[11px] mt-0.5 ${isDark ? 'text-neutral-300' : 'text-neutral-600 font-semibold'}`}
                  >
                    {t`ADG Tăng trọng/ngày`}
                  </div>
                </div>
                <div className="transition-transform hover:scale-105">
                  <div
                    className={`text-xl sm:text-2xl font-bold font-display ${
                      isDark ? 'text-mkt-lime' : 'text-mkt-green'
                    }`}
                  >
                    98.2%
                  </div>
                  <div
                    className={`text-[11px] mt-0.5 ${isDark ? 'text-neutral-300' : 'text-neutral-600 font-semibold'}`}
                  >
                    {t`Độ chính xác AI`}
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>

        {/* Scroll To Explore Indicator */}
        <div className="max-w-[1240px] mx-auto w-full flex flex-col items-center justify-center text-xs font-mono z-20 pt-4">
          <div
            className={`flex flex-col items-center gap-1.5 cursor-pointer ${isDark ? 'text-neutral-300' : 'text-neutral-800'}`}
          >
            <div
              className={`w-5 h-8 rounded-full border-2 flex items-start justify-center p-1 ${isDark ? 'border-white/30' : 'border-neutral-500 bg-white/60 shadow-sm'}`}
            >
              <div
                className={`w-1 h-2 rounded-full animate-bounce ${isDark ? 'bg-mkt-lime' : 'bg-mkt-green'}`}
              />
            </div>
            <span
              className={`text-[11px] tracking-wider font-semibold ${isDark ? 'text-neutral-400' : 'text-neutral-800'}`}
            >
              {t`Cuộn để khám phá`}
            </span>
          </div>
        </div>
      </section>

      {/* ============ 3. SECTION: 3D SEAMLESS CANVAS SHOWCASE (LIGHT & DARK DYNAMIC) ============ */}
      <section
        id="solutions"
        className={`py-28 px-6 border-t transition-colors duration-700 relative overflow-hidden isolate ${
          isDark
            ? 'border-night-550 bg-night-900 text-white'
            : 'border-neutral-200/80 bg-mkt-mist text-mkt-black'
        }`}
      >
        {/* Ambient Spatial Spotlight on Common Ground */}
        <div
          className={`absolute top-1/3 left-1/2 -translate-x-1/2 w-[900px] h-[500px] rounded-full blur-[140px] pointer-events-none transition-opacity duration-700 ${
            isDark ? 'bg-emerald-500/10 opacity-100' : 'bg-emerald-400/15 opacity-80'
          }`}
        />

        <div className="max-w-[1240px] mx-auto relative z-10">
          {/* Section Eyebrow & Master Title */}
          <div className="text-center max-w-3xl mx-auto mb-20">
            <div
              className={`inline-flex items-center gap-2 px-4 py-1.5 rounded-full text-xs font-mono font-bold uppercase tracking-widest mb-4 transition-colors ${
                isDark
                  ? 'text-mkt-lime bg-night-600 border border-night-450 shadow-lg shadow-black/40'
                  : 'text-mkt-green bg-emerald-50 border border-emerald-200 shadow-sm'
              }`}
            >
              <Sparkles className="w-3.5 h-3.5" /> {t`HỆ SINH THÁI AGRITECH 4.0`}
            </div>
            <h2 className="apple-headline text-3xl sm:text-5xl md:text-6xl tracking-tight mb-4">
              {t`Quản lý Thông minh.`}
              <br />
              <span
                className={
                  isDark
                    ? 'text-mkt-lime drop-shadow-[0_0_35px_rgba(163,230,53,0.3)]'
                    : 'text-mkt-green'
                }
              >
                {t`Chuẩn hóa từng cá thể.`}
              </span>
            </h2>
            <p
              className={`apple-subhead text-sm sm:text-base max-w-2xl mx-auto ${isDark ? 'text-neutral-300' : 'text-mkt-muted'}`}
            >
              {t`Nền tảng số hóa quản trị trang trại bò thịt toàn diện: Kết hợp Web Admin dành cho Chủ trại (Quản lý đàn bò, phân quyền trại viên, báo cáo tăng trọng) và Ứng dụng thực địa Offline-first.`}
            </p>
          </div>

          {/* ============ TOP HERO 3D SPLIT: FLOATING AI CAMERA SCANNER ON COMMON GROUND ============ */}
          <div
            className={`rounded-[36px] p-6 sm:p-10 mb-10 transition-all duration-500 border ${
              isDark
                ? 'bg-night-850/80 border-white/10 shadow-[0_25px_60px_-15px_rgba(0,0,0,0.8)] backdrop-blur-2xl hover:border-emerald-500/30'
                : 'bg-white border-black/[0.08] shadow-[0_20px_50px_-15px_rgba(0,0,0,0.08)] hover:shadow-[0_30px_60px_-15px_rgba(0,135,90,0.15)] hover:border-emerald-500/30'
            }`}
          >
            <div className="grid grid-cols-1 lg:grid-cols-[1.15fr_0.85fr] gap-10 items-center overflow-hidden">
              {/* Left: 3D Floating Cinematic AI Cow Scan Viewport */}
              <Reveal direction="left">
                <div
                  className={`rounded-[28px] overflow-hidden relative group transition-transform duration-700 hover:scale-[1.015] shadow-2xl border ${
                    isDark ? 'border-white/15 bg-black' : 'border-black/10 bg-neutral-100'
                  }`}
                >
                  <img
                    src={bentoCowScanImg}
                    alt={t`AI Chẩn đoán sức khỏe bò thịt qua camera`}
                    className="w-full h-[280px] sm:h-[380px] object-cover object-center group-hover:scale-105 transition-transform duration-700 block"
                  />
                  <div className="absolute top-4 left-4 bg-black/75 backdrop-blur-md px-3.5 py-1.5 rounded-xl border border-white/20 text-xs font-mono text-mkt-lime flex items-center gap-2 shadow-lg">
                    <Camera className="w-3.5 h-3.5" /> {t`Camera Lô A1 · Live Stream 60 FPS`}
                  </div>
                </div>
              </Reveal>

              {/* Right: Editorial Typography & 3D Floating Metric Pills */}
              <Reveal direction="right">
                <div>
                  <span
                    className={`text-xs font-mono font-bold uppercase tracking-wider flex items-center gap-2 mb-3 ${
                      isDark ? 'text-mkt-lime' : 'text-mkt-green'
                    }`}
                  >
                    <span
                      className={`w-2 h-2 rounded-full animate-ping ${isDark ? 'bg-mkt-lime' : 'bg-mkt-green'}`}
                    />
                    Computer Vision & Deep Learning
                  </span>
                  <h3
                    className={`apple-headline text-2xl sm:text-4xl mb-4 ${isDark ? 'text-white' : 'text-mkt-black'}`}
                  >
                    {t`Thị giác AI Tầm soát Bệnh da Liễu`}
                  </h3>
                  <p
                    className={`apple-subhead text-sm mb-8 leading-relaxed ${isDark ? 'text-neutral-300' : 'text-mkt-muted'}`}
                  >
                    {t`Chẩn đoán tự động không chạm trong 142ms: Phát hiện sớm 98.2% dấu hiệu bệnh viêm da nổi cục (LSD), lở mồm long móng ngay trên đồng cỏ và trong chuồng.`}
                  </p>

                  {/* 3 Metric Pills */}
                  <div
                    className={`grid grid-cols-3 gap-3 pt-6 border-t ${isDark ? 'border-white/10' : 'border-neutral-200'}`}
                  >
                    <div
                      className={`p-3.5 rounded-2xl text-center border transition-all ${
                        isDark ? 'bg-black/40 border-white/5' : 'bg-neutral-50 border-neutral-200'
                      }`}
                    >
                      <div
                        className={`text-xl font-bold font-mono ${isDark ? 'text-mkt-lime' : 'text-mkt-green'}`}
                      >
                        98.2%
                      </div>
                      <div
                        className={`text-[11px] mt-0.5 ${isDark ? 'text-neutral-400' : 'text-neutral-500 font-semibold'}`}
                      >
                        {t`Độ tin cậy`}
                      </div>
                    </div>
                    <div
                      className={`p-3.5 rounded-2xl text-center border transition-all ${
                        isDark ? 'bg-black/40 border-white/5' : 'bg-neutral-50 border-neutral-200'
                      }`}
                    >
                      <div
                        className={`text-xl font-bold font-mono ${isDark ? 'text-white' : 'text-mkt-black'}`}
                      >
                        142ms
                      </div>
                      <div
                        className={`text-[11px] mt-0.5 ${isDark ? 'text-neutral-400' : 'text-neutral-500 font-semibold'}`}
                      >
                        {t`Tốc độ xử lý`}
                      </div>
                    </div>
                    <div
                      className={`p-3.5 rounded-2xl text-center border transition-all ${
                        isDark ? 'bg-black/40 border-white/5' : 'bg-neutral-50 border-neutral-200'
                      }`}
                    >
                      <div
                        className={`text-xl font-bold font-mono ${isDark ? 'text-emerald-400' : 'text-mkt-green'}`}
                      >
                        100%
                      </div>
                      <div
                        className={`text-[11px] mt-0.5 ${isDark ? 'text-neutral-400' : 'text-neutral-500 font-semibold'}`}
                      >
                        {t`Không chạm`}
                      </div>
                    </div>
                  </div>
                </div>
              </Reveal>
            </div>
          </div>

          {/* ============ BOTTOM FEATURE TRIO: 3 FLOATING 3D PEDESTALS ON COMMON GROUND ============ */}
          <div className="grid grid-cols-1 md:grid-cols-3 gap-6">
            {/* Pod 1: Thẻ tai RFID Smart Tag */}
            <Reveal direction="left" delay={100}>
              <div
                className={`h-full rounded-[32px] p-6 flex flex-col justify-between group hover:-translate-y-2 transition-all duration-500 border ${
                  isDark
                    ? 'bg-night-850/80 border-white/10 shadow-[0_15px_35px_-5px_rgba(0,0,0,0.6)] hover:border-mkt-lime/40'
                    : 'bg-white border-black/[0.08] shadow-[0_15px_35px_-5px_rgba(0,0,0,0.06)] hover:shadow-[0_25px_50px_-10px_rgba(0,135,90,0.15)] hover:border-emerald-500/30'
                }`}
              >
                <div>
                  <div
                    className={`rounded-[24px] overflow-hidden relative mb-5 border shadow-md ${
                      isDark ? 'border-white/10 bg-black/40' : 'border-neutral-200 bg-neutral-100'
                    }`}
                  >
                    <img
                      src={bentoRfidTagImg}
                      alt={t`Thẻ tai điện tử thông minh RFID cho bò thịt`}
                      className="w-full h-[200px] object-cover object-center group-hover:scale-105 transition-transform duration-700 block"
                    />
                    <div className="absolute bottom-3 left-3 right-3 bg-black/75 backdrop-blur-md px-3 py-1.5 rounded-xl border border-white/15 flex items-center justify-between text-[11px] font-mono text-white shadow-lg">
                      <span className="font-bold text-amber-300">#TRAC-34810</span>
                      <span className="text-emerald-400">{t`Đã Tiêm LMLM`}</span>
                    </div>
                  </div>

                  <div
                    className={`flex items-center gap-2 text-xs font-mono font-bold uppercase mb-1 ${
                      isDark ? 'text-mkt-lime' : 'text-mkt-green'
                    }`}
                  >
                    <span
                      className={`w-1.5 h-1.5 rounded-full ${isDark ? 'bg-mkt-lime' : 'bg-mkt-green'}`}
                    />
                    Smart RFID · 134.2 kHz
                  </div>
                  <h4
                    className={`apple-headline text-xl mb-2 ${isDark ? 'text-white' : 'text-mkt-black'}`}
                  >
                    {t`Thẻ tai RFID & Gia phả`}
                  </h4>
                  <p
                    className={`apple-subhead text-xs ${isDark ? 'text-neutral-300' : 'text-mkt-muted'}`}
                  >
                    {t`Quét NFC / RFID 1 chạm để tra cứu phả hệ 3 đời, cân nặng và nhật ký tiêm phòng.`}
                  </p>
                </div>
              </div>
            </Reveal>

            {/* Pod 2: Quản lý Trại viên & Phân quyền Ô Chuồng (UC-07) */}
            <Reveal direction="bottom" delay={200}>
              <div
                className={`h-full rounded-[32px] p-6 flex flex-col justify-between group hover:-translate-y-2 transition-all duration-500 border ${
                  isDark
                    ? 'bg-night-850/80 border-white/10 shadow-[0_15px_35px_-5px_rgba(0,0,0,0.6)] hover:border-mkt-lime/40'
                    : 'bg-white border-black/[0.08] shadow-[0_15px_35px_-5px_rgba(0,0,0,0.06)] hover:shadow-[0_25px_50px_-10px_rgba(0,135,90,0.15)] hover:border-emerald-500/30'
                }`}
              >
                <div>
                  <div
                    className={`rounded-[24px] overflow-hidden relative mb-5 border shadow-md ${
                      isDark ? 'border-white/10 bg-black/40' : 'border-neutral-200 bg-neutral-100'
                    }`}
                  >
                    <img
                      src={bentoStaffManagementImg}
                      alt={t`Giao diện Web Admin quản lý trại viên và phân công chuồng nuôi`}
                      className="w-full h-[200px] object-cover object-center group-hover:scale-105 transition-transform duration-700 block"
                    />
                    <div className="absolute bottom-3 left-3 right-3 bg-black/75 backdrop-blur-md px-3 py-1.5 rounded-xl border border-white/15 flex items-center justify-between text-[11px] font-mono text-white shadow-lg">
                      <span className="font-bold text-emerald-300">{t`5 Trại viên`}</span>
                      <span
                        className={`font-bold ${isDark ? 'text-mkt-lime' : 'text-emerald-400'}`}
                      >
                        {t`Đang trực 100%`}
                      </span>
                    </div>
                  </div>

                  <div
                    className={`flex items-center gap-2 text-xs font-mono font-bold uppercase mb-1 ${
                      isDark ? 'text-mkt-lime' : 'text-mkt-green'
                    }`}
                  >
                    <span
                      className={`w-1.5 h-1.5 rounded-full ${isDark ? 'bg-mkt-lime' : 'bg-mkt-green'}`}
                    />
                    {t`Quản trị Nhân sự Trang trại`}
                  </div>
                  <h4
                    className={`apple-headline text-xl mb-2 ${isDark ? 'text-white' : 'text-mkt-black'}`}
                  >
                    {t`Quản lý Trại viên & Phân quyền`}
                  </h4>
                  <p
                    className={`apple-subhead text-xs ${isDark ? 'text-neutral-300' : 'text-mkt-muted'}`}
                  >
                    {t`Cấp tài khoản, phân chia ô chuồng và giám sát tiến độ ca trực của từng công nhân theo thời gian thực.`}
                  </p>
                </div>
              </div>
            </Reveal>

            {/* Pod 3: Dự báo Điểm rơi Xuất chuồng */}
            <Reveal direction="right" delay={300}>
              <div
                className={`h-full rounded-[32px] p-6 flex flex-col justify-between group hover:-translate-y-2 transition-all duration-500 border ${
                  isDark
                    ? 'bg-night-850/80 border-white/10 shadow-[0_15px_35px_-5px_rgba(0,0,0,0.6)] hover:border-mkt-lime/40'
                    : 'bg-white border-black/[0.08] shadow-[0_15px_35px_-5px_rgba(0,0,0,0.06)] hover:shadow-[0_25px_50px_-10px_rgba(0,135,90,0.15)] hover:border-emerald-500/30'
                }`}
              >
                <div>
                  <div
                    className={`rounded-[24px] overflow-hidden relative mb-5 border shadow-md ${
                      isDark ? 'border-white/10 bg-black/40' : 'border-neutral-200 bg-neutral-100'
                    }`}
                  >
                    <img
                      src={bentoProfitCurveImg}
                      alt={t`Dashboard iPad dự báo tăng trọng và lợi nhuận trang trại bò`}
                      className="w-full h-[200px] object-cover object-center group-hover:scale-105 transition-transform duration-700 block"
                    />
                    <div className="absolute bottom-3 left-3 right-3 bg-black/75 backdrop-blur-md px-3 py-1.5 rounded-xl border border-white/15 flex items-center justify-between text-[11px] font-mono text-white shadow-lg">
                      <span className="font-bold text-mkt-lime">{t`+34.8% LỢI NHUẬN`}</span>
                      <span className="text-neutral-300">585kg</span>
                    </div>
                  </div>

                  <div
                    className={`flex items-center gap-2 text-xs font-mono font-bold uppercase mb-1 ${
                      isDark ? 'text-mkt-lime' : 'text-mkt-green'
                    }`}
                  >
                    <span
                      className={`w-1.5 h-1.5 rounded-full ${isDark ? 'bg-mkt-lime' : 'bg-mkt-green'}`}
                    />
                    Growth Analytics
                  </div>
                  <h4
                    className={`apple-headline text-xl mb-2 ${isDark ? 'text-white' : 'text-mkt-black'}`}
                  >
                    {t`Dự báo Điểm rơi Xuất chuồng`}
                  </h4>
                  <p
                    className={`apple-subhead text-xs ${isDark ? 'text-neutral-300' : 'text-mkt-muted'}`}
                  >
                    {t`Thuật toán máy học phân tích điểm rơi chi phí thức ăn và giá thịt để đạt lợi nhuận ròng tối đa.`}
                  </p>
                </div>
              </div>
            </Reveal>
          </div>
        </div>
      </section>

      {/* ============ 4. SECTION: OUR TECHNOLOGY — FEATURING PASTURE AI SCANNER ============ */}
      <section
        id="technology"
        className={`py-24 px-6 border-t transition-colors duration-700 overflow-hidden ${
          isDark ? 'border-night-550 bg-night-900' : 'border-neutral-200 bg-mkt-mist'
        }`}
      >
        <div className="max-w-[1240px] mx-auto">
          <div className="grid grid-cols-1 lg:grid-cols-[0.85fr_1.15fr] gap-12 items-center">
            {/* Left Text */}
            <Reveal direction="left">
              <div>
                <span
                  className={`text-xs font-mono uppercase tracking-wider font-semibold mb-2 block ${
                    isDark ? 'text-mkt-lime' : 'text-mkt-green'
                  }`}
                >
                  {t`NỀN TẢNG CÔNG NGHỆ THỊ GIÁC AI`}
                </span>
                <h2
                  className={`apple-headline text-3xl sm:text-4xl md:text-5xl mb-6 ${isDark ? 'text-white' : 'text-mkt-ink'}`}
                >
                  {t`Nhận diện từng cá thể.`}
                  <br />
                  {t`Chẩn đoán từng pixel.`}
                </h2>
                <p
                  className={`apple-subhead text-sm sm:text-base mb-8 ${isDark ? 'text-neutral-300' : 'text-neutral-600'}`}
                >
                  {t`Mô hình học sâu (Deep Learning) bóc tách chính xác tổn thương da, giám sát sức khỏe toàn đàn và tự động ước tính trọng lượng xuất chuồng trực tiếp trên đồng cỏ.`}
                </p>

                <div className="space-y-4 mb-8">
                  {[
                    t`Giám sát đàn bò trên đồng cỏ tự nhiên qua camera AI`,
                    t`Phát hiện sớm 98.1% bệnh da liễu và tổn thương biểu bì`,
                    t`Dự báo chính xác trọng lượng xuất chuồng và ADG tăng trọng`,
                    t`Đồng bộ liên tục về hệ thống quản lý trung tâm`,
                  ].map((item, i) => (
                    <div key={i} className="flex items-center gap-3">
                      <div
                        className={`w-5 h-5 rounded-full flex items-center justify-center shrink-0 shadow-sm ${
                          isDark ? 'bg-mkt-lime text-black' : 'bg-mkt-green text-white'
                        }`}
                      >
                        <Check className="w-3.5 h-3.5 stroke-[3]" />
                      </div>
                      <span
                        className={`text-xs sm:text-sm ${isDark ? 'text-neutral-200' : 'text-neutral-700'}`}
                      >
                        {item}
                      </span>
                    </div>
                  ))}
                </div>

                <a
                  href="#simulator"
                  className={`inline-flex items-center gap-2 text-xs font-bold px-6 py-3 rounded-full transition-all shadow-lg hover:scale-105 ${
                    isDark
                      ? 'bg-mkt-lime hover:bg-mkt-lime-soft text-black shadow-mkt-lime/20'
                      : 'bg-black hover:bg-neutral-800 text-white shadow-black/20'
                  }`}
                >
                  {t`Trải nghiệm mô phỏng tăng trọng`} <ArrowRight className="w-3.5 h-3.5" />
                </a>
              </div>
            </Reveal>

            {/* Right Side: 3D Floating Pasture AI Scanner (Cybernetic Laser Scan & HUD Overlays) */}
            <Reveal direction="right">
              <div className="relative group">
                {/* Ambient Glowing Aura in background */}
                <div
                  className={`absolute -inset-4 rounded-[40px] opacity-40 blur-2xl transition-all duration-700 group-hover:opacity-75 ${
                    isDark
                      ? 'bg-gradient-to-tr from-night-550 via-mkt-lime/20 to-transparent'
                      : 'bg-gradient-to-tr from-emerald-200/60 via-teal-100/40 to-transparent'
                  } animate-pulse-glow`}
                />

                {/* Main Image Container */}
                <div
                  className={`relative rounded-[32px] overflow-hidden transition-all duration-700 hover:scale-[1.015] ${
                    isDark
                      ? 'shadow-[0_25px_60px_-15px_rgba(0,0,0,0.9)] border border-white/15'
                      : 'shadow-[0_25px_60px_-15px_rgba(0,0,0,0.18)] border border-black/[0.08]'
                  }`}
                >
                  <img
                    src={pastureAiScanImg}
                    alt={t`AI Quét phát hiện bệnh da Lumpy Skin và sức khỏe đàn bò trên đồng cỏ`}
                    className="w-full h-auto object-cover rounded-[32px] block"
                  />

                  {/* Animated Cybernetic Laser Scan Beam */}
                  <div className="absolute left-0 right-0 h-1 bg-gradient-to-r from-transparent via-mkt-lime to-transparent shadow-[0_0_15px_4px_rgba(163,230,53,0.8)] pointer-events-none animate-laser-scan z-10">
                    <div className="absolute right-6 -top-2.5 px-2 py-0.5 rounded bg-black/80 text-[9px] font-mono text-mkt-lime border border-mkt-lime/40 backdrop-blur-md">
                      SCANNING...
                    </div>
                  </div>

                  {/* Futuristic HUD Corner Crosshairs */}
                  <div className="absolute top-4 left-4 w-6 h-6 border-t-2 border-l-2 border-mkt-lime/70 pointer-events-none z-10" />
                  <div className="absolute top-4 right-4 w-6 h-6 border-t-2 border-r-2 border-mkt-lime/70 pointer-events-none z-10" />
                  <div className="absolute bottom-4 left-4 w-6 h-6 border-b-2 border-l-2 border-mkt-lime/70 pointer-events-none z-10" />
                  <div className="absolute bottom-4 right-4 w-6 h-6 border-b-2 border-r-2 border-mkt-lime/70 pointer-events-none z-10" />

                  {/* Live Top HUD Tag */}
                  <div className="absolute top-4 left-6 right-6 flex items-center justify-between pointer-events-none z-10">
                    <div className="flex items-center gap-2 bg-black/75 backdrop-blur-md px-3 py-1.5 rounded-full border border-white/15 text-[11px] font-mono text-white shadow-lg">
                      <span className="w-2 h-2 rounded-full bg-red-500 animate-ping" />
                      <span className="text-mkt-lime font-bold">LIVE AI TELEMETRY</span>
                      <span className="text-neutral-400">· 60 FPS</span>
                    </div>

                    <div className="bg-black/75 backdrop-blur-md px-3 py-1.5 rounded-full border border-white/15 text-[11px] font-mono text-white shadow-lg">
                      <span className="text-mkt-lime font-semibold">INFERENCE:</span> 14.2ms
                    </div>
                  </div>
                </div>

                {/* Floating Bottom Telemetry Bar */}
                <div className="flex items-center justify-between text-xs font-mono pt-3.5 px-3">
                  <span
                    className={`flex items-center gap-1.5 font-bold ${isDark ? 'text-mkt-lime' : 'text-mkt-green'}`}
                  >
                    <span
                      className={`w-2 h-2 rounded-full animate-ping ${isDark ? 'bg-mkt-lime' : 'bg-mkt-green'}`}
                    />{' '}
                    Multi-Object Detection Engine
                  </span>
                  <span
                    className={`font-semibold ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}
                  >
                    YOLOv11 · Skin Disease + Biometrics
                  </span>
                </div>
              </div>
            </Reveal>
          </div>
        </div>
      </section>

      {/* ============ 5. SECTION: DYNAMIC GROWTH & ECONOMIC SIMULATOR ============ */}
      <section
        id="simulator"
        className={`py-24 px-6 border-t transition-colors duration-700 overflow-hidden ${
          isDark ? 'border-night-550 bg-night-875' : 'border-neutral-200 bg-mkt-mist-2'
        }`}
      >
        <div className="max-w-[1240px] mx-auto">
          <Reveal direction="bottom">
            <div className="text-center max-w-2xl mx-auto mb-16">
              <span
                className={`text-xs font-mono uppercase tracking-wider font-semibold mb-2 block ${
                  isDark ? 'text-mkt-lime' : 'text-mkt-green'
                }`}
              >
                {t`CÔNG CỤ DỰ TOÁN KINH TẾ`}
              </span>
              <h2
                className={`apple-headline text-3xl sm:text-4xl md:text-5xl mb-4 ${isDark ? 'text-white' : 'text-mkt-ink'}`}
              >
                {t`Mô phỏng Tăng trọng & Lợi nhuận Ròng`}
              </h2>
              <p
                className={`apple-subhead text-sm sm:text-base ${isDark ? 'text-neutral-400' : 'text-neutral-600'}`}
              >
                {t`Kéo thanh trượt để tính toán trọng lượng xuất chuồng, chi phí thức ăn TMR và doanh thu tối ưu theo từng giống bò.`}
              </p>
            </div>
          </Reveal>

          <Reveal direction="scale">
            <div
              className={`max-w-4xl mx-auto p-8 rounded-3xl shadow-2xl transition-all duration-500 ${
                isDark ? 'apple-card-dark border-night-400' : 'glass-card-clean border-neutral-200'
              }`}
            >
              {/* Breed Picker */}
              <div className="flex flex-wrap items-center justify-between gap-4 mb-8 pb-6 border-b border-neutral-200/50">
                <div className={`text-sm font-bold ${isDark ? 'text-white' : 'text-mkt-ink'}`}>
                  {t`Chọn giống bò vỗ béo:`}
                </div>
                <div className="flex flex-wrap items-center gap-2">
                  {[
                    { id: 'angus', label: t`Bò Black Angus (F1)` },
                    { id: 'bbb', label: t`Bò 3B (Blanc-Bleu-Belge)` },
                    { id: 'brahman', label: t`Brahman lai Sind` },
                  ].map((b) => (
                    <button
                      key={b.id}
                      onClick={() => setActiveBreed(b.id as 'angus' | 'bbb' | 'brahman')}
                      className={`px-4 py-1.5 rounded-full text-xs font-bold transition-all ${
                        activeBreed === b.id
                          ? isDark
                            ? 'bg-mkt-lime text-black shadow-lg shadow-mkt-lime/20 scale-105'
                            : 'bg-black text-white shadow-lg shadow-black/20 scale-105'
                          : isDark
                            ? 'bg-white/5 text-neutral-400 hover:text-white border border-white/10 hover:bg-white/10'
                            : 'bg-white text-neutral-700 hover:text-black border border-neutral-300 hover:bg-neutral-100'
                      }`}
                    >
                      {b.label}
                    </button>
                  ))}
                </div>
              </div>

              {/* Slider */}
              <div className="mb-10">
                <div className="flex items-center justify-between mb-3">
                  <span
                    className={`text-xs font-bold uppercase tracking-wider ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}
                  >
                    {t`Thời gian vỗ béo:`}
                  </span>
                  <span
                    className={`text-2xl font-bold font-mono ${isDark ? 'text-mkt-lime' : 'text-mkt-green'}`}
                  >
                    {t`${growthDays} Ngày`}
                  </span>
                </div>
                <input
                  type="range"
                  min="30"
                  max="180"
                  step="5"
                  value={growthDays}
                  onChange={(e) => setGrowthDays(Number(e.target.value))}
                  className={`w-full h-2.5 rounded-lg appearance-none cursor-pointer ${
                    isDark ? 'bg-neutral-800 accent-mkt-lime' : 'bg-neutral-200 accent-mkt-green'
                  }`}
                />
                <div
                  className={`flex justify-between text-[11px] font-mono mt-2 ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}
                >
                  <span>{t`30 ngày (Nhập chuồng)`}</span>
                  <span>{t`90 ngày (Tăng tốc cơ thăn)`}</span>
                  <span>{t`180 ngày (Xuất chuồng tối ưu)`}</span>
                </div>
              </div>

              {/* Result Stats */}
              <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
                <div
                  className={`p-5 rounded-2xl border ${isDark ? 'bg-black/40 border-white/10' : 'bg-neutral-50 border-neutral-200'}`}
                >
                  <div className={`text-xs ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}>
                    {t`Trọng lượng xuất chuồng`}
                  </div>
                  <div
                    className={`text-3xl font-bold font-display mt-1 ${isDark ? 'text-mkt-lime' : 'text-mkt-green'}`}
                  >
                    {estWeight} kg
                  </div>
                  <div
                    className={`text-[11px] mt-1 font-mono ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}
                  >
                    {t`Tăng trọng: +${totalGain} kg`}
                  </div>
                </div>

                <div
                  className={`p-5 rounded-2xl border ${isDark ? 'bg-black/40 border-white/10' : 'bg-neutral-50 border-neutral-200'}`}
                >
                  <div className={`text-xs ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}>
                    {t`Chi phí thức ăn TMR`}
                  </div>
                  <div
                    className={`text-2xl sm:text-3xl font-bold font-display mt-1 ${isDark ? 'text-white' : 'text-mkt-ink'}`}
                  >
                    {estFeedCost}
                  </div>
                  <div
                    className={`text-[11px] mt-1 font-mono ${isDark ? 'text-teal-400' : 'text-teal-700'}`}
                  >
                    FCR: {curBreed.fcr}
                  </div>
                </div>

                <div
                  className={`p-5 rounded-2xl border ${isDark ? 'bg-black/40 border-white/10' : 'bg-neutral-50 border-neutral-200'}`}
                >
                  <div className={`text-xs ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}>
                    {t`Lợi nhuận ròng dự kiến`}
                  </div>
                  <div
                    className={`text-2xl sm:text-3xl font-bold font-display mt-1 ${isDark ? 'text-mkt-lime' : 'text-mkt-green'}`}
                  >
                    +{estNetProfit}
                  </div>
                  <div
                    className={`text-[11px] mt-1 ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}
                  >
                    {t`Doanh thu xuất: ${totalRev}`}
                  </div>
                </div>
              </div>
            </div>
          </Reveal>
        </div>
      </section>

      {/* ============ 6. SECTION: OFFLINE FIELD APP (NATURAL PRODUCT COPY) ============ */}
      <section
        id="field-app"
        className={`py-24 px-6 border-t transition-colors duration-700 overflow-hidden ${
          isDark ? 'border-night-550 bg-night-900' : 'border-neutral-200 bg-mkt-mist'
        }`}
      >
        <div className="max-w-[1240px] mx-auto">
          <div className="grid grid-cols-1 lg:grid-cols-[0.9fr_1.1fr] gap-12 items-center">
            {/* Left: Natural Product Features */}
            <Reveal direction="left">
              <div>
                <span
                  className={`text-xs font-mono uppercase tracking-wider font-semibold mb-2 block ${
                    isDark ? 'text-mkt-lime' : 'text-mkt-green'
                  }`}
                >
                  {t`ỨNG DỤNG DI ĐỘNG THỰC ĐỊA (OFFLINE FIRST)`}
                </span>
                <h2
                  className={`apple-headline text-3xl sm:text-4xl md:text-5xl mb-6 ${isDark ? 'text-white' : 'text-mkt-ink'}`}
                >
                  {t`Chụp ảnh quét bệnh ngay tại chuồng.`}
                  <br />
                  {t`Hoạt động offline 100%.`}
                </h2>
                <p
                  className={`apple-subhead text-sm sm:text-base mb-8 ${isDark ? 'text-neutral-300' : 'text-neutral-600'}`}
                >
                  {t`Thiết kế chuyên biệt cho người trực tiếp chăm sóc: Cầm điện thoại rà soát từng con bò, phát hiện sớm dấu hiệu bệnh da liễu trong 0.1 giây và ghi nhật ký chăm sóc tự động không lo mất mạng.`}
                </p>

                <div className="space-y-4 mb-8">
                  {[
                    {
                      icon: Camera,
                      title: t`Chụp ảnh AI Chẩn đoán Bệnh da Liễu`,
                      desc: t`Chụp nhanh vết da nghi ngờ, AI phát hiện viêm da nổi cục (LSD) trong 0.1 giây và gửi cảnh báo khẩn cấp đến chủ trại.`,
                    },
                    {
                      icon: FileCheck,
                      title: t`Ghi nhận Cân nặng & Lịch Tiêm phòng`,
                      desc: t`Cập nhật nhanh lượt cân đối trọng, lượng cám ăn và lịch vaccine cho từng cá thể bò chỉ với vài chạm.`,
                    },
                    {
                      icon: Users,
                      title: t`Quản lý Đàn bò theo từng Ô chuồng`,
                      desc: t`Dễ dàng tra cứu danh sách bò được phân công, lọc theo từng khu chuồng và xem hồ sơ sức khỏe chi tiết.`,
                    },
                    {
                      icon: WifiOff,
                      title: t`Không lo mất sóng — Tự động Đồng bộ`,
                      desc: t`Hoạt động mượt mà 100% trong khu chuồng sâu không có 4G/WiFi, tự động đồng bộ dữ liệu ngay khi có mạng.`,
                    },
                  ].map((item, idx) => (
                    <div key={idx} className="flex items-start gap-3.5">
                      <div
                        className={`w-8 h-8 rounded-xl flex items-center justify-center shrink-0 mt-0.5 shadow-sm ${
                          isDark ? 'bg-mkt-lime/15 text-mkt-lime' : 'bg-emerald-100 text-mkt-green'
                        }`}
                      >
                        <item.icon className="w-4 h-4" />
                      </div>
                      <div>
                        <div
                          className={`text-sm font-bold ${isDark ? 'text-white' : 'text-mkt-ink'}`}
                        >
                          {item.title}
                        </div>
                        <div
                          className={`text-xs mt-0.5 ${isDark ? 'text-neutral-400' : 'text-neutral-600'}`}
                        >
                          {item.desc}
                        </div>
                      </div>
                    </div>
                  ))}
                </div>
              </div>
            </Reveal>

            {/* Right: Masterclass iPhone In-Hand Showcase with Floating Glass Telemetry */}
            <Reveal direction="right">
              <div className="relative group">
                {/* Ambient Glowing Aura */}
                <div
                  className={`absolute -inset-4 rounded-[40px] opacity-40 blur-2xl transition-all duration-700 group-hover:opacity-75 ${
                    isDark
                      ? 'bg-gradient-to-tr from-night-550 via-mkt-lime/20 to-transparent'
                      : 'bg-gradient-to-tr from-emerald-200/60 via-teal-100/40 to-transparent'
                  } animate-pulse-glow`}
                />

                {/* Large Commanding Photograph */}
                <div
                  className={`relative rounded-[32px] overflow-hidden transition-all duration-700 hover:scale-[1.015] ${
                    isDark
                      ? 'shadow-[0_25px_60px_-15px_rgba(0,0,0,0.9)] border border-white/15'
                      : 'shadow-[0_25px_60px_-15px_rgba(0,0,0,0.18)] border border-black/[0.08]'
                  }`}
                >
                  <img
                    src={farmerIphoneScanImg}
                    alt={t`Trại viên cầm iPhone chụp ảnh AI chẩn đoán bệnh bò thực tế trong chuồng`}
                    className="w-full h-auto object-cover rounded-[32px] block"
                  />

                  {/* Animated Laser Scan Beam */}
                  <div className="absolute left-0 right-0 h-1 bg-gradient-to-r from-transparent via-mkt-lime to-transparent shadow-[0_0_15px_4px_rgba(163,230,53,0.8)] pointer-events-none animate-laser-scan z-10" />

                  {/* Futuristic Corner Brackets */}
                  <div className="absolute top-4 left-4 w-6 h-6 border-t-2 border-l-2 border-mkt-lime/70 pointer-events-none z-10" />
                  <div className="absolute top-4 right-4 w-6 h-6 border-t-2 border-r-2 border-mkt-lime/70 pointer-events-none z-10" />

                  {/* Floating Glass Task & Sync Telemetry Overlay */}
                  <div className="absolute bottom-4 left-4 right-4 bg-black/80 dark:bg-black/90 backdrop-blur-xl p-4 rounded-2xl border border-white/20 text-white shadow-2xl flex flex-col sm:flex-row sm:items-center justify-between gap-3 z-10 animate-float-slow">
                    <div className="flex items-center gap-3">
                      <div className="w-9 h-9 rounded-xl bg-mkt-lime/20 border border-mkt-lime/30 flex items-center justify-center shrink-0">
                        <Camera className="w-5 h-5 text-mkt-lime" />
                      </div>
                      <div>
                        <div className="text-xs font-bold font-mono text-white flex items-center gap-2">
                          <span>{t`CAMERA AI CHẨN ĐOÁN`}</span>
                          <span className="text-[10px] px-2 py-0.5 rounded-full bg-mkt-lime text-black font-bold">
                            {t`Bình thường · 98.6%`}
                          </span>
                        </div>
                        <div className="text-[11px] text-neutral-300 mt-0.5">
                          {t`Tự động lưu nhật ký & gửi thông báo về máy chủ`}
                        </div>
                      </div>
                    </div>

                    <div className="flex items-center gap-2 text-xs font-mono text-emerald-400 shrink-0 self-end sm:self-center bg-white/10 px-3 py-1.5 rounded-xl border border-white/10">
                      <Check className="w-3.5 h-3.5" /> {t`Sẵn sàng đồng bộ`}
                    </div>
                  </div>
                </div>

                {/* Subtle Bottom Caption */}
                <div className="flex items-center justify-between text-xs font-mono pt-3 px-2">
                  <span
                    className={`flex items-center gap-1.5 font-bold ${isDark ? 'text-mkt-lime' : 'text-mkt-green'}`}
                  >
                    <span
                      className={`w-2 h-2 rounded-full animate-ping ${isDark ? 'bg-mkt-lime' : 'bg-mkt-green'}`}
                    />{' '}
                    {t`Giao diện Trại viên thực địa`}
                  </span>
                  <span
                    className={`font-semibold ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}
                  >
                    {t`Hỗ trợ iOS & Android`}
                  </span>
                </div>
              </div>
            </Reveal>
          </div>
        </div>
      </section>

      {/* ============ 7. SECTION: PRICING ============ */}
      <section
        id="pricing"
        className={`py-24 px-6 border-t transition-colors duration-700 overflow-hidden ${
          isDark ? 'border-night-550 bg-night-875' : 'border-neutral-200 bg-mkt-mist-2'
        }`}
      >
        <div className="max-w-[1240px] mx-auto">
          <Reveal direction="bottom">
            <div className="text-center max-w-xl mx-auto mb-16">
              <span
                className={`text-xs font-mono uppercase tracking-wider font-semibold mb-2 block ${
                  isDark ? 'text-mkt-lime' : 'text-mkt-green'
                }`}
              >
                {t`BẢNG GIÁ ĐẦU TƯ`}
              </span>
              <h2
                className={`apple-headline text-3xl sm:text-4xl md:text-5xl mb-4 ${isDark ? 'text-white' : 'text-mkt-ink'}`}
              >
                {t`Linh hoạt cho Mọi Quy mô Trang trại`}
              </h2>
              <p
                className={`apple-subhead text-sm sm:text-base ${isDark ? 'text-neutral-400' : 'text-neutral-600'}`}
              >
                {t`Phù hợp cho hộ chăn nuôi cá thể đến doanh nghiệp chuỗi trang trại bò thịt quy mô lớn.`}
              </p>
            </div>
          </Reveal>

          <div className="grid grid-cols-1 lg:grid-cols-3 gap-6 items-stretch">
            {/* Tier 1 */}
            <Reveal direction="left">
              <div
                className={`h-full p-8 rounded-3xl flex flex-col justify-between transition-all duration-500 ${isDark ? 'apple-card-dark' : 'apple-card'}`}
              >
                <div>
                  <h3
                    className={`text-base font-bold mb-1 ${isDark ? 'text-white' : 'text-mkt-ink'}`}
                  >
                    {t`Khởi Đầu`}
                  </h3>
                  <p className={`text-xs mb-6 ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}>
                    {t`Trang trại hộ cá thể dưới 50 con`}
                  </p>
                  <div
                    className={`text-3xl font-bold font-display mb-6 ${isDark ? 'text-white' : 'text-mkt-ink'}`}
                  >
                    590.000₫{' '}
                    <span
                      className={`text-xs font-normal ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}
                    >
                      {t`/tháng`}
                    </span>
                  </div>
                  <ul className="space-y-3 mb-8 text-xs">
                    {[
                      t`Tối đa 50 đầu bò`,
                      t`2 tài khoản nhân viên`,
                      t`100 lượt quét AI / tháng`,
                      t`Theo dõi tăng trọng cơ bản`,
                      t`Hỗ trợ qua email`,
                    ].map((f) => (
                      <li
                        key={f}
                        className={`flex items-center gap-2 ${isDark ? 'text-neutral-300' : 'text-neutral-600'}`}
                      >
                        <Check
                          className={`w-4 h-4 shrink-0 ${isDark ? 'text-mkt-lime' : 'text-mkt-green'}`}
                        />{' '}
                        {f}
                      </li>
                    ))}
                  </ul>
                </div>
                <a
                  href="#"
                  className={`w-full text-center rounded-full py-2.5 text-xs font-semibold border transition-all ${
                    isDark
                      ? 'border-white/20 hover:bg-white/5 text-white'
                      : 'border-neutral-300 hover:bg-neutral-100 text-neutral-800'
                  }`}
                >
                  {t`Bắt đầu miễn phí`}
                </a>
              </div>
            </Reveal>

            {/* Tier 2 (Highlighted) */}
            <Reveal direction="bottom" delay={100}>
              <div
                className={`h-full p-8 rounded-3xl flex flex-col justify-between relative border-2 shadow-2xl lg:scale-105 transition-all duration-500 ${
                  isDark ? 'bg-night-750 border-mkt-lime' : 'bg-white border-mkt-green'
                }`}
              >
                <span
                  className={`absolute -top-3 left-8 text-white text-[10px] font-bold uppercase tracking-wider px-3 py-1 rounded-full shadow-md ${
                    isDark ? 'bg-mkt-lime text-black' : 'bg-mkt-green text-white'
                  }`}
                >
                  {t`Phổ biến nhất`}
                </span>
                <div>
                  <h3
                    className={`text-base font-bold mb-1 ${isDark ? 'text-white' : 'text-mkt-ink'}`}
                  >
                    {t`Chuyên Nghiệp`}
                  </h3>
                  <p className={`text-xs mb-6 ${isDark ? 'text-neutral-300' : 'text-neutral-600'}`}>
                    {t`Trang trại vỗ béo 50 - 300 con`}
                  </p>
                  <div
                    className={`text-3xl font-bold font-display mb-6 ${isDark ? 'text-mkt-lime' : 'text-mkt-green'}`}
                  >
                    1.490.000₫{' '}
                    <span
                      className={`text-xs font-normal ${isDark ? 'text-neutral-300' : 'text-neutral-500'}`}
                    >
                      {t`/tháng`}
                    </span>
                  </div>
                  <ul className="space-y-3 mb-8 text-xs">
                    {[
                      t`Không giới hạn đầu bò`,
                      t`15 tài khoản nhân viên`,
                      t`AI Vision quét không giới hạn`,
                      t`Quản lý khẩu phần TMR & FCR`,
                      t`Cảnh báo Telegram / SMS tức thì`,
                      t`Hỗ trợ ưu tiên Hotline 24/7`,
                    ].map((f) => (
                      <li
                        key={f}
                        className={`flex items-center gap-2 ${isDark ? 'text-neutral-200' : 'text-neutral-700'}`}
                      >
                        <Check
                          className={`w-4 h-4 shrink-0 ${isDark ? 'text-mkt-lime' : 'text-mkt-green'}`}
                        />{' '}
                        {f}
                      </li>
                    ))}
                  </ul>
                </div>
                <a
                  href="#"
                  className={`w-full text-center rounded-full py-2.5 text-xs font-bold shadow-lg transition-all ${
                    isDark
                      ? 'bg-mkt-lime hover:bg-mkt-lime-soft text-black shadow-mkt-lime/30'
                      : 'bg-black hover:bg-neutral-800 text-white shadow-black/25'
                  }`}
                >
                  {t`Dùng thử 14 ngày`}
                </a>
              </div>
            </Reveal>

            {/* Tier 3 */}
            <Reveal direction="right" delay={200}>
              <div
                className={`h-full p-8 rounded-3xl flex flex-col justify-between transition-all duration-500 ${isDark ? 'apple-card-dark' : 'apple-card'}`}
              >
                <div>
                  <h3
                    className={`text-base font-bold mb-1 ${isDark ? 'text-white' : 'text-mkt-ink'}`}
                  >
                    {t`Doanh Nghiệp`}
                  </h3>
                  <p className={`text-xs mb-6 ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}>
                    {t`Chuỗi trại lớn & công ty chăn nuôi`}
                  </p>
                  <div
                    className={`text-3xl font-bold font-display mb-6 ${isDark ? 'text-white' : 'text-mkt-ink'}`}
                  >
                    {t`Liên hệ`}
                  </div>
                  <ul className="space-y-3 mb-8 text-xs">
                    {[
                      t`Mọi tính năng gói Chuyên Nghiệp`,
                      t`Quản lý đa chi nhánh / chuỗi trại`,
                      t`Huấn luyện AI theo giống riêng`,
                      t`Tích hợp ERP doanh nghiệp`,
                      t`Đội ngũ kỹ thuật hỗ trợ tận nơi`,
                    ].map((f) => (
                      <li
                        key={f}
                        className={`flex items-center gap-2 ${isDark ? 'text-neutral-300' : 'text-neutral-600'}`}
                      >
                        <Check
                          className={`w-4 h-4 shrink-0 ${isDark ? 'text-mkt-lime' : 'text-mkt-green'}`}
                        />{' '}
                        {f}
                      </li>
                    ))}
                  </ul>
                </div>
                <a
                  href="#"
                  className={`w-full text-center rounded-full py-2.5 text-xs font-semibold border transition-all ${
                    isDark
                      ? 'border-white/20 hover:bg-white/5 text-white'
                      : 'border-neutral-300 hover:bg-neutral-100 text-neutral-800'
                  }`}
                >
                  {t`Liên hệ tư vấn`}
                </a>
              </div>
            </Reveal>
          </div>
        </div>
      </section>

      {/* ============ 8. BOTTOM HERO BANNER ============ */}
      <section className="px-6 py-20">
        <div
          className={`max-w-[1240px] mx-auto rounded-3xl overflow-hidden relative border shadow-2xl p-8 sm:p-14 flex flex-col md:flex-row items-center justify-between gap-8 transition-colors duration-700 ${
            isDark
              ? 'border-night-400 bg-gradient-to-r from-night-800 to-night-700 text-white'
              : 'border-emerald-200 bg-gradient-to-r from-emerald-900 to-teal-950 text-white'
          }`}
        >
          <div>
            <h2 className="apple-headline text-2xl sm:text-3xl md:text-4xl text-white mb-2">
              {t`Cùng nhau xây dựng trang trại bò thịt bền vững & sinh lời cao.`}
            </h2>
            <p className="apple-subhead text-xs sm:text-sm text-emerald-100">
              {t`Gia nhập hệ sinh thái SmartCattle cùng hơn 500+ chủ trang trại trên cả nước ngay hôm nay.`}
            </p>
          </div>

          <a
            href="#pricing"
            className={`text-xs sm:text-sm font-bold rounded-full px-8 py-3.5 shrink-0 transition-all shadow-xl flex items-center gap-2 hover:scale-105 ${
              isDark
                ? 'bg-mkt-lime hover:bg-mkt-lime-soft text-black shadow-mkt-lime/30'
                : 'bg-white hover:bg-emerald-50 text-mkt-green-deep shadow-white/20'
            }`}
          >
            {t`Bắt đầu với SmartCattle`} <ArrowRight className="w-4 h-4" />
          </a>
        </div>
      </section>

      {/* ============ 9. FOOTER ============ */}
      <footer
        className={`border-t pt-12 pb-8 px-6 text-xs transition-colors duration-700 ${
          isDark
            ? 'border-night-550 bg-night-950 text-neutral-400'
            : 'border-neutral-200 bg-mkt-mist-2 text-neutral-600'
        }`}
      >
        <div className="max-w-[1240px] mx-auto">
          <div className="grid grid-cols-2 sm:grid-cols-5 gap-8 mb-12">
            <div className="col-span-2">
              <div className="flex items-center gap-2.5 mb-2">
                <div className="w-7 h-7 rounded-lg overflow-hidden border border-emerald-600/30 bg-white flex items-center justify-center shrink-0">
                  <CowHeadIcon className="w-full h-full object-cover" />
                </div>
                <span className={`font-bold text-sm ${isDark ? 'text-white' : 'text-mkt-ink'}`}>
                  SmartCattle OS
                </span>
              </div>
              <p className="text-xs leading-relaxed max-w-xs">
                {t`Hệ điều hành quản lý trang trại bò thịt ứng dụng AI Thị giác và IoT thời gian thực.`}
              </p>
            </div>
            <div>
              <h4
                className={`font-semibold uppercase tracking-wider text-[11px] mb-3 ${isDark ? 'text-white' : 'text-mkt-ink'}`}
              >
                {t`Sản phẩm`}
              </h4>
              <ul className="space-y-2">
                <li>
                  <a href="#overview" className="hover:underline">
                    {t`Trang chủ`}
                  </a>
                </li>
                <li>
                  <a href="#solutions" className="hover:underline">
                    {t`Giải pháp TMR`}
                  </a>
                </li>
                <li>
                  <a href="#technology" className="hover:underline">
                    {t`Thị giác AI`}
                  </a>
                </li>
              </ul>
            </div>
            <div>
              <h4
                className={`font-semibold uppercase tracking-wider text-[11px] mb-3 ${isDark ? 'text-white' : 'text-mkt-ink'}`}
              >
                {t`Công nghệ`}
              </h4>
              <ul className="space-y-2">
                <li>
                  <a href="#field-app" className="hover:underline">
                    SQLite Offline
                  </a>
                </li>
                <li>
                  <a href="#field-app" className="hover:underline">
                    Spring Boot Core
                  </a>
                </li>
                <li>
                  <a href="#field-app" className="hover:underline">
                    FastAPI Microservices
                  </a>
                </li>
              </ul>
            </div>
            <div>
              <h4
                className={`font-semibold uppercase tracking-wider text-[11px] mb-3 ${isDark ? 'text-white' : 'text-mkt-ink'}`}
              >
                {t`Liên hệ`}
              </h4>
              <ul className="space-y-2">
                <li className="flex items-center gap-1.5">
                  <Mail className="w-3.5 h-3.5" /> contact@smartcattle.vn
                </li>
                <li className="flex items-center gap-1.5">
                  <Phone className="w-3.5 h-3.5" /> 1900 6868
                </li>
              </ul>
            </div>
          </div>

          <div className="border-t border-neutral-200/50 pt-6 flex flex-col sm:flex-row items-center justify-between gap-3 text-neutral-500">
            <span>{t`© 2026 SmartCattle. Đồ án Tốt nghiệp KLTN Đại học Bách Khoa TP.HCM.`}</span>
            <span>{t`Phát triển vì ngành chăn nuôi bò thịt Việt Nam`}</span>
          </div>
        </div>
      </footer>
    </div>
  );
}
