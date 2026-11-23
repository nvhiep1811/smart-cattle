import { Trans } from '@lingui/react/macro';
import React from 'react';
import { Button } from './Button';
import { Dialog } from './Dialog';
import { closeDialog } from './dialogActions';

export interface ConfirmOptions {
  title: string;
  body: React.ReactNode;
  /** The confirm button's label, e.g. "Xoá phương pháp". */
  confirm: string;
  icon?: React.ElementType;
  /** Red confirm button for destructive actions. */
  danger?: boolean;
  /** The other button, when "Huỷ" would read like the action itself (e.g. "Giữ đơn" next to "Huỷ đơn"). */
  cancel?: string;
}

/** Design System: the app's yes / no question, in place of the browser's confirm(). */
export const ConfirmDialog: React.FC<
  ConfirmOptions & { onConfirm: () => void; onClose: () => void }
> = ({ title, body, confirm, icon: Icon, danger, cancel, onConfirm, onClose }) => (
  <Dialog
    title={title}
    onClose={onClose}
    width="440px"
    footer={
      <div className="flex w-full items-center justify-end gap-2">
        <Button type="button" variant="secondary" size="compact" onClick={closeDialog}>
          {cancel ?? <Trans>Huỷ</Trans>}
        </Button>
        <Button
          type="button"
          variant={danger ? 'danger' : 'brand'}
          size="compact"
          autoFocus
          icon={Icon ? <Icon className="h-4 w-4" aria-hidden /> : undefined}
          onClick={(e) => {
            onConfirm();
            e.currentTarget.closest('dialog')?.close();
          }}
        >
          {confirm}
        </Button>
      </div>
    }
  >
    <div className="m-0 text-[15px] leading-6 text-ink-muted">{body}</div>
  </Dialog>
);
