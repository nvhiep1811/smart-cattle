import { useLingui } from '@lingui/react/macro';
import React, { useEffect, useRef, useState } from 'react';
import { fadeInOnLoad } from './fadeIn';

import lightDash from '@/assets/landing/ipad/light-dash.webp';
import lightPlan from '@/assets/landing/ipad/light-plan.webp';
import lightTasks from '@/assets/landing/ipad/light-tasks.webp';
import lightAssistant from '@/assets/landing/ipad/light-assistant.webp';
import lightHealth from '@/assets/landing/ipad/light-health.webp';
import lightSkin from '@/assets/landing/ipad/light-skin.webp';
import lightFcr from '@/assets/landing/ipad/light-fcr.webp';
import lightProfit from '@/assets/landing/ipad/light-profit.webp';
import darkDash from '@/assets/landing/ipad/dark-dash.webp';
import darkPlan from '@/assets/landing/ipad/dark-plan.webp';
import darkTasks from '@/assets/landing/ipad/dark-tasks.webp';
import darkAssistant from '@/assets/landing/ipad/dark-assistant.webp';
import darkHealth from '@/assets/landing/ipad/dark-health.webp';
import darkSkin from '@/assets/landing/ipad/dark-skin.webp';
import darkFcr from '@/assets/landing/ipad/dark-fcr.webp';
import darkProfit from '@/assets/landing/ipad/dark-profit.webp';

/**
 * One owner's day on the web app, told in an iPad while the page scrolls: the iPad stays pinned, a fingertip glides
 * to the control that leads on (the sidebar item, the photo set, the close button, the next tab), presses, and the
 * screen turns to the next page. Every screen is a real capture of the demo farm at 1180 x 820; each `tap` is where
 * that control sits on the screen it is pressed on, in % of the screen.
 */
/** Glow colour behind the iPad for each screen (rgb). */
const TINT: Record<string, string> = {
  dash: '16 185 129',
  plan: '20 184 166',
  tasks: '34 197 94',
  assistant: '45 212 191',
  health: '244 63 94',
  skin: '251 113 133',
  fcr: '132 204 22',
  profit: '245 158 11',
};

type Step = {
  key: string;
  light: string;
  dark: string;
  title: string;
  text: string;
  tap?: { x: number; y: number };
};

/** Scroll height per step, in viewport heights. */
const STEP_VH = 70;

/** Wide screens with motion allowed get the pinned story; everyone else gets the screens one under another. */
const PIN_QUERY = '(min-width: 1024px) and (prefers-reduced-motion: no-preference)';

const usePinned = () => {
  const [pinned, setPinned] = useState(() => window.matchMedia(PIN_QUERY).matches);
  useEffect(() => {
    const mq = window.matchMedia(PIN_QUERY);
    const on = () => setPinned(mq.matches);
    mq.addEventListener('change', on);
    return () => mq.removeEventListener('change', on);
  }, []);
  return pinned;
};

/** The current step and whether the finger is already on its way to the next control. */
const useStoryProgress = (
  ref: React.RefObject<HTMLElement | null>,
  count: number,
  enabled: boolean,
) => {
  const [state, setState] = useState({ step: 0, armed: false });
  useEffect(() => {
    const el = ref.current;
    if (!el || !enabled) return;
    let raf = 0;
    const update = () => {
      raf = 0;
      const r = el.getBoundingClientRect();
      const total = r.height - window.innerHeight;
      const p = total > 0 ? Math.min(0.9999, Math.max(0, -r.top / total)) : 0;
      el.style.setProperty('--story', String(p));
      el.style.setProperty(
        '--enter',
        String(Math.min(1, Math.max(0, 1 - r.top / window.innerHeight))),
      );
      const pos = p * count;
      const step = Math.floor(pos);
      const armed = step < count - 1 && pos - step > 0.45;
      setState((s) => (s.step === step && s.armed === armed ? s : { step, armed }));
    };
    const onScroll = () => {
      if (!raf) raf = requestAnimationFrame(update);
    };
    update();
    window.addEventListener('scroll', onScroll, { passive: true });
    window.addEventListener('resize', onScroll);
    return () => {
      window.removeEventListener('scroll', onScroll);
      window.removeEventListener('resize', onScroll);
      if (raf) cancelAnimationFrame(raf);
    };
  }, [ref, count, enabled]);
  return state;
};

/** iPad Pro, landscape: thin aluminium band, even black bezel, front camera on the long edge. Sizes in cqw. */
const IPadFrame: React.FC<{ isDark: boolean; children: React.ReactNode }> = ({
  isDark,
  children,
}) => (
  <div style={{ containerType: 'inline-size' }} className="w-full">
    <div
      className={`relative ${
        isDark
          ? 'shadow-[0_50px_100px_-40px_rgba(0,0,0,.95),0_0_0_1px_rgba(255,255,255,.06)]'
          : 'shadow-[0_50px_100px_-45px_rgba(6,60,40,.55),0_0_0_1px_rgba(15,23,42,.08)]'
      }`}
      style={{
        borderRadius: '3.7cqw',
        padding: '0.55cqw',
        background: isDark
          ? 'linear-gradient(150deg,#55565b 0%,#26272a 22%,#4b4c51 48%,#1c1d20 74%,#3a3b3f 100%)'
          : 'linear-gradient(150deg,#f4f4f6 0%,#b9babf 20%,#eeeef1 46%,#a4a5aa 72%,#dcdde1 100%)',
      }}
    >
      <div className="relative bg-[#0b0b0c]" style={{ borderRadius: '3.2cqw', padding: '2.1cqw' }}>
        <span
          aria-hidden
          className="absolute left-1/2 -translate-x-1/2 rounded-full bg-[#1d2430] shadow-[inset_0_0_0_1px_rgba(255,255,255,.08)]"
          style={{ top: '0.8cqw', width: '0.55cqw', height: '0.55cqw' }}
        />
        <div
          className="relative overflow-hidden bg-white"
          style={{ borderRadius: '1.3cqw', aspectRatio: '1180 / 820' }}
        >
          {children}
          <span
            aria-hidden
            className="pointer-events-none absolute inset-0 bg-[linear-gradient(118deg,rgba(255,255,255,.14)_0%,rgba(255,255,255,0)_30%,rgba(255,255,255,0)_72%,rgba(255,255,255,.05)_100%)]"
          />
        </div>
      </div>
    </div>
  </div>
);

/** The fingertip: a glass pad that comes in from below right, settles on the control and breathes. */
const Finger: React.FC<{ at?: { x: number; y: number }; visible: boolean }> = ({ at, visible }) => {
  const x = at?.x ?? 50;
  const y = at?.y ?? 60;
  return (
    <span
      aria-hidden
      className="pointer-events-none absolute z-20 transition-[left,top,opacity] duration-[900ms] ease-[cubic-bezier(.16,1,.3,1)]"
      style={{
        left: `${visible ? x : Math.min(x + 14, 104)}%`,
        top: `${visible ? y : Math.min(y + 22, 112)}%`,
        opacity: visible && at ? 1 : 0,
      }}
    >
      <span className="sc-finger absolute block h-[3.2cqw] min-h-[28px] w-[3.2cqw] min-w-[28px] -translate-x-1/2 -translate-y-1/2 rounded-full border border-white/75 bg-[radial-gradient(circle_at_34%_28%,rgba(255,255,255,.95),rgba(255,255,255,.45)_42%,rgba(140,150,145,.38)_100%)] shadow-[0_10px_24px_-4px_rgba(0,0,0,.35),0_0_0_6px_rgba(255,255,255,.12)] backdrop-blur-[3px]" />
    </span>
  );
};

/** The press: the pad sinks, a ring spreads and the control under it flashes, once, where the finger was. */
const Press: React.FC<{ at: { x: number; y: number } }> = ({ at }) => (
  <span
    aria-hidden
    className="pointer-events-none absolute z-20"
    style={{ left: `${at.x}%`, top: `${at.y}%` }}
  >
    <span className="sc-press-halo absolute block h-[7cqw] w-[7cqw] -translate-x-1/2 -translate-y-1/2 rounded-full bg-[radial-gradient(closest-side,rgba(52,211,153,.55),rgba(52,211,153,0))]" />
    <span className="sc-press-dot absolute block h-[3.2cqw] min-h-[28px] w-[3.2cqw] min-w-[28px] -translate-x-1/2 -translate-y-1/2 rounded-full border border-white/80 bg-white/55" />
    <span className="sc-press-ring absolute block h-[3.2cqw] min-h-[28px] w-[3.2cqw] min-w-[28px] -translate-x-1/2 -translate-y-1/2 rounded-full border-2 border-white/90" />
  </span>
);

export const IPadStory: React.FC<{ isDark: boolean }> = ({ isDark }) => {
  const { t } = useLingui();
  const steps: Step[] = [
    {
      key: 'dash',
      light: lightDash,
      dark: darkDash,
      title: t`Bảng điều khiển`,
      text: t`Mở máy là thấy trại hôm nay: thu chi, các lô đang nuôi, việc chờ bạn.`,
      tap: { x: 3.22, y: 45.12 },
    },
    {
      key: 'plan',
      light: lightPlan,
      dark: darkPlan,
      title: t`Lịch chăm sóc`,
      text: t`Cả lô theo một phương pháp 40 ngày, từng việc từng giờ.`,
      tap: { x: 3.22, y: 24.63 },
    },
    {
      key: 'tasks',
      light: lightTasks,
      dark: darkTasks,
      title: t`Việc hôm nay`,
      text: t`Giao việc theo giờ, thấy ai đang rảnh, ai đang làm.`,
      tap: { x: 3.22, y: 65.61 },
    },
    {
      key: 'assistant',
      light: lightAssistant,
      dark: darkAssistant,
      title: t`Trợ lý AI`,
      text: t`Nhờ lên lịch bằng một câu; đề xuất chỉ thành việc khi bạn xác nhận.`,
      tap: { x: 3.22, y: 40 },
    },
    {
      key: 'health',
      light: lightHealth,
      dark: darkHealth,
      title: t`Sổ bệnh`,
      text: t`Ca bệnh từ nhân viên báo và AI, kèm nhiệt, cân và ảnh.`,
      tap: { x: 72.12, y: 95.3 },
    },
    {
      key: 'skin',
      light: lightSkin,
      dark: darkSkin,
      title: t`Ảnh da AI`,
      text: t`Bốn mặt và ảnh cận da; AI chỉ đúng chỗ nghi viêm da nổi cục.`,
      tap: { x: 96.61, y: 3.9 },
    },
    {
      key: 'fcr',
      light: lightFcr,
      dark: darkFcr,
      title: t`Tăng trọng & FCR`,
      text: t`FCR giữa hai đợt cân và tiền thức ăn cho mỗi kg tăng.`,
      tap: { x: 22.99, y: 10 },
    },
    {
      key: 'profit',
      light: lightProfit,
      dark: darkProfit,
      title: t`Lãi từng lô`,
      text: t`Chọn ngày xuất và giá bán, thấy lãi lỗ của từng con.`,
    },
  ];

  const pinned = usePinned();
  const ref = useRef<HTMLDivElement>(null);
  // The eight screens are fetched only when the story is about a screen away, not with the page: the browser's own
  // lazy loading starts 1250-2500 px early, which pulled ~650 KB into the first load.
  const [near, setNear] = useState(false);
  useEffect(() => {
    const el = ref.current;
    if (!el || near) return;
    const io = new IntersectionObserver(
      ([e]) => {
        if (!e.isIntersecting) return;
        io.disconnect();
        setNear(true);
      },
      { rootMargin: '100% 0px' },
    );
    io.observe(el);
    return () => io.disconnect();
  }, [near, pinned]);
  const { step, armed } = useStoryProgress(ref, steps.length, pinned);
  const prev = useRef(step);
  const [press, setPress] = useState<{ id: number; at: { x: number; y: number } } | null>(null);
  useEffect(() => {
    // Moving forward: the finger presses the control on the screen it leaves.
    const from = steps[prev.current];
    if (step > prev.current && from?.tap) setPress({ id: Date.now(), at: from.tap });
    prev.current = step;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [step]);

  const heading = (
    <div className="mb-8">
      <span
        className={`mb-2 block font-mono text-xs font-semibold uppercase tracking-wider ${
          isDark ? 'text-mkt-lime' : 'text-mkt-green'
        }`}
      >
        {t`WEB CHO CHỦ TRẠI`}
      </span>
      <h2
        className={`apple-headline text-3xl sm:text-4xl md:text-5xl ${isDark ? 'text-white' : 'text-mkt-ink'}`}
      >
        {t`Toàn cảnh trại.`}
        <br />
        {t`Trên một màn hình.`}
      </h2>
    </div>
  );

  if (!pinned) {
    return (
      <div ref={ref} className="mx-auto max-w-[1240px] px-6 py-24">
        {heading}
        <ol className="m-0 mx-auto max-w-[920px] list-none space-y-14 p-0">
          {steps.map((s, i) => (
            <li key={s.key}>
              <div className="mb-4 flex items-baseline gap-3">
                <span
                  className={`font-mono text-xs ${isDark ? 'text-mkt-lime' : 'text-mkt-green'}`}
                >
                  {String(i + 1).padStart(2, '0')}
                </span>
                <div>
                  <h3 className={`m-0 text-lg font-bold ${isDark ? 'text-white' : 'text-mkt-ink'}`}>
                    {s.title}
                  </h3>
                  <p
                    className={`m-0 mt-1 text-sm ${isDark ? 'text-neutral-400' : 'text-neutral-600'}`}
                  >
                    {s.text}
                  </p>
                </div>
              </div>
              <IPadFrame isDark={isDark}>
                <img
                  src={isDark ? s.dark : s.light}
                  alt={s.title}
                  ref={fadeInOnLoad}
                  loading="lazy"
                  decoding="async"
                  style={{ opacity: 0, transition: 'opacity .55s cubic-bezier(.2,.8,.2,1)' }}
                  className="block h-full w-full object-cover"
                />
              </IPadFrame>
            </li>
          ))}
        </ol>
      </div>
    );
  }

  const current = steps[step];
  const muted = isDark ? 'text-neutral-500' : 'text-neutral-400';
  return (
    <div ref={ref} style={{ height: `calc(${steps.length * STEP_VH}vh + 100vh)` }}>
      <div className="sticky top-0 flex h-screen items-center">
        <div className="mx-auto grid w-full max-w-[1440px] grid-cols-[minmax(280px,0.6fr)_1.6fr] items-center gap-16 px-10">
          <div>
            {heading}
            <div className={`mb-5 font-mono text-xs tabular-nums ${muted}`}>
              <span className={isDark ? 'text-mkt-lime' : 'text-mkt-green'}>
                {String(step + 1).padStart(2, '0')}
              </span>{' '}
              / {String(steps.length).padStart(2, '0')}
            </div>
            <div className="relative pl-7">
              {/* The rail fills as the page scrolls, not step by step. */}
              <span
                aria-hidden
                className={`absolute bottom-2 left-[5px] top-2 w-px ${isDark ? 'bg-white/12' : 'bg-black/10'}`}
              />
              <span
                aria-hidden
                className={`absolute left-[5px] top-2 w-px origin-top ${isDark ? 'bg-mkt-lime' : 'bg-mkt-green'}`}
                style={{ bottom: '0.5rem', transform: 'scaleY(var(--story, 0))' }}
              />
              <ol className="m-0 list-none space-y-0.5 p-0">
                {steps.map((s, i) => {
                  const on = i === step;
                  const done = i < step;
                  return (
                    <li key={s.key} className="relative py-1.5">
                      <span
                        aria-hidden
                        className={`absolute -left-7 top-[13px] block h-[11px] w-[11px] rounded-full transition-[background-color,box-shadow,transform] duration-500 ${
                          on
                            ? isDark
                              ? 'scale-110 bg-mkt-lime shadow-[0_0_0_5px_rgba(163,230,53,.18)]'
                              : 'scale-110 bg-mkt-green shadow-[0_0_0_5px_rgba(0,135,90,.14)]'
                            : done
                              ? isDark
                                ? 'bg-mkt-lime/70'
                                : 'bg-mkt-green/70'
                              : isDark
                                ? 'bg-night-900 shadow-[inset_0_0_0_1.5px_rgba(255,255,255,.22)]'
                                : 'bg-white shadow-[inset_0_0_0_1.5px_rgba(0,0,0,.18)]'
                        }`}
                      />
                      <span
                        className={`block origin-left font-semibold tracking-[-0.01em] transition-[font-size,color,opacity] duration-500 ease-[cubic-bezier(.16,1,.3,1)] ${
                          on
                            ? `text-[22px] ${isDark ? 'text-white' : 'text-mkt-ink'}`
                            : `text-[14.5px] ${muted}`
                        }`}
                      >
                        {s.title}
                      </span>
                      <div
                        className="grid transition-[grid-template-rows,opacity] duration-500 ease-[cubic-bezier(.16,1,.3,1)]"
                        style={{ gridTemplateRows: on ? '1fr' : '0fr', opacity: on ? 1 : 0 }}
                      >
                        <p
                          className={`m-0 max-w-[340px] overflow-hidden text-[14px] leading-6 ${
                            isDark ? 'text-neutral-400' : 'text-neutral-600'
                          }`}
                        >
                          <span className="block pb-1 pt-1.5">{s.text}</span>
                        </p>
                      </div>
                    </li>
                  );
                })}
              </ol>
            </div>
          </div>

          <div
            className="relative"
            style={{
              transform:
                'perspective(2200px) rotateX(calc((1 - var(--enter, 1)) * 18deg)) scale(calc(0.9 + var(--enter, 1) * 0.1))',
              transformOrigin: '50% 100%',
              willChange: 'transform',
            }}
          >
            {/* Glow behind the iPad, tinted by the screen it shows. */}
            <div
              aria-hidden
              className="pointer-events-none absolute -inset-16 transition-[background-color] duration-700"
              style={{
                backgroundColor: `rgb(${TINT[current.key] ?? TINT.dash} / ${isDark ? 0.3 : 0.22})`,
                WebkitMask: 'radial-gradient(closest-side, #000, transparent)',
                mask: 'radial-gradient(closest-side, #000, transparent)',
                filter: 'blur(40px)',
              }}
            />
            {/* Contact shadow, as if the iPad stands on the page. */}
            <div
              aria-hidden
              className={`pointer-events-none absolute -bottom-8 left-[8%] right-[8%] h-12 rounded-[50%] blur-2xl ${
                isDark ? 'bg-black/70' : 'bg-[rgb(6_40_30/0.28)]'
              }`}
            />
            <IPadFrame isDark={isDark}>
              {steps.map((s, i) => (
                <img
                  key={s.key}
                  src={near ? (isDark ? s.dark : s.light) : undefined}
                  alt={i === step ? s.title : ''}
                  aria-hidden={i !== step}
                  fetchPriority={i === step ? 'high' : 'low'}
                  decoding="async"
                  className="absolute inset-0 block h-full w-full object-cover transition-[opacity,transform,filter] duration-[650ms] ease-[cubic-bezier(.16,1,.3,1)]"
                  style={{
                    opacity: i === step ? 1 : 0,
                    filter: i === step ? 'none' : 'blur(10px)',
                    transform: i === step ? 'none' : i < step ? 'scale(.97)' : 'scale(1.03)',
                  }}
                />
              ))}
              {press && <Press key={press.id} at={press.at} />}
              <Finger at={current.tap} visible={armed} />
            </IPadFrame>
          </div>
        </div>
      </div>
    </div>
  );
};
