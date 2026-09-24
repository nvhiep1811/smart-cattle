import React from 'react';

type ButtonVariant = 'action' | 'brand' | 'secondary' | 'ghost';
type ButtonSize = 'md' | 'sm';

interface ButtonProps extends React.ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  icon?: React.ReactNode;
  block?: boolean;
}

const VARIANT_CLASSES: Record<ButtonVariant, string> = {
  action: 'border-transparent bg-action text-on-action shadow-md hover:enabled:bg-action-hover',
  brand: 'border-transparent bg-brand text-on-brand hover:enabled:bg-brand-hover',
  secondary: 'bg-surface text-ink border-line-strong hover:enabled:bg-surface-sunken',
  ghost: 'border-transparent bg-transparent text-brand-ink px-2 hover:enabled:underline',
};

const SIZE_CLASSES: Record<ButtonSize, string> = {
  md: 'text-sm leading-5 py-3.5 px-4 rounded-2xl',
  sm: 'text-xs leading-4 py-2.5 px-4 rounded-xl',
};

// Design System: Button — `action` submits a form, `brand` is the page's one create action.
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
      className={`${block ? 'flex w-full' : 'inline-flex'} items-center justify-center gap-2 font-bold whitespace-nowrap border cursor-pointer transition-[background-color,border-color,color,transform] duration-200 active:enabled:scale-[0.98] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus disabled:opacity-50 disabled:cursor-not-allowed ${SIZE_CLASSES[size]} ${VARIANT_CLASSES[variant]} ${className}`}
      {...rest}
    >
      {icon}
      {children != null && <span>{children}</span>}
    </button>
  );
};
