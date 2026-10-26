import React from 'react';

export interface ShareSegment {
  label: string;
  value: number;
  /** Tailwind background class, e.g. "bg-brand" */
  className: string;
}

// One horizontal bar split into segments by share; the legend carries the numbers.
export const ShareBar: React.FC<{ segments: ShareSegment[]; ariaLabel: string }> = ({
  segments,
  ariaLabel,
}) => {
  const total = segments.reduce((sum, s) => sum + s.value, 0) || 1;
  return (
    <div
      role="img"
      aria-label={ariaLabel}
      className="flex h-2.5 gap-0.5 rounded-full overflow-hidden"
    >
      {segments.map((s) => (
        <span
          key={s.label}
          className={s.className}
          style={{ width: `${(s.value / total) * 100}%` }}
        />
      ))}
    </div>
  );
};
