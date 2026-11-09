import { useCallback, useEffect, useRef, useState } from 'react';

/**
 * A <details> drop-down that also closes on an outside press or Escape, as native menus do. Spread `ref` and
 * `onToggle` on the <details>; call `close` after a choice.
 */
export const useDetailsDismiss = () => {
  const ref = useRef<HTMLDetailsElement>(null);
  const [open, setOpen] = useState(false);
  const close = useCallback(() => ref.current?.removeAttribute('open'), []);

  useEffect(() => {
    if (!open) return;
    const dismiss = (e: Event) => {
      if (
        e instanceof KeyboardEvent ? e.key === 'Escape' : !ref.current?.contains(e.target as Node)
      )
        close();
    };
    document.addEventListener('pointerdown', dismiss);
    document.addEventListener('keydown', dismiss);
    return () => {
      document.removeEventListener('pointerdown', dismiss);
      document.removeEventListener('keydown', dismiss);
    };
  }, [open, close]);

  const onToggle = useCallback(
    (e: React.SyntheticEvent<HTMLDetailsElement>) => setOpen(e.currentTarget.open),
    [],
  );
  return { ref, open, close, onToggle };
};
