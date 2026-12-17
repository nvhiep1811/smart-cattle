import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { ApiError } from '@/api/http';
import type { ItemKind, StockItem } from '@/api/tenant/inventory';
import { Button } from '@/components/ui/Button';
import { Checkbox } from '@/components/ui/Checkbox';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { FieldLabel, Textarea } from '@/components/ui/Input';
import { Select } from '@/components/ui/Select';
import { TextField } from '@/components/ui/TextField';
import { useSaveFeedType, useSetPrice } from '@/hooks/queries/tenant/useFeedTypes';
import { useBookMovement } from '@/hooks/queries/tenant/useInventory';
import { useSaveMedication } from '@/hooks/queries/tenant/useMedications';
import { Segmented } from '@/modules/tenant/barns/components/Segmented';
import { qty } from '../inventoryLabels';
import { normalizeItemName } from '../itemSearch';
import { ItemCombobox, type ItemSelection } from './ItemCombobox';
import { useDialogDraft } from '@/hooks/useDialogDraft';

type Mode = 'in' | 'out';
type OutKind = 'ISSUE' | 'LOSS';

interface CreatedItemRef {
  kind: ItemKind;
  id: string;
  name: string;
  unit: string;
}

const feedUnitPresets = () => [t`bao`, 'kg', t`tấn`, t`bó`];
const medUnitPresets = () => [t`lọ`, t`liều`, 'ml', t`chai`, t`gói`];

const pad = (n: number) => String(n).padStart(2, '0');
/** Now as a local "YYYY-MM-DDTHH:mm" for datetime-local inputs. */
const localNow = () => {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
};

const bookErrorText = (error: unknown) => {
  if (!(error instanceof ApiError)) return t`Không ghi được. Kiểm tra kết nối rồi thử lại.`;
  if (error.status === 403) return t`Chỉ chủ trại được ghi sổ kho.`;
  if (error.status === 404) return t`Mặt hàng không còn trong trại.`;
  if (error.status === 400) return t`Kiểm tra lại số lượng và thời điểm (không ở tương lai).`;
  return t`Không ghi được. Thử lại sau.`;
};

const createErrorText = (error: unknown) => {
  if (!(error instanceof ApiError))
    return t`Không tạo được mặt hàng. Kiểm tra kết nối rồi thử lại.`;
  if (error.status === 403) return t`Chỉ chủ trại được thêm mặt hàng mới.`;
  if (error.status === 409)
    return t`Tên mặt hàng đã tồn tại trong danh mục (có thể đang tạm ngừng sử dụng).`;
  if (error.status === 400) return t`Kiểm tra lại thông tin mặt hàng còn thiếu hoặc chưa hợp lệ.`;
  return t`Không tạo được mặt hàng. Thử lại sau.`;
};

const digits = (v: string) => v.replace(/[^0-9]/g, '');
const decimal = (v: string) => v.replace(/[^0-9.,]/g, '');
const number = (v: string) => Number(v.replace(',', '.'));

/**
 * Books one movement: a receipt ("Nhập kho", with its unit price — and optional inline creation of a
 * new feed or medication) or an issue / loss ("Ghi xuất, hao hụt").
 */
export const MovementDialog: React.FC<{
  mode: Mode;
  items: StockItem[];
  /** Pre-selected item and quantity, e.g. from a buying suggestion. */
  itemId?: string;
  quantity?: number;
  onBooked?: (itemId: string) => void;
  onClose: () => void;
}> = ({ mode, items, itemId: initialItem, quantity: initialQty, onBooked, onClose }) => {
  const { t } = useLingui();
  const book = useBookMovement();
  const setPrice = useSetPrice();
  const saveFeed = useSaveFeedType();
  const saveMed = useSaveMedication();
  const draft = useDialogDraft(`stock-movement:${mode}:${initialItem ?? ''}`);

  const [reprice, setReprice] = useState(true);
  const [confirmPriceJump, setConfirmPriceJump] = useState(false);
  // Partial-failure guards: never create the same catalog item or book the same movement twice on retry.
  const [createdItem, setCreatedItem] = useState<CreatedItemRef | null>(null);
  const [booked, setBooked] = useState(false);

  const initialExistingId =
    initialItem && items.some((i) => i.itemId === initialItem)
      ? initialItem
      : (items[0]?.itemId ?? '');
  const [selection, setSelection] = draft.useField<ItemSelection>('selection', () =>
    mode === 'in' && initialExistingId === ''
      ? { kind: 'new', name: '' }
      : { kind: 'existing', itemId: initialExistingId },
  );

  // New-item inline fields (used only when mode === 'in' and selection.kind === 'new').
  const [newKind, setNewKind] = draft.useField<ItemKind>('newKind', 'FEED');
  const [newFeedUnit, setNewFeedUnit] = draft.useField('newFeedUnit', () => t`bao`);
  const [newFeedKg, setNewFeedKg] = draft.useField('newFeedKg', '');
  const [newMedUnit, setNewMedUnit] = draft.useField('newMedUnit', () => t`lọ`);
  const [newMedForm, setNewMedForm] = draft.useField('newMedForm', '');
  const [newMedDays, setNewMedDays] = draft.useField('newMedDays', '');
  const [newMedUse, setNewMedUse] = draft.useField('newMedUse', '');

  // Movement fields.
  const [kind, setKind] = draft.useField<OutKind>('kind', 'ISSUE');
  const [amount, setAmount] = draft.useField(
    'amount',
    initialQty != null ? String(initialQty) : '',
  );
  const [price, setPriceText] = draft.useField('price', '');
  const [at, setAt] = draft.useField('at', localNow);
  const [note, setNote] = draft.useField('note', '');

  const isCreatingNew = mode === 'in' && selection.kind === 'new';
  const existingItem =
    selection.kind === 'existing' ? items.find((i) => i.itemId === selection.itemId) : undefined;

  const newName = selection.kind === 'new' ? normalizeItemName(selection.name) : '';
  const activeUnit = isCreatingNew
    ? (newKind === 'FEED' ? newFeedUnit : newMedUnit).trim()
    : (existingItem?.unit ?? '');
  const isFeedKg = newFeedUnit.trim().toLowerCase() === 'kg';
  const feedKgPerUnit = isFeedKg ? 1 : newFeedKg.trim() === '' ? null : number(newFeedKg);

  const newItemReady =
    !isCreatingNew ||
    !!createdItem ||
    (newName !== '' &&
      (newKind === 'FEED'
        ? newFeedUnit.trim() !== '' && (feedKgPerUnit == null || feedKgPerUnit > 0)
        : newMedUnit.trim() !== '' &&
          newMedForm.trim() !== '' &&
          newMedDays.trim() !== '' &&
          newMedUse.trim() !== ''));

  const isBusy = book.isPending || setPrice.isPending || saveFeed.isPending || saveMed.isPending;

  const newPrice =
    mode === 'in' &&
    !isCreatingNew &&
    existingItem &&
    price !== '' &&
    number(price) !== existingItem.referencePrice
      ? number(price)
      : null;
  const oldRefPrice = existingItem?.referencePrice ?? 0;
  const isRepriceJump =
    newPrice != null &&
    reprice &&
    oldRefPrice > 0 &&
    (newPrice > oldRefPrice * 3 || newPrice * 3 < oldRefPrice);
  const needsJumpConfirm = isRepriceJump && !confirmPriceJump;

  const hasTarget = isCreatingNew ? newItemReady : !!existingItem;
  const canSave = hasTarget && number(amount) > 0 && at !== '' && !needsJumpConfirm && !isBusy;

  const createError = saveFeed.error ?? saveMed.error;
  const feedPerKg =
    isCreatingNew && newKind === 'FEED' && feedKgPerUnit && price !== '' && !isFeedKg
      ? number(price) / feedKgPerUnit
      : null;

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canSave) return;
    try {
      let targetKind: ItemKind;
      let targetId: string;

      if (isCreatingNew) {
        let resolved = createdItem;
        if (!resolved) {
          const refPrice = price !== '' ? number(price) : 0;
          if (newKind === 'FEED') {
            const created = await saveFeed.mutateAsync({
              create: {
                name: newName,
                unit: newFeedUnit.trim(),
                kgPerUnit: feedKgPerUnit,
                referencePrice: refPrice,
                status: 'ACTIVE',
              },
            });
            if (!created.id) throw new Error('Missing created feed id');
            resolved = {
              kind: 'FEED',
              id: created.id,
              name: created.name ?? newName,
              unit: created.unit ?? newFeedUnit.trim(),
            };
          } else {
            const created = await saveMed.mutateAsync({
              body: {
                name: newName,
                dosageForm: newMedForm.trim(),
                unit: newMedUnit.trim(),
                basicInstructions: newMedUse.trim(),
                withdrawalPeriodDays: Number(newMedDays),
                referencePrice: refPrice,
                status: 'ACTIVE',
              },
            });
            if (!created.id) throw new Error('Missing created medication id');
            resolved = {
              kind: 'MEDICATION',
              id: created.id,
              name: created.name ?? newName,
              unit: created.unit ?? newMedUnit.trim(),
            };
          }
          setCreatedItem(resolved);
        }
        targetKind = resolved.kind;
        targetId = resolved.id;
      } else {
        if (!existingItem) return;
        targetKind = existingItem.kind;
        targetId = existingItem.itemId;
      }

      if (!booked) {
        await book.mutateAsync({
          kind: targetKind,
          itemId: targetId,
          movement: mode === 'in' ? 'RECEIPT' : kind,
          quantity: number(amount),
          ...(mode === 'in' && price !== '' ? { unitPrice: number(price) } : {}),
          occurredAt: `${at}:00`,
          ...(note.trim() ? { note: note.trim() } : {}),
        });
        setBooked(true);
      }

      if (newPrice != null && reprice && existingItem) {
        await setPrice.mutateAsync({
          kind: existingItem.kind,
          id: existingItem.itemId,
          price: newPrice,
          ...(isRepriceJump ? { confirmPriceJump: true } : {}),
        });
      }

      draft.clear();
      onBooked?.(targetId);
      onClose();
    } catch {
      // Displayed in the footer from mutation error state.
    }
  };

  const unitSuffix = activeUnit ? ` (${activeUnit})` : '';
  const priceSuffix = activeUnit ? `/${activeUnit}` : '';
  const existingOnHand = existingItem?.onHand != null ? qty(existingItem.onHand) : null;
  const existingUnit = existingItem?.unit ?? '';
  const existingRefPrice = (existingItem?.referencePrice ?? 0).toLocaleString('vi-VN');
  const feedUnitLabel = newFeedUnit.trim() || t`đơn vị`;
  const roundedPerKg = feedPerKg != null ? Math.round(feedPerKg).toLocaleString('vi-VN') : '';

  const submitLabel = isBusy
    ? t`Đang ghi…`
    : booked
      ? t`Đổi giá`
      : createdItem
        ? t`Thử ghi phiếu nhập`
        : mode === 'in'
          ? t`Nhập kho`
          : t`Ghi sổ`;

  return (
    <Dialog
      title={mode === 'in' ? t`Nhập kho` : t`Ghi xuất, hao hụt`}
      description={
        existingItem
          ? existingOnHand != null
            ? t`Tồn hiện tại: ${existingOnHand} ${existingUnit}`
            : t`Tồn hiện tại: chưa có số tồn`
          : undefined
      }
      onClose={onClose}
      width="540px"
      height={mode === 'in' ? 'min(640px, calc(100dvh - 32px))' : 'min(520px, calc(100dvh - 32px))'}
      as="form"
      onSubmit={(e) => void submit(e)}
      footer={
        <div className="flex w-full items-center justify-end gap-2">
          {createError != null && !createdItem && (
            <p role="alert" className="m-0 mr-auto text-xs font-semibold text-danger">
              {createErrorText(createError)}
            </p>
          )}
          {book.error != null && !booked && (
            <p role="alert" className="m-0 mr-auto text-xs font-semibold text-danger">
              {createdItem
                ? t`Đã tạo mặt hàng mới, nhưng chưa ghi được phiếu nhập. Bấm thử lại để ghi sổ.`
                : bookErrorText(book.error)}
            </p>
          )}
          {setPrice.error != null && booked && (
            <p role="alert" className="m-0 mr-auto text-xs font-semibold text-danger">
              {t`Đã nhập kho, nhưng chưa đổi được giá tính chi phí. Bấm lại để thử.`}
            </p>
          )}
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="submit" variant="brand" size="compact" disabled={!canSave}>
            {submitLabel}
          </Button>
        </div>
      }
    >
      <div className="grid gap-4 sm:grid-cols-2">
        <div className="flex flex-col gap-1.5 sm:col-span-2">
          <div className="flex items-center justify-between gap-2">
            <FieldLabel htmlFor="mv-item" className="text-xs">
              <Trans>Mặt hàng</Trans>
            </FieldLabel>
            {isCreatingNew && (
              <span className="inline-flex items-center rounded-full bg-[color-mix(in_srgb,var(--color-brand)_14%,transparent)] px-2 py-0.5 text-[11px] font-semibold text-brand">
                <Trans>Mặt hàng mới</Trans>
              </span>
            )}
          </div>
          {mode === 'in' ? (
            <ItemCombobox
              id="mv-item"
              items={items}
              selection={selection}
              disabled={!!createdItem || booked}
              onChange={(next) => {
                setSelection(next);
                saveFeed.reset();
                saveMed.reset();
                book.reset();
              }}
            />
          ) : (
            <Select
              id="mv-item"
              value={selection.kind === 'existing' ? selection.itemId : ''}
              onChange={(id) => setSelection({ kind: 'existing', itemId: id })}
              options={items.map((i) => ({
                value: i.itemId,
                label: i.name,
                description: i.kind === 'FEED' ? t`Thức ăn` : t`Thuốc, vắc-xin`,
              }))}
            />
          )}
        </div>

        {isCreatingNew && (
          <div className="grid gap-3.5 rounded-2xl border border-line bg-surface-sunken/55 p-3.5 sm:col-span-2 sm:grid-cols-2">
            <div className="flex flex-col gap-1.5 sm:col-span-2">
              <FieldLabel as="span" className="text-xs">
                <Trans>Nhóm mặt hàng</Trans>
              </FieldLabel>
              <Segmented
                name="mv-new-kind"
                value={newKind}
                onChange={(k) => {
                  if (createdItem) return;
                  setNewKind(k);
                  saveFeed.reset();
                  saveMed.reset();
                }}
                options={[
                  { key: 'FEED', label: t`Thức ăn` },
                  { key: 'MEDICATION', label: t`Thuốc, vắc-xin` },
                ]}
              />
            </div>

            {newKind === 'FEED' ? (
              <>
                <div className="flex flex-col gap-1.5">
                  <TextField
                    id="mv-new-feed-unit"
                    label={t`Đơn vị`}
                    required
                    maxLength={40}
                    disabled={!!createdItem}
                    value={newFeedUnit}
                    onChange={(e) => setNewFeedUnit(e.target.value)}
                    placeholder={t`bao, kg…`}
                  />
                  {!createdItem && (
                    <div className="flex flex-wrap gap-1">
                      {feedUnitPresets().map((preset) => (
                        <button
                          key={preset}
                          type="button"
                          onClick={() => setNewFeedUnit(preset)}
                          className={`rounded-full px-2 py-0.5 text-[11px] font-medium transition-colors ${
                            newFeedUnit.trim().toLowerCase() === preset
                              ? 'bg-brand text-white'
                              : 'bg-surface text-ink-muted ring-1 ring-line hover:text-ink'
                          }`}
                        >
                          {preset}
                        </button>
                      ))}
                    </div>
                  )}
                </div>
                <TextField
                  id="mv-new-feed-kg"
                  label={t`Nặng 1 ${feedUnitLabel}`}
                  inputMode="decimal"
                  disabled={!!createdItem || isFeedKg}
                  value={isFeedKg ? '1' : newFeedKg}
                  onChange={(e) => setNewFeedKg(decimal(e.target.value))}
                  placeholder={t`Tùy chọn`}
                  trailing={<span className="text-[13px]">kg</span>}
                />
              </>
            ) : (
              <>
                <div className="flex flex-col gap-1.5">
                  <TextField
                    id="mv-new-med-unit"
                    label={t`Đơn vị`}
                    required
                    maxLength={40}
                    disabled={!!createdItem}
                    value={newMedUnit}
                    onChange={(e) => setNewMedUnit(e.target.value)}
                    placeholder={t`lọ, liều, ml…`}
                  />
                  {!createdItem && (
                    <div className="flex flex-wrap gap-1">
                      {medUnitPresets().map((preset) => (
                        <button
                          key={preset}
                          type="button"
                          onClick={() => setNewMedUnit(preset)}
                          className={`rounded-full px-2 py-0.5 text-[11px] font-medium transition-colors ${
                            newMedUnit.trim().toLowerCase() === preset
                              ? 'bg-brand text-white'
                              : 'bg-surface text-ink-muted ring-1 ring-line hover:text-ink'
                          }`}
                        >
                          {preset}
                        </button>
                      ))}
                    </div>
                  )}
                </div>
                <TextField
                  id="mv-new-med-form"
                  label={t`Dạng thuốc`}
                  required
                  maxLength={100}
                  disabled={!!createdItem}
                  value={newMedForm}
                  onChange={(e) => setNewMedForm(e.target.value)}
                  placeholder={t`Dung dịch tiêm, bột…`}
                />
                <TextField
                  id="mv-new-med-days"
                  label={t`Phân rã thuốc`}
                  required
                  inputMode="numeric"
                  disabled={!!createdItem}
                  value={newMedDays}
                  onChange={(e) => setNewMedDays(digits(e.target.value))}
                  placeholder="0"
                  trailing={
                    <span className="text-[13px]">
                      <Trans>ngày</Trans>
                    </span>
                  }
                />
                <div className="flex flex-col gap-1.5 sm:col-span-2">
                  <FieldLabel htmlFor="mv-new-med-use" className="text-xs">
                    <Trans>Cách dùng</Trans>
                  </FieldLabel>
                  <Textarea
                    id="mv-new-med-use"
                    rows={2}
                    required
                    maxLength={2000}
                    disabled={!!createdItem}
                    value={newMedUse}
                    onChange={(e) => setNewMedUse(e.target.value)}
                    placeholder={t`Nhập hướng dẫn cách dùng`}
                  />
                </div>
              </>
            )}
          </div>
        )}

        {mode === 'out' && (
          <div className="flex flex-col gap-1.5 sm:col-span-2">
            <FieldLabel as="span" className="text-xs">
              <Trans>Loại</Trans>
            </FieldLabel>
            <Segmented
              name="mv-kind"
              value={kind}
              onChange={setKind}
              options={[
                { key: 'ISSUE', label: t`Xuất dùng` },
                { key: 'LOSS', label: t`Hao hụt` },
              ]}
            />
          </div>
        )}

        <TextField
          id="mv-qty"
          label={t`Số lượng${unitSuffix}`}
          required
          inputMode="decimal"
          value={amount}
          onChange={(e) => setAmount(decimal(e.target.value))}
          placeholder="0"
        />
        {mode === 'in' ? (
          <TextField
            id="mv-price"
            label={t`Đơn giá (đ${priceSuffix})`}
            inputMode="numeric"
            value={price}
            onChange={(e) => {
              setPriceText(digits(e.target.value));
              setConfirmPriceJump(false);
            }}
            placeholder={existingItem ? String(existingItem.referencePrice) : '0'}
          />
        ) : (
          <span className="hidden sm:block" />
        )}

        {feedPerKg != null && (
          <p className="m-0 text-[13px] text-ink-muted tabular-nums sm:col-span-2">
            {t`≈ ${roundedPerKg} đ/kg`}
          </p>
        )}

        {newPrice != null && existingItem && (
          <Checkbox
            className="sm:col-span-2"
            checked={reprice}
            onChange={(e) => {
              setReprice(e.target.checked);
              setConfirmPriceJump(false);
            }}
            label={t`Tính chi phí từ nay theo giá này (đang tính ${existingRefPrice} đ/${existingUnit})`}
          />
        )}
        {isRepriceJump && (
          <div className="rounded-xl border border-warning/40 bg-warning/10 p-3 sm:col-span-2">
            <Checkbox
              checked={confirmPriceJump}
              onChange={(e) => setConfirmPriceJump(e.target.checked)}
              label={t`Giá mới chênh quá 3× so với giá cũ (${existingRefPrice} đ/${existingUnit}). Xác nhận đúng giá này.`}
            />
          </div>
        )}

        <TextField
          id="mv-at"
          label={t`Thời điểm`}
          required
          type="datetime-local"
          max={localNow()}
          value={at}
          onChange={(e) => setAt(e.target.value)}
          className="sm:col-span-2"
        />
        <div className="flex flex-col gap-1.5 sm:col-span-2">
          <FieldLabel htmlFor="mv-note" className="text-xs">
            <Trans>Ghi chú</Trans>
          </FieldLabel>
          <Textarea
            id="mv-note"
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
