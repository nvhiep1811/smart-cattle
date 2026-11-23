import React from 'react';

export type SymbolTileTone = 'green' | 'orange' | 'red' | 'grey' | 'blue';

// iOS system colours as top-lit gradients, as on Settings icons.
const FILL: Record<SymbolTileTone, string> = {
  green: 'bg-[linear-gradient(180deg,#3ad16a,#00875a)]',
  orange: 'bg-[linear-gradient(180deg,#ffb340,#ff9500)]',
  red: 'bg-[linear-gradient(180deg,#ff6961,#ff3b30)]',
  grey: 'bg-[linear-gradient(180deg,#aeaeb2,#8e8e93)]',
  blue: 'bg-[linear-gradient(180deg,#4da3ff,#007aff)]',
};

/** A white symbol on an iOS-style colour squircle (Settings-icon look). */
export const SymbolTile: React.FC<{ tone: SymbolTileTone; children: React.ReactNode }> = ({
  tone,
  children,
}) => (
  <span
    aria-hidden
    className={`flex h-8 w-8 shrink-0 items-center justify-center rounded-[9px] text-white shadow-[inset_0_1px_0_rgba(255,255,255,.35),0_2px_6px_-2px_rgba(15,23,42,.35)] [&_svg]:h-[17px] [&_svg]:w-[17px] ${FILL[tone]}`}
  >
    {children}
  </span>
);
