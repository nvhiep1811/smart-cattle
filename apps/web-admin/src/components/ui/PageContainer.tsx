import React from 'react';

// Standard padded, scrolling content column for console pages (full-bleed pages such as
// the ticket workspace skip it and lay out their own columns).
export const PageContainer: React.FC<{ children: React.ReactNode; className?: string }> = ({
  children,
  className = '',
}) => (
  <div
    className={`mx-auto w-full max-w-[1400px] px-4 py-6 sm:px-8 sm:py-8 flex flex-col gap-6 ${className}`}
  >
    {children}
  </div>
);
