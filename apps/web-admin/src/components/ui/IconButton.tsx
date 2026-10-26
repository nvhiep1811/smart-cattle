import React from 'react';
import { iconButtonClass } from './classes';

interface IconButtonProps extends Omit<
  React.ButtonHTMLAttributes<HTMLButtonElement>,
  'aria-label'
> {
  /** Accessible name; icon-only buttons have no visible text. */
  label: string;
}

// Design System: IconButton — square, icon-only control (close, overflow menu, row actions).
export const IconButton = React.forwardRef<HTMLButtonElement, IconButtonProps>(
  ({ label, type = 'button', className = '', children, ...rest }, ref) => (
    <button
      ref={ref}
      type={type}
      aria-label={label}
      title={label}
      className={`${iconButtonClass} ${className}`}
      {...rest}
    >
      {children}
    </button>
  ),
);
IconButton.displayName = 'IconButton';
