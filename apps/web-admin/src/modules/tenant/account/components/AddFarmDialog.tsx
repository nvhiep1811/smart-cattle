import { useLingui } from '@lingui/react/macro';
import { useMutation } from '@tanstack/react-query';
import React, { useMemo, useRef, useState } from 'react';
import { CircleCheck, CircleAlert } from 'lucide-react';
import { ApiError, newIdempotencyKey } from '@/api/http';
import type { AccountMeter } from '@/api/tenant/account';
import { createFarm, type NewFarm } from '@/api/tenant/farms';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Select } from '@/components/ui/Select';
import { TextField } from '@/components/ui/TextField';
import { controlClass } from '@/components/ui/classes';
import { useProvinceNames } from '@/hooks/queries/tenant/useMyFarms';
import { useLanguage } from '@/hooks/useLanguage';
import { countries } from '@/modules/auth/geo/countries';
import { useDialogDraft } from '@/hooks/useDialogDraft';

// A new farm for the signed-in owner. The owner's plan covers every farm, so a farm within the plan's farm count works
// at once; a full count sends the owner to the plans instead (the server refuses it too).

const NO_PROVINCE = '';

export const AddFarmDialog: React.FC<{
  /** The owner's farm meter from the account overview; null while it loads. */
  farms: AccountMeter | null;
  planName: string;
  onClose: () => void;
  onCreated: (farm: NewFarm) => void;
  onSeePlans: () => void;
}> = ({ farms, planName, onClose, onCreated, onSeePlans }) => {
  const { t } = useLingui();
  const draft = useDialogDraft('add-farm');
  const { language } = useLanguage();
  const { data: provinces } = useProvinceNames();
  const [name, setName] = draft.useField('name', '');
  const [country, setCountry] = draft.useField('country', 'VN');
  const [province, setProvince] = draft.useField('province', NO_PROVINCE);
  // Outside Vietnam there is no region catalogue: the typed state / province leads the address, as at sign-up.
  const [region, setRegion] = draft.useField('region', '');
  const inVietnam = country === 'VN';
  const [address, setAddress] = draft.useField('address', '');
  const [touched, setTouched] = useState(false);
  // One creation intent per open dialog; a retry reuses it so the farm is never created twice.
  const key = useRef(newIdempotencyKey());

  const create = useMutation({
    mutationFn: () =>
      createFarm(
        {
          name: name.trim(),
          address: inVietnam
            ? address.trim() || null
            : [address.trim(), region.trim()].filter(Boolean).join(', ') || null,
          countryCode: country,
          provinceCode: inVietnam ? province || null : null,
        },
        key.current,
      ),
    onSuccess: (...args: Parameters<typeof onCreated>) => {
      draft.clear();
      onCreated(...args);
    },
  });

  // "Thành phố Hà Nội" reads as "Hà Nội · Thành phố", sorted by name the way people look for it.
  const options = useMemo(
    () =>
      [...(provinces ?? new Map<string, string>())]
        .map(([value, full]) => {
          const prefix = /^(Thành phố|Tỉnh) /.exec(full);
          return {
            value,
            label: prefix ? full.slice(prefix[0].length) : full,
            description: prefix ? (prefix[1] === 'Tỉnh' ? t`Tỉnh` : t`Thành phố`) : undefined,
          };
        })
        .sort((a, z) => a.label.localeCompare(z.label, 'vi')),
    [provinces, t],
  );
  const countryOptions = useMemo(() => {
    const { suggested, all } = countries(language);
    const top = new Set(suggested.map((c) => c.code));
    return [...suggested, ...all.filter((c) => !top.has(c.code))].map((c) => ({
      value: c.code,
      label: c.name,
    }));
  }, [language]);
  const nameError = touched && !name.trim() ? t`Nhập tên trại` : undefined;
  const placeError =
    touched && (inVietnam ? !province : !region.trim())
      ? inVietnam
        ? t`Chọn tỉnh / thành phố`
        : t`Nhập bang / tỉnh, thành phố`
      : undefined;
  const placeOk = inVietnam ? !!province : !!region.trim();
  // The server has the last word: a 409 FARM_LIMIT_REACHED names the limit and plan even when the meter was stale.
  const refused =
    create.error instanceof ApiError && create.error.code === 'FARM_LIMIT_REACHED'
      ? (create.error.data as { limit?: number; planName?: string } | null)
      : null;
  const cap = refused?.limit ?? farms?.limit ?? null;
  const owned = refused ? (refused.limit ?? 0) : (farms?.used ?? 0);
  const full = !!refused || (cap != null && owned >= cap);
  const plan = refused?.planName ?? planName;
  const left = cap == null ? 0 : cap - owned;
  const next = owned + 1;

  return (
    <Dialog
      title={t`Thêm trang trại`}
      onClose={onClose}
      size="md"
      as="form"
      onSubmit={(e) => {
        e.preventDefault();
        setTouched(true);
        if (name.trim() && placeOk && !full) create.mutate();
      }}
      header={
        cap != null &&
        !full && (
          <span className="rounded-full bg-white/18 px-2.5 py-1 text-xs font-bold text-white ring-1 ring-inset ring-white/22">
            {next}/{cap}
          </span>
        )
      }
      footer={
        <Button type="submit" variant="brand" size="compact" disabled={create.isPending || full}>
          {create.isPending ? t`Đang tạo…` : t`Tạo trại`}
        </Button>
      }
    >
      <div className="flex flex-col gap-4 py-1">
        <TextField
          id="farm-name"
          label={t`Tên trại`}
          placeholder={t`Nhập tên trại`}
          value={name}
          maxLength={120}
          onChange={(e) => setName(e.target.value)}
          onBlur={() => setTouched(true)}
          error={nameError}
        />
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div className="flex min-w-0 flex-col gap-1.5">
            <label htmlFor="farm-country" className="text-xs font-bold leading-4">
              {t`Quốc gia / khu vực`}
            </label>
            <Select
              id="farm-country"
              value={country}
              onChange={(code) => {
                setCountry(code);
                setProvince(NO_PROVINCE);
              }}
              options={countryOptions}
            />
          </div>
          <div className="flex min-w-0 flex-col gap-1.5">
            <label htmlFor="farm-province" className="text-xs font-bold leading-4">
              {inVietnam ? t`Tỉnh / thành phố` : t`Bang / tỉnh, thành phố`}
            </label>
            {inVietnam ? (
              <Select
                id="farm-province"
                value={province}
                onChange={setProvince}
                options={options}
                placeholder={t`Chọn tỉnh / thành phố`}
              />
            ) : (
              <input
                id="farm-province"
                value={region}
                maxLength={200}
                autoComplete="address-level1"
                placeholder={t`Nhập tỉnh / thành phố`}
                onChange={(e) => setRegion(e.target.value)}
                className={`${controlClass} h-10 px-3.5 text-sm`}
              />
            )}
            {placeError && (
              <span role="alert" className="text-[12.5px] font-semibold">
                {placeError}
              </span>
            )}
          </div>
        </div>
        <TextField
          id="farm-address"
          label={t`Địa chỉ chi tiết`}
          placeholder={t`Nhập địa chỉ`}
          value={address}
          maxLength={255}
          onChange={(e) => setAddress(e.target.value)}
        />

        {cap != null && (
          <div className="flex items-center gap-3 rounded-xl bg-surface px-3.5 py-3 ring-1 ring-line">
            <span
              className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px] ${
                full
                  ? 'bg-[#b45309]/12 text-[#b45309] dark:text-[#fbbf24]'
                  : 'bg-brand-soft text-brand'
              }`}
            >
              {full ? (
                <CircleAlert className="h-[18px] w-[18px]" aria-hidden />
              ) : (
                <CircleCheck className="h-[18px] w-[18px]" aria-hidden />
              )}
            </span>
            <b className="min-w-0 flex-1 text-[14px] font-bold text-ink">
              {full ? t`Đã đủ ${cap} trại của gói ${plan}` : t`Còn ${left} trại trong gói ${plan}`}
            </b>
            {full && (
              <Button type="button" variant="secondary" size="compact" onClick={onSeePlans}>
                {t`Xem các gói`}
              </Button>
            )}
          </div>
        )}
        {create.error && !refused && (
          <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
            {create.error.message}
          </p>
        )}
      </div>
    </Dialog>
  );
};
