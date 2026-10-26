import React from 'react';

/** Instrument panel of the twin: corner brackets in the tone colour, a mono caption with a hairline. */
export const TwinPanel: React.FC<{
  icon: React.ElementType;
  title: string;
  aside?: React.ReactNode;
  className?: string;
  children: React.ReactNode;
}> = ({ icon: Icon, title, aside, className = '', children }) => (
  <section
    aria-label={title}
    className={`relative flex min-h-0 flex-col gap-2 rounded-md border border-line bg-surface/90 px-3.5 py-3 shadow-[0_1px_2px_rgba(16,24,40,0.05)] backdrop-blur-sm ${className}`}
  >
    <span
      aria-hidden
      className="absolute -left-px -top-px h-2 w-2 border-l-[1.5px] border-t-[1.5px] border-[var(--c)]"
    />
    <span
      aria-hidden
      className="absolute -right-px -top-px h-2 w-2 border-r-[1.5px] border-t-[1.5px] border-[var(--c)]"
    />
    <span
      aria-hidden
      className="absolute -bottom-px -left-px h-2 w-2 border-b-[1.5px] border-l-[1.5px] border-[var(--c)]"
    />
    <span
      aria-hidden
      className="absolute -bottom-px -right-px h-2 w-2 border-b-[1.5px] border-r-[1.5px] border-[var(--c)]"
    />
    <div className="flex items-center gap-2">
      <Icon className="h-3.5 w-3.5 shrink-0 text-[var(--c)]" aria-hidden />
      <h2 className="m-0 font-mono text-[10px] font-bold uppercase leading-[14px] tracking-[0.14em] text-ink-muted">
        {title}
      </h2>
      <span aria-hidden className="h-px flex-1 bg-gradient-to-r from-line to-transparent" />
      {aside}
    </div>
    {children}
  </section>
);

/** Big mono reading with its unit, as on the canvas ("38,6 °C"). */
export const Reading: React.FC<{ value: string; unit?: string; className?: string }> = ({
  value,
  unit,
  className = '',
}) => (
  <span className={`flex items-baseline gap-1.5 ${className}`}>
    <strong className="font-mono text-[28px] font-extrabold leading-8 tracking-[0.01em] text-ink tabular-nums">
      {value}
    </strong>
    {unit && <span className="text-[13px] font-semibold text-ink-muted">{unit}</span>}
  </span>
);
