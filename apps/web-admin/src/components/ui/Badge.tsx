import React from 'react';

export type BadgeTone = 'neutral' | 'brand' | 'success' | 'warning' | 'danger' | 'info';

const TONES: Record<BadgeTone, string> = {
  neutral: 'bg-surface-sunken text-ink-muted border-line',
  brand: 'bg-brand-soft text-brand-ink border-transparent',
  success: 'bg-success/10 text-success border-transparent',
  warning: 'bg-warning/10 text-warning border-transparent',
  danger: 'bg-danger/10 text-danger border-transparent',
  info: 'bg-info/10 text-info border-transparent',
};

interface BadgeProps {
  tone?: BadgeTone;
  /** Leading status dot (never rely on color alone: keep a word inside). */
  dot?: boolean;
  icon?: React.ReactNode;
  className?: string;
  children: React.ReactNode;
}

// Design System: Badge — status pill with a word plus dot or icon.
export const Badge: React.FC<BadgeProps> = ({
  tone = 'neutral',
  dot,
  icon,
  className = '',
  children,
}) => (
  <span
    className={`inline-flex items-center gap-1.5 px-2 py-0.5 rounded-full border text-[11px] leading-4 font-bold whitespace-nowrap ${TONES[tone]} ${className}`}
  >
    {icon ?? (dot && <span aria-hidden="true" className="w-1.5 h-1.5 rounded-full bg-current" />)}
    {children}
  </span>
);
