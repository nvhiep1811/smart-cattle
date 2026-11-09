import { useLingui, Trans } from '@lingui/react/macro';
import { t as tr } from '@lingui/core/macro';
import React, { useState } from 'react';
import { ApiError } from '@/api/http';
import type { BarnSlots } from '@/api/tenant/barns';
import type { ProductionBatch } from '@/api/tenant/herd';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { FieldLabel } from '@/components/ui/Input';
import { Select } from '@/components/ui/Select';
import { TextField } from '@/components/ui/TextField';
import { useAddCattle } from '@/hooks/queries/tenant/useBarns';
import { Segmented } from './Segmented';

interface AddCattleDialogProps {
  barn: BarnSlots;
  lots: ProductionBatch[];
  onClose: () => void;
}

const pad = (n: number) => String(n).padStart(2, '0');
const today = () => {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
};

// The words the farm already records at intake (seed and field app); healthLabel() is what the person reads.
// eslint-disable-next-line lingui/no-unlocalized-strings -- stored values, not display text
const HEALTH = ['Khỏe mạnh', 'Cần theo dõi', 'Có bệnh'] as const;
const healthLabel = (h: (typeof HEALTH)[number]) =>
  h === 'Khỏe mạnh' ? tr`Khỏe mạnh` : h === 'Cần theo dõi' ? tr`Cần theo dõi` : tr`Có bệnh`;

const errorText = (error: unknown) => {
  if (!(error instanceof ApiError)) return tr`Không thêm được. Kiểm tra kết nối rồi thử lại.`;
  if (error.status === 403) return tr`Chỉ chủ trại được thêm bò.`;
  if (error.status === 409) return tr`Mã bò đã có trong trại, hoặc chuồng vừa đầy.`;
  if (error.status === 400)
    return tr`Kiểm tra lại: ngày nhập không ở tương lai, cân và giá là số hợp lệ.`;
  return tr`Không thêm được. Thử lại sau.`;
};

/**
 * Registers one animal with its intake straight into this barn. One lot, one barn: a barn with a running lot puts
 * the animal in it; otherwise a lot not yet placed in a barn may be picked.
 */
export const AddCattleDialog: React.FC<AddCattleDialogProps> = ({ barn, lots, onClose }) => {
  const { t: tr } = useLingui();
  const add = useAddCattle();
  const [code, setCode] = useState('');
  const [breed, setBreed] = useState('');
  const [sex, setSex] = useState<'MALE' | 'FEMALE'>('MALE');
  const [age, setAge] = useState('');
  const [weight, setWeight] = useState('');
  const [source, setSource] = useState('');
  const [entryDate, setEntryDate] = useState(today);
  const [price, setPrice] = useState('');
  const [health, setHealth] = useState<(typeof HEALTH)[number]>(HEALTH[0]);
  const [lotId, setLotId] = useState('');

  const full = barn.occupancy >= barn.capacity;
  const placed = lots.find((l) => l.status === 'ACTIVE' && l.barnId === barn.id);
  const isolation = barn.layout.purpose === 'ISOLATION';
  const number = (v: string) => Number(v.replace(',', '.'));
  const canSave =
    !full &&
    code.trim() !== '' &&
    breed.trim() !== '' &&
    source.trim() !== '' &&
    entryDate !== '' &&
    age !== '' &&
    number(age) >= 0 &&
    number(weight) > 0 &&
    price !== '' &&
    number(price) >= 0 &&
    !add.isPending;

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canSave) return;
    try {
      await add.mutateAsync({
        code: code.trim(),
        breed: breed.trim(),
        sex,
        estimatedAgeMonths: Math.round(number(age)),
        source: source.trim(),
        entryDate,
        purchasePrice: number(price),
        initialWeightKg: number(weight),
        initialHealthStatus: health,
        barnId: barn.id,
        ...(placed?.id || lotId ? { productionBatchId: placed?.id ?? lotId } : {}),
      });
      onClose();
    } catch {
      // Shown in the footer from add.error.
    }
  };

  return (
    <Dialog
      title={
        <>
          <Trans>Thêm bò vào</Trans> {barn.name}
        </>
      }
      description={
        full
          ? tr`Chuồng đã đầy. Chuyển bớt bò hoặc tăng sức chứa trước.`
          : tr`${barn.occupancy}/${barn.capacity} con · còn ${barn.capacity - barn.occupancy} chỗ`
      }
      onClose={onClose}
      width="640px"
      as="form"
      onSubmit={(e) => void submit(e)}
      footer={
        <div className="flex w-full items-center justify-end gap-2">
          {add.error != null && (
            <p role="alert" className="m-0 mr-auto text-xs font-semibold text-danger">
              {errorText(add.error)}
            </p>
          )}
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="submit" variant="brand" size="compact" disabled={!canSave}>
            {add.isPending ? tr`Đang thêm…` : tr`Thêm bò`}
          </Button>
        </div>
      }
    >
      <div className="grid gap-x-4 gap-y-4 sm:grid-cols-2">
        <TextField
          id="cow-code"
          label={tr`Mã bò`}
          required
          maxLength={80}
          value={code}
          onChange={(e) => setCode(e.target.value)}
          placeholder="SC-27016"
        />
        <TextField
          id="cow-breed"
          label={tr`Giống`}
          required
          maxLength={100}
          value={breed}
          onChange={(e) => setBreed(e.target.value)}
          placeholder="Brahman lai"
        />
        <div className="flex flex-col gap-1.5">
          <FieldLabel as="span" className="text-xs">
            <Trans>Giới tính</Trans>
          </FieldLabel>
          <Segmented
            name="cow-sex"
            value={sex}
            onChange={setSex}
            options={[
              { key: 'MALE', label: tr`Đực` },
              { key: 'FEMALE', label: tr`Cái` },
            ]}
          />
        </div>
        <TextField
          id="cow-age"
          label={tr`Tuổi ước tính (tháng)`}
          required
          inputMode="numeric"
          value={age}
          onChange={(e) => setAge(e.target.value.replace(/[^0-9]/g, ''))}
          placeholder="18"
        />
        <TextField
          id="cow-weight"
          label={tr`Cân khi nhập (kg)`}
          required
          inputMode="decimal"
          value={weight}
          onChange={(e) => setWeight(e.target.value.replace(/[^0-9.,]/g, ''))}
          placeholder="265"
        />
        <TextField
          id="cow-entry"
          label={tr`Ngày nhập`}
          required
          type="date"
          max={today()}
          value={entryDate}
          onChange={(e) => setEntryDate(e.target.value)}
        />
        <TextField
          id="cow-source"
          label={tr`Nguồn nhập`}
          required
          maxLength={200}
          value={source}
          onChange={(e) => setSource(e.target.value)}
          placeholder={tr`Trại giống Minh Phát`}
        />
        <TextField
          id="cow-price"
          label={tr`Giá mua (đ)`}
          required
          inputMode="numeric"
          value={price}
          onChange={(e) => setPrice(e.target.value.replace(/[^0-9]/g, ''))}
          placeholder="18500000"
        />
        <div className="flex flex-col gap-1.5 sm:col-span-2">
          <FieldLabel as="span" className="text-xs">
            <Trans>Tình trạng khi nhập</Trans>
          </FieldLabel>
          <Segmented
            name="cow-health"
            value={health}
            onChange={setHealth}
            options={HEALTH.map((h) => ({ key: h, label: healthLabel(h) }))}
          />
        </div>
        <div className="flex flex-col gap-1.5 sm:col-span-2">
          <FieldLabel htmlFor="cow-lot" className="text-xs">
            <Trans>Lô nuôi</Trans>
          </FieldLabel>
          {placed && !isolation ? (
            <p id="cow-lot" className="m-0 py-2 text-sm font-semibold text-ink">
              {placed.name}
            </p>
          ) : (
            <Select
              id="cow-lot"
              value={lotId}
              onChange={setLotId}
              options={[
                { value: '', label: tr`Chưa vào lô` },
                ...lots
                  .filter((l) => l.id && l.status !== 'COMPLETED' && (isolation || !l.barnId))
                  .map((l) => ({ value: l.id ?? '', label: l.name ?? tr`Lô` })),
              ]}
            />
          )}
        </div>
      </div>
    </Dialog>
  );
};
