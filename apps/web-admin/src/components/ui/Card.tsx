import React from 'react';

interface CardProps {
  title?: React.ReactNode;
  description?: React.ReactNode;
  actions?: React.ReactNode;
  /** Remove inner padding for edge-to-edge tables and lists. */
  flush?: boolean;
  className?: string;
  children?: React.ReactNode;
}

// Design System: Card — the surface panel that holds one topic.
export const Card: React.FC<CardProps> = ({
  title,
  description,
  actions,
  flush,
  className = '',
  children,
}) => (
  <section
    className={`flex flex-col gap-4 min-w-0 bg-surface border border-line rounded-3xl ${flush ? '' : 'p-6'} ${className}`}
  >
    {(title || actions) && (
      <header className={`flex items-start justify-between gap-4 ${flush ? 'px-6 pt-6' : ''}`}>
        <div className="flex flex-col gap-0.5 min-w-0">
          {title && (
            <h2 className="m-0 font-display text-lg leading-7 font-bold text-ink">{title}</h2>
          )}
          {description && (
            <p className="m-0 text-xs leading-4 font-medium text-ink-muted">{description}</p>
          )}
        </div>
        {actions && <div className="flex gap-2 shrink-0">{actions}</div>}
      </header>
    )}
    {children}
  </section>
);
