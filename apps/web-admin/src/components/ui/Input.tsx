import React from 'react';
import { controlClass } from './classes';

// Design System: Input — bare text control for forms that lay out their own label (FieldLabel).
// Use TextField when the label, hint and error sit directly above and below one input.
export const Input = React.forwardRef<
  HTMLInputElement,
  React.InputHTMLAttributes<HTMLInputElement>
>(({ className = '', type = 'text', ...rest }, ref) => (
  <input ref={ref} type={type} className={`${controlClass} h-11 px-3 ${className}`} {...rest} />
));
Input.displayName = 'Input';

// Design System: Textarea — multi-line version of Input.
export const Textarea = React.forwardRef<
  HTMLTextAreaElement,
  React.TextareaHTMLAttributes<HTMLTextAreaElement>
>(({ className = '', ...rest }, ref) => (
  <textarea
    ref={ref}
    className={`${controlClass} resize-none px-3 py-2.5 ${className}`}
    {...rest}
  />
));
Textarea.displayName = 'Textarea';

type FieldLabelProps = React.LabelHTMLAttributes<HTMLLabelElement> & {
  /** `span` when the text already sits inside a wrapping <label> or names a radio group. */
  as?: 'label' | 'span';
};

// Design System: FieldLabel — the bold label above an Input, Textarea or Select.
export const FieldLabel: React.FC<FieldLabelProps> = ({
  as = 'label',
  className = '',
  ...rest
}) => {
  const cls = `text-sm font-bold text-ink dark:text-white ${className}`;
  if (as === 'span') {
    const spanProps: React.HTMLAttributes<HTMLSpanElement> = { ...rest };
    delete (spanProps as { htmlFor?: string }).htmlFor;
    return <span className={cls} {...spanProps} />;
  }
  return <label className={cls} {...rest} />;
};
