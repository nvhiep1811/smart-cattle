import React, { useEffect, useRef } from 'react';
import { createPortal } from 'react-dom';
import { panelClass } from './classes';

/**
 * The portal's one drawer shell: a sheet centred over a dimmed page like every dialog, as tall as its content up to
 * the window less 16px margins (the body scrolls inside), the 16px sheet radius,
 * the caller's green head band on top (CarePanelHeader) and its body under it. Escape or a click outside closes it.
 * It is put on the page's body, so a card it opens from (glass, its own stacking) never clips or covers it.
 */
export const PanelDrawer: React.FC<{
  /** Names the drawer for screen readers. */
  label: string;
  onClose: () => void;
  /** Sheet width; the drawer never exceeds the window less its margins. */
  width?: number;
  children: React.ReactNode;
}> = ({ label, onClose, width = 460, children }) => {
  const sheet = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && onClose();
    window.addEventListener('keydown', onKey);
    sheet.current?.focus();
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose]);

  return createPortal(
    <div
      role="dialog"
      aria-modal="true"
      aria-label={label}
      className="fixed inset-0 z-40 flex items-center justify-center p-4"
    >
      {/* The dimmed page closes the drawer on click; Escape and the band's ✕ do the same for keyboards. */}
      <div aria-hidden onClick={onClose} className="absolute inset-0 bg-black/35" />
      <div
        ref={sheet}
        tabIndex={-1}
        style={{ width: `min(${width}px, calc(100vw - 32px))` }}
        className={`${panelClass} relative flex max-h-[calc(100dvh-32px)] flex-col overflow-hidden bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))] shadow-[0_24px_64px_-24px_rgba(15,23,42,.45)] outline-none`}
      >
        {children}
      </div>
    </div>,
    document.body,
  );
};
