import React from 'react';
import markUrl from '@/assets/smartcattle-mark.svg';

/** The circle cow mark (the app sidebar's SVG), painted with currentColor through a mask. */
export const BrandMark: React.FC<{ className?: string }> = ({ className = '' }) => (
  <span
    aria-hidden
    className={`block shrink-0 bg-current ${className}`}
    style={{
      mask: `url(${markUrl}) center / contain no-repeat`,
      WebkitMask: `url(${markUrl}) center / contain no-repeat`,
    }}
  />
);

const SIZES = {
  sm: { disc: 'h-8 w-8', mark: 'h-[27px] w-[27px]', text: 'text-[13px]' },
  md: { disc: 'h-10 w-10', mark: 'h-[34px] w-[34px]', text: 'text-[15px]' },
} as const;

/**
 * SmartCattle lockup used on the public pages: the white mark on a brand-green disc, the wordmark beside it.
 * The wordmark takes the surrounding text colour unless `textClassName` sets one.
 */
export const BrandLogo: React.FC<{ size?: keyof typeof SIZES; textClassName?: string }> = ({
  size = 'md',
  textClassName = '',
}) => {
  const s = SIZES[size];
  return (
    <span className="inline-flex items-center gap-2.5">
      <span
        className={`flex shrink-0 items-center justify-center rounded-full bg-[#00875a] text-white shadow-[0_6px_18px_-6px_rgba(0,135,90,.6)] ring-1 ring-white/40 ${s.disc}`}
      >
        <BrandMark className={s.mark} />
      </span>
      <span className={`font-extrabold uppercase tracking-[0.14em] ${s.text} ${textClassName}`}>
        SmartCattle
      </span>
    </span>
  );
};
