import React from 'react';
import { Inbox } from 'lucide-react';

interface EmptyStateProps {
  title: React.ReactNode;
  description?: React.ReactNode;
  icon?: React.ReactNode;
  action?: React.ReactNode;
  className?: string;
}

/**
 * Design System: EmptyState — where a list has no rows yet. No box around it: it sits on the page, centred in the
 * room the list would take, with the page's own icon in a soft tile ringed by two hairlines, a short title, one line
 * of what to do, and the action under it.
 */
export const EmptyState: React.FC<EmptyStateProps> = ({
  title,
  description,
  icon,
  action,
  className = '',
}) => (
  <div
    className={`flex min-h-[340px] flex-1 flex-col items-center justify-center px-6 py-14 text-center ${className}`}
  >
    <div aria-hidden className="relative mb-7 flex h-[132px] w-[132px] items-center justify-center">
      <span className="absolute inset-0 rounded-full bg-[radial-gradient(closest-side,color-mix(in_srgb,var(--color-brand)_12%,transparent),transparent)]" />
      <span className="absolute inset-0 rounded-full border border-[color-mix(in_srgb,var(--color-line)_70%,transparent)]" />
      <span className="absolute inset-[22px] rounded-full border border-line" />
      <span className="relative flex h-16 w-16 items-center justify-center rounded-[20px] bg-[linear-gradient(145deg,rgba(255,255,255,0.9),rgba(0,135,90,0.12))] text-[#00875a] ring-1 ring-inset ring-white/85 backdrop-blur-md shadow-[inset_0_1px_0_rgba(255,255,255,0.95),0_12px_28px_-10px_rgba(0,135,90,0.28),0_2px_6px_rgba(15,23,42,0.06)] dark:bg-[linear-gradient(145deg,rgba(16,185,129,0.22),rgba(16,185,129,0.07))] dark:text-[#34d399] dark:ring-white/15 dark:shadow-[inset_0_1px_0_rgba(255,255,255,0.2),0_12px_28px_-10px_rgba(0,0,0,0.6)] [&_svg]:h-7 [&_svg]:w-7">
        {icon ?? <Inbox strokeWidth={1.75} />}
      </span>
    </div>
    <h3 className="m-0 text-[17px] font-semibold leading-6 tracking-[-0.01em] text-ink">{title}</h3>
    {description && (
      <p className="m-0 mt-1.5 max-w-sm text-[14px] leading-6 text-ink-muted">{description}</p>
    )}
    {action && <div className="mt-6">{action}</div>}
  </div>
);
