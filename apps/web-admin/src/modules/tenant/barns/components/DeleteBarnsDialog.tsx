import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { Trash2 } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';

/** The one confirmation before barns are removed for good; pausing needs none since it can be undone. */
export const DeleteBarnsDialog: React.FC<{
  names: string[];
  onConfirm: () => void;
  onClose: () => void;
}> = ({ names, onConfirm, onClose }) => {
  const { t } = useLingui();
  return (
    <Dialog
      title={t`Xoá ${{ nameCount: names.length }} chuồng?`}
      description={t`Chỉ xoá được chuồng chưa từng dùng. Chuồng đã có bò hay lịch sử sẽ được giữ lại để tạm ngưng.`}
      onClose={onClose}
      width="460px"
      footer={
        <div className="flex w-full items-center justify-end gap-2">
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button
            variant="danger"
            size="compact"
            icon={<Trash2 className="h-4 w-4" aria-hidden />}
            onClick={(e) => {
              onConfirm();
              closeDialog(e);
            }}
          >
            <Trans>Xoá</Trans>
          </Button>
        </div>
      }
    >
      <ul className="m-0 flex list-none flex-col gap-1.5 p-0">
        {names.map((name) => (
          <li key={name} className="text-sm font-semibold text-ink">
            {name}
          </li>
        ))}
      </ul>
    </Dialog>
  );
};
