import React, { useState, useEffect, useRef } from 'react';
import { flushSync } from 'react-dom';
import { Link } from 'react-router-dom';
import { appLink, appOrigin } from '@/config/hosts';
import { useLingui } from '@lingui/react/macro';
import {
  ArrowRight,
  Menu,
  X,
  Camera,
  Mail,
  Sun,
  Moon,
  Play,
  FileCheck,
  Bot,
  WifiOff,
} from 'lucide-react';
import { LanguageSwitcher } from '../../../components/ui/LanguageSwitcher';
import { MarketingPricingCarousel } from '../MarketingPricingCarousel';

// Fixed public URLs, preloaded by index.html (which also paints them before the app's script runs).
const heroLightImg = '/hero/farmer-day.webp';
const heroDarkImg = '/hero/farmer-sunset.webp';
/** 40 px previews, shown blurred under the photo until it is decoded. */
const HERO_LQIP_DAY =
  'data:image/webp;base64,UklGRiYBAABXRUJQVlA4IBoBAADQBgCdASooABYAPu1urlIppiQipWsxMB2JbACsMzRCv42KGiFYhQvcVxKaTDaXuYHoS9LoZDjGInZ5wCod8FAA+mDSYQOlE6Fs6tZN/1XU9iqnhP+AzXL5SKp5Xs++IBkVrb1GIHkcOqOaKFfprEvWFx86sg6B97IXvTDzTle7FGgzMO91231Cw7VDAJLDWTRVZ/dH+48Vd+q9qw2ssCObIdav3n0wCjwiaDBHzvc4ppu6na1ZvwZEs0atADYBvcBtLXwNcq7k+d4BIhhz9D8aVrTUFKO2C1WJHYPmRO6m4P2h3o6uAmLXRWdySByhv660DFdTtLKbWf+wgwvMGkYyD3ehr1/qh4ARqFF0tTlgkepd0rvmndQgAAA=';
const HERO_LQIP_SUNSET =
  'data:image/webp;base64,UklGRh4BAABXRUJQVlA4IBIBAACQBgCdASoYACcAPu1urVIppiQipWsxMB2JZACxHyTApF71/qlhhMVaN4l6dtSlL/1dDQG60nn3vWfSsI8AAP6141o5byPwX1WmOHTLcNgallrrWgWf7vexpjGH5sjdNa67NvelohDR7yp8DZ068AHYf12HsgHSih+muf0kWbxnM05xq1Sv19htwFlaMrtyqh8WVITOP9jUC0wdLMPq0P4LxKReP5Iizfa8gZ6WZDOBJRD7B95p3JGPcW4XeBGcZhs6EjylR/XRJuZFHWeX7W1Pc1p8YVcHX3a8tWdhJgnOfEdhyExLIHHIzgRmVlqX0IPHEkpq+klZSz4rnvcb5hqywF2YFlBNxqC8MVKuu+mnJgAA';

/** A 1x1 transparent gif: what the hidden hero <picture> loads, so it costs no request. */
const BLANK_IMG = 'data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7';

// Real screens of the product (owner web on the demo farm, field app intro), not illustrations.
import webCowProfileImg from '../../../assets/landing/web-cow-profile.webp';
import appWorkTodayImg from '../../../assets/landing/app-work-today.webp';
import appAiScanImg from '../../../assets/landing/app-ai-scan.webp';
import appAssistantImg from '../../../assets/landing/app-assistant.webp';
import appCowHistoryImg from '../../../assets/landing/app-cow-history.webp';
import { BrandMark } from '@/components/ui/BrandLogo';
import { BrowserShot, PhoneShot } from '../ProductShot';
import { IPadStory } from '../IPadStory';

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

/** Uses `<a href>` across domains when split onto `app.*`, and `<Link>` in single-host dev mode. */
function PortalLink({
  to,
  className,
  onClick,
  children,
}: {
  to: string;
  className?: string;
  onClick?: () => void;
  children: React.ReactNode;
}) {
  if (appOrigin()) {
    return (
      <a href={appLink(to)} onClick={onClick} className={className}>
        {children}
      </a>
    );
  }
  return (
    <Link to={to} onClick={onClick} className={className}>
      {children}
    </Link>
  );
}

const NAV_SECTIONS = ['overview', 'solutions', 'technology', 'field-app', 'pricing'] as const;
type NavSection = (typeof NAV_SECTIONS)[number];

/** Tracks the active section without re-rendering the landing page body; locks briefly on click to avoid flicker. */
function useActiveSection() {
  const [active, setActive] = useState<NavSection>('overview');
  const lockUntilRef = useRef(0);

  const select = (id: NavSection) => {
    lockUntilRef.current = Date.now() + 750;
    setActive(id);
  };

  useEffect(() => {
    let raf = 0;
    const read = () => {
      raf = 0;
      if (Date.now() < lockUntilRef.current) return;
      if (window.innerHeight + window.scrollY >= document.documentElement.scrollHeight - 80) {
        setActive((prev) => (prev === 'pricing' ? prev : 'pricing'));
        return;
      }
      let current: NavSection = 'overview';
      for (const id of NAV_SECTIONS) {
        const el = document.getElementById(id);
        if (el && el.getBoundingClientRect().top <= 160) current = id;
      }
      setActive((prev) => (prev === current ? prev : current));
    };
    const onScroll = () => {
      if (!raf) raf = requestAnimationFrame(read);
    };
    const onHash = () => {
      const hash = window.location.hash.replace('#', '') as NavSection;
      if (NAV_SECTIONS.includes(hash)) select(hash);
    };
    read();
    onHash();
    window.addEventListener('scroll', onScroll, { passive: true });
    window.addEventListener('hashchange', onHash);
    return () => {
      window.removeEventListener('scroll', onScroll);
      window.removeEventListener('hashchange', onHash);
      if (raf) cancelAnimationFrame(raf);
    };
  }, []);

  return { active, select };
}

/** Desktop nav with constant font-weight (zero horizontal shift) and a single GPU sliding underline bar. */
function DesktopNav({ isDark, scrolled }: { isDark: boolean; scrolled: boolean }) {
  const { t } = useLingui();
  const { active, select } = useActiveSection();
  const navRef = useRef<HTMLElement>(null);
  const linkRefs = useRef<Partial<Record<NavSection, HTMLAnchorElement | null>>>({});
  const [bar, setBar] = useState<{ left: number; width: number } | null>(null);

  const items: { id: NavSection; label: string }[] = [
    { id: 'overview', label: t`Trang chủ` },
    { id: 'solutions', label: t`Giải pháp` },
    { id: 'technology', label: t`Công nghệ AI` },
    { id: 'field-app', label: t`App thực địa` },
    { id: 'pricing', label: t`Bảng giá` },
  ];

  useEffect(() => {
    const measure = () => {
      const el = linkRefs.current[active];
      if (!el) return;
      setBar({ left: el.offsetLeft, width: el.offsetWidth });
    };
    measure();
    window.addEventListener('resize', measure, { passive: true });
    return () => window.removeEventListener('resize', measure);
  }, [active, t]);

  return (
    <nav
      ref={navRef}
      aria-label={t`Điều hướng`}
      className="relative hidden min-w-0 flex-1 items-center justify-center gap-6 text-[13.5px] font-semibold lg:gap-7 xl:flex 2xl:gap-9"
    >
      {items.map((item) => {
        const isActive = active === item.id;
        return (
          <a
            key={item.id}
            ref={(el) => {
              linkRefs.current[item.id] = el;
            }}
            href={`#${item.id}`}
            aria-current={isActive ? 'page' : undefined}
            onClick={() => select(item.id)}
            className={`relative whitespace-nowrap py-2 transition-colors duration-200 ${
              isActive
                ? isDark
                  ? 'text-mkt-lime'
                  : scrolled
                    ? 'text-mkt-green'
                    : 'text-neutral-950'
                : isDark
                  ? 'text-white/70 hover:text-white'
                  : scrolled
                    ? 'text-neutral-600 hover:text-neutral-950'
                    : 'text-neutral-900/75 hover:text-neutral-950'
            }`}
          >
            {item.label}
          </a>
        );
      })}
      {bar && (
        <span
          aria-hidden="true"
          style={{
            width: bar.width,
            transform: `translate3d(${bar.left}px, 0, 0)`,
          }}
          className={`pointer-events-none absolute bottom-0 left-0 h-[2px] rounded-full transition-[transform,width,background-color] duration-300 ease-[cubic-bezier(0.22,1,0.36,1)] will-change-transform ${
            isDark ? 'bg-mkt-lime' : scrolled ? 'bg-mkt-green' : 'bg-neutral-950'
          }`}
        />
      )}
    </nav>
  );
}

function MobileNavLinks({ isDark, onClose }: { isDark: boolean; onClose: () => void }) {
  const { t } = useLingui();
  const { active, select } = useActiveSection();
  const items: { id: NavSection; label: string }[] = [
    { id: 'overview', label: t`Trang chủ` },
    { id: 'solutions', label: t`Giải pháp` },
    { id: 'technology', label: t`Công nghệ AI` },
    { id: 'field-app', label: t`App thực địa` },
    { id: 'pricing', label: t`Bảng giá` },
  ];
  return (
    <div className="space-y-0.5">
      {items.map((item) => {
        const isActive = active === item.id;
        return (
          <a
            key={item.id}
            href={`#${item.id}`}
            aria-current={isActive ? 'page' : undefined}
            onClick={() => {
              select(item.id);
              onClose();
            }}
            className={`flex items-center gap-2.5 rounded-xl px-3.5 py-2.5 font-semibold transition-colors ${
              isActive
                ? isDark
                  ? 'text-mkt-lime'
                  : 'text-mkt-green'
                : isDark
                  ? 'text-white/80 hover:bg-white/5 hover:text-white'
                  : 'text-neutral-700 hover:bg-black/5 hover:text-neutral-950'
            }`}
          >
            <span
              aria-hidden="true"
              className={`h-4 w-[2.5px] rounded-full transition-opacity ${
                isActive
                  ? isDark
                    ? 'bg-mkt-lime opacity-100'
                    : 'bg-mkt-green opacity-100'
                  : 'opacity-0'
              }`}
            />
            {item.label}
          </a>
        );
      })}
    </div>
  );
}

export default function SmartCattleLanding() {
  const { t } = useLingui();
  const [mobileOpen, setMobileOpen] = useState(false);
  const [scrolled, setScrolled] = useState(false);
  const [isDark, setIsDark] = useState(false);

  // Field app pinned while scrolled through (wide screens, motion allowed): writes data-step and --fan on the section.
  const fieldRef = useRef<HTMLElement>(null);
  useEffect(() => {
    const el = fieldRef.current;
    if (!el) return;
    const mq = window.matchMedia('(min-width: 1024px) and (prefers-reduced-motion: no-preference)');
    let raf = 0;
    const update = () => {
      raf = 0;
      const r = el.getBoundingClientRect();
      const total = r.height - window.innerHeight;
      const p = total > 0 ? Math.min(1, Math.max(0, -r.top / total)) : 1;
      el.dataset.step = String(p < 0.27 ? 0 : p < 0.54 ? 1 : p < 0.78 ? 2 : 3);
      el.style.setProperty('--fan', String(Math.min(1, Math.max(0, (p - 0.78) / 0.16))));
    };
    const onScroll = () => {
      if (!raf) raf = requestAnimationFrame(update);
    };
    const off = () => {
      window.removeEventListener('scroll', onScroll);
      window.removeEventListener('resize', onScroll);
      if (raf) cancelAnimationFrame(raf);
      raf = 0;
    };
    const apply = () => {
      off();
      if (mq.matches) {
        el.dataset.pin = 'on';
        update();
        window.addEventListener('scroll', onScroll, { passive: true });
        window.addEventListener('resize', onScroll);
      } else {
        delete el.dataset.pin;
        delete el.dataset.step;
        el.style.removeProperty('--fan');
      }
    };
    apply();
    mq.addEventListener('change', apply);
    return () => {
      off();
      mq.removeEventListener('change', apply);
    };
  }, []);

  /**
   * One quiet cross-fade of the whole page (View Transitions) instead of 40-odd colour transitions fading
   * on their own; element transitions are off while it switches.
   */
  const toggleTheme = () => {
    const root = document.documentElement;
    const reduce = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    root.classList.add('sc-theme-switching');
    const flip = () => flushSync(() => setIsDark((v) => !v));
    const done = () => requestAnimationFrame(() => root.classList.remove('sc-theme-switching'));
    if (!document.startViewTransition || reduce) {
      flip();
      done();
      return;
    }
    document.startViewTransition(flip).finished.finally(done);
  };

  // In combined single-host mode, warm sign-up/sign-in chunks while idle.
  // When split by domain (marketing → app.*), skip prefetching chunks of another origin and preconnect instead.
  useEffect(() => {
    const origin = appOrigin();
    if (origin) {
      const link = document.createElement('link');
      link.rel = 'preconnect';
      link.href = origin;
      document.head.appendChild(link);
      return () => link.remove();
    }
    const warm = () => {
      void import('@/layouts/AuthLayout');
      void import('@/modules/auth/pages/RegisterFarmPage');
      void import('@/modules/auth/pages/LoginPage');
      void import('@/assets/authPhoto').then((m) => m.preloadAuthPhoto());
    };
    if (typeof window.requestIdleCallback === 'function') {
      const id = window.requestIdleCallback(warm, { timeout: 4000 });
      return () => window.cancelIdleCallback(id);
    }
    const id = window.setTimeout(warm, 2500);
    return () => window.clearTimeout(id);
  }, []);

  // The header only changes at 20 px: read once per frame, passively, and skip the render when nothing flips.
  useEffect(() => {
    let raf = 0;
    const read = () => {
      raf = 0;
      setScrolled(window.scrollY > 20);
    };
    const onScroll = () => {
      if (!raf) raf = requestAnimationFrame(read);
    };
    read();
    window.addEventListener('scroll', onScroll, { passive: true });
    return () => {
      window.removeEventListener('scroll', onScroll);
      if (raf) cancelAnimationFrame(raf);
    };
  }, []);

  return (
    <div
      className={`min-h-screen font-sans transition-colors duration-700 overflow-x-clip ${
        isDark
          ? 'bg-night-900 text-mkt-snow selection:bg-mkt-lime selection:text-black'
          : 'bg-mkt-mist text-mkt-ink selection:bg-mkt-green selection:text-white'
      }`}
    >
      <style>{`
        .sc-theme-switching, .sc-theme-switching * { transition: none !important; }
        .sc-finger { animation: sc-finger 2.4s ease-in-out infinite; }
        @keyframes sc-finger { 50% { scale: .94; } }
        .sc-press-halo { animation: sc-press-halo .9s cubic-bezier(.2,.8,.2,1) both; }
        @keyframes sc-press-halo { 0% { opacity: 0; scale: .6; } 25% { opacity: 1; scale: 1; } 100% { opacity: 0; scale: 1.25; } }
        .sc-press-dot { animation: sc-press-dot .5s cubic-bezier(.2,.8,.2,1) both; }
        .sc-press-ring { animation: sc-press-ring .75s cubic-bezier(.2,.8,.2,1) both; }
        @keyframes sc-press-dot { 0% { scale: 1; opacity: 1; } 35% { scale: .78; opacity: 1; } 100% { scale: .9; opacity: 0; } }
        @keyframes sc-press-ring { 0% { scale: .8; opacity: .9; } 100% { scale: 2.6; opacity: 0; } }
        /* Scroll-linked motion: transform and opacity only; static where unsupported or motion is reduced. */
        @supports (animation-timeline: scroll()) {
          @media (prefers-reduced-motion: no-preference) and (min-width: 768px) {
            .sc-hero-photo { animation: sc-hero-photo linear both; animation-timeline: scroll(root); animation-range: 0 100vh; }
            .sc-hero-copy { animation: sc-hero-copy linear both; animation-timeline: scroll(root); animation-range: 0 85vh; }
          }
        }
        @keyframes sc-hero-photo { to { transform: translateY(16vh) scale(1.06); } }
        @keyframes sc-hero-copy { to { transform: translateY(-10vh); opacity: 0; } }
        /* Field app, pinned on wide screens: the phone stays while its screen and the lit feature follow the scroll. */
        [data-pin] { height: 330vh; padding-top: 0 !important; padding-bottom: 0 !important; overflow: visible !important; }
        [data-pin] > .sc-pin-stage { position: sticky; top: 0; height: 100vh; display: flex; align-items: center; }
        [data-pin] .sc-phones { height: min(660px, 74vh); max-width: min(720px, 46vw); }
        [data-screen] { opacity: 0; transform: scale(1.015); transition: opacity .45s ease, transform .6s cubic-bezier(.16,1,.3,1); }
        [data-pin][data-step="0"] [data-screen="work"], [data-pin][data-step="2"] [data-screen="ask"] { opacity: 1; transform: none; }
        [data-feat] { transition: opacity .45s ease, transform .45s cubic-bezier(.16,1,.3,1); }
        [data-pin][data-step="0"] [data-feat]:not([data-feat="0"]),
        [data-pin][data-step="1"] [data-feat]:not([data-feat="1"]),
        [data-pin][data-step="2"] [data-feat]:not([data-feat="2"]) { opacity: .32; }
        [data-pin][data-step="0"] [data-feat="0"], [data-pin][data-step="1"] [data-feat="1"], [data-pin][data-step="2"] [data-feat="2"] { transform: translateX(6px); }
        .sc-fan-l, .sc-fan-r { will-change: transform, opacity; }
        .sc-fan-l { transform: perspective(1600px) translateX(calc((1 - var(--fan, 1)) * 72%)) rotateY(calc(var(--fan, 1) * 24deg)) rotateZ(calc(var(--fan, 1) * -2deg)); opacity: var(--fan, 1); }
        .sc-fan-r { transform: perspective(1600px) translateX(calc((1 - var(--fan, 1)) * -72%)) rotateY(calc(var(--fan, 1) * -24deg)) rotateZ(calc(var(--fan, 1) * 2deg)); opacity: var(--fan, 1); }
        ::view-transition-old(root), ::view-transition-new(root) { animation-duration: 320ms; animation-timing-function: cubic-bezier(.4,0,.2,1); }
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
        /* The breathing glow is a second shadow faded in and out (opacity runs on the GPU), not an animated
           box-shadow, which made Chrome repaint the button on every frame, forever. */
        .btn-black-glow, .btn-lime-glow { position: relative; isolation: isolate; }
        .btn-black-glow { box-shadow: 0 4px 14px rgba(0, 0, 0, 0.2) !important; }
        .btn-lime-glow { box-shadow: 0 0 20px rgba(163, 230, 53, 0.25) !important; }
        .btn-black-glow::after, .btn-lime-glow::after {
          content: ''; position: absolute; inset: 0; z-index: -1; border-radius: inherit; pointer-events: none;
          opacity: 0; will-change: opacity; animation: scGlowBreath 3s ease-in-out infinite;
        }
        .btn-black-glow::after { box-shadow: 0 8px 25px rgba(0, 0, 0, 0.35); }
        .btn-lime-glow::after { box-shadow: 0 0 45px rgba(163, 230, 53, 0.6); }
        @keyframes scGlowBreath { 50% { opacity: 1; } }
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
          <a
            href="#overview"
            aria-label="SmartCattle"
            className={`group flex cursor-pointer items-center gap-2.5 ${
              isDark ? 'text-white' : 'text-white md:text-mkt-green'
            }`}
          >
            <span className="flex h-10 w-10 items-center justify-center rounded-full bg-[#00875a] text-white shadow-[0_6px_18px_-6px_rgba(0,135,90,.6)] ring-1 ring-white/40 transition-transform duration-500 group-hover:scale-105">
              <BrandMark className="h-[34px] w-[34px]" />
            </span>
            <span
              className={`text-[15px] font-extrabold uppercase tracking-[0.14em] transition-colors ${
                isDark ? 'text-white' : scrolled ? 'text-mkt-ink' : 'text-white md:text-mkt-ink'
              }`}
            >
              SmartCattle
            </span>
          </a>

          {/* Navigation Links (Smooth GPU sliding underline, zero pill) */}
          <DesktopNav isDark={isDark} scrolled={scrolled} />

          {/* Right Actions: Theme Toggle + Login + CTA */}
          <div className="hidden shrink-0 items-center gap-2 xl:flex 2xl:gap-3">
            <LanguageSwitcher variant="landing" isDark={isDark} />

            {/* Theme Toggle Button */}
            <button
              onClick={toggleTheme}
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

            <PortalLink
              to="/login"
              className={`text-[13px] font-semibold px-3 py-2 transition-colors ${
                isDark ? 'text-zinc-300 hover:text-white' : 'text-zinc-700 hover:text-black'
              }`}
            >
              {t`Đăng nhập`}
            </PortalLink>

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
              onClick={toggleTheme}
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
            <MobileNavLinks isDark={isDark} onClose={() => setMobileOpen(false)} />
            <div
              className={`mt-2 flex flex-col gap-2 border-t px-1 pt-3 sm:flex-row sm:items-center sm:justify-between ${isDark ? 'border-white/10' : 'border-black/10'}`}
            >
              <PortalLink
                to="/login"
                onClick={() => setMobileOpen(false)}
                className={`rounded-2xl px-3.5 py-3 font-semibold transition-colors ${isDark ? 'text-emerald-300 hover:bg-white/10' : 'text-emerald-700 hover:bg-emerald-500/10'}`}
              >
                {t`Đăng nhập`}
              </PortalLink>
              <PortalLink
                to="/register"
                onClick={() => setMobileOpen(false)}
                className={`flex items-center justify-center gap-2 rounded-2xl px-4 py-3 font-bold shadow-lg transition-transform active:scale-[0.98] ${isDark ? 'bg-mkt-lime text-night-900 shadow-mkt-lime/20' : 'bg-black text-white shadow-black/15'}`}
              >
                {t`Tạo trang trại`} <ArrowRight className="h-4 w-4" />
              </PortalLink>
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
          {/*
            One photo for both themes (dark mode dims it); it drifts slower than the page (sc-hero-photo).
          */}
          <div
            className="sc-hero-photo absolute inset-0 hidden bg-cover bg-center md:block"
            style={{ backgroundImage: `url(${HERO_LQIP_DAY})` }}
          >
            {/* Each device downloads only its own hero: wide screens this photo, phones the one below. */}
            <picture>
              <source media="(min-width: 768px)" srcSet={heroLightImg} />
              <img
                src={BLANK_IMG}
                alt={t`Kỹ sư nông nghiệp quản lý trang trại bò thịt ban ngày`}
                width={1376}
                height={768}
                fetchPriority="high"
                decoding="async"
                className={`absolute inset-0 w-full h-full object-cover object-center animate-hero-bg will-change-transform md:block ${
                  isDark ? 'brightness-[.62] saturate-[.8] hue-rotate-[-8deg]' : ''
                }`}
              />
            </picture>
          </div>

          <picture
            className="absolute inset-0 block bg-cover bg-center md:hidden"
            style={{ backgroundImage: `url(${HERO_LQIP_SUNSET})` }}
          >
            <source media="(min-width: 768px)" srcSet={BLANK_IMG} />
            <img
              src={heroDarkImg}
              alt={t`Toàn cảnh trang trại bò thịt lúc hoàng hôn`}
              width={1376}
              height={768}
              fetchPriority="high"
              decoding="async"
              className="absolute inset-0 block h-full w-full object-cover object-center md:hidden"
            />
          </picture>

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
        <div className="max-w-[1240px] mx-auto w-full my-auto relative z-20 sc-hero-copy">
          <div className="max-w-[22rem] sm:max-w-2xl">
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
              {t`Quản lý toàn bộ đàn, từng khu chuồng, từng con bò — với AI hỗ trợ sàng lọc viêm da nổi cục ngay trên điện thoại của bạn.`}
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
        className={`py-28 px-6 transition-colors duration-700 relative overflow-hidden isolate ${
          isDark
            ? 'bg-night-900 text-white'
            : 'bg-gradient-to-b from-white via-mkt-mist to-mkt-mist text-mkt-black'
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
          <div className="mb-20">
            <div className="grid grid-cols-1 lg:grid-cols-[1.15fr_0.85fr] gap-10 items-center">
              {/* Left: 3D Floating Cinematic AI Cow Scan Viewport */}
              <Reveal direction="left">
                <div className="relative pb-10 pr-10 sm:pb-12 sm:pr-14">
                  <BrowserShot
                    src={webCowProfileImg}
                    width={1600}
                    height={978}
                    alt={t`Hồ sơ một con bò: nhiệt độ, cân nặng, tăng trọng và kết quả quét da bằng AI`}
                    isDark={isDark}
                  />
                  <PhoneShot
                    src={appCowHistoryImg}
                    alt={t`Cùng con bò SC-27001 trên app của nhân viên: nhiệt, cân và lịch sử ghi`}
                    isDark={isDark}
                    className="absolute bottom-4 right-1 w-[30%] max-w-[190px] rotate-[4deg] transition-transform duration-700 ease-[cubic-bezier(.16,1,.3,1)] hover:rotate-0"
                  />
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
                    {t`MỘT CON BÒ · HAI MÀN HÌNH`}
                  </span>
                  <h3
                    className={`apple-headline text-2xl sm:text-4xl mb-4 ${isDark ? 'text-white' : 'text-mkt-black'}`}
                  >
                    {t`Mỗi con bò một hồ sơ sống.`}
                  </h3>
                  <p
                    className={`apple-subhead text-sm mb-8 leading-relaxed ${isDark ? 'text-neutral-300' : 'text-mkt-muted'}`}
                  >
                    {t`Nhân viên ghi nhiệt, cân và chụp da ngay tại chuồng; chủ trại thấy liền trên web, AI sàng lọc sớm viêm da nổi cục. Kết quả hỗ trợ, không thay chẩn đoán thú y.`}
                  </p>

                  {/* 3 Metric Pills */}
                  <div
                    className={`grid grid-cols-3 gap-3 pt-6 border-t ${isDark ? 'border-white/10' : 'border-neutral-200'}`}
                  >
                    <div>
                      <div
                        className={`text-xl font-bold font-mono ${isDark ? 'text-mkt-lime' : 'text-mkt-green'}`}
                      >
                        LSD
                      </div>
                      <div
                        className={`text-[11px] mt-0.5 ${isDark ? 'text-neutral-400' : 'text-neutral-500 font-semibold'}`}
                      >
                        {t`Bệnh được sàng lọc`}
                      </div>
                    </div>
                    <div>
                      <div
                        className={`text-xl font-bold font-mono ${isDark ? 'text-white' : 'text-mkt-black'}`}
                      >
                        4 + 2
                      </div>
                      <div
                        className={`text-[11px] mt-0.5 ${isDark ? 'text-neutral-400' : 'text-neutral-500 font-semibold'}`}
                      >
                        {t`Ảnh mỗi lần quét`}
                      </div>
                    </div>
                    <div>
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
        </div>
      </section>

      {/* ============ 4. SECTION: OUR TECHNOLOGY — FEATURING PASTURE AI SCANNER ============ */}
      <section id="technology" className="transition-colors duration-700">
        <IPadStory isDark={isDark} />
      </section>

      {/* ============ 6. SECTION: OFFLINE FIELD APP (NATURAL PRODUCT COPY) ============ */}
      <section
        ref={fieldRef}
        id="field-app"
        className={`py-24 px-6 transition-colors duration-700 overflow-hidden ${
          isDark ? 'bg-night-900' : 'bg-mkt-mist'
        }`}
      >
        <div className="sc-pin-stage max-w-[1240px] mx-auto">
          <div className="grid w-full grid-cols-1 lg:grid-cols-[0.9fr_1.1fr] gap-12 items-center">
            {/* Left: Natural Product Features */}
            <Reveal direction="left">
              <div>
                <span
                  className={`text-xs font-mono uppercase tracking-wider font-semibold mb-2 block ${
                    isDark ? 'text-mkt-lime' : 'text-mkt-green'
                  }`}
                >
                  {t`APP HIỆN TRƯỜNG CHO NHÂN VIÊN`}
                </span>
                <h2
                  className={`apple-headline text-3xl sm:text-4xl md:text-5xl mb-6 ${isDark ? 'text-white' : 'text-mkt-ink'}`}
                >
                  {t`Chụp ảnh quét bệnh ngay tại chuồng.`}
                  <br />
                  {t`Mất sóng vẫn ghi được.`}
                </h2>
                <p
                  className={`apple-subhead text-sm sm:text-base mb-8 ${isDark ? 'text-neutral-300' : 'text-neutral-600'}`}
                >
                  {t`Thiết kế chuyên biệt cho người trực tiếp chăm sóc: Cầm điện thoại rà soát từng con bò, sàng lọc sớm dấu hiệu viêm da nổi cục và ghi nhật ký chăm sóc, kể cả khi mất mạng.`}
                </p>

                <div className="space-y-4 mb-8">
                  {[
                    {
                      icon: FileCheck,
                      title: t`Ghi nhận Cân nặng & Lịch Tiêm phòng`,
                      desc: t`Cập nhật nhanh lượt cân đối trọng, lượng cám ăn và lịch vaccine cho từng cá thể bò chỉ với vài chạm.`,
                    },
                    {
                      icon: Camera,
                      title: t`Chụp ảnh AI Sàng lọc Bệnh da`,
                      desc: t`Chụp nhanh vết da nghi ngờ, AI sàng lọc viêm da nổi cục (LSD) và báo ngay cho chủ trại.`,
                    },
                    {
                      icon: Bot,
                      title: t`Trợ lý AI cho việc hằng ngày`,
                      desc: t`Hỏi còn việc gì hôm nay, nhờ ghi cân, ghi cho ăn, ghi tiêm; mọi thao tác ghi đều chờ bạn xác nhận.`,
                    },
                    {
                      icon: WifiOff,
                      title: t`Không lo mất sóng — Tự động Đồng bộ`,
                      desc: t`Chuồng xa không có sóng vẫn ghi được; app tự gửi lên khi có mạng lại.`,
                    },
                  ].map((item, idx) => (
                    <div key={idx} data-feat={idx} className="flex items-start gap-3.5">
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

            {/* Right: the field app on a worker's iPhone: today's work, an AI skin scan, the assistant */}
            <Reveal direction="right">
              <div className="sc-phones relative mx-auto h-[400px] w-full max-w-[560px] sm:h-[480px]">
                <div
                  aria-hidden
                  className={`pointer-events-none absolute inset-x-6 top-1/2 h-3/4 -translate-y-1/2 rounded-full blur-3xl ${
                    isDark
                      ? 'bg-[radial-gradient(closest-side,rgba(52,211,153,.32),transparent)]'
                      : 'bg-[radial-gradient(closest-side,rgba(16,185,129,.30),transparent)]'
                  }`}
                />
                <PhoneShot
                  src={appWorkTodayImg}
                  alt={t`Việc trong ngày của nhân viên trên cung giờ, việc đang làm và việc tiếp theo`}
                  isDark={isDark}
                  className="sc-fan-l absolute left-0 top-12 w-[36%]"
                />
                <PhoneShot
                  src={appAssistantImg}
                  alt={t`Trợ lý AI trong app: việc còn lại hôm nay, ghi cân, ghi cho ăn, ghi tiêm`}
                  isDark={isDark}
                  className="sc-fan-r absolute right-0 top-12 w-[36%]"
                />
                <PhoneShot
                  src={appAiScanImg}
                  alt={t`Quét da bằng AI ngay tại chuồng: nghi viêm da nổi cục, kèm hướng dẫn cách ly và báo chủ trại`}
                  layers={[
                    {
                      key: 'work',
                      src: appWorkTodayImg,
                      alt: t`Việc trong ngày của nhân viên trên cung giờ, việc đang làm và việc tiếp theo`,
                    },
                    {
                      key: 'ask',
                      src: appAssistantImg,
                      alt: t`Trợ lý AI trong app: việc còn lại hôm nay, ghi cân, ghi cho ăn, ghi tiêm`,
                    },
                  ]}
                  isDark={isDark}
                  className="absolute left-1/2 top-0 z-10 w-[42%] -translate-x-1/2 transition-transform duration-700 ease-[cubic-bezier(.16,1,.3,1)] hover:-translate-y-2"
                />
              </div>
            </Reveal>
          </div>
        </div>
      </section>

      {/* ============ 7. SECTION: PRICING ============ */}
      <section id="pricing" className="py-24 transition-colors duration-700 overflow-hidden">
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
        </div>

        <Reveal direction="bottom" delay={100} className="w-full">
          <MarketingPricingCarousel isDark={isDark} />
        </Reveal>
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
              {t`Tạo trại miễn phí, mời nhân viên và bắt đầu ghi từ lô đầu tiên.`}
            </p>
          </div>

          <PortalLink
            to="/register"
            className={`text-xs sm:text-sm font-bold rounded-full px-8 py-3.5 shrink-0 transition-all shadow-xl flex items-center gap-2 no-underline hover:scale-105 ${
              isDark
                ? 'bg-mkt-lime hover:bg-mkt-lime-soft text-black shadow-mkt-lime/30'
                : 'bg-white hover:bg-emerald-50 text-mkt-green-deep shadow-white/20'
            }`}
          >
            {t`Bắt đầu với SmartCattle`} <ArrowRight className="w-4 h-4" />
          </PortalLink>
        </div>
      </section>

      {/* ============ 9. FOOTER ============ */}
      <footer
        className={`border-t px-6 pb-8 pt-14 text-[13px] transition-colors duration-700 ${
          isDark
            ? 'border-night-550 bg-night-950 text-neutral-400'
            : 'border-neutral-200 bg-mkt-mist-2 text-neutral-600'
        }`}
      >
        <div className="mx-auto max-w-[1240px]">
          <div className="mb-12 grid grid-cols-2 gap-x-8 gap-y-10 md:grid-cols-[1.7fr_1fr_1fr_1fr_1.5fr]">
            <div className="col-span-2 md:col-span-1">
              <div
                className={`mb-3 flex items-center gap-2.5 ${isDark ? 'text-mkt-lime' : 'text-mkt-green'}`}
              >
                <BrandMark className="h-8 w-8" />
                <span
                  className={`text-[13px] font-extrabold uppercase tracking-[0.14em] ${isDark ? 'text-white' : 'text-mkt-ink'}`}
                >
                  SmartCattle
                </span>
              </div>
              <p className="m-0 max-w-xs leading-relaxed">
                {t`Quản lý trại bò thịt: web cho chủ trại, app hiện trường cho nhân viên, AI sàng lọc viêm da nổi cục.`}
              </p>
            </div>

            {[
              {
                title: t`Sản phẩm`,
                links: [
                  { label: t`Web cho chủ trại`, href: '#technology' },
                  { label: t`App hiện trường`, href: '#field-app' },
                  { label: t`Sàng lọc da bằng AI`, href: '#solutions' },
                  { label: t`Bảng giá`, href: '#pricing' },
                ],
              },
              {
                title: t`Tài khoản`,
                links: [
                  { label: t`Đăng ký`, to: '/register', portal: true },
                  { label: t`Đăng nhập`, to: '/login', portal: true },
                  { label: t`Quên mật khẩu`, to: '/forgot-password', portal: true },
                ],
              },
              {
                title: t`Pháp lý`,
                links: [
                  { label: t`Điều khoản sử dụng`, to: '/terms' },
                  { label: t`Chính sách bảo mật`, to: '/privacy' },
                ],
              },
            ].map((col) => (
              <nav key={col.title} aria-label={col.title}>
                <h4
                  className={`mb-4 text-[11px] font-semibold uppercase tracking-wider ${isDark ? 'text-white' : 'text-mkt-ink'}`}
                >
                  {col.title}
                </h4>
                <ul className="m-0 list-none space-y-2.5 p-0">
                  {col.links.map((l) => (
                    <li key={l.label}>
                      {'portal' in l && l.portal ? (
                        <PortalLink
                          to={l.to as string}
                          className={`no-underline transition-colors ${isDark ? 'hover:text-white' : 'hover:text-mkt-ink'}`}
                        >
                          {l.label}
                        </PortalLink>
                      ) : 'to' in l ? (
                        <Link
                          to={l.to as string}
                          className={`no-underline transition-colors ${isDark ? 'hover:text-white' : 'hover:text-mkt-ink'}`}
                        >
                          {l.label}
                        </Link>
                      ) : (
                        <a
                          href={l.href}
                          className={`no-underline transition-colors ${isDark ? 'hover:text-white' : 'hover:text-mkt-ink'}`}
                        >
                          {l.label}
                        </a>
                      )}
                    </li>
                  ))}
                </ul>
              </nav>
            ))}

            <div className="col-span-2 md:col-span-1">
              <h4
                className={`mb-4 text-[11px] font-semibold uppercase tracking-wider ${isDark ? 'text-white' : 'text-mkt-ink'}`}
              >
                {t`Liên hệ`}
              </h4>
              <ul className="m-0 list-none space-y-3 p-0">
                {[
                  /* eslint-disable lingui/no-unlocalized-strings -- people's names are not translated */
                  { name: 'Nguyễn Võ Hiệp', email: 'nguyenvohiep2044@gmail.com' },
                  { name: 'Lê Quang Huy', email: 'huylee2044@gmail.com' },
                  /* eslint-enable lingui/no-unlocalized-strings */
                ].map((c) => (
                  <li key={c.email}>
                    <span
                      className={`block font-medium ${isDark ? 'text-neutral-200' : 'text-mkt-ink'}`}
                    >
                      {c.name}
                    </span>
                    <a
                      href={`mailto:${c.email}`}
                      className={`inline-flex items-center gap-1.5 no-underline transition-colors ${isDark ? 'hover:text-white' : 'hover:text-mkt-ink'}`}
                    >
                      <Mail className="h-3.5 w-3.5 shrink-0" aria-hidden />
                      {c.email}
                    </a>
                  </li>
                ))}
              </ul>
            </div>
          </div>

          <div
            className={`flex flex-col gap-2 border-t pt-6 text-[12px] sm:flex-row sm:items-center sm:justify-between ${
              isDark ? 'border-white/10 text-neutral-500' : 'border-black/[0.07] text-neutral-500'
            }`}
          >
            <span>{t`© 2026 SmartCattle. Bảo lưu mọi quyền.`}</span>
            <span>{t`Khoá luận tốt nghiệp · Khoa Công nghệ Thông tin · Trường Đại học Công nghiệp TP.HCM (IUH)`}</span>
          </div>
        </div>
      </footer>
    </div>
  );
}
