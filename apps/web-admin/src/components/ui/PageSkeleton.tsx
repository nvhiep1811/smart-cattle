import React from 'react';

// Shown while a lazily loaded console tab downloads.
export const PageSkeleton: React.FC = () => (
  <div aria-busy="true" aria-label="Đang tải" className="p-8 flex flex-col gap-4">
    <div className="h-8 w-64 rounded-xl bg-surface-sunken animate-pulse" />
    <div className="h-40 rounded-3xl bg-surface-sunken animate-pulse" />
  </div>
);
