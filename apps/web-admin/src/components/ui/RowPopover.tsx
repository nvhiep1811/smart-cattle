import React, { useEffect, useId, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { ChevronDown } from 'lucide-react';

const rowClass = 'flex min-h-12 items-center justify-between gap-4 px-4 py-2.5 text-[14.5px]';

/**
 * A grouped-list row whose details open in a panel laid over what is below, never pushing it down (Tình trạng's
 * signs, how Mức độ nghiêm trọng was counted). The panel goes on the page body, since a group clips its rows; it sits
 * under the row with its right edge on the row's, and closes on a click outside, Escape, or a scroll or resize.
 */
export const RowPopover: React.FC<{
  label: string;
  /** What the closed row says on its right, before the chevron. */
  value: React.ReactNode;
  /** The panel's name for assistive tech. */
  panelLabel: string;
  children: React.ReactNode;
}> = ({ label, value, panelLabel, children }) => {
  const [open, setOpen] = useState(false);
  const [at, setAt] = useState<{ top: number; right: number; width: number } | null>(null);
  const panelId = useId();
  const buttonRef = useRef<HTMLButtonElement>(null);
  const panelRef = useRef<HTMLDivElement>(null);
  const openAt = () => {
    const r = buttonRef.current?.getBoundingClientRect();
    if (!r) return;
    setAt({ top: r.bottom + 6, right: window.innerWidth - r.right + 8, width: r.width - 16 });
    setOpen(true);
  };
  useEffect(() => {
    if (!open) return;
    const close = () => setOpen(false);
    const onDown = (e: PointerEvent) => {
      const n = e.target as Node;
      if (!panelRef.current?.contains(n) && !buttonRef.current?.contains(n)) close();
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        close();
        buttonRef.current?.focus();
      }
    };
    document.addEventListener('pointerdown', onDown);
    document.addEventListener('keydown', onKey);
    window.addEventListener('scroll', close, true);
    window.addEventListener('resize', close);
    return () => {
      document.removeEventListener('pointerdown', onDown);
      document.removeEventListener('keydown', onKey);
      window.removeEventListener('scroll', close, true);
      window.removeEventListener('resize', close);
    };
  }, [open]);

  return (
    <>
      <button
        ref={buttonRef}
        type="button"
        aria-expanded={open}
        aria-controls={panelId}
        aria-haspopup="dialog"
        onClick={() => (open ? setOpen(false) : openAt())}
        className={`${rowClass} w-full cursor-pointer border-0 bg-transparent text-left hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus`}
      >
        <span className="shrink-0 text-ink-muted">{label}</span>
        <span className="flex min-w-0 items-center gap-2">
          {value}
          <ChevronDown
            className={`h-4 w-4 shrink-0 text-ink-placeholder transition-transform ${open ? 'rotate-180' : ''}`}
            aria-hidden
          />
        </span>
      </button>
      {open &&
        at &&
        createPortal(
          <div
            ref={panelRef}
            id={panelId}
            role="dialog"
            aria-label={panelLabel}
            style={{ top: at.top, right: at.right, maxWidth: at.width }}
            className="fixed z-50 flex min-w-[260px] flex-col rounded-2xl border border-line bg-surface/97 p-1.5 shadow-[0_18px_48px_-14px_rgba(16,24,40,.35)] backdrop-blur-2xl"
          >
            {children}
          </div>,
          document.body,
        )}
    </>
  );
};

/** A plain row with the same box as RowPopover's, for when there is nothing to open. */
export const PlainRow: React.FC<{ label: string; children: React.ReactNode }> = ({
  label,
  children,
}) => (
  <div className={rowClass}>
    <span className="shrink-0 text-ink-muted">{label}</span>
    {children}
  </div>
);
