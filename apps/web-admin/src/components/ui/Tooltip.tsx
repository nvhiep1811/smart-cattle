import React, { useId } from 'react';

interface TooltipProps {
  /** Short text shown on hover or keyboard focus; the child keeps its own aria-label. */
  label: string;
  /** Where the bubble opens relative to the control. */
  side?: 'bottom' | 'top';
  /** 'end' lines the bubble up with the control's right edge, for controls near the right of the screen. */
  align?: 'center' | 'end';
  children: React.ReactElement<{ 'aria-describedby'?: string }>;
}

// Design System: Tooltip — replaces the browser's title bubble on icon-only controls: a small dark chip that fades
// in after a short pause on hover, and at once on keyboard focus. Pure CSS (no portal), so keep it out of clipped
// containers.
export const Tooltip: React.FC<TooltipProps> = ({
  label,
  side = 'bottom',
  align = 'center',
  children,
}) => {
  const id = useId();
  const place =
    side === 'bottom'
      ? 'top-full mt-2 translate-y-[-2px] group-hover/tip:translate-y-0 group-has-[:focus-visible]/tip:translate-y-0'
      : 'bottom-full mb-2 translate-y-[2px] group-hover/tip:translate-y-0 group-has-[:focus-visible]/tip:translate-y-0';
  return (
    <span className="group/tip relative inline-flex">
      {React.cloneElement(children, { 'aria-describedby': id })}
      <span
        id={id}
        role="tooltip"
        className={`pointer-events-none absolute z-50 whitespace-nowrap rounded-lg bg-[#1d1d1f]/92 px-2.5 py-1.5 text-[12px] leading-none font-semibold text-white opacity-0 shadow-[0_6px_20px_rgba(0,0,0,0.18)] backdrop-blur-md transition-[opacity,translate] duration-150 group-has-[:focus-visible]/tip:opacity-100 group-hover/tip:opacity-100 group-hover/tip:delay-300 dark:bg-white/92 dark:text-[#1d1d1f] ${align === 'end' ? 'right-0' : 'left-1/2 -translate-x-1/2'} ${place}`}
      >
        {label}
      </span>
    </span>
  );
};
