import React from 'react';

interface CheckboxProps extends Omit<React.InputHTMLAttributes<HTMLInputElement>, 'type'> {
  label: React.ReactNode;
}

// Design System: Checkbox — native checkbox tinted with the brand color.
export const Checkbox: React.FC<CheckboxProps> = ({ label, className = '', ...rest }) => {
  return (
    <label
      className={`inline-flex items-center gap-2 text-sm leading-5 text-ink-muted cursor-pointer select-none ${className}`}
    >
      <input
        type="checkbox"
        className="w-4 h-4 m-0 accent-brand cursor-pointer focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
        {...rest}
      />
      <span>{label}</span>
    </label>
  );
};
