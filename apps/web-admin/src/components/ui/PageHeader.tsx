import React from 'react';

interface PageHeaderProps {
  title: React.ReactNode;
  description?: React.ReactNode;
  actions?: React.ReactNode;
}

// Opens every console page: title, one line of context, page-level actions.
export const PageHeader: React.FC<PageHeaderProps> = ({ title, description, actions }) => (
  <header className="flex flex-wrap items-end justify-between gap-4">
    <div className="flex flex-col gap-1 min-w-0">
      <h1 className="m-0 font-display text-2xl leading-8 font-black text-ink text-balance">
        {title}
      </h1>
      {description && (
        <p className="m-0 text-xs leading-4 font-medium text-ink-muted">{description}</p>
      )}
    </div>
    {actions && <div className="flex items-center gap-2">{actions}</div>}
  </header>
);
