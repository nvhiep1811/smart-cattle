import { useLingui } from '@lingui/react/macro';
import { useMutation } from '@tanstack/react-query';
import React, { useState } from 'react';
import { Button } from '@/components/ui/Button';
import { IosRow } from '@/components/ui/IosPanel';

/**
 * The account's display name as an iOS row with "Sửa", editing in place (owner Tài khoản, Super Admin Cài đặt).
 * `onSave` stores the name and refreshes whatever shows it; the row only handles the draft.
 */
export function DisplayNameRow({
  name,
  onSave,
}: {
  name: string;
  onSave: (name: string) => Promise<unknown>;
}) {
  const { t } = useLingui();
  const [draft, setDraft] = useState<string | null>(null);
  const editButton = React.useRef<HTMLButtonElement>(null);
  const finish = () => {
    setDraft(null);
    requestAnimationFrame(() => editButton.current?.focus());
  };
  const save = useMutation({
    mutationFn: onSave,
    retry: false,
    onSuccess: finish,
  });
  if (draft === null) {
    return (
      <IosRow label={t`Họ tên`}>
        <span className="inline-flex max-w-full items-center gap-2">
          <span className="min-w-0 [overflow-wrap:anywhere]">{name}</span>
          <button
            ref={editButton}
            type="button"
            className="min-h-11 min-w-11 shrink-0 rounded-lg text-sm font-bold text-brand-ink hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus"
            onClick={() => {
              save.reset();
              setDraft(name);
            }}
          >
            {t`Sửa`}
          </button>
        </span>
      </IosRow>
    );
  }
  const trimmed = draft.trim();
  const canSave = !!trimmed && trimmed !== name && !/\p{Cc}/u.test(trimmed) && !save.isPending;
  return (
    <form
      className="flex flex-col gap-2 p-4"
      onSubmit={(event) => {
        event.preventDefault();
        if (canSave) save.mutate(trimmed);
      }}
      onKeyDown={(event) => {
        if (event.key === 'Escape' && !save.isPending) finish();
      }}
    >
      <label htmlFor="account-name" className="text-sm font-semibold">{t`Họ tên`}</label>
      <input
        autoFocus
        autoComplete="name"
        id="account-name"
        required
        maxLength={150}
        value={draft}
        disabled={save.isPending}
        onChange={(event) => {
          if (save.isError) save.reset();
          setDraft(event.target.value);
        }}
        className="h-11 min-w-0 rounded-xl border border-line-strong bg-surface px-3 text-base focus-visible:outline-2 focus-visible:outline-focus"
      />
      {save.isError && (
        <p role="alert" className="text-sm text-danger">{t`Không lưu được, thử lại.`}</p>
      )}
      <div className="flex flex-wrap justify-end gap-2">
        <Button
          type="button"
          variant="secondary"
          size="compact"
          disabled={save.isPending}
          onClick={finish}
        >
          {t`Huỷ`}
        </Button>
        <Button type="submit" size="compact" disabled={!canSave}>
          {save.isPending ? t`Đang lưu…` : t`Lưu`}
        </Button>
      </div>
    </form>
  );
}
