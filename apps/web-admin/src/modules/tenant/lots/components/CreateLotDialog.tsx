import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { ApiError } from '@/api/http';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { FieldLabel, Textarea } from '@/components/ui/Input';
import { TextField } from '@/components/ui/TextField';
import { useBarnHerd, useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import { useCreateLot } from '@/hooks/queries/tenant/useLots';
import { Segmented } from '@/modules/tenant/barns/components/Segmented';
import { addDays, daysBetween } from '../lotLabels';
import { lotBarnIds } from '@/api/tenant/herd';

const pad = (n: number) => String(n).padStart(2, '0');
const today = () => {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
};

// Common lengths of a fattening, young-stock and weaned-calf lot; the date stays editable.
const LENGTHS = [
  {
    key: 'none',
    get label() {
      return t`Chưa hẹn`;
    },
  },
  {
    key: '90',
    get label() {
      return t`90 ngày`;
    },
  },
  {
    key: '120',
    get label() {
      return t`120 ngày`;
    },
  },
  {
    key: '180',
    get label() {
      return t`180 ngày`;
    },
  },
] as const;
type Length = (typeof LENGTHS)[number]['key'];

const errorText = (error: unknown) => {
  if (!(error instanceof ApiError)) return t`Không tạo được. Kiểm tra kết nối rồi thử lại.`;
  if (error.status === 403) return t`Chỉ chủ trại được mở lô mới.`;
  if (error.status === 409) return t`Chuồng này vừa có lô khác. Chọn chuồng khác.`;
  if (error.status === 400) return t`Kiểm tra lại tên lô và ngày: ngày xuất phải sau ngày bắt đầu.`;
  return t`Không tạo được. Thử lại sau.`;
};

/**
 * Opens a lot in a barn: one lot per barn, and every animal there joins it. Isolation barns hold no lot, and a
 * barn with a running lot is shown but cannot be picked.
 */
type Kind = 'Vỗ béo' | 'Bò tơ' | 'Bê' | 'Sinh sản';
// The key is what the server stores; the label is what this person reads.
const KINDS: { key: Kind; label: string }[] = [
  {
    // eslint-disable-next-line lingui/no-unlocalized-strings -- the lot kind the server stores, not display text
    key: 'Vỗ béo',
    get label() {
      return t`Vỗ béo`;
    },
  },
  {
    // eslint-disable-next-line lingui/no-unlocalized-strings -- the lot kind the server stores, not display text
    key: 'Bò tơ',
    get label() {
      return t`Bò tơ`;
    },
  },
  {
    // eslint-disable-next-line lingui/no-unlocalized-strings -- the lot kind the server stores, not display text
    key: 'Bê',
    get label() {
      return t`Bê`;
    },
  },
  {
    // eslint-disable-next-line lingui/no-unlocalized-strings -- the lot kind the server stores, not display text
    key: 'Sinh sản',
    get label() {
      return t`Sinh sản`;
    },
  },
];
const kindLabel = (kind: Kind) => KINDS.find((k) => k.key === kind)?.label ?? kind;
/** A lot's name: its herd kind and intake date, "Vỗ béo · 07/11/2026". */
const lotName = (kind: Kind, start: string) =>
  start
    ? `${kindLabel(kind)} · ${start.slice(8, 10)}/${start.slice(5, 7)}/${start.slice(0, 4)}`
    : kindLabel(kind);

export const CreateLotDialog: React.FC<{ onClose: () => void }> = ({ onClose }) => {
  const { t } = useLingui();
  const create = useCreateLot();
  const overview = useBarnOverview();
  const herd = useBarnHerd();
  const [barnId, setBarnId] = useState('');
  // eslint-disable-next-line lingui/no-unlocalized-strings -- the lot kind the server stores, not display text
  const [kind, setKind] = useState<Kind>('Vỗ béo');
  // Named by its herd kind and intake date ("Vỗ béo · 07/11/2026") until the owner types another name.
  const [typed, setTyped] = useState<string | null>(null);
  const [start, setStart] = useState(today);
  const [end, setEnd] = useState(() => addDays(today(), 120));
  const [note, setNote] = useState('');
  const name = typed ?? lotName(kind, start);

  const span = end ? daysBetween(start, end) : null;
  const length: Length | null =
    end === '' ? 'none' : (LENGTHS.find((l) => l.key === String(span))?.key ?? null);
  const pick = (key: Length) => setEnd(key === 'none' ? '' : addDays(start, Number(key)));

  const runningIn = new Map(
    (herd.data?.lots ?? [])
      .filter((l) => l.status === 'ACTIVE')
      .flatMap((l) => lotBarnIds(l).map((id) => [id, l.name ?? ''] as const)),
  );
  const barns = (overview.data?.barns ?? []).filter(
    (b) => b.status === 'ACTIVE' && b.layout?.purpose !== 'ISOLATION',
  );

  const canSave =
    barnId !== '' &&
    name.trim() !== '' &&
    start !== '' &&
    (span == null || span > 0) &&
    !create.isPending;

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canSave) return;
    try {
      await create.mutateAsync({
        name: name.trim(),
        barnId,
        startDate: start,
        expectedEndDate: end || null,
        ...(note.trim() ? { note: note.trim() } : {}),
      });
      onClose();
    } catch {
      // Shown in the footer from create.error.
    }
  };

  return (
    <Dialog
      title={t`Nhập lô mới`}
      description={t`Mỗi lô nuôi trong một chuồng; bò trong chuồng vào lô.`}
      onClose={onClose}
      width="560px"
      as="form"
      onSubmit={(e) => void submit(e)}
      footer={
        <div className="flex w-full items-center justify-end gap-2">
          {create.error != null && (
            <p role="alert" className="m-0 mr-auto text-xs font-semibold text-danger">
              {errorText(create.error)}
            </p>
          )}
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="submit" variant="brand" size="compact" disabled={!canSave}>
            {create.isPending ? t`Đang tạo…` : t`Tạo lô`}
          </Button>
        </div>
      }
    >
      <div className="grid gap-4 sm:grid-cols-2">
        <div
          role="radiogroup"
          aria-label={t`Chuồng`}
          className="flex flex-col gap-1.5 sm:col-span-2"
        >
          <FieldLabel as="span" className="text-xs">
            <Trans>Chuồng</Trans>
          </FieldLabel>
          <div className="grid grid-cols-2 gap-2 sm:grid-cols-3">
            {barns.map((b) => {
              const taken = runningIn.get(b.id);
              const on = b.id === barnId;
              return (
                <button
                  key={b.id}
                  type="button"
                  role="radio"
                  aria-checked={on}
                  disabled={taken != null}
                  title={taken != null ? t`Đang nuôi ${taken}` : undefined}
                  onClick={() => setBarnId(b.id)}
                  className={`flex min-w-0 cursor-pointer flex-col items-start gap-0.5 rounded-[10px] border px-3 py-2 text-left disabled:cursor-not-allowed disabled:opacity-45 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus ${
                    on
                      ? 'border-brand bg-brand-soft text-brand-ink'
                      : 'border-line bg-surface text-ink hover:bg-surface-sunken'
                  }`}
                >
                  <span className="w-full truncate text-sm font-semibold">{b.name}</span>
                  <span className="w-full truncate text-xs text-ink-muted tabular-nums">
                    {taken != null ? taken : t`${b.occupancy} con`}
                  </span>
                </button>
              );
            })}
          </div>
        </div>
        <div className="flex flex-col gap-1.5 sm:col-span-2">
          <FieldLabel as="span" className="text-xs">
            <Trans>Loại đàn</Trans>
          </FieldLabel>
          <Segmented name="lot-kind" value={kind} onChange={setKind} options={KINDS} />
        </div>
        <TextField
          id="lot-name"
          label={t`Tên lô`}
          required
          maxLength={150}
          value={name}
          onChange={(e) => setTyped(e.target.value)}
          placeholder={t`Nhập tên lô`}
          className="sm:col-span-2"
        />
        <div className="flex flex-col gap-1.5 sm:col-span-2">
          <FieldLabel as="span" className="text-xs">
            <Trans>Thời gian nuôi</Trans>
          </FieldLabel>
          <Segmented
            name="lot-length"
            value={length ?? ('' as Length)}
            onChange={pick}
            options={LENGTHS}
          />
        </div>
        <TextField
          id="lot-start"
          label={t`Ngày bắt đầu`}
          required
          type="date"
          value={start}
          onChange={(e) => {
            const next = e.target.value;
            // Keep the chosen length when the start moves.
            if (end && span != null && next) setEnd(addDays(next, span));
            setStart(next);
          }}
        />
        <TextField
          id="lot-end"
          label={t`Ngày dự kiến xuất`}
          type="date"
          min={start ? addDays(start, 1) : undefined}
          value={end}
          onChange={(e) => setEnd(e.target.value)}
        />
        <div className="flex flex-col gap-1.5 sm:col-span-2">
          <FieldLabel htmlFor="lot-note" className="text-xs">
            <Trans>Ghi chú</Trans>
          </FieldLabel>
          <Textarea
            id="lot-note"
            rows={2}
            maxLength={1000}
            value={note}
            onChange={(e) => setNote(e.target.value)}
            placeholder={t`Nhập ghi chú`}
          />
        </div>
      </div>
    </Dialog>
  );
};
