// Class helpers of the ui kit, for elements that must look like a component but cannot be one
// (links, <summary>, native <select>). Components import these too, so the look stays in one place.

export type ButtonVariant = 'action' | 'brand' | 'secondary' | 'ghost' | 'danger';
export type ButtonSize = 'md' | 'sm' | 'compact';

const VARIANT_CLASSES: Record<ButtonVariant, string> = {
  action: 'border-transparent bg-action text-on-action shadow-md hover:enabled:bg-action-hover',
  brand: 'border-transparent bg-brand text-on-brand hover:enabled:bg-brand-hover',
  secondary:
    'bg-surface text-ink border-line-strong hover:enabled:bg-surface-sunken dark:bg-white/14 dark:text-white dark:border-white/20 dark:hover:enabled:bg-white/22 dark:shadow-[inset_0_1px_0_rgba(255,255,255,.2)]',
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
  'w-full rounded-xl border border-line-strong bg-surface text-[15px] font-semibold text-ink placeholder:font-medium placeholder:text-ink-placeholder transition-[border-color,box-shadow,background-color] focus:border-focus focus:outline-none focus:ring-2 focus:ring-focus/25 aria-[invalid=true]:border-danger disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white/10 dark:border-white/20 dark:text-white dark:placeholder:text-white/45 dark:focus:bg-white/15 dark:focus:border-brand dark:focus:ring-brand/40 dark:shadow-[inset_0_1px_0_rgba(255,255,255,.08)]';

/**
 * iOS-style sheet of the portal (barn cards, the barn's cattle sheet, the cow panel): the sheet radius step
 * (16), a hairline ring and a soft drop, children clipped to the corners. Callers add their own background.
 */
export const panelClass =
  'overflow-hidden rounded-2xl shadow-[0_0_0_1px_color-mix(in_srgb,var(--color-line)_75%,transparent),0_12px_32px_-26px_rgba(15,23,42,.35)]';

/** iOS grouped list inside a panel: a white rounded group, rows split by hairlines that run edge to edge. */
export const groupedListClass =
  "flex shrink-0 flex-col overflow-hidden rounded-xl bg-surface shadow-[0_0_0_1px_color-mix(in_srgb,var(--color-line)_75%,transparent),0_1px_2px_rgba(0,0,0,.03)] [&>*+*]:relative [&>*+*]:before:absolute [&>*+*]:before:left-0 [&>*+*]:before:right-0 [&>*+*]:before:top-0 [&>*+*]:before:h-px [&>*+*]:before:bg-line [&>*+*]:before:content-['']";

// iOS 26 glass on a brand band: translucent white, a hairline rim and a top highlight.
const GLASS =
  'bg-white/14 ring-1 ring-inset ring-white/25 shadow-[inset_0_1px_0_rgba(255,255,255,.28)] backdrop-blur-xl';

/**
 * Shared signature green header band for cards and panels (BarnCard, LotCard, CarePanelHeader, Dialog), in the
 * brand-header token: #00875a in light, a deep emerald in dark (never murky black-green, "thâm đen"), with crisp
 * white type; glass sheets dropped from it take the same green.
 */
export const brandHeaderClass =
  'bg-brand-header text-white [--glass-brand:var(--color-brand-header)]';

/**
 * Every modal and drop-down sheet (dialogs, notifications, farm list, pickers, stock cards). By day a plain white
 * sheet in the page's own tokens: a hairline rim and a soft shadow. By night (`.dark`, including the clear bar over
 * the overview's photo) the frosted macOS widget glass: it dims and blurs what is behind and takes on its colour, a
 * fine light rim, every word white with a faint shadow, and the green of the band it drops from (a band sets
 * --glass-brand). Callers place and size it; content uses tokens, with `dark:` for anything drawn only on glass.
 */
export const glassSheetClass = [
  'overflow-hidden rounded-[20px] bg-surface text-ink ring-1 ring-inset ring-line shadow-[0_22px_56px_-16px_rgba(16,24,40,.28)]',
  'dark:bg-[rgba(28,28,30,.1)] dark:text-white dark:ring-white/25 dark:shadow-[inset_0_1px_0_rgba(255,255,255,.28),0_22px_56px_-16px_rgba(0,0,0,.5)] dark:backdrop-blur-[20px] dark:backdrop-brightness-[.68] dark:backdrop-saturate-[1.8]',
  'dark:[&_*]:text-white! dark:[&_*]:[text-shadow:0_1px_2px_rgba(0,0,0,.35)] dark:[&_*]:[--color-brand:var(--glass-brand,#00875a)] dark:[&_*]:[--color-brand-hover:color-mix(in_srgb,var(--glass-brand,#00875a)_84%,black)]',
].join(' ');

/** Round glass icon button on a brand band (‹ ›, ⋯). */
export const glassIconButtonClass = `inline-flex h-9 w-9 shrink-0 cursor-pointer items-center justify-center rounded-full border-0 text-white no-underline transition-colors hover:bg-white/24 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-white ${GLASS}`;

/** The same round glass as `glassIconButtonClass`, for a status that is shown, not pressed (e.g. a health badge). */
export const glassBadgeClass = `relative inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-full text-white ${GLASS}`;

/** One glass capsule holding a few round controls side by side (‹ 2/7 ›), as iOS 26 groups bar items. */
export const glassGroupClass = `inline-flex h-9 shrink-0 items-center rounded-full p-0.5 text-white ${GLASS}`;

/** A round control inside glassGroupClass. */
export const glassGroupItemClass =
  'inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-full text-white no-underline transition-colors hover:bg-white/20 focus-visible:outline-2 focus-visible:outline-white';

/** Glass capsule on a brand band: a status or a count with its dot. */
export const glassChipClass = `inline-flex h-8 shrink-0 items-center gap-1.5 whitespace-nowrap rounded-full border-0 px-3 text-[13px] font-semibold text-white ${GLASS}`;

/** Drop-down panel of FilterMenu and ActionMenu: frosted, rounded, soft shadow. */
export const menuPanelClass =
  'absolute top-[calc(100%+6px)] z-30 flex min-w-[220px] max-w-[calc(100vw-2rem)] flex-col rounded-2xl border border-line bg-surface/97 p-1.5 shadow-[0_18px_48px_-14px_rgba(16,24,40,.35)] backdrop-blur-2xl';

/** One row of a menu panel; callers set its colour and fill. */
export const menuItemClass =
  'flex h-10 w-full cursor-pointer items-center gap-3 whitespace-nowrap rounded-[10px] border-0 px-3 text-left text-sm font-semibold hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus';

/**
 * Glass tile on a light ground (iOS 26 widgets): milky translucent fill, a white rim with a top highlight and
 * a soft lift. Needs something colourful behind it (see glassBackdropClass) to read as glass. No backdrop
 * blur: these sit in scrolling content, where a blur is recomputed every frame (heavy on Retina Safari), and
 * the soft colour field behind looks the same without it.
 */
export const glassCardClass =
  'rounded-2xl bg-white/55 ring-1 ring-inset ring-white/75 shadow-[inset_0_1px_0_rgba(255,255,255,.9),0_1px_2px_rgba(15,23,42,.04),0_12px_32px_-20px_rgba(15,23,42,.3)] dark:bg-white/[.05] dark:ring-white/10 dark:shadow-[inset_0_1px_0_rgba(255,255,255,.08),0_12px_32px_-20px_rgba(0,0,0,.7)]';

/**
 * Soft colour field behind glass tiles: brand green, amber, teal and slate glows near the top of a page, in
 * fixed sizes so they fade out. Lay it as a scrolling layer behind the tiles, never with bg-fixed inside a
 * scroller: a fixed background forces the whole scroller to repaint on every frame.
 */
export const glassBackdropClass =
  'bg-ground bg-[radial-gradient(560px_300px_at_6%_-40px,rgba(0,135,90,.20),transparent_70%),radial-gradient(460px_260px_at_36%_150px,rgba(255,149,0,.12),transparent_70%),radial-gradient(520px_280px_at_68%_-40px,rgba(20,184,166,.15),transparent_70%),radial-gradient(460px_260px_at_100%_120px,rgba(100,116,139,.13),transparent_70%)] bg-no-repeat dark:bg-[radial-gradient(560px_300px_at_6%_-40px,rgba(16,185,129,.16),transparent_70%),radial-gradient(460px_260px_at_36%_150px,rgba(255,149,0,.08),transparent_70%),radial-gradient(520px_280px_at_68%_-40px,rgba(20,184,166,.10),transparent_70%)]';

/**
 * A 40px glass capsule control on a light ground (search field, filter, toolbar button): milky fill, white
 * rim, top highlight, no backdrop blur (see glassCardClass). Callers set the text colour.
 */
export const glassControlClass =
  'inline-flex h-10 shrink-0 items-center gap-2 rounded-full bg-white/60 px-4 text-sm ring-1 ring-inset ring-white/80 shadow-[inset_0_1px_0_rgba(255,255,255,.9),0_6px_18px_-12px_rgba(15,23,42,.35)] transition-colors dark:bg-white/[.06] dark:ring-white/10 dark:shadow-[inset_0_1px_0_rgba(255,255,255,.08),0_6px_18px_-12px_rgba(0,0,0,.6)]';
