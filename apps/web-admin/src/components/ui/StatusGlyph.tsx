import React from 'react';

export type StatusGlyphTone = 'ok' | 'moderate' | 'severe' | 'off';

// iOS system colours: red, orange, green; grey for something switched off.
const FILL: Record<StatusGlyphTone, string> = {
  severe: '#ff3b30',
  moderate: '#ff9500',
  ok: '#34c759',
  off: '#8e8e93',
};

/**
 * A filled status symbol in the manner of SF Symbols: exclamationmark.circle.fill for a case,
 * checkmark.circle.fill when healthy, minus.circle.fill when off. The meaning is in the text beside it.
 */
export const StatusGlyph: React.FC<{
  tone: StatusGlyphTone;
  size?: number;
  className?: string;
}> = ({ tone, size = 16, className = '' }) => (
  <svg
    viewBox="0 0 20 20"
    width={size}
    height={size}
    aria-hidden
    className={`shrink-0 ${className}`}
  >
    <circle cx="10" cy="10" r="10" fill={FILL[tone]} />
    {tone === 'ok' ? (
      <path
        d="M5.9 10.3l2.7 2.7 5.5-5.6"
        fill="none"
        stroke="#fff"
        strokeWidth="2.1"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    ) : tone === 'off' ? (
      <rect x="5.5" y="9" width="9" height="2.1" rx="1.05" fill="#fff" />
    ) : (
      <>
        <rect x="8.95" y="4.6" width="2.1" height="7.6" rx="1.05" fill="#fff" />
        <circle cx="10" cy="14.7" r="1.3" fill="#fff" />
      </>
    )}
  </svg>
);
