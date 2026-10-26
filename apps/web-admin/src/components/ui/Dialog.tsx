import React, { useEffect, useId, useRef } from 'react';
import { X } from 'lucide-react';
import { IconButton } from './IconButton';
import { closeDialog } from './dialogActions';

type DialogSize = 'sm' | 'md' | 'lg' | 'xl';

const WIDTH: Record<DialogSize, string> = { sm: '420px', md: '560px', lg: '640px', xl: '720px' };
const FRAME = 'flex h-full max-h-[calc(100dvh-32px)] flex-col';

interface DialogProps {
  title: React.ReactNode;
  /** One muted line under the title. */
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
  children: React.ReactNode;
}

// Design System: Dialog — native modal <dialog> with a title bar, scrolling body and footer actions.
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
  children,
}) => {
  const dialog = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const descId = useId();
  useEffect(() => {
    dialog.current?.showModal();
  }, []);

  const content = (
    <>
      <div className="flex shrink-0 items-center gap-6 border-b border-line px-7 py-5">
        <div className="flex min-w-0 shrink-0 flex-col gap-0.5">
          <h2
            id={titleId}
            className="m-0 text-[22px] font-extrabold leading-7 tracking-[-0.025em] text-ink"
          >
            {title}
          </h2>
          {description && (
            <p id={descId} className="m-0 truncate text-[13px] leading-[18px] text-ink-muted">
              {description}
            </p>
          )}
        </div>
        <div className="min-w-0 flex-1">{header}</div>
        <IconButton label="Đóng" onClick={closeDialog}>
          <X className="h-5 w-5" aria-hidden />
        </IconButton>
      </div>
      <div
        className={`min-h-0 flex-1 ${bodyFlush ? 'flex flex-col overflow-hidden' : 'overflow-y-auto px-7 py-6'} ${bodyClassName}`}
      >
        {children}
      </div>
      {footer && (
        <div className="flex shrink-0 items-center gap-3 border-t border-line px-7 py-4">
          {footer}
        </div>
      )}
    </>
  );

  return (
    <dialog
      ref={dialog}
      onClose={onClose}
      aria-labelledby={titleId}
      aria-describedby={description ? descId : undefined}
      style={{ width: `min(${width ?? WIDTH[size]}, calc(100vw - 32px))`, height }}
      className="m-auto max-h-[calc(100dvh-32px)] overflow-hidden rounded-3xl border border-line bg-surface p-0 text-ink shadow-[0_40px_80px_-24px_rgba(0,0,0,0.45)] backdrop:bg-[rgba(17,24,39,0.45)] backdrop:backdrop-blur-[2px]"
    >
      {as === 'form' ? (
        <form onSubmit={onSubmit} noValidate className={FRAME}>
          {content}
        </form>
      ) : (
        <div className={FRAME}>{content}</div>
      )}
    </dialog>
  );
};
