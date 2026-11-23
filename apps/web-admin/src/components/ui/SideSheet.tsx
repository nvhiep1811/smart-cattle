import { useLingui } from '@lingui/react/macro';
import React, { useEffect } from 'react';
import { X } from 'lucide-react';

interface SideSheetProps {
  open: boolean;
  onClose: () => void;
  title: string;
  /** Extra classes on the overlay, e.g. `xl:hidden` when the panel is docked on wide screens. */
  className?: string;
  children: React.ReactNode;
}

// Design System: SideSheet — right-hand panel over the page for secondary details on small screens.
export const SideSheet: React.FC<SideSheetProps> = ({
  open,
  onClose,
  title,
  className = '',
  children,
}) => {
  const { t } = useLingui();
  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && onClose();
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open, onClose]);

  if (!open) return null;
  return (
    <div
      className={`fixed inset-0 z-40 flex justify-end ${className}`}
      role="dialog"
      aria-modal="true"
      aria-label={title}
    >
      <button
        type="button"
        className="absolute inset-0 bg-ink/30 cursor-default"
        aria-label={t`Đóng`}
        onClick={onClose}
      />
      <div className="relative w-[340px] max-w-[90%] h-full overflow-y-auto bg-surface px-5 py-5 shadow-xl">
        <div className="flex items-center justify-between pb-4">
          <span className="text-base leading-6 font-bold text-ink">{title}</span>
          <button
            type="button"
            onClick={onClose}
            aria-label={t`Đóng`}
            className="flex p-2 rounded-xl border border-line text-ink-muted hover:text-ink hover:bg-surface-sunken cursor-pointer focus-visible:outline-2 focus-visible:outline-focus"
          >
            <X className="w-4 h-4" />
          </button>
        </div>
        {children}
      </div>
    </div>
  );
};
