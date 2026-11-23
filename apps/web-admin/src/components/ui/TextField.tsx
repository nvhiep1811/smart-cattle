import React from 'react';

interface TextFieldProps extends React.InputHTMLAttributes<HTMLInputElement> {
  id: string;
  label: string;
  hint?: string;
  error?: string;
  leading?: React.ReactNode;
  trailing?: React.ReactNode;
}

// Design System: TextField — labelled input with optional leading icon, trailing control, hint and error.
export const TextField: React.FC<TextFieldProps> = ({
  id,
  label,
  hint,
  error,
  leading,
  trailing,
  className = '',
  type = 'text',
  ...rest
}) => {
  const describedBy = error ? `${id}-error` : hint ? `${id}-hint` : undefined;

  return (
    <div className={`flex flex-col gap-1.5 min-w-0 ${className}`}>
      <label htmlFor={id} className="text-xs leading-4 font-bold text-ink dark:text-white">
        {label}
      </label>
      <div className="relative">
        {leading && (
          <span className="absolute left-3.5 top-1/2 -translate-y-1/2 flex text-ink-muted pointer-events-none">
            {leading}
          </span>
        )}
        <input
          id={id}
          type={type}
          aria-invalid={error ? true : undefined}
          aria-describedby={describedBy}
          className={`w-full box-border py-3.5 px-4 rounded-2xl border bg-field text-ink text-sm leading-5 font-medium placeholder:text-ink-placeholder transition-[border-color,box-shadow,background-color] duration-200 focus:outline-none focus:bg-surface dark:bg-white/10 dark:border-white/20 dark:text-white dark:placeholder:text-white/45 dark:focus:bg-white/15 dark:focus:border-brand dark:focus:ring-2 dark:focus:ring-brand/40 ${
            error
              ? 'border-danger focus:ring-2 focus:ring-danger'
              : 'border-line-strong focus:border-focus focus:ring-2 focus:ring-focus'
          } ${leading ? 'pl-10' : ''} ${trailing ? 'pr-11' : ''}`}
          {...rest}
        />
        {trailing && (
          <span className="absolute right-2.5 top-1/2 -translate-y-1/2 flex text-ink-muted">
            {trailing}
          </span>
        )}
      </div>
      {error ? (
        <p id={`${id}-error`} className="m-0 text-xs leading-4 font-semibold text-danger">
          {error}
        </p>
      ) : (
        hint && (
          <p id={`${id}-hint`} className="m-0 text-xs leading-4 text-ink-muted">
            {hint}
          </p>
        )
      )}
    </div>
  );
};
