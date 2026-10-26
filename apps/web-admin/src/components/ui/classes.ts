// Class helpers of the ui kit, for elements that must look like a component but cannot be one
// (links, <summary>, native <select>). Components import these too, so the look stays in one place.

export type ButtonVariant = 'action' | 'brand' | 'secondary' | 'ghost' | 'danger';
export type ButtonSize = 'md' | 'sm' | 'compact';

const VARIANT_CLASSES: Record<ButtonVariant, string> = {
  action: 'border-transparent bg-action text-on-action shadow-md hover:enabled:bg-action-hover',
  brand: 'border-transparent bg-brand text-on-brand hover:enabled:bg-brand-hover',
  secondary: 'bg-surface text-ink border-line-strong hover:enabled:bg-surface-sunken',
  ghost: 'border-transparent bg-transparent text-brand-ink px-2 hover:enabled:underline',
  danger: 'border-danger bg-danger text-white hover:enabled:brightness-95',
};

const SIZE_CLASSES: Record<ButtonSize, string> = {
  md: 'text-sm leading-5 py-3.5 px-4 rounded-2xl',
  sm: 'text-xs leading-4 py-2.5 px-4 rounded-xl',
  /** Dialog footers, toolbars and table rows. */
  compact: 'h-10 text-sm px-4 rounded-xl',
};

/** Classes of Button, for links and <summary> elements that must look like one. */
export const buttonClasses = ({
  variant = 'action',
  size = 'md',
  block = false,
}: { variant?: ButtonVariant; size?: ButtonSize; block?: boolean } = {}) =>
  `${block ? 'flex w-full' : 'inline-flex'} items-center justify-center gap-2 font-bold whitespace-nowrap border cursor-pointer transition-[background-color,border-color,color,transform] duration-200 active:enabled:scale-[0.98] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus disabled:opacity-50 disabled:cursor-not-allowed ${SIZE_CLASSES[size]} ${VARIANT_CLASSES[variant]}`;

/** Classes of IconButton, for an icon-only <a> (e.g. a tel: link). */
export const iconButtonClass =
  'inline-flex h-9 w-9 shrink-0 cursor-pointer items-center justify-center rounded-[10px] text-ink-muted transition-colors hover:bg-surface-sunken hover:text-ink focus-visible:outline-2 focus-visible:outline-focus disabled:cursor-not-allowed disabled:opacity-40';

/** Shared look of Input, Textarea and native <select>. */
export const controlClass =
  'w-full rounded-xl border border-line-strong bg-surface text-[15px] font-semibold text-ink placeholder:font-medium placeholder:text-ink-placeholder transition-[border-color,box-shadow] focus:border-focus focus:outline-none focus:ring-2 focus:ring-focus/25 aria-[invalid=true]:border-danger disabled:cursor-not-allowed disabled:opacity-60';
