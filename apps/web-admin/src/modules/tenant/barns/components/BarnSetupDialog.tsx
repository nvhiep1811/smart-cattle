import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useId } from 'react';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { Minus, Plus, TriangleAlert } from 'lucide-react';
import { ApiError } from '@/api/http';
import type { BarnLayoutType, BarnPurpose, BarnSummary } from '@/api/tenant/barns';
import { useAreaNorms, useBarnOverview, useSaveBarn } from '@/hooks/queries/tenant/useBarns';
import { useEntitlements } from '@/hooks/queries/tenant/useWorkers';
import { Link } from 'react-router-dom';
import { PURPOSES } from '../barnLabels';
import { BarnPlan } from './BarnPlan';
import { useDialogDraft } from '@/hooks/useDialogDraft';

const LAYOUTS: { key: BarnLayoutType; label: string; hint: string }[] = [
  {
    key: 'GROUP',
    get label() {
      return t`Nhốt chung`;
    },
    get hint() {
      return t`Bò đi lại tự do trong chuồng, chỉ cần sức chứa.`;
    },
  },
  {
    key: 'TIE_STALL',
    get label() {
      return t`Buộc cố định`;
    },
    get hint() {
      return t`Mỗi con buộc ở một chỗ cố định theo dãy.`;
    },
  },
  {
    key: 'PEN',
    get label() {
      return t`Chia ô riêng`;
    },
    get hint() {
      return t`Mỗi con một ô có vách ngăn.`;
    },
  },
];

const decimal = (n: number) => n.toLocaleString('vi-VN', { maximumFractionDigits: 2 });

const errorText = (error: unknown) =>
  error instanceof ApiError && error.status < 500
    ? error.message
    : t`Không lưu được. Kiểm tra kết nối rồi thử lại.`;

/** Number with − / + buttons; empty means "not set". */
const NumberField: React.FC<{
  label: string;
  unit: string;
  value: number | null;
  onChange: (value: number | null) => void;
  step?: number;
  min?: number;
  max?: number;
  disabled?: boolean;
  placeholder?: string;
}> = ({ label, unit, value, onChange, step = 1, min = 0, max = 9999, disabled, placeholder }) => {
  const { t } = useLingui();
  const id = useId();
  const clamp = (n: number) => Math.min(max, Math.max(min, Math.round(n * 100) / 100));
  const bump = (delta: number) =>
    onChange(clamp((value ?? (placeholder ? Number(placeholder) : min)) + delta));
  return (
    <div className="flex min-w-0 flex-col gap-1.5">
      <label htmlFor={id} className="text-xs font-bold leading-4 text-ink">
        {label}
      </label>
      <div
        className={`flex h-[38px] items-center overflow-hidden rounded-[10px] border border-line-strong bg-surface focus-within:border-focus focus-within:ring-2 focus-within:ring-focus/25 ${
          disabled ? 'opacity-40' : ''
        }`}
      >
        <button
          type="button"
          tabIndex={-1}
          disabled={disabled}
          aria-label={t`Giảm ${{ label: label.toLowerCase() }}`}
          onClick={() => bump(-step)}
          className="flex h-full w-9 shrink-0 items-center justify-center text-ink-muted cursor-pointer hover:enabled:bg-surface-sunken disabled:cursor-not-allowed"
        >
          <Minus className="h-3.5 w-3.5" aria-hidden />
        </button>
        <input
          id={id}
          type="number"
          inputMode="decimal"
          disabled={disabled}
          min={min}
          max={max}
          step={step}
          value={value ?? ''}
          placeholder={placeholder}
          onChange={(e) => onChange(e.target.value === '' ? null : clamp(Number(e.target.value)))}
          className="min-w-0 flex-1 border-0 bg-transparent text-center text-sm font-extrabold text-ink tabular-nums placeholder:font-semibold placeholder:text-ink-placeholder focus:outline-none [appearance:textfield] [&::-webkit-inner-spin-button]:appearance-none [&::-webkit-outer-spin-button]:appearance-none"
        />
        <span className="pr-1 text-xs font-semibold text-ink-muted">{unit}</span>
        <button
          type="button"
          tabIndex={-1}
          disabled={disabled}
          aria-label={t`Tăng ${{ label: label.toLowerCase() }}`}
          onClick={() => bump(step)}
          className="flex h-full w-9 shrink-0 items-center justify-center text-ink-muted cursor-pointer hover:enabled:bg-surface-sunken disabled:cursor-not-allowed"
        >
          <Plus className="h-3.5 w-3.5" aria-hidden />
        </button>
      </div>
    </div>
  );
};

/** Radio group drawn as a segmented control. */
function Segmented<T extends string>({
  legend,
  name,
  options,
  value,
  onChange,
  columns,
  detail,
}: {
  legend: string;
  name: string;
  options: { key: T; label: string }[];
  value: T | null;
  onChange: (value: T) => void;
  columns: number;
  detail?: (key: T) => string | null;
}) {
  return (
    <fieldset className="m-0 flex min-w-0 flex-col gap-2 border-0 p-0">
      <legend className="mb-2 p-0 text-xs font-bold leading-4 text-ink">{legend}</legend>
      <div
        className="grid gap-1 rounded-xl bg-surface-sunken p-1"
        style={{ gridTemplateColumns: `repeat(${columns}, minmax(0, 1fr))` }}
      >
        {options.map((o) => {
          const on = o.key === value;
          const extra = detail?.(o.key);
          return (
            <label
              key={o.key}
              className={`flex min-h-9 cursor-pointer flex-col items-center justify-center gap-px rounded-[9px] px-2 py-1.5 text-center text-[13px] leading-4 has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-focus ${
                on
                  ? 'bg-surface font-extrabold text-ink shadow-[0_1px_2px_rgba(0,0,0,0.12),0_0_0_1px_var(--color-line)]'
                  : 'font-semibold text-ink-muted hover:text-ink'
              }`}
            >
              <input
                type="radio"
                name={name}
                value={o.key}
                checked={on}
                onChange={() => onChange(o.key)}
                className="sr-only"
              />
              <span>{o.label}</span>
              {extra && <span className="text-[11px] font-semibold opacity-75">{extra}</span>}
            </label>
          );
        })}
      </div>
    </fieldset>
  );
}

interface BarnSetupDialogProps {
  /** The barn to edit; leave out to add a new barn. */
  barn?: BarnSummary;
  onClose: () => void;
}

/**
 * Barn setup for owners: name, purpose (m² per head), layout type, size and rows × slots, with the suggested
 * capacity, warnings and a preview of the plan. The dialog keeps one size whatever the choices.
 */
export const BarnSetupDialog: React.FC<BarnSetupDialogProps> = ({ barn, onClose }) => {
  const { t } = useLingui();
  const draft = useDialogDraft(`barn-setup:${barn?.id ?? 'new'}`);
  const norms = useAreaNorms();
  const save = useSaveBarn();
  const overview = useBarnOverview();
  const entitlements = useEntitlements();
  const layout = barn?.layout;
  const [name, setName] = draft.useField('name', barn?.name ?? '');
  // An existing barn without a purpose stays unset until the owner picks one.
  const [purpose, setPurpose] = draft.useField<BarnPurpose | null>(
    'purpose',
    layout ? (layout.purpose ?? null) : 'FATTENING',
  );
  const [type, setType] = draft.useField<BarnLayoutType>('type', layout?.layoutType ?? 'GROUP');
  const [length, setLength] = draft.useField<number | null>(
    'length',
    layout ? (layout.lengthM ?? null) : 20,
  );
  const [width, setWidth] = draft.useField<number | null>(
    'width',
    layout ? (layout.widthM ?? null) : 8,
  );
  const [rows, setRows] = draft.useField('rows', layout?.rowCount ?? 2);
  const [perRow, setPerRow] = draft.useField(
    'perRow',
    layout?.slotsPerRow ?? Math.max(1, Math.ceil((barn?.capacity ?? 20) / 2)),
  );
  const [groupCapacity, setGroupCapacity] = draft.useField<number | null>(
    'groupCapacity',
    barn ? barn.capacity : null,
  );

  const norm = norms.data?.find((n) => n.purpose === purpose)?.areaPerHeadM2 ?? null;
  const area = length != null && width != null ? Math.round(length * width * 100) / 100 : null;
  const byArea = area != null && norm ? Math.floor(area / norm) : null;
  const slotted = type !== 'GROUP';
  const capacity = slotted ? rows * perRow : (groupCapacity ?? byArea ?? 0);
  const occupancy = barn?.occupancy ?? 0;
  const sizeHalf = (length == null) !== (width == null);
  const over = byArea != null && capacity > byArea;
  const under = capacity < occupancy;
  // The farm's places with this barn's new capacity, against the cattle the plan in force allows (null = no limit).
  const otherPlaces = (overview.data?.barns ?? [])
    .filter((b) => b.id !== barn?.id && b.status === 'ACTIVE')
    .reduce((sum, b) => sum + b.capacity, 0);
  const farmPlaces = otherPlaces + capacity;
  // The cattle limit is the owner account's, shared by all its farms: cattle kept on the other farms use part of it.
  const accountLimit = entitlements.data?.effective?.snapshot?.policy?.limits.activeCattle ?? null;
  const farmCattle = (overview.data?.barns ?? []).reduce((sum, b) => sum + b.occupancy, 0);
  const otherFarmsCattle = Math.max(
    0,
    (entitlements.data?.usage?.activeCattle ?? farmCattle) - farmCattle,
  );
  const planCattle = accountLimit == null ? null : Math.max(0, accountLimit - otherFarmsCattle);
  const beyondPlan = planCattle != null && farmPlaces > planCattle;
  // More head than the floor holds at the purpose's m²/head: lengthen the barn to fit. Its width (the roof span)
  // stays; fewer head keep the size, a sparser barn is fine.
  const fitLength = (head: number) => {
    if (norm == null || length == null || width == null || width <= 0) return;
    const needed = Math.ceil((head * norm) / width - 1e-9);
    if (needed > length) setLength(needed);
  };
  const canSave = name.trim() !== '' && !sizeHalf && !under && !save.isPending;

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canSave) return;
    try {
      await save.mutateAsync({
        id: barn?.id,
        body: {
          name: name.trim(),
          ...(slotted ? {} : { capacity }),
          layout: {
            purpose,
            layoutType: type,
            lengthM: length,
            widthM: width,
            rowCount: slotted ? rows : null,
            slotsPerRow: slotted ? perRow : null,
          },
        },
      });
      draft.clear();
      onClose();
    } catch {
      // Shown in the footer from save.error; the form keeps its values.
    }
  };

  const tile = (label: string, value: React.ReactNode, unit: string, brand = false) => (
    <div
      className={`flex min-w-0 flex-col gap-0.5 rounded-xl border px-3.5 py-3 ${
        brand
          ? 'border-[color-mix(in_srgb,var(--color-brand)_35%,transparent)] bg-[color-mix(in_srgb,var(--color-brand)_10%,var(--color-surface))] text-brand-ink'
          : 'border-line bg-surface text-ink'
      }`}
    >
      <span className={`text-xs font-semibold leading-4 ${brand ? '' : 'text-ink-muted'}`}>
        {label}
      </span>
      <strong className="text-xl font-extrabold leading-[26px] tabular-nums">
        {value}
        <span className="text-xs font-bold text-ink-muted"> {unit}</span>
      </strong>
    </div>
  );

  return (
    <Dialog
      title={<>{barn ? t`Thiết lập chuồng` : t`Thêm chuồng`}</>}
      description={
        <>
          {barn ? (
            <>
              {barn.name} <Trans>· đang có</Trans>{' '}
              <strong className="text-ink">
                {occupancy} {t`con`}
              </strong>
            </>
          ) : (
            t`Chuồng mới chưa có bò.`
          )}
        </>
      }
      onClose={onClose}
      width="960px"
      height="min(760px, calc(100dvh - 32px))"
      as="form"
      onSubmit={(e) => void submit(e)}
      bodyFlush
      footer={
        <div className="flex w-full items-center justify-end gap-2">
          {save.error != null && (
            <p role="alert" className="m-0 mr-auto text-xs font-semibold text-danger">
              {errorText(save.error)}
            </p>
          )}
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="submit" variant="brand" size="compact" disabled={!canSave}>
            {save.isPending ? t`Đang lưu…` : barn ? t`Lưu thiết lập` : t`Thêm chuồng`}
          </Button>
        </div>
      }
    >
      <div className="grid min-h-0 flex-1 grid-cols-1 overflow-y-auto md:grid-cols-[400px_minmax(0,1fr)] md:overflow-hidden">
        <div className="flex flex-col gap-[18px] border-line px-6 py-5 md:overflow-y-auto md:border-r">
          <div className="flex flex-col gap-1.5">
            <label htmlFor="barn-name" className="text-xs font-bold leading-4 text-ink">
              <Trans>Tên chuồng</Trans>
            </label>
            <input
              id="barn-name"
              required
              maxLength={150}
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder={t`Nhập tên chuồng`}
              className="h-[38px] rounded-[10px] border border-line-strong bg-surface px-3 text-sm font-semibold text-ink placeholder:font-medium placeholder:text-ink-placeholder focus:border-focus focus:outline-none focus:ring-2 focus:ring-focus/25"
            />
          </div>

          <div className="flex flex-col gap-2">
            <Segmented<BarnLayoutType>
              legend={t`Kiểu chuồng`}
              name="layout"
              options={LAYOUTS}
              value={type}
              onChange={(val) => setType(val)}
              columns={3}
            />
            <span className="text-xs leading-4 text-ink-muted">
              {LAYOUTS.find((l) => l.key === type)?.hint}
            </span>
          </div>

          <Segmented<BarnPurpose>
            legend={t`Loại bò`}
            name="purpose"
            options={PURPOSES}
            value={purpose}
            onChange={(val) => setPurpose(val)}
            columns={4}
            detail={(key) => {
              const n = norms.data?.find((x) => x.purpose === key)?.areaPerHeadM2;
              return n != null ? `${decimal(n)} m²/${t`con`}` : null;
            }}
          />

          <div className="grid grid-cols-2 gap-3">
            <NumberField
              label={t`Chiều dài`}
              unit="m"
              value={length}
              onChange={setLength}
              step={1}
              min={1}
              placeholder="20"
            />
            <NumberField
              label={t`Chiều rộng`}
              unit="m"
              value={width}
              onChange={setWidth}
              step={1}
              min={1}
              placeholder="8"
            />
          </div>

          <div className="grid grid-cols-2 gap-3" aria-disabled={!slotted}>
            <NumberField
              label={t`Số dãy`}
              unit={t`dãy`}
              value={rows}
              onChange={(v) => {
                setRows(v ?? 1);
                fitLength((v ?? 1) * perRow);
              }}
              min={1}
              max={20}
              disabled={!slotted}
            />
            <NumberField
              label={t`Ô mỗi dãy`}
              unit={t`ô`}
              value={perRow}
              onChange={(v) => {
                setPerRow(v ?? 1);
                fitLength(rows * (v ?? 1));
              }}
              min={1}
              max={200}
              disabled={!slotted}
            />
          </div>

          <NumberField
            label={slotted ? t`Sức chứa (= dãy × ô)` : t`Sức chứa`}
            unit={t`con`}
            value={slotted ? capacity : groupCapacity}
            onChange={(v) => {
              setGroupCapacity(v);
              if (v != null) fitLength(v);
            }}
            min={0}
            max={5000}
            disabled={slotted}
            placeholder={byArea != null ? String(byArea) : undefined}
          />
        </div>

        <div className="flex min-h-0 flex-col gap-4 bg-ground px-6 py-5">
          <div className="grid grid-cols-3 gap-2.5">
            {tile(t`Diện tích`, area != null ? decimal(area) : '—', 'm²')}
            {tile(t`Theo diện tích`, byArea ?? '—', t`con`)}
            {tile(t`Sức chứa`, capacity, t`con`, true)}
          </div>
          {sizeHalf && (
            <p
              role="status"
              className="m-0 rounded-[10px] bg-surface-sunken px-3 py-2.5 text-xs font-semibold text-ink-muted"
            >
              <Trans>Nhập cả chiều dài và chiều rộng, hoặc để trống cả hai.</Trans>
            </p>
          )}
          {over && (
            <p
              role="status"
              className="m-0 flex items-center gap-2 rounded-[10px] bg-[color-mix(in_srgb,#f59e0b_14%,var(--color-surface))] px-3 py-2.5 text-xs font-bold text-warning"
            >
              <TriangleAlert className="h-4 w-4 shrink-0" aria-hidden />
              {capacity} <Trans>chỗ vượt định mức diện tích (</Trans>
              {byArea} <Trans>con). Nên giảm sức chứa hoặc nới chuồng.</Trans>
            </p>
          )}
          {beyondPlan && (
            <p
              role="status"
              className="m-0 flex items-center gap-2 rounded-[10px] bg-[color-mix(in_srgb,#f59e0b_14%,var(--color-surface))] px-3 py-2.5 text-xs font-bold text-warning"
            >
              <TriangleAlert className="h-4 w-4 shrink-0" aria-hidden />
              <span>
                <Trans>Cả trại</Trans> {farmPlaces}{' '}
                {otherFarmsCattle > 0 ? (
                  <Trans>chỗ, gói của tài khoản chỉ còn cho trại này nuôi</Trans>
                ) : (
                  <Trans>chỗ, gói hiện tại chỉ cho nuôi</Trans>
                )}{' '}
                {planCattle} <Trans>con.</Trans>{' '}
                <Link
                  to="/app/account?tab=plans"
                  onClick={onClose}
                  className="underline underline-offset-2"
                >
                  <Trans>Nâng gói</Trans>
                </Link>
              </span>
            </p>
          )}
          {under && (
            <p
              role="alert"
              className="m-0 flex items-center gap-2 rounded-[10px] bg-[color-mix(in_srgb,var(--color-danger)_10%,var(--color-surface))] px-3 py-2.5 text-xs font-bold text-danger"
            >
              <TriangleAlert className="h-4 w-4 shrink-0" aria-hidden />
              <Trans>Sức chứa</Trans> {capacity} <Trans>thấp hơn</Trans> {occupancy}{' '}
              <Trans>con đang ở. Chuyển bớt bò trước khi lưu.</Trans>
            </p>
          )}
          <div className="relative flex min-h-[200px] flex-1 flex-col justify-center overflow-hidden rounded-[14px] border border-line bg-surface bg-[linear-gradient(color-mix(in_srgb,var(--color-ink)_4.5%,transparent)_1px,transparent_1px),linear-gradient(90deg,color-mix(in_srgb,var(--color-ink)_4.5%,transparent)_1px,transparent_1px)] bg-[size:24px_24px] p-[18px]">
            <BarnPlan
              capacity={capacity}
              occupancy={occupancy}
              slotsPerRow={slotted ? perRow : null}
            />
          </div>
        </div>
      </div>
    </Dialog>
  );
};
