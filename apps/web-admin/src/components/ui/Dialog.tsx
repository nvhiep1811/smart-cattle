import { useLingui } from '@lingui/react/macro';
import React, { useEffect, useId, useRef } from 'react';
import { X } from 'lucide-react';
import { brandHeaderClass, glassIconButtonClass, glassSheetClass } from './classes';
import { closeDialog } from './dialogActions';

type DialogSize = 'sm' | 'md' | 'lg' | 'xl';

const WIDTH: Record<DialogSize, string> = { sm: '420px', md: '560px', lg: '640px', xl: '720px' };
// Sized by its content up to the screen; a fixed `height` makes the frame fill it instead.
const FRAME = 'flex max-h-[calc(100dvh-32px)] flex-col';
// No fill or ring of its own: the green band and the body meet the rounded edge, so no light rim shows round it.
const plainSheetClass =
  'overflow-hidden bg-transparent text-ink shadow-[0_22px_56px_-16px_rgba(0,0,0,.45)]';

interface DialogProps {
  title: React.ReactNode;
  /** Read to screen readers only: the green head band carries the title alone, no note under it. */
  description?: React.ReactNode;
  onClose: () => void;
  size?: DialogSize;
  /** Exact width (wins over size) for wide forms, e.g. '900px'. */
  width?: string;
  /** Fixed height, e.g. `min(720px, calc(100dvh - 32px))`, for dialogs whose body must not jump. */
  height?: string;
  /** Content beside the title, e.g. a step indicator. */
  header?: React.ReactNode;
  footer?: React.ReactNode;
  /** Render the body as a form so Enter submits and the footer can hold a submit button. */
  as?: 'form';
  onSubmit?: (e: React.FormEvent<HTMLFormElement>) => void;
  bodyClassName?: string;
  /** The body lays out its own padding and scrolling (e.g. two scrolling columns). */
  bodyFlush?: boolean;
  /** 'plain': a solid page-coloured sheet under the green band, for long forms read item by item. */
  tone?: 'glass' | 'plain';
  children: React.ReactNode;
}

// Design System: Dialog — a macOS-style glass sheet: native modal <dialog>, a translucent frosted body over a
// blurred page under the app's solid green head band (white title, glass close), and footer actions.
// Escape and the close button both go through dialog.close() (see closeDialog), so `onClose` is
// the single exit path.
export const Dialog: React.FC<DialogProps> = ({
  title,
  description,
  onClose,
  size = 'md',
  width,
  height,
  header,
  footer,
  as,
  onSubmit,
  bodyClassName = '',
  bodyFlush = false,
  tone = 'glass',
  children,
}) => {
  const { t } = useLingui();
  const dialog = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const descId = useId();
  useEffect(() => {
    const el = dialog.current;
    if (!el) return;
    el.showModal();
    // showModal would focus the first button (the close button, ringed); start in the first text field
    // instead, or on the sheet itself when there is none.
    const field = el.querySelector<HTMLElement>(
      'input:is(:not([type]),[type=text],[type=number],[type=email],[type=search],[type=tel]):not(:disabled), textarea:not(:disabled)',
    );
    (field ?? el).focus();
  }, []);

  const content = (
    <>
      <div
        className={`flex min-h-[68px] shrink-0 items-center gap-4 py-3 pl-7 pr-4 ${tone === 'plain' ? '' : 'shadow-[inset_0_1px_0_rgba(255,255,255,.18)]'} ${brandHeaderClass}`}
      >
        {/* May shrink: a long title must never widen the band past the dialog. */}
        <h2
          id={titleId}
          className="m-0 min-w-0 truncate text-[19px] font-extrabold leading-7 tracking-[-0.02em] text-white"
        >
          {title}
        </h2>
        {description && (
          <p id={descId} className="sr-only">
            {description}
          </p>
        )}
        <div className="min-w-0 flex-1">{header}</div>
        <button
          type="button"
          onClick={closeDialog}
          aria-label={t`Đóng`}
          title={t`Đóng`}
          className={glassIconButtonClass}
        >
          <X className="h-[18px] w-[18px]" aria-hidden />
        </button>
      </div>
      <div
        className={`min-h-0 flex-1 ${bodyFlush ? 'flex flex-col overflow-hidden' : 'overflow-y-auto px-7 py-6'} ${tone === 'plain' ? 'bg-surface' : ''} ${bodyClassName}`}
      >
        {children}
      </div>
      {footer && (
        <div
          className={`flex shrink-0 items-center gap-3 border-t px-7 py-4 ${tone === 'plain' ? 'border-line bg-surface' : 'border-line dark:border-white/15 dark:bg-white/[0.03]'}`}
        >
          {footer}
        </div>
      )}
    </>
  );

  // A press on the dim backdrop closes the dialog like the close button (same single exit, onClose). The press must
  // start and end outside the sheet, so selecting text that drags past the edge never closes it; menus portalled into
  // the dialog are its children, never the dialog itself, so a pick in them never closes it either.
  const pressedOutside = useRef(false);
  const outside = (
    e: React.PointerEvent<HTMLDialogElement> | React.MouseEvent<HTMLDialogElement>,
  ) => {
    if (e.target !== e.currentTarget) return false;
    const r = e.currentTarget.getBoundingClientRect();
    return e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom;
  };

  return (
    <dialog
      ref={dialog}
      onClose={onClose}
      onPointerDown={(e) => {
        pressedOutside.current = outside(e);
      }}
      onClick={(e) => {
        if (pressedOutside.current && outside(e)) e.currentTarget.close();
        pressedOutside.current = false;
      }}
      aria-labelledby={titleId}
      aria-describedby={description ? descId : undefined}
      style={{ width: `min(${width ?? WIDTH[size]}, calc(100vw - 32px))`, height }}
      tabIndex={-1}
      className={`${tone === 'plain' ? plainSheetClass : glassSheetClass} m-auto max-h-[calc(100dvh-32px)] rounded-[26px] border-0 p-0 outline-none backdrop:bg-black/40 backdrop:backdrop-blur-sm`}
    >
      {as === 'form' ? (
        <form onSubmit={onSubmit} noValidate className={`${FRAME} ${height ? 'h-full' : ''}`}>
          {content}
        </form>
      ) : (
        <div className={`${FRAME} ${height ? 'h-full' : ''}`}>{content}</div>
      )}
    </dialog>
  );
};
