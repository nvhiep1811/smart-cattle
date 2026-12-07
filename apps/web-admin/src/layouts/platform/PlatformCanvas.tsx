import React from 'react';
import { glassBackdropClass } from '@/components/ui/classes';

/**
 * Full-bleed atmospheric canvas for Super Admin pages: the background and soft gradient run edge-to-edge
 * behind the collapsed floating pill dock (zero vertical split seam), while inner cards clear the pill via
 * `--platform-pill-inset`.
 */
export const PlatformCanvas: React.FC<{
  label?: string;
  className?: string;
  children: React.ReactNode;
}> = ({ label, className = '', children }) => (
  <section
    aria-label={label}
    className="relative isolate flex h-full min-h-0 flex-col bg-ground"
  >
    <div
      aria-hidden
      className={`${glassBackdropClass} pointer-events-none absolute inset-x-0 top-0 -z-10 h-[420px]`}
    />
    <div
      className={`flex min-h-0 flex-1 flex-col gap-4 p-4 md:pl-[calc(1rem+var(--platform-pill-inset,0px))] ${className}`}
    >
      {children}
    </div>
  </section>
);
