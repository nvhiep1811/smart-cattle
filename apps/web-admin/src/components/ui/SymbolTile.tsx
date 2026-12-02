import React from 'react';

export type SymbolTileState = 'ok' | 'warn' | 'danger' | 'muted' | 'loading';

// Frosted glassmorphism tile: translucent state-tinted glass, soft white specular rim, no dark border.
const GLASS_STATE: Record<SymbolTileState, string> = {
  ok: 'text-[#00875a] bg-[linear-gradient(145deg,rgba(255,255,255,0.85),rgba(0,135,90,0.13))] shadow-[inset_0_1px_0_rgba(255,255,255,0.95),0_4px_12px_-4px_rgba(0,135,90,0.24),0_1px_2px_rgba(15,23,42,0.05)] dark:text-[#34d399] dark:bg-[linear-gradient(145deg,rgba(16,185,129,0.22),rgba(16,185,129,0.07))] dark:shadow-[inset_0_1px_0_rgba(255,255,255,0.2),0_6px_14px_-6px_rgba(0,0,0,0.6)]',
  warn: 'text-[#c93400] bg-[linear-gradient(145deg,rgba(255,255,255,0.85),rgba(234,88,12,0.13))] shadow-[inset_0_1px_0_rgba(255,255,255,0.95),0_4px_12px_-4px_rgba(234,88,12,0.22),0_1px_2px_rgba(15,23,42,0.05)] dark:text-[#fbbf24] dark:bg-[linear-gradient(145deg,rgba(245,158,11,0.22),rgba(245,158,11,0.07))] dark:shadow-[inset_0_1px_0_rgba(255,255,255,0.2),0_6px_14px_-6px_rgba(0,0,0,0.6)]',
  danger:
    'text-[#dc2626] bg-[linear-gradient(145deg,rgba(255,255,255,0.85),rgba(225,29,72,0.14))] shadow-[inset_0_1px_0_rgba(255,255,255,0.95),0_4px_12px_-4px_rgba(225,29,72,0.25),0_1px_2px_rgba(15,23,42,0.05)] dark:text-[#fb7185] dark:bg-[linear-gradient(145deg,rgba(244,63,94,0.24),rgba(244,63,94,0.08))] dark:shadow-[inset_0_1px_0_rgba(255,255,255,0.2),0_6px_14px_-6px_rgba(0,0,0,0.6)]',
  muted:
    'text-[#64748b] bg-[linear-gradient(145deg,rgba(255,255,255,0.88),rgba(148,163,184,0.15))] shadow-[inset_0_1px_0_rgba(255,255,255,0.95),0_4px_12px_-4px_rgba(15,23,42,0.14),0_1px_2px_rgba(15,23,42,0.05)] dark:text-white/70 dark:bg-[linear-gradient(145deg,rgba(255,255,255,0.12),rgba(255,255,255,0.04))] dark:shadow-[inset_0_1px_0_rgba(255,255,255,0.16),0_6px_14px_-6px_rgba(0,0,0,0.6)]',
  loading:
    'text-[#00875a] bg-[linear-gradient(145deg,rgba(255,255,255,0.85),rgba(0,135,90,0.13))] shadow-[inset_0_1px_0_rgba(255,255,255,0.95),0_4px_12px_-4px_rgba(0,135,90,0.24),0_1px_2px_rgba(15,23,42,0.05)] dark:text-[#34d399] dark:bg-[linear-gradient(145deg,rgba(16,185,129,0.22),rgba(16,185,129,0.07))] dark:shadow-[inset_0_1px_0_rgba(255,255,255,0.2),0_6px_14px_-6px_rgba(0,0,0,0.6)] [&_svg]:motion-safe:animate-spin',
};

/**
 * KPI icon badge: glassmorphic frosted tile with specular rim and state-reactive tint.
 */
export const SymbolTile: React.FC<{
  state?: SymbolTileState;
  title?: string;
  children: React.ReactNode;
}> = ({ state = 'ok', title, children }) => (
  <span
    aria-hidden
    title={title}
    data-state={state}
    className={`flex h-8 w-8 shrink-0 items-center justify-center rounded-[10px] ring-1 ring-inset ring-white/85 backdrop-blur-md transition-[transform,color,box-shadow] duration-200 group-hover:-translate-y-px dark:ring-white/15 [&_svg]:h-[17px] [&_svg]:w-[17px] [&_svg]:stroke-[2] ${GLASS_STATE[state]}`}
  >
    {children}
  </span>
);
