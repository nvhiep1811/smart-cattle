import { Trans, useLingui } from '@lingui/react/macro';
import React from 'react';
import { GitBranch } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { useDialogDraft } from '@/hooks/useDialogDraft';

/**
 * The first change to a lot's cow work makes it differ from the method it follows (design: tách phương pháp một lần):
 * the owner names the lot's own method, the server's suggestion filled in. Later changes go into it without asking.
 */
export const ForkNameDialog: React.FC<{
  method: string;
  suggested: string;
  busy?: boolean;
  onSave: (name: string) => void;
  onClose: () => void;
}> = ({ method, suggested, busy, onSave, onClose }) => {
  const draft = useDialogDraft(`fork-name:${method}`);
  const { t } = useLingui();
  const [name, setName] = draft.useField('name', suggested);
  const ready = name.trim() !== '' && !busy;
  return (
    <Dialog
      title={t`Phương pháp mới cho lô`}
      onClose={onClose}
      width="460px"
      footer={
        <div className="flex w-full items-center justify-end gap-2">
          <Button type="button" variant="secondary" size="compact" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button
            type="button"
            variant="brand"
            size="compact"
            disabled={!ready}
            icon={<GitBranch className="h-4 w-4" aria-hidden />}
            onClick={() => {
              if (!ready) return;
              draft.clear();
              onSave(name.trim());
            }}
          >
            <Trans>Lưu và giao</Trans>
          </Button>
        </div>
      }
    >
      <div className="flex flex-col gap-3">
        <p className="m-0 text-[15px] leading-6 text-ink-muted">
          <Trans>
            Lô sẽ theo phương pháp riêng, tách từ <strong className="text-ink">{method}</strong>.
          </Trans>
        </p>
        <label className="flex h-11 items-center gap-2.5 rounded-[10px] border border-dashed border-[#7fd3ae]/70 bg-[#7fd3ae]/[0.08] px-3 focus-within:border-[#7fd3ae]">
          <span className="text-[13px] text-ink-muted">
            <Trans>Tên</Trans>
          </span>
          <input
            value={name}
            onChange={(e) => setName(e.target.value)}
            maxLength={150}
            autoFocus
            aria-label={t`Tên phương pháp mới`}
            placeholder={t`Nhập tên phương pháp`}
            className="min-w-0 flex-1 border-0 bg-transparent text-[15px] font-semibold text-ink outline-none"
          />
        </label>
      </div>
    </Dialog>
  );
};
