import React from 'react';
import { buttonClasses, type ButtonSize, type ButtonVariant } from './classes';

interface ButtonProps extends React.ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  icon?: React.ReactNode;
  block?: boolean;
}

// Design System: Button — `action` submits a form, `brand` is the page's one create action,
// `danger` confirms a destructive step.
export const Button: React.FC<ButtonProps> = ({
  variant = 'action',
  size = 'md',
  icon,
  block = false,
  type = 'button',
  className = '',
  children,
  ...rest
}) => {
  return (
    <button
      type={type}
      className={`${buttonClasses({ variant, size, block })} ${className}`}
      {...rest}
    >
      {icon}
      {children != null && (
        <span className="inline-flex items-center gap-1.5 whitespace-nowrap">{children}</span>
      )}
    </button>
  );
};
