import { useCallback, useState } from 'react';
import { ConfirmDialog, type ConfirmOptions } from './ConfirmDialog';

/**
 * `ask(options)` opens the confirm dialog and resolves true when confirmed, false when cancelled or dismissed.
 * Render the returned element once in the page.
 */
export const useConfirm = () => {
  const [request, setRequest] = useState<
    (ConfirmOptions & { resolve: (ok: boolean) => void }) | null
  >(null);
  const ask = useCallback(
    (options: ConfirmOptions) =>
      new Promise<boolean>((resolve) => setRequest({ ...options, resolve })),
    [],
  );
  const element = request && (
    <ConfirmDialog
      {...request}
      onConfirm={() => request.resolve(true)}
      onClose={() => {
        request.resolve(false);
        setRequest(null);
      }}
    />
  );
  return [element, ask] as const;
};
