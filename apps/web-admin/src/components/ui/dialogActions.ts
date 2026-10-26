/** Closes the native <dialog> that contains the clicked element; the Dialog's `onClose` then runs. */
export const closeDialog = (e: { currentTarget: Element }) =>
  e.currentTarget.closest('dialog')?.close();
