import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { Copy } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { TextField } from '@/components/ui/TextField';
import { useDialogDraft } from '@/hooks/useDialogDraft';

/**
 * Duplicating a method asks for a new name, and refuses one already used, so two methods never read the same in
 * the drop-down.
 */
export const DuplicateMethodDialog: React.FC<{
  source: string;
  taken: string[];
  busy: boolean;
  onConfirm: (name: string) => void;
  onClose: () => void;
}> = ({ source, taken, busy, onConfirm, onClose }) => {
  const draft = useDialogDraft(`duplicate-method:${source}`);
  const { t } = useLingui();
  // A free name from the start, so the dialog never opens on an error: "<source> (bản sao)", then 2, 3…
  const [name, setName] = draft.useField('name', () => {
    const free = (n: string) =>
      !taken.some((t) => t.trim().toLocaleLowerCase('vi') === n.toLocaleLowerCase('vi'));
    const base = t`${{ source: source.trim() }} (bản sao)`;
    for (let i = 2; !free(base) && i < 100; i++) if (free(`${base} ${i}`)) return `${base} ${i}`;
    return base;
  });
  const clean = name.trim();
  const used = taken.some(
    (t) => t.trim().toLocaleLowerCase('vi') === clean.toLocaleLowerCase('vi'),
  );
  const ok = clean !== '' && !used && !busy;
  return (
    <Dialog
      title={t`Nhân bản phương pháp`}
      description={t`Bản sao của “${source}” với toàn bộ giai đoạn và việc. Đặt tên mới để phân biệt.`}
      onClose={onClose}
      width="460px"
      as="form"
      onSubmit={(e) => {
        e.preventDefault();
        if (ok) {
          draft.clear();
          onConfirm(clean);
        }
      }}
      footer={
        <div className="flex w-full items-center justify-end gap-2">
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button
            type="submit"
            variant="brand"
            size="compact"
            disabled={!ok}
            icon={<Copy className="h-4 w-4" aria-hidden />}
          >
            {busy ? t`Đang tạo…` : t`Tạo bản sao`}
          </Button>
        </div>
      }
    >
      <TextField
        id="dup-name"
        label={t`Tên phương pháp mới`}
        placeholder={t`Nhập tên phương pháp`}
        required
        maxLength={150}
        value={name}
        onChange={(e) => setName(e.target.value)}
        error={used ? t`Tên này đã có. Đặt một tên khác.` : undefined}
        autoFocus
      />
    </Dialog>
  );
};
