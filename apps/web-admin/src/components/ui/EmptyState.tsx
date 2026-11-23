import React from 'react';
import { Layers } from 'lucide-react';

interface EmptyStateProps {
  title: React.ReactNode;
  description?: React.ReactNode;
  icon?: React.ReactNode;
  action?: React.ReactNode;
  className?: string;
}

// Design System: EmptyState — shown where a list has no rows or a feature is not available yet.
export const EmptyState: React.FC<EmptyStateProps> = ({
  title,
  description,
  icon,
  action,
  className = '',
}) => (
  <div
    className={`flex flex-col items-center text-center gap-2 px-8 py-16 rounded-3xl border border-dashed border-line-strong bg-surface-sunken ${className}`}
  >
    <span className="text-ink-muted mb-1">
      {icon ?? <Layers className="w-10 h-10" strokeWidth={1.5} />}
    </span>
    <h3 className="m-0 text-sm leading-5 font-bold text-ink">{title}</h3>
    {description && <p className="m-0 max-w-md text-xs leading-4 text-ink-muted">{description}</p>}
    {action && <div className="mt-3">{action}</div>}
  </div>
);
