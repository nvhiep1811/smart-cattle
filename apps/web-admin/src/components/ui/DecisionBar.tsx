import { Trans } from '@lingui/react/macro';
import { useState } from 'react';
import { Loader2, type LucideIcon } from 'lucide-react';

export interface DecisionAction<K extends string> {
  key: K;
  label: string;
  icon?: LucideIcon;
  tone: 'primary' | 'plain' | 'danger';
  /**
   * Asks for a reason before sending; `required` keeps the send button off until there is one. With `reasons` the
   * reason is picked from them (one that `needsText` also asks what), the text adding to it.
   */
  note?: {
    label: string;
    placeholder: string;
    required?: boolean;
    reasons?: { label: string; needsText?: boolean }[];
  };
  /** A short field sent with it, e.g. a diagnosis, prefilled with `initial`. */
  field?: { label: string; placeholder: string; initial?: string | null };
  /** The send button's text while writing, e.g. "Đóng ca: không bệnh". */
  confirm?: string;
}

export interface DecisionInput {
  note: string | null;
  field: string | null;
}

const TONE = {
  primary: 'bg-brand text-white hover:bg-brand-hover',
  danger: 'bg-danger text-white',
  plain:
    'bg-surface-sunken text-ink hover:bg-[color-mix(in_srgb,var(--color-ink)_8%,var(--color-surface-sunken))]',
} as const;

const inputClass =
  'rounded-[10px] border-0 bg-surface-sunken px-3 py-2 text-[14.5px] text-ink outline-none focus:shadow-[0_0_0_1.5px_var(--color-brand)]';

/**
 * The decision buttons pinned at the bottom of a side panel. An action without a note or field sends at once; one
 * with them opens a short form in place (reason, field) with Quay lại and its confirm button.
 */
export function DecisionBar<K extends string>({
  actions,
  pending,
  error,
  onDecide,
}: {
  actions: DecisionAction<K>[];
  pending: boolean;
  error?: string | null;
  onDecide: (key: K, input: DecisionInput) => void;
}) {
  const [writing, setWriting] = useState<DecisionAction<K> | null>(null);
  const [note, setNote] = useState('');
  const [field, setField] = useState('');
  const [reason, setReason] = useState<number | null>(null);

  const open = (a: DecisionAction<K>) => {
    if (!a.note && !a.field) {
      onDecide(a.key, { note: null, field: null });
      return;
    }
    setNote('');
    setField(a.field?.initial ?? '');
    setReason(null);
    setWriting(a);
  };
  const reasons = writing?.note?.reasons;
  const picked = reasons && reason != null ? reasons[reason] : null;
  const ready = reasons
    ? !!picked && (!picked.needsText || note.trim() !== '')
    : !writing?.note?.required || note.trim() !== '';
  // A picked reason leads what is sent; what was written adds to it.
  const sentNote = picked
    ? [picked.label, note.trim()].filter(Boolean).join(' · ')
    : note.trim() || null;

  return (
    <footer className="flex shrink-0 flex-col gap-3 border-t border-line bg-surface p-4">
      {writing ? (
        <>
          {writing.field && (
            <label className="flex flex-col gap-1.5">
              <span className="text-[13px] font-semibold text-ink-muted">
                {writing.field.label}
              </span>
              <input
                value={field}
                maxLength={200}
                onChange={(e) => setField(e.target.value)}
                placeholder={writing.field.placeholder}
                className={`h-10 ${inputClass}`}
              />
            </label>
          )}
          {reasons && (
            <fieldset className="m-0 flex flex-col gap-1.5 border-0 p-0">
              <legend className="mb-1.5 p-0 text-[13px] font-semibold text-ink-muted">
                {writing.note?.label}
              </legend>
              <span className="flex flex-col divide-y divide-line overflow-hidden rounded-[10px] bg-surface-sunken">
                {reasons.map((r, i) => (
                  <label
                    key={r.label}
                    className="flex cursor-pointer items-center gap-3 px-3 py-2.5 text-[14.5px] text-ink"
                  >
                    <input
                      type="radio"
                      name="decision-reason"
                      checked={reason === i}
                      onChange={() => setReason(i)}
                      className="h-4 w-4 accent-[var(--color-brand)]"
                    />
                    {r.label}
                  </label>
                ))}
              </span>
            </fieldset>
          )}
          {writing.note && (
            <label className="flex flex-col gap-1.5">
              {!reasons && (
                <span className="text-[13px] font-semibold text-ink-muted">
                  {writing.note.label}
                </span>
              )}
              <textarea
                rows={2}
                autoFocus={!reasons}
                value={note}
                maxLength={1000}
                onChange={(e) => setNote(e.target.value)}
                placeholder={writing.note.placeholder}
                className={`resize-none ${inputClass}`}
              />
            </label>
          )}
          <span className="grid grid-cols-[auto_1fr] gap-2">
            <button
              type="button"
              onClick={() => setWriting(null)}
              className="h-11 cursor-pointer rounded-[10px] border-0 bg-transparent px-4 text-[14.5px] font-semibold text-ink-muted hover:bg-surface-sunken"
            >
              <Trans>Quay lại</Trans>
            </button>
            <button
              type="button"
              disabled={!ready || pending}
              onClick={() =>
                onDecide(writing.key, {
                  note: sentNote,
                  field: field.trim() || null,
                })
              }
              className={`inline-flex h-11 cursor-pointer items-center justify-center gap-2 rounded-[10px] border-0 px-4 text-[14.5px] font-bold disabled:cursor-default disabled:opacity-50 ${TONE[writing.tone === 'plain' ? 'primary' : writing.tone]}`}
            >
              {pending && <Loader2 className="h-4 w-4 animate-spin" aria-hidden />}
              {writing.confirm ?? writing.label}
            </button>
          </span>
        </>
      ) : (
        <span
          className="grid gap-2"
          style={{ gridTemplateColumns: `repeat(${actions.length}, minmax(0, 1fr))` }}
        >
          {actions.map((a) => {
            const Icon = a.icon;
            return (
              <button
                key={a.key}
                type="button"
                disabled={pending}
                onClick={() => open(a)}
                className={`inline-flex h-11 cursor-pointer items-center justify-center gap-2 rounded-[10px] border-0 px-2 text-[14.5px] font-bold disabled:opacity-60 ${TONE[a.tone]}`}
              >
                {Icon && <Icon className="h-4 w-4 shrink-0" aria-hidden />}
                <span className="truncate">{a.label}</span>
              </button>
            );
          })}
        </span>
      )}
      {error && (
        <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
          {error}
        </p>
      )}
    </footer>
  );
}
