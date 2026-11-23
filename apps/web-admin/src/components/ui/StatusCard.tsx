import React from 'react';
import type { LucideIcon } from 'lucide-react';

/**
 * Where the picked item stands, at the top of a side panel: a round icon in the state's colour, a strong line and a
 * line under it. `color` is any CSS colour (a token var or hex); the icon sits on a 12% tint of it.
 */
export const StatusCard: React.FC<{
  icon: LucideIcon;
  color: string;
  title: React.ReactNode;
  sub?: React.ReactNode;
  /** Colour of the second line; defaults to the state's colour. */
  subColor?: string;
}> = ({ icon: Icon, color, title, sub, subColor }) => (
  <div className="flex items-center gap-3 rounded-xl bg-surface p-4 shadow-[0_0_0_1px_color-mix(in_srgb,var(--color-line)_75%,transparent)]">
    <span
      className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-full"
      style={{ color, background: `color-mix(in srgb, ${color} 12%, var(--color-surface))` }}
    >
      <Icon className="h-5 w-5" aria-hidden />
    </span>
    <span className="flex min-w-0 flex-col">
      <strong className="text-[17px] text-ink">{title}</strong>
      {sub && (
        <span className="text-[13.5px] font-semibold" style={{ color: subColor ?? color }}>
          {sub}
        </span>
      )}
    </span>
  </div>
);
