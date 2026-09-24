import React, { useState, useEffect, useRef } from 'react';
import { Link } from 'react-router-dom';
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
    angus: { name: 'Bò Black Angus (F1)', base: 330, adg: 1.6, fcr: 6.3, price: 89000 },
    bbb: { name: 'Bò 3B (Blanc-Bleu-Belge)', base: 340, adg: 1.65, fcr: 6.2, price: 88000 },
    brahman: { name: 'Brahman lai Sind', base: 290, adg: 1.25, fcr: 6.9, price: 84000 },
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
          ? 'bg-[#060c08] text-[#f2f4f3] selection:bg-[#a3e635] selection:text-black'
          : 'bg-[#f8faf8] text-[#111827] selection:bg-[#00875a] selection:text-white'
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
          background: #ffffff;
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
              ? 'bg-[#060c08]/85 backdrop-blur-2xl border-white/10 shadow-2xl shadow-black/40'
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
                  ? 'border-[#a3e635]/40 shadow-[#a3e635]/20'
                  : 'border-[#00875a]/30 shadow-emerald-600/20'
              }`}
            >
              <CowHeadIcon className="w-full h-full object-cover" />
            </div>
            <div>
              <span
                className={`font-bold text-[17px] tracking-tight ${isDark ? 'text-white' : 'text-white md:text-[#111827]'}`}
              >
                SmartCattle
              </span>
              <span
                className={`block text-[9.5px] font-mono -mt-1 font-semibold tracking-wider ${
                  isDark ? 'text-[#a3e635]' : 'text-[#00875a]'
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
                  ? 'text-[#a3e635] bg-white/5 font-semibold'
                  : 'text-[#00875a] bg-emerald-500/10 font-bold'
              }`}
            >
              Trang chủ
            </a>
            <a
              href="#solutions"
              className={`whitespace-nowrap px-2 py-1 transition-colors ${isDark ? 'hover:text-[#a3e635]' : 'hover:text-[#00875a]'}`}
            >
              Giải pháp
            </a>
            <a
              href="#technology"
              className={`whitespace-nowrap px-2 py-1 transition-colors ${isDark ? 'hover:text-[#a3e635]' : 'hover:text-[#00875a]'}`}
            >
              Công nghệ AI
            </a>
            <a
              href="#simulator"
              className={`whitespace-nowrap px-2 py-1 transition-colors ${isDark ? 'hover:text-[#a3e635]' : 'hover:text-[#00875a]'}`}
            >
              Dự toán tăng trọng
            </a>
            <a
              href="#field-app"
              className={`whitespace-nowrap px-2 py-1 transition-colors ${isDark ? 'hover:text-[#a3e635]' : 'hover:text-[#00875a]'}`}
            >
              App thực địa
            </a>
            <a
              href="#pricing"
              className={`whitespace-nowrap px-2 py-1 transition-colors ${isDark ? 'hover:text-[#a3e635]' : 'hover:text-[#00875a]'}`}
            >
              Bảng giá
            </a>
          </nav>

          {/* Right Actions: Theme Toggle + Login + CTA */}
          <div className="hidden shrink-0 items-center gap-2 xl:flex 2xl:gap-3">
            {/* Theme Toggle Button */}
            <button
              onClick={() => setIsDark(!isDark)}
              className={`p-2 rounded-full border transition-all flex items-center justify-center ${
                isDark
                  ? 'bg-white/10 border-white/20 text-yellow-300 hover:bg-white/20'
                  : 'bg-white border-neutral-300 text-neutral-800 hover:bg-neutral-100 shadow-sm'
              }`}
              title={
                isDark
                  ? 'Chuyển sang Chế độ Sáng (Light Mode)'
                  : 'Chuyển sang Chế độ Tối (Dark Mode)'
              }
            >
              {isDark ? <Sun className="w-4 h-4" /> : <Moon className="w-4 h-4" />}
            </button>

            <Link
              to="/login"
              className={`text-[13px] font-semibold px-3 py-2 transition-colors ${
                isDark ? 'text-zinc-300 hover:text-white' : 'text-zinc-700 hover:text-black'
              }`}
            >
              Đăng nhập
            </Link>

            <a
              href="#pricing"
              className={`text-[13px] font-bold rounded-full px-5 py-2.5 transition-all flex items-center gap-1.5 shadow-lg hover:scale-105 active:scale-95 ${
                isDark
                  ? 'bg-[#a3e635] hover:bg-[#bef264] text-[#060c08] shadow-[#a3e635]/25'
                  : 'bg-black hover:bg-neutral-800 text-white shadow-black/20'
              }`}
            >
              Dùng thử ngay <ArrowRight className="w-3.5 h-3.5" />
            </a>
          </div>

          {/* Mobile Menu Button */}
          <div className="flex items-center gap-2 xl:hidden">
            <button
              onClick={() => setIsDark(!isDark)}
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
                ? 'border-white/10 bg-[#0a170f]/95 text-white shadow-black/50'
                : 'border-white/80 bg-white/[0.96] text-neutral-800 shadow-neutral-900/15'
            }`}
          >
            <div
              className={`px-3 pb-2 pt-1 text-[10px] font-bold uppercase tracking-[0.18em] ${isDark ? 'text-emerald-300/70' : 'text-emerald-700/70'}`}
            >
              Điều hướng
            </div>
            <div className="space-y-1">
              <a
                href="#overview"
                onClick={() => setMobileOpen(false)}
                className={`block rounded-2xl px-3.5 py-3 font-semibold transition-colors ${isDark ? 'bg-white/10 text-white' : 'bg-emerald-500/10 text-emerald-800'}`}
              >
                Trang chủ
              </a>
              <a
                href="#solutions"
                onClick={() => setMobileOpen(false)}
                className="block rounded-2xl px-3.5 py-3 transition-colors hover:bg-black/5 dark:hover:bg-white/10"
              >
                Giải pháp
              </a>
              <a
                href="#technology"
                onClick={() => setMobileOpen(false)}
                className="block rounded-2xl px-3.5 py-3 transition-colors hover:bg-black/5 dark:hover:bg-white/10"
              >
                Công nghệ AI
              </a>
              <a
                href="#simulator"
                onClick={() => setMobileOpen(false)}
                className="block rounded-2xl px-3.5 py-3 transition-colors hover:bg-black/5 dark:hover:bg-white/10"
              >
                Dự toán tăng trọng
              </a>
              <a
                href="#field-app"
                onClick={() => setMobileOpen(false)}
                className="block rounded-2xl px-3.5 py-3 transition-colors hover:bg-black/5 dark:hover:bg-white/10"
              >
                App thực địa
              </a>
              <a
                href="#pricing"
                onClick={() => setMobileOpen(false)}
                className="block rounded-2xl px-3.5 py-3 transition-colors hover:bg-black/5 dark:hover:bg-white/10"
              >
                Bảng giá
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
                Đăng nhập
              </Link>
              <Link
                to="/register"
                onClick={() => setMobileOpen(false)}
                className={`flex items-center justify-center gap-2 rounded-2xl px-4 py-3 font-bold shadow-lg transition-transform active:scale-[0.98] ${isDark ? 'bg-[#a3e635] text-[#060c08] shadow-[#a3e635]/20' : 'bg-black text-white shadow-black/15'}`}
              >
                Tạo trang trại <ArrowRight className="h-4 w-4" />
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
            alt="Kỹ sư nông nghiệp quản lý trang trại bò thịt ban ngày"
            className={`absolute inset-0 hidden w-full h-full object-cover object-center animate-hero-bg will-change-transform transition-opacity duration-700 md:block ${
              isDark ? 'opacity-0' : 'opacity-100'
            }`}
          />

          {/* Dark Mode Photo (Sunset Ranch, Deep Forest Shadows) */}
          <img
            src={heroDarkImg}
            alt="Kỹ sư nông nghiệp quản lý trang trại bò thịt hoàng hôn"
            className={`absolute inset-0 hidden w-full h-full object-cover object-center animate-hero-bg will-change-transform transition-opacity duration-700 md:block ${
              isDark ? 'opacity-100' : 'opacity-0'
            }`}
          />

          <img
            src={heroDarkImg}
            alt="Toàn cảnh trang trại bò thịt lúc hoàng hôn"
            className="absolute inset-0 block h-full w-full object-cover object-[68%_center] md:hidden"
          />

          {/* Dark Mode Shadow Overlay */}
          <div
            className={`absolute inset-0 transition-opacity duration-700 pointer-events-none ${
              isDark ? 'opacity-100' : 'opacity-0'
            }`}
          >
            <div className="absolute inset-0 bg-gradient-to-r from-[#060c08] via-[#060c08]/85 to-transparent lg:w-[60%]" />
            <div className="absolute inset-0 bg-gradient-to-t from-[#060c08] via-transparent to-black/40" />
          </div>

          {/* Mobile reading veil keeps hero copy legible over the photo crop. */}
          <div className="absolute inset-0 pointer-events-none bg-gradient-to-r from-[#060c08]/90 via-[#060c08]/55 to-transparent md:hidden" />
        </div>

        {/* Hero Content Container — Placed on the Left */}
        <div className="max-w-[1240px] mx-auto w-full my-auto relative z-20">
          <div className="max-w-[22rem] sm:max-w-2xl">
            {/* Eyebrow Tag */}
            <div
              className={`animate-entrance-1 inline-flex max-w-full items-center gap-2 rounded-full px-3 py-1.5 text-[10px] font-semibold uppercase tracking-[0.12em] shadow-sm border transition-colors sm:px-3.5 sm:text-xs sm:tracking-wider mb-4 sm:mb-6 ${
                isDark
                  ? 'bg-[#162e20]/90 border-[#234d34] text-[#a3e635]'
                  : 'bg-white/90 border-emerald-200 text-[#00875a] shadow-md backdrop-blur-md'
              }`}
            >
              <Sparkles
                className={`h-3.5 w-3.5 shrink-0 animate-pulse ${isDark ? 'text-[#a3e635]' : 'text-[#00875a]'}`}
              />
              <span className="truncate sm:whitespace-normal">
                GIẢI PHÁP SỐ HÓA TRANG TRẠI BÒ THỊT TOÀN DIỆN
              </span>
            </div>

            {/* Master Heading */}
            <h1 className="animate-entrance-2 apple-headline mb-4 text-[2.75rem] leading-[0.98] tracking-tight sm:mb-6 sm:text-6xl md:text-7xl">
              <span
                className={`block ${isDark ? 'text-white drop-shadow-2xl' : 'text-white drop-shadow-2xl md:text-[#0a0a0a] md:drop-shadow-sm'}`}
              >
                Nuôi bò thịt.
              </span>
              <span
                className={`block ${
                  isDark
                    ? 'text-[#a3e635] drop-shadow-[0_0_35px_rgba(163,230,53,0.4)]'
                    : 'text-[#00875a] font-extrabold drop-shadow-sm'
                }`}
              >
                Nghĩ ít hơn.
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
              Quản lý toàn bộ đàn, từng khu chuồng, từng con bò — với AI phát hiện bệnh da chính xác
              98.2%, ngay trên điện thoại của bạn.
            </p>

            {/* Action Buttons */}
            <div className="animate-entrance-4 mb-7 flex flex-wrap items-center gap-3 sm:mb-12 sm:gap-4">
              <a
                href="#pricing"
                className={`flex items-center gap-2 rounded-full px-6 py-3 text-[13px] font-bold shadow-xl transition-all hover:scale-105 active:scale-95 sm:px-8 sm:py-3.5 sm:text-sm ${
                  isDark
                    ? 'btn-lime-glow bg-[#a3e635] hover:bg-[#bef264] text-[#060c08] shadow-[#a3e635]/30'
                    : 'btn-black-glow bg-black hover:bg-neutral-800 text-white shadow-black/30'
                }`}
              >
                Khám phá giải pháp <ArrowRight className="w-4 h-4" />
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
                Xem video giới thiệu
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
                    className={`text-xl sm:text-2xl font-bold font-display ${isDark ? 'text-white' : 'text-[#0a0a0a]'}`}
                  >
                    25K+
                  </div>
                  <div
                    className={`text-[11px] mt-0.5 ${isDark ? 'text-neutral-300' : 'text-neutral-600 font-semibold'}`}
                  >
                    Đầu bò quản lý
                  </div>
                </div>
                <div className="transition-transform hover:scale-105">
                  <div
                    className={`text-xl sm:text-2xl font-bold font-display ${isDark ? 'text-white' : 'text-[#0a0a0a]'}`}
                  >
                    1.2M+
                  </div>
                  <div
                    className={`text-[11px] mt-0.5 ${isDark ? 'text-neutral-300' : 'text-neutral-600 font-semibold'}`}
                  >
                    Kg thịt xuất bán
                  </div>
                </div>
                <div className="transition-transform hover:scale-105">
                  <div
                    className={`text-xl sm:text-2xl font-bold font-display ${
                      isDark ? 'text-[#a3e635]' : 'text-[#00875a]'
                    }`}
                  >
                    +1.60kg
                  </div>
                  <div
                    className={`text-[11px] mt-0.5 ${isDark ? 'text-neutral-300' : 'text-neutral-600 font-semibold'}`}
                  >
                    ADG Tăng trọng/ngày
                  </div>
                </div>
                <div className="transition-transform hover:scale-105">
                  <div
                    className={`text-xl sm:text-2xl font-bold font-display ${
                      isDark ? 'text-[#a3e635]' : 'text-[#00875a]'
                    }`}
                  >
                    98.2%
                  </div>
                  <div
                    className={`text-[11px] mt-0.5 ${isDark ? 'text-neutral-300' : 'text-neutral-600 font-semibold'}`}
                  >
                    Độ chính xác AI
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
                className={`w-1 h-2 rounded-full animate-bounce ${isDark ? 'bg-[#a3e635]' : 'bg-[#00875a]'}`}
              />
            </div>
            <span
              className={`text-[11px] tracking-wider font-semibold ${isDark ? 'text-neutral-400' : 'text-neutral-800'}`}
            >
              Cuộn để khám phá
            </span>
          </div>
        </div>
      </section>

      {/* ============ 3. SECTION: 3D SEAMLESS CANVAS SHOWCASE (LIGHT & DARK DYNAMIC) ============ */}
      <section
        id="solutions"
        className={`py-28 px-6 border-t transition-colors duration-700 relative overflow-hidden isolate ${
          isDark
            ? 'border-[#193324] bg-[#060c08] text-white'
            : 'border-neutral-200/80 bg-[#f8faf8] text-[#0a0a0a]'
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
                  ? 'text-[#a3e635] bg-[#163322] border border-[#235337] shadow-lg shadow-black/40'
                  : 'text-[#00875a] bg-emerald-50 border border-emerald-200 shadow-sm'
              }`}
            >
              <Sparkles className="w-3.5 h-3.5" /> HỆ SINH THÁI AGRITECH 4.0
            </div>
            <h2 className="apple-headline text-3xl sm:text-5xl md:text-6xl tracking-tight mb-4">
              Quản lý Thông minh.
              <br />
              <span
                className={
                  isDark
                    ? 'text-[#a3e635] drop-shadow-[0_0_35px_rgba(163,230,53,0.3)]'
                    : 'text-[#00875a]'
                }
              >
                Chuẩn hóa từng cá thể.
              </span>
            </h2>
            <p
              className={`apple-subhead text-sm sm:text-base max-w-2xl mx-auto ${isDark ? 'text-neutral-300' : 'text-[#6e6e73]'}`}
            >
              Nền tảng số hóa quản trị trang trại bò thịt toàn diện: Kết hợp Web Admin dành cho Chủ
              trại (Quản lý đàn bò, phân quyền trại viên, báo cáo tăng trọng) và Ứng dụng thực địa
              Offline-first.
            </p>
          </div>

          {/* ============ TOP HERO 3D SPLIT: FLOATING AI CAMERA SCANNER ON COMMON GROUND ============ */}
          <div
            className={`rounded-[36px] p-6 sm:p-10 mb-10 transition-all duration-500 border ${
              isDark
                ? 'bg-[#0a1710]/80 border-white/10 shadow-[0_25px_60px_-15px_rgba(0,0,0,0.8)] backdrop-blur-2xl hover:border-emerald-500/30'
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
                    alt="AI Chẩn đoán sức khỏe bò thịt qua camera"
                    className="w-full h-[280px] sm:h-[380px] object-cover object-center group-hover:scale-105 transition-transform duration-700 block"
                  />
                  <div className="absolute top-4 left-4 bg-black/75 backdrop-blur-md px-3.5 py-1.5 rounded-xl border border-white/20 text-xs font-mono text-[#a3e635] flex items-center gap-2 shadow-lg">
                    <Camera className="w-3.5 h-3.5" /> Camera Lô A1 · Live Stream 60 FPS
                  </div>
                </div>
              </Reveal>

              {/* Right: Editorial Typography & 3D Floating Metric Pills */}
              <Reveal direction="right">
                <div>
                  <span
                    className={`text-xs font-mono font-bold uppercase tracking-wider flex items-center gap-2 mb-3 ${
                      isDark ? 'text-[#a3e635]' : 'text-[#00875a]'
                    }`}
                  >
                    <span
                      className={`w-2 h-2 rounded-full animate-ping ${isDark ? 'bg-[#a3e635]' : 'bg-[#00875a]'}`}
                    />
                    Computer Vision & Deep Learning
                  </span>
                  <h3
                    className={`apple-headline text-2xl sm:text-4xl mb-4 ${isDark ? 'text-white' : 'text-[#0a0a0a]'}`}
                  >
                    Thị giác AI Tầm soát Bệnh da Liễu
                  </h3>
                  <p
                    className={`apple-subhead text-sm mb-8 leading-relaxed ${isDark ? 'text-neutral-300' : 'text-[#6e6e73]'}`}
                  >
                    Chẩn đoán tự động không chạm trong 142ms: Phát hiện sớm 98.2% dấu hiệu bệnh viêm
                    da nổi cục (LSD), lở mồm long móng ngay trên đồng cỏ và trong chuồng.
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
                        className={`text-xl font-bold font-mono ${isDark ? 'text-[#a3e635]' : 'text-[#00875a]'}`}
                      >
                        98.2%
                      </div>
                      <div
                        className={`text-[11px] mt-0.5 ${isDark ? 'text-neutral-400' : 'text-neutral-500 font-semibold'}`}
                      >
                        Độ tin cậy
                      </div>
                    </div>
                    <div
                      className={`p-3.5 rounded-2xl text-center border transition-all ${
                        isDark ? 'bg-black/40 border-white/5' : 'bg-neutral-50 border-neutral-200'
                      }`}
                    >
                      <div
                        className={`text-xl font-bold font-mono ${isDark ? 'text-white' : 'text-[#0a0a0a]'}`}
                      >
                        142ms
                      </div>
                      <div
                        className={`text-[11px] mt-0.5 ${isDark ? 'text-neutral-400' : 'text-neutral-500 font-semibold'}`}
                      >
                        Tốc độ xử lý
                      </div>
                    </div>
                    <div
                      className={`p-3.5 rounded-2xl text-center border transition-all ${
                        isDark ? 'bg-black/40 border-white/5' : 'bg-neutral-50 border-neutral-200'
                      }`}
                    >
                      <div
                        className={`text-xl font-bold font-mono ${isDark ? 'text-emerald-400' : 'text-[#00875a]'}`}
                      >
                        100%
                      </div>
                      <div
                        className={`text-[11px] mt-0.5 ${isDark ? 'text-neutral-400' : 'text-neutral-500 font-semibold'}`}
                      >
                        Không chạm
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
                    ? 'bg-[#0a1710]/80 border-white/10 shadow-[0_15px_35px_-5px_rgba(0,0,0,0.6)] hover:border-[#a3e635]/40'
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
                      alt="Thẻ tai điện tử thông minh RFID cho bò thịt"
                      className="w-full h-[200px] object-cover object-center group-hover:scale-105 transition-transform duration-700 block"
                    />
                    <div className="absolute bottom-3 left-3 right-3 bg-black/75 backdrop-blur-md px-3 py-1.5 rounded-xl border border-white/15 flex items-center justify-between text-[11px] font-mono text-white shadow-lg">
                      <span className="font-bold text-amber-300">#TRAC-34810</span>
                      <span className="text-emerald-400">Đã Tiêm LMLM</span>
                    </div>
                  </div>

                  <div
                    className={`flex items-center gap-2 text-xs font-mono font-bold uppercase mb-1 ${
                      isDark ? 'text-[#a3e635]' : 'text-[#00875a]'
                    }`}
                  >
                    <span
                      className={`w-1.5 h-1.5 rounded-full ${isDark ? 'bg-[#a3e635]' : 'bg-[#00875a]'}`}
                    />
                    Smart RFID · 134.2 kHz
                  </div>
                  <h4
                    className={`apple-headline text-xl mb-2 ${isDark ? 'text-white' : 'text-[#0a0a0a]'}`}
                  >
                    Thẻ tai RFID & Gia phả
                  </h4>
                  <p
                    className={`apple-subhead text-xs ${isDark ? 'text-neutral-300' : 'text-[#6e6e73]'}`}
                  >
                    Quét NFC / RFID 1 chạm để tra cứu phả hệ 3 đời, cân nặng và nhật ký tiêm phòng.
                  </p>
                </div>
              </div>
            </Reveal>

            {/* Pod 2: Quản lý Trại viên & Phân quyền Ô Chuồng (UC-07) */}
            <Reveal direction="bottom" delay={200}>
              <div
                className={`h-full rounded-[32px] p-6 flex flex-col justify-between group hover:-translate-y-2 transition-all duration-500 border ${
                  isDark
                    ? 'bg-[#0a1710]/80 border-white/10 shadow-[0_15px_35px_-5px_rgba(0,0,0,0.6)] hover:border-[#a3e635]/40'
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
                      alt="Giao diện Web Admin quản lý trại viên và phân công chuồng nuôi"
                      className="w-full h-[200px] object-cover object-center group-hover:scale-105 transition-transform duration-700 block"
                    />
                    <div className="absolute bottom-3 left-3 right-3 bg-black/75 backdrop-blur-md px-3 py-1.5 rounded-xl border border-white/15 flex items-center justify-between text-[11px] font-mono text-white shadow-lg">
                      <span className="font-bold text-emerald-300">5 Trại viên</span>
                      <span
                        className={`font-bold ${isDark ? 'text-[#a3e635]' : 'text-emerald-400'}`}
                      >
                        Đang trực 100%
                      </span>
                    </div>
                  </div>

                  <div
                    className={`flex items-center gap-2 text-xs font-mono font-bold uppercase mb-1 ${
                      isDark ? 'text-[#a3e635]' : 'text-[#00875a]'
                    }`}
                  >
                    <span
                      className={`w-1.5 h-1.5 rounded-full ${isDark ? 'bg-[#a3e635]' : 'bg-[#00875a]'}`}
                    />
                    Quản trị Nhân sự Trang trại
                  </div>
                  <h4
                    className={`apple-headline text-xl mb-2 ${isDark ? 'text-white' : 'text-[#0a0a0a]'}`}
                  >
                    Quản lý Trại viên & Phân quyền
                  </h4>
                  <p
                    className={`apple-subhead text-xs ${isDark ? 'text-neutral-300' : 'text-[#6e6e73]'}`}
                  >
                    Cấp tài khoản, phân chia ô chuồng và giám sát tiến độ ca trực của từng công nhân
                    theo thời gian thực.
                  </p>
                </div>
              </div>
            </Reveal>

            {/* Pod 3: Dự báo Điểm rơi Xuất chuồng */}
            <Reveal direction="right" delay={300}>
              <div
                className={`h-full rounded-[32px] p-6 flex flex-col justify-between group hover:-translate-y-2 transition-all duration-500 border ${
                  isDark
                    ? 'bg-[#0a1710]/80 border-white/10 shadow-[0_15px_35px_-5px_rgba(0,0,0,0.6)] hover:border-[#a3e635]/40'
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
                      alt="Dashboard iPad dự báo tăng trọng và lợi nhuận trang trại bò"
                      className="w-full h-[200px] object-cover object-center group-hover:scale-105 transition-transform duration-700 block"
                    />
                    <div className="absolute bottom-3 left-3 right-3 bg-black/75 backdrop-blur-md px-3 py-1.5 rounded-xl border border-white/15 flex items-center justify-between text-[11px] font-mono text-white shadow-lg">
                      <span className="font-bold text-[#a3e635]">+34.8% LỢI NHUẬN</span>
                      <span className="text-neutral-300">585kg</span>
                    </div>
                  </div>

                  <div
                    className={`flex items-center gap-2 text-xs font-mono font-bold uppercase mb-1 ${
                      isDark ? 'text-[#a3e635]' : 'text-[#00875a]'
                    }`}
                  >
                    <span
                      className={`w-1.5 h-1.5 rounded-full ${isDark ? 'bg-[#a3e635]' : 'bg-[#00875a]'}`}
                    />
                    Growth Analytics
                  </div>
                  <h4
                    className={`apple-headline text-xl mb-2 ${isDark ? 'text-white' : 'text-[#0a0a0a]'}`}
                  >
                    Dự báo Điểm rơi Xuất chuồng
                  </h4>
                  <p
                    className={`apple-subhead text-xs ${isDark ? 'text-neutral-300' : 'text-[#6e6e73]'}`}
                  >
                    Thuật toán máy học phân tích điểm rơi chi phí thức ăn và giá thịt để đạt lợi
                    nhuận ròng tối đa.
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
          isDark ? 'border-[#193324] bg-[#060c08]' : 'border-neutral-200 bg-[#f8faf8]'
        }`}
      >
        <div className="max-w-[1240px] mx-auto">
          <div className="grid grid-cols-1 lg:grid-cols-[0.85fr_1.15fr] gap-12 items-center">
            {/* Left Text */}
            <Reveal direction="left">
              <div>
                <span
                  className={`text-xs font-mono uppercase tracking-wider font-semibold mb-2 block ${
                    isDark ? 'text-[#a3e635]' : 'text-[#00875a]'
                  }`}
                >
                  NỀN TẢNG CÔNG NGHỆ THỊ GIÁC AI
                </span>
                <h2
                  className={`apple-headline text-3xl sm:text-4xl md:text-5xl mb-6 ${isDark ? 'text-white' : 'text-[#111827]'}`}
                >
                  Nhận diện từng cá thể.
                  <br />
                  Chẩn đoán từng pixel.
                </h2>
                <p
                  className={`apple-subhead text-sm sm:text-base mb-8 ${isDark ? 'text-neutral-300' : 'text-neutral-600'}`}
                >
                  Mô hình học sâu (Deep Learning) bóc tách chính xác tổn thương da, giám sát sức
                  khỏe toàn đàn và tự động ước tính trọng lượng xuất chuồng trực tiếp trên đồng cỏ.
                </p>

                <div className="space-y-4 mb-8">
                  {[
                    'Giám sát đàn bò trên đồng cỏ tự nhiên qua camera AI',
                    'Phát hiện sớm 98.1% bệnh da liễu và tổn thương biểu bì',
                    'Dự báo chính xác trọng lượng xuất chuồng và ADG tăng trọng',
                    'Đồng bộ liên tục về hệ thống quản lý trung tâm',
                  ].map((item, i) => (
                    <div key={i} className="flex items-center gap-3">
                      <div
                        className={`w-5 h-5 rounded-full flex items-center justify-center shrink-0 shadow-sm ${
                          isDark ? 'bg-[#a3e635] text-black' : 'bg-[#00875a] text-white'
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
                      ? 'bg-[#a3e635] hover:bg-[#bef264] text-black shadow-[#a3e635]/20'
                      : 'bg-black hover:bg-neutral-800 text-white shadow-black/20'
                  }`}
                >
                  Trải nghiệm mô phỏng tăng trọng <ArrowRight className="w-3.5 h-3.5" />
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
                      ? 'bg-gradient-to-tr from-[#193324] via-[#a3e635]/20 to-transparent'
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
                    alt="AI Quét phát hiện bệnh da Lumpy Skin và sức khỏe đàn bò trên đồng cỏ"
                    className="w-full h-auto object-cover rounded-[32px] block"
                  />

                  {/* Animated Cybernetic Laser Scan Beam */}
                  <div className="absolute left-0 right-0 h-1 bg-gradient-to-r from-transparent via-[#a3e635] to-transparent shadow-[0_0_15px_4px_rgba(163,230,53,0.8)] pointer-events-none animate-laser-scan z-10">
                    <div className="absolute right-6 -top-2.5 px-2 py-0.5 rounded bg-black/80 text-[9px] font-mono text-[#a3e635] border border-[#a3e635]/40 backdrop-blur-md">
                      SCANNING...
                    </div>
                  </div>

                  {/* Futuristic HUD Corner Crosshairs */}
                  <div className="absolute top-4 left-4 w-6 h-6 border-t-2 border-l-2 border-[#a3e635]/70 pointer-events-none z-10" />
                  <div className="absolute top-4 right-4 w-6 h-6 border-t-2 border-r-2 border-[#a3e635]/70 pointer-events-none z-10" />
                  <div className="absolute bottom-4 left-4 w-6 h-6 border-b-2 border-l-2 border-[#a3e635]/70 pointer-events-none z-10" />
                  <div className="absolute bottom-4 right-4 w-6 h-6 border-b-2 border-r-2 border-[#a3e635]/70 pointer-events-none z-10" />

                  {/* Live Top HUD Tag */}
                  <div className="absolute top-4 left-6 right-6 flex items-center justify-between pointer-events-none z-10">
                    <div className="flex items-center gap-2 bg-black/75 backdrop-blur-md px-3 py-1.5 rounded-full border border-white/15 text-[11px] font-mono text-white shadow-lg">
                      <span className="w-2 h-2 rounded-full bg-red-500 animate-ping" />
                      <span className="text-[#a3e635] font-bold">LIVE AI TELEMETRY</span>
                      <span className="text-neutral-400">· 60 FPS</span>
                    </div>

                    <div className="bg-black/75 backdrop-blur-md px-3 py-1.5 rounded-full border border-white/15 text-[11px] font-mono text-white shadow-lg">
                      <span className="text-[#a3e635] font-semibold">INFERENCE:</span> 14.2ms
                    </div>
                  </div>
                </div>

                {/* Floating Bottom Telemetry Bar */}
                <div className="flex items-center justify-between text-xs font-mono pt-3.5 px-3">
                  <span
                    className={`flex items-center gap-1.5 font-bold ${isDark ? 'text-[#a3e635]' : 'text-[#00875a]'}`}
                  >
                    <span
                      className={`w-2 h-2 rounded-full animate-ping ${isDark ? 'bg-[#a3e635]' : 'bg-[#00875a]'}`}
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
          isDark ? 'border-[#193324] bg-[#08120c]' : 'border-neutral-200 bg-[#f1f4f1]'
        }`}
      >
        <div className="max-w-[1240px] mx-auto">
          <Reveal direction="bottom">
            <div className="text-center max-w-2xl mx-auto mb-16">
              <span
                className={`text-xs font-mono uppercase tracking-wider font-semibold mb-2 block ${
                  isDark ? 'text-[#a3e635]' : 'text-[#00875a]'
                }`}
              >
                CÔNG CỤ DỰ TOÁN KINH TẾ
              </span>
              <h2
                className={`apple-headline text-3xl sm:text-4xl md:text-5xl mb-4 ${isDark ? 'text-white' : 'text-[#111827]'}`}
              >
                Mô phỏng Tăng trọng & Lợi nhuận Ròng
              </h2>
              <p
                className={`apple-subhead text-sm sm:text-base ${isDark ? 'text-neutral-400' : 'text-neutral-600'}`}
              >
                Kéo thanh trượt để tính toán trọng lượng xuất chuồng, chi phí thức ăn TMR và doanh
                thu tối ưu theo từng giống bò.
              </p>
            </div>
          </Reveal>

          <Reveal direction="scale">
            <div
              className={`max-w-4xl mx-auto p-8 rounded-3xl shadow-2xl transition-all duration-500 ${
                isDark ? 'apple-card-dark border-[#2e5e43]' : 'glass-card-clean border-neutral-200'
              }`}
            >
              {/* Breed Picker */}
              <div className="flex flex-wrap items-center justify-between gap-4 mb-8 pb-6 border-b border-neutral-200/50">
                <div className={`text-sm font-bold ${isDark ? 'text-white' : 'text-[#111827]'}`}>
                  Chọn giống bò vỗ béo:
                </div>
                <div className="flex flex-wrap items-center gap-2">
                  {[
                    { id: 'angus', label: 'Bò Black Angus (F1)' },
                    { id: 'bbb', label: 'Bò 3B (Blanc-Bleu-Belge)' },
                    { id: 'brahman', label: 'Brahman lai Sind' },
                  ].map((b) => (
                    <button
                      key={b.id}
                      onClick={() => setActiveBreed(b.id as 'angus' | 'bbb' | 'brahman')}
                      className={`px-4 py-1.5 rounded-full text-xs font-bold transition-all ${
                        activeBreed === b.id
                          ? isDark
                            ? 'bg-[#a3e635] text-black shadow-lg shadow-[#a3e635]/20 scale-105'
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
                    Thời gian vỗ béo:
                  </span>
                  <span
                    className={`text-2xl font-bold font-mono ${isDark ? 'text-[#a3e635]' : 'text-[#00875a]'}`}
                  >
                    {growthDays} Ngày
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
                    isDark ? 'bg-neutral-800 accent-[#a3e635]' : 'bg-neutral-200 accent-[#00875a]'
                  }`}
                />
                <div
                  className={`flex justify-between text-[11px] font-mono mt-2 ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}
                >
                  <span>30 ngày (Nhập chuồng)</span>
                  <span>90 ngày (Tăng tốc cơ thăn)</span>
                  <span>180 ngày (Xuất chuồng tối ưu)</span>
                </div>
              </div>

              {/* Result Stats */}
              <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
                <div
                  className={`p-5 rounded-2xl border ${isDark ? 'bg-black/40 border-white/10' : 'bg-neutral-50 border-neutral-200'}`}
                >
                  <div className={`text-xs ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}>
                    Trọng lượng xuất chuồng
                  </div>
                  <div
                    className={`text-3xl font-bold font-display mt-1 ${isDark ? 'text-[#a3e635]' : 'text-[#00875a]'}`}
                  >
                    {estWeight} kg
                  </div>
                  <div
                    className={`text-[11px] mt-1 font-mono ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}
                  >
                    Tăng trọng: +{totalGain} kg
                  </div>
                </div>

                <div
                  className={`p-5 rounded-2xl border ${isDark ? 'bg-black/40 border-white/10' : 'bg-neutral-50 border-neutral-200'}`}
                >
                  <div className={`text-xs ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}>
                    Chi phí thức ăn TMR
                  </div>
                  <div
                    className={`text-2xl sm:text-3xl font-bold font-display mt-1 ${isDark ? 'text-white' : 'text-[#111827]'}`}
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
                    Lợi nhuận ròng dự kiến
                  </div>
                  <div
                    className={`text-2xl sm:text-3xl font-bold font-display mt-1 ${isDark ? 'text-[#a3e635]' : 'text-[#00875a]'}`}
                  >
                    +{estNetProfit}
                  </div>
                  <div
                    className={`text-[11px] mt-1 ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}
                  >
                    Doanh thu xuất: {totalRev}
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
          isDark ? 'border-[#193324] bg-[#060c08]' : 'border-neutral-200 bg-[#f8faf8]'
        }`}
      >
        <div className="max-w-[1240px] mx-auto">
          <div className="grid grid-cols-1 lg:grid-cols-[0.9fr_1.1fr] gap-12 items-center">
            {/* Left: Natural Product Features */}
            <Reveal direction="left">
              <div>
                <span
                  className={`text-xs font-mono uppercase tracking-wider font-semibold mb-2 block ${
                    isDark ? 'text-[#a3e635]' : 'text-[#00875a]'
                  }`}
                >
                  ỨNG DỤNG DI ĐỘNG THỰC ĐỊA (OFFLINE FIRST)
                </span>
                <h2
                  className={`apple-headline text-3xl sm:text-4xl md:text-5xl mb-6 ${isDark ? 'text-white' : 'text-[#111827]'}`}
                >
                  Chụp ảnh quét bệnh ngay tại chuồng.
                  <br />
                  Hoạt động offline 100%.
                </h2>
                <p
                  className={`apple-subhead text-sm sm:text-base mb-8 ${isDark ? 'text-neutral-300' : 'text-neutral-600'}`}
                >
                  Thiết kế chuyên biệt cho người trực tiếp chăm sóc: Cầm điện thoại rà soát từng con
                  bò, phát hiện sớm dấu hiệu bệnh da liễu trong 0.1 giây và ghi nhật ký chăm sóc tự
                  động không lo mất mạng.
                </p>

                <div className="space-y-4 mb-8">
                  {[
                    {
                      icon: Camera,
                      title: 'Chụp ảnh AI Chẩn đoán Bệnh da Liễu',
                      desc: 'Chụp nhanh vết da nghi ngờ, AI phát hiện viêm da nổi cục (LSD) trong 0.1 giây và gửi cảnh báo khẩn cấp đến chủ trại.',
                    },
                    {
                      icon: FileCheck,
                      title: 'Ghi nhận Cân nặng & Lịch Tiêm phòng',
                      desc: 'Cập nhật nhanh lượt cân đối trọng, lượng cám ăn và lịch vaccine cho từng cá thể bò chỉ với vài chạm.',
                    },
                    {
                      icon: Users,
                      title: 'Quản lý Đàn bò theo từng Ô chuồng',
                      desc: 'Dễ dàng tra cứu danh sách bò được phân công, lọc theo từng khu chuồng và xem hồ sơ sức khỏe chi tiết.',
                    },
                    {
                      icon: WifiOff,
                      title: 'Không lo mất sóng — Tự động Đồng bộ',
                      desc: 'Hoạt động mượt mà 100% trong khu chuồng sâu không có 4G/WiFi, tự động đồng bộ dữ liệu ngay khi có mạng.',
                    },
                  ].map((item, idx) => (
                    <div key={idx} className="flex items-start gap-3.5">
                      <div
                        className={`w-8 h-8 rounded-xl flex items-center justify-center shrink-0 mt-0.5 shadow-sm ${
                          isDark
                            ? 'bg-[#a3e635]/15 text-[#a3e635]'
                            : 'bg-emerald-100 text-[#00875a]'
                        }`}
                      >
                        <item.icon className="w-4 h-4" />
                      </div>
                      <div>
                        <div
                          className={`text-sm font-bold ${isDark ? 'text-white' : 'text-[#111827]'}`}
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
                      ? 'bg-gradient-to-tr from-[#193324] via-[#a3e635]/20 to-transparent'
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
                    alt="Trại viên cầm iPhone chụp ảnh AI chẩn đoán bệnh bò thực tế trong chuồng"
                    className="w-full h-auto object-cover rounded-[32px] block"
                  />

                  {/* Animated Laser Scan Beam */}
                  <div className="absolute left-0 right-0 h-1 bg-gradient-to-r from-transparent via-[#a3e635] to-transparent shadow-[0_0_15px_4px_rgba(163,230,53,0.8)] pointer-events-none animate-laser-scan z-10" />

                  {/* Futuristic Corner Brackets */}
                  <div className="absolute top-4 left-4 w-6 h-6 border-t-2 border-l-2 border-[#a3e635]/70 pointer-events-none z-10" />
                  <div className="absolute top-4 right-4 w-6 h-6 border-t-2 border-r-2 border-[#a3e635]/70 pointer-events-none z-10" />

                  {/* Floating Glass Task & Sync Telemetry Overlay */}
                  <div className="absolute bottom-4 left-4 right-4 bg-black/80 dark:bg-black/90 backdrop-blur-xl p-4 rounded-2xl border border-white/20 text-white shadow-2xl flex flex-col sm:flex-row sm:items-center justify-between gap-3 z-10 animate-float-slow">
                    <div className="flex items-center gap-3">
                      <div className="w-9 h-9 rounded-xl bg-[#a3e635]/20 border border-[#a3e635]/30 flex items-center justify-center shrink-0">
                        <Camera className="w-5 h-5 text-[#a3e635]" />
                      </div>
                      <div>
                        <div className="text-xs font-bold font-mono text-white flex items-center gap-2">
                          <span>CAMERA AI CHẨN ĐOÁN</span>
                          <span className="text-[10px] px-2 py-0.5 rounded-full bg-[#a3e635] text-black font-bold">
                            Bình thường · 98.6%
                          </span>
                        </div>
                        <div className="text-[11px] text-neutral-300 mt-0.5">
                          Tự động lưu nhật ký & gửi thông báo về máy chủ
                        </div>
                      </div>
                    </div>

                    <div className="flex items-center gap-2 text-xs font-mono text-emerald-400 shrink-0 self-end sm:self-center bg-white/10 px-3 py-1.5 rounded-xl border border-white/10">
                      <Check className="w-3.5 h-3.5" /> Sẵn sàng đồng bộ
                    </div>
                  </div>
                </div>

                {/* Subtle Bottom Caption */}
                <div className="flex items-center justify-between text-xs font-mono pt-3 px-2">
                  <span
                    className={`flex items-center gap-1.5 font-bold ${isDark ? 'text-[#a3e635]' : 'text-[#00875a]'}`}
                  >
                    <span
                      className={`w-2 h-2 rounded-full animate-ping ${isDark ? 'bg-[#a3e635]' : 'bg-[#00875a]'}`}
                    />{' '}
                    Giao diện Trại viên thực địa
                  </span>
                  <span
                    className={`font-semibold ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}
                  >
                    Hỗ trợ iOS & Android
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
          isDark ? 'border-[#193324] bg-[#08120c]' : 'border-neutral-200 bg-[#f1f4f1]'
        }`}
      >
        <div className="max-w-[1240px] mx-auto">
          <Reveal direction="bottom">
            <div className="text-center max-w-xl mx-auto mb-16">
              <span
                className={`text-xs font-mono uppercase tracking-wider font-semibold mb-2 block ${
                  isDark ? 'text-[#a3e635]' : 'text-[#00875a]'
                }`}
              >
                BẢNG GIÁ ĐẦU TƯ
              </span>
              <h2
                className={`apple-headline text-3xl sm:text-4xl md:text-5xl mb-4 ${isDark ? 'text-white' : 'text-[#111827]'}`}
              >
                Linh hoạt cho Mọi Quy mô Trang trại
              </h2>
              <p
                className={`apple-subhead text-sm sm:text-base ${isDark ? 'text-neutral-400' : 'text-neutral-600'}`}
              >
                Phù hợp cho hộ chăn nuôi cá thể đến doanh nghiệp chuỗi trang trại bò thịt quy mô
                lớn.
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
                    className={`text-base font-bold mb-1 ${isDark ? 'text-white' : 'text-[#111827]'}`}
                  >
                    Khởi Đầu
                  </h3>
                  <p className={`text-xs mb-6 ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}>
                    Trang trại hộ cá thể dưới 50 con
                  </p>
                  <div
                    className={`text-3xl font-bold font-display mb-6 ${isDark ? 'text-white' : 'text-[#111827]'}`}
                  >
                    590.000₫{' '}
                    <span
                      className={`text-xs font-normal ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}
                    >
                      /tháng
                    </span>
                  </div>
                  <ul className="space-y-3 mb-8 text-xs">
                    {[
                      'Tối đa 50 đầu bò',
                      '2 tài khoản nhân viên',
                      '100 lượt quét AI / tháng',
                      'Theo dõi tăng trọng cơ bản',
                      'Hỗ trợ qua email',
                    ].map((f) => (
                      <li
                        key={f}
                        className={`flex items-center gap-2 ${isDark ? 'text-neutral-300' : 'text-neutral-600'}`}
                      >
                        <Check
                          className={`w-4 h-4 shrink-0 ${isDark ? 'text-[#a3e635]' : 'text-[#00875a]'}`}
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
                  Bắt đầu miễn phí
                </a>
              </div>
            </Reveal>

            {/* Tier 2 (Highlighted) */}
            <Reveal direction="bottom" delay={100}>
              <div
                className={`h-full p-8 rounded-3xl flex flex-col justify-between relative border-2 shadow-2xl lg:scale-105 transition-all duration-500 ${
                  isDark ? 'bg-[#0f261a] border-[#a3e635]' : 'bg-white border-[#00875a]'
                }`}
              >
                <span
                  className={`absolute -top-3 left-8 text-white text-[10px] font-bold uppercase tracking-wider px-3 py-1 rounded-full shadow-md ${
                    isDark ? 'bg-[#a3e635] text-black' : 'bg-[#00875a] text-white'
                  }`}
                >
                  Phổ biến nhất
                </span>
                <div>
                  <h3
                    className={`text-base font-bold mb-1 ${isDark ? 'text-white' : 'text-[#111827]'}`}
                  >
                    Chuyên Nghiệp
                  </h3>
                  <p className={`text-xs mb-6 ${isDark ? 'text-neutral-300' : 'text-neutral-600'}`}>
                    Trang trại vỗ béo 50 - 300 con
                  </p>
                  <div
                    className={`text-3xl font-bold font-display mb-6 ${isDark ? 'text-[#a3e635]' : 'text-[#00875a]'}`}
                  >
                    1.490.000₫{' '}
                    <span
                      className={`text-xs font-normal ${isDark ? 'text-neutral-300' : 'text-neutral-500'}`}
                    >
                      /tháng
                    </span>
                  </div>
                  <ul className="space-y-3 mb-8 text-xs">
                    {[
                      'Không giới hạn đầu bò',
                      '15 tài khoản nhân viên',
                      'AI Vision quét không giới hạn',
                      'Quản lý khẩu phần TMR & FCR',
                      'Cảnh báo Telegram / SMS tức thì',
                      'Hỗ trợ ưu tiên Hotline 24/7',
                    ].map((f) => (
                      <li
                        key={f}
                        className={`flex items-center gap-2 ${isDark ? 'text-neutral-200' : 'text-neutral-700'}`}
                      >
                        <Check
                          className={`w-4 h-4 shrink-0 ${isDark ? 'text-[#a3e635]' : 'text-[#00875a]'}`}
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
                      ? 'bg-[#a3e635] hover:bg-[#bef264] text-black shadow-[#a3e635]/30'
                      : 'bg-black hover:bg-neutral-800 text-white shadow-black/25'
                  }`}
                >
                  Dùng thử 14 ngày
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
                    className={`text-base font-bold mb-1 ${isDark ? 'text-white' : 'text-[#111827]'}`}
                  >
                    Doanh Nghiệp
                  </h3>
                  <p className={`text-xs mb-6 ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}>
                    Chuỗi trại lớn & công ty chăn nuôi
                  </p>
                  <div
                    className={`text-3xl font-bold font-display mb-6 ${isDark ? 'text-white' : 'text-[#111827]'}`}
                  >
                    Liên hệ
                  </div>
                  <ul className="space-y-3 mb-8 text-xs">
                    {[
                      'Mọi tính năng gói Chuyên Nghiệp',
                      'Quản lý đa chi nhánh / chuỗi trại',
                      'Huấn luyện AI theo giống riêng',
                      'Tích hợp ERP doanh nghiệp',
                      'Đội ngũ kỹ thuật hỗ trợ tận nơi',
                    ].map((f) => (
                      <li
                        key={f}
                        className={`flex items-center gap-2 ${isDark ? 'text-neutral-300' : 'text-neutral-600'}`}
                      >
                        <Check
                          className={`w-4 h-4 shrink-0 ${isDark ? 'text-[#a3e635]' : 'text-[#00875a]'}`}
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
                  Liên hệ tư vấn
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
              ? 'border-[#2e5e43] bg-gradient-to-r from-[#0d2217] to-[#122e1f] text-white'
              : 'border-emerald-200 bg-gradient-to-r from-emerald-900 to-teal-950 text-white'
          }`}
        >
          <div>
            <h2 className="apple-headline text-2xl sm:text-3xl md:text-4xl text-white mb-2">
              Cùng nhau xây dựng trang trại bò thịt bền vững & sinh lời cao.
            </h2>
            <p className="apple-subhead text-xs sm:text-sm text-emerald-100">
              Gia nhập hệ sinh thái SmartCattle cùng hơn 500+ chủ trang trại trên cả nước ngay hôm
              nay.
            </p>
          </div>

          <a
            href="#pricing"
            className={`text-xs sm:text-sm font-bold rounded-full px-8 py-3.5 shrink-0 transition-all shadow-xl flex items-center gap-2 hover:scale-105 ${
              isDark
                ? 'bg-[#a3e635] hover:bg-[#bef264] text-black shadow-[#a3e635]/30'
                : 'bg-white hover:bg-emerald-50 text-[#064e3b] shadow-white/20'
            }`}
          >
            Bắt đầu với SmartCattle <ArrowRight className="w-4 h-4" />
          </a>
        </div>
      </section>

      {/* ============ 9. FOOTER ============ */}
      <footer
        className={`border-t pt-12 pb-8 px-6 text-xs transition-colors duration-700 ${
          isDark
            ? 'border-[#193324] bg-[#040805] text-neutral-400'
            : 'border-neutral-200 bg-[#f1f4f1] text-neutral-600'
        }`}
      >
        <div className="max-w-[1240px] mx-auto">
          <div className="grid grid-cols-2 sm:grid-cols-5 gap-8 mb-12">
            <div className="col-span-2">
              <div className="flex items-center gap-2.5 mb-2">
                <div className="w-7 h-7 rounded-lg overflow-hidden border border-emerald-600/30 bg-white flex items-center justify-center shrink-0">
                  <CowHeadIcon className="w-full h-full object-cover" />
                </div>
                <span className={`font-bold text-sm ${isDark ? 'text-white' : 'text-[#111827]'}`}>
                  SmartCattle OS
                </span>
              </div>
              <p className="text-xs leading-relaxed max-w-xs">
                Hệ điều hành quản lý trang trại bò thịt ứng dụng AI Thị giác và IoT thời gian thực.
              </p>
            </div>
            <div>
              <h4
                className={`font-semibold uppercase tracking-wider text-[11px] mb-3 ${isDark ? 'text-white' : 'text-[#111827]'}`}
              >
                Sản phẩm
              </h4>
              <ul className="space-y-2">
                <li>
                  <a href="#overview" className="hover:underline">
                    Trang chủ
                  </a>
                </li>
                <li>
                  <a href="#solutions" className="hover:underline">
                    Giải pháp TMR
                  </a>
                </li>
                <li>
                  <a href="#technology" className="hover:underline">
                    Thị giác AI
                  </a>
                </li>
              </ul>
            </div>
            <div>
              <h4
                className={`font-semibold uppercase tracking-wider text-[11px] mb-3 ${isDark ? 'text-white' : 'text-[#111827]'}`}
              >
                Công nghệ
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
                className={`font-semibold uppercase tracking-wider text-[11px] mb-3 ${isDark ? 'text-white' : 'text-[#111827]'}`}
              >
                Liên hệ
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
            <span>© 2026 SmartCattle. Đồ án Tốt nghiệp KLTN Đại học Bách Khoa TP.HCM.</span>
            <span>Phát triển vì ngành chăn nuôi bò thịt Việt Nam</span>
          </div>
        </div>
      </footer>
    </div>
  );
}
