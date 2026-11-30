import React from 'react';
import { fadeInOnLoad } from './fadeIn';

const FADE: React.CSSProperties = {
  opacity: 0,
  transition: 'opacity .55s cubic-bezier(.2,.8,.2,1)',
};

/**
 * A real screen of the product, shown whole: no window bar, no thick frame. Just rounded corners, a hairline edge,
 * a soft shadow and, optionally, a faint brand glow behind. Screenshots only, no overlays.
 */
export const BrowserShot: React.FC<{
  src: string;
  alt: string;
  isDark: boolean;
  className?: string;
  glow?: boolean;
  /** Intrinsic size, so the page keeps the image's place before it arrives. */
  width?: number;
  height?: number;
}> = ({ src, alt, isDark, className = '', glow = true, width, height }) => (
  <div className={`group relative ${className}`}>
    {glow && (
      <div
        aria-hidden
        className={`pointer-events-none absolute -inset-8 rounded-[48px] blur-3xl ${
          isDark
            ? 'bg-[radial-gradient(55%_55%_at_30%_25%,rgba(52,211,153,.22),transparent_70%),radial-gradient(45%_45%_at_80%_85%,rgba(45,212,191,.14),transparent_70%)]'
            : 'bg-[radial-gradient(55%_55%_at_30%_25%,rgba(16,185,129,.16),transparent_70%),radial-gradient(45%_45%_at_80%_85%,rgba(20,184,166,.12),transparent_70%)]'
        }`}
      />
    )}
    <img
      ref={fadeInOnLoad}
      src={src}
      alt={alt}
      width={width}
      height={height}
      loading="lazy"
      decoding="async"
      style={{
        ...FADE,
        transition: 'opacity .55s cubic-bezier(.2,.8,.2,1), transform .7s cubic-bezier(.16,1,.3,1)',
      }}
      className={`relative block h-auto w-full rounded-[14px] group-hover:-translate-y-1 ${
        isDark
          ? 'shadow-[0_0_0_1px_rgba(255,255,255,.08),0_24px_60px_-28px_rgba(0,0,0,.9)]'
          : 'shadow-[0_0_0_1px_rgba(15,23,42,.06),0_24px_60px_-30px_rgba(6,78,59,.38)]'
      }`}
    />
  </div>
);

// iPhone 15 Pro proportions, in units of the 393 pt wide screen (1cqw = 3.93 pt): status bar 59 pt,
// Dynamic Island 126 x 37 pt at 11 pt, home bar area 34 pt. The capture fills the 393 x 759 pt between them.
const TITANIUM_LIGHT =
  'linear-gradient(140deg,#e9e9ec 0%,#9c9ca1 14%,#f7f7f8 30%,#86868b 48%,#d5d5d9 66%,#7a7a7f 84%,#c9c9cd 100%)';
const TITANIUM_DARK =
  'linear-gradient(140deg,#5a5a5e 0%,#2a2a2d 16%,#6b6b70 32%,#1f1f22 50%,#4a4a4e 68%,#1c1c1e 86%,#3d3d41 100%)';

const StatusIcons = () => (
  <span className="flex items-center" style={{ gap: '1.5cqw', height: '3.1cqw' }}>
    <svg viewBox="0 0 18 12" className="h-full w-auto" aria-hidden>
      <rect x="0" y="8" width="3" height="4" rx="0.8" fill="currentColor" />
      <rect x="5" y="5.5" width="3" height="6.5" rx="0.8" fill="currentColor" />
      <rect x="10" y="3" width="3" height="9" rx="0.8" fill="currentColor" />
      <rect x="15" y="0" width="3" height="12" rx="0.8" fill="currentColor" />
    </svg>
    <svg viewBox="0 0 16 12" className="h-full w-auto" aria-hidden>
      <path
        fill="currentColor"
        d="M8 2.3c2.3 0 4.4.9 6 2.4l1.2-1.2A10.1 10.1 0 0 0 8 .6 10.1 10.1 0 0 0 .8 3.5L2 4.7a8.4 8.4 0 0 1 6-2.4Zm0 3.4c1.4 0 2.6.5 3.6 1.4l1.2-1.2A6.8 6.8 0 0 0 8 4a6.8 6.8 0 0 0-4.8 1.9l1.2 1.2c1-.9 2.2-1.4 3.6-1.4Zm0 3.4c.5 0 1 .2 1.3.5L8 11.4 6.7 9.6c.3-.3.8-.5 1.3-.5Z"
      />
    </svg>
    <svg viewBox="0 0 27 13" className="h-full w-auto" aria-hidden>
      <rect
        x="0.5"
        y="0.5"
        width="23"
        height="12"
        rx="3.6"
        fill="none"
        stroke="currentColor"
        opacity=".4"
      />
      <rect x="2" y="2" width="20" height="9" rx="2.3" fill="currentColor" />
      <path d="M25 4.4v4.2a2.2 2.2 0 0 0 0-4.2Z" fill="currentColor" opacity=".45" />
    </svg>
  </span>
);

/**
 * A real capture of the field app inside an iPhone 15 Pro: titanium band, black bezel, Dynamic Island,
 * side buttons, the iOS status bar and the home bar. Callers position it (absolute or in flow).
 */
export const PhoneShot: React.FC<{
  src: string;
  alt: string;
  isDark: boolean;
  className?: string;
  /** Other screens stacked over `src`, each shown by the caller's CSS through its `data-screen` key. */
  layers?: { key: string; src: string; alt: string }[];
}> = ({ src, alt, isDark, className = '', layers = [] }) => {
  const metal = isDark ? TITANIUM_DARK : TITANIUM_LIGHT;
  const button = (side: 'left' | 'right', top: string, height: string) => (
    <span
      aria-hidden
      className="absolute w-[1.3%] rounded-[2px]"
      style={{
        [side]: '-0.9%',
        top,
        height,
        background: isDark
          ? 'linear-gradient(90deg,#1c1c1e,#5a5a5e,#1c1c1e)'
          : 'linear-gradient(90deg,#8e8e93,#f2f2f4,#8e8e93)',
      }}
    />
  );
  return (
    <div
      className={`${className} ${
        isDark
          ? 'drop-shadow-[0_40px_45px_rgba(0,0,0,.7)]'
          : 'drop-shadow-[0_40px_45px_rgba(6,40,30,.28)]'
      }`}
    >
      <div className="relative">
        {button('left', '17.5%', '3.6%')}
        {button('left', '24.5%', '6.6%')}
        {button('left', '32.5%', '6.6%')}
        {button('right', '27%', '10.5%')}
        {/* Titanium band */}
        <div
          className="relative p-[1.15%] shadow-[inset_0_0_0_0.5px_rgba(0,0,0,.35)]"
          style={{ background: metal, borderRadius: '17.4% / 8.15%' }}
        >
          {/* Black glass bezel */}
          <div
            className="bg-[#0a0a0b] p-[3%] shadow-[inset_0_0_0_1px_rgba(255,255,255,.06)]"
            style={{ borderRadius: '16.4% / 7.65%' }}
          >
            {/* Screen */}
            <div
              className="relative overflow-hidden bg-white text-black"
              style={{ borderRadius: '14% / 6.46%', containerType: 'inline-size' }}
            >
              <div
                className="flex items-center justify-between"
                style={{ height: '15cqw', paddingLeft: '11.5cqw', paddingRight: '7.6cqw' }}
              >
                <span className="font-semibold tracking-tight" style={{ fontSize: '4.3cqw' }}>
                  9:41
                </span>
                <StatusIcons />
              </div>
              <img
                ref={fadeInOnLoad}
                src={src}
                alt={alt}
                width={786}
                height={1518}
                loading="lazy"
                decoding="async"
                style={FADE}
                className="block h-auto w-full"
              />
              {layers.map((layer) => (
                <img
                  key={layer.key}
                  data-screen={layer.key}
                  src={layer.src}
                  alt={layer.alt}
                  loading="lazy"
                  decoding="async"
                  className="absolute inset-x-0 block w-full"
                  style={{ top: '15cqw' }}
                />
              ))}
              <div className="relative bg-white" style={{ height: '8.65cqw' }}>
                <span
                  aria-hidden
                  className="absolute left-1/2 -translate-x-1/2 rounded-full bg-black"
                  style={{ bottom: '2.1cqw', width: '34.4cqw', height: '1.3cqw' }}
                />
              </div>
              {/* Dynamic Island */}
              <span
                aria-hidden
                className="absolute left-1/2 -translate-x-1/2 rounded-full bg-black"
                style={{ top: '2.8cqw', width: '32cqw', height: '9.4cqw' }}
              />
              {/* Glass sheen */}
              <span
                aria-hidden
                className="pointer-events-none absolute inset-0 bg-[linear-gradient(125deg,rgba(255,255,255,.16)_0%,rgba(255,255,255,0)_32%,rgba(255,255,255,0)_70%,rgba(255,255,255,.06)_100%)]"
              />
            </div>
          </div>
        </div>
      </div>
    </div>
  );
};
