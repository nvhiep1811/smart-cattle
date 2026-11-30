import { useLingui } from '@lingui/react/macro';
import { useMutation } from '@tanstack/react-query';
import React, { useMemo, useRef, useState } from 'react';
import { CircleCheck, Clock } from 'lucide-react';
import { newIdempotencyKey } from '@/api/http';
import { createFarm, type AccountOnboarding, type NewFarm } from '@/api/tenant/farms';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Select } from '@/components/ui/Select';
import { TextField } from '@/components/ui/TextField';
import { controlClass } from '@/components/ui/classes';
import { useProvinceNames } from '@/hooks/queries/tenant/useMyFarms';
import { useLanguage } from '@/hooks/useLanguage';
import { countries } from '@/modules/auth/geo/countries';

// Design: "SmartCattle Gói theo trại" · A4 — a new farm for the signed-in account. The account has one Free
// allocation: the first farm uses it, a later one waits for its first payment before anyone can work in it.

const NO_PROVINCE = '';

export const AddFarmDialog: React.FC<{
  account: AccountOnboarding | null;
  onClose: () => void;
  onCreated: (farm: NewFarm) => void;
}> = ({ account, onClose, onCreated }) => {
  const { t } = useLingui();
  const { language } = useLanguage();
  const { data: provinces } = useProvinceNames();
  const [name, setName] = useState('');
  const [country, setCountry] = useState('VN');
  const [province, setProvince] = useState(NO_PROVINCE);
  // Outside Vietnam there is no region catalogue: the typed state / province leads the address, as at sign-up.
  const [region, setRegion] = useState('');
  const inVietnam = country === 'VN';
  const [address, setAddress] = useState('');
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
    onSuccess: onCreated,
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
  // The server says whether this account may add a farm; only a full count means "đã đủ". Any other refusal
  // (farm creation switched off, the Free policy not active, an account not yet allowed to own farms) is told as such.
  const blocked = account ? !account.canCreateFarm : false;
  const cap = account?.maxOwnedFarms ?? 0;
  const owned = account?.ownedFarmCount ?? 0;
  const atCap = !!account && owned >= cap;
  const full = blocked;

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
        account && (
          <span className="rounded-full bg-white/18 px-2.5 py-1 text-xs font-bold text-white ring-1 ring-inset ring-white/22">
            {account.ownedFarmCount + 1}/{account.maxOwnedFarms}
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

        {account && (
          <div className="flex items-center gap-3 rounded-xl bg-surface px-3.5 py-3 ring-1 ring-line">
            <span
              className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px] ${
                account.freeAvailable
                  ? 'bg-brand-soft text-brand'
                  : 'bg-[#b45309]/12 text-[#b45309] dark:text-[#fbbf24]'
              }`}
            >
              {account.freeAvailable ? (
                <CircleCheck className="h-[18px] w-[18px]" aria-hidden />
              ) : (
                <Clock className="h-[18px] w-[18px]" aria-hidden />
              )}
            </span>
            <span className="flex min-w-0 flex-col gap-0.5">
              <b className="text-[14px] font-bold text-ink">
                {full
                  ? atCap
                    ? t`Đã đủ ${cap} trại`
                    : t`Chưa mở tạo thêm trại`
                  : account.freeAvailable
                    ? t`Dùng suất Miễn phí của tài khoản`
                    : t`Chờ kích hoạt sau khi tạo`}
              </b>
              <span className="text-[12.5px] text-ink-muted">
                {full
                  ? atCap
                    ? t`Mỗi tài khoản sở hữu tối đa ${cap} trại.`
                    : t`Tài khoản này đang dùng ${owned}/${cap} trại nhưng hệ thống chưa cho tạo thêm. Gửi yêu cầu ở mục Hỗ trợ để được mở.`
                  : account.freeAvailable
                    ? t`Mỗi tài khoản có một trại miễn phí.`
                    : t`Chọn gói và thanh toán để bắt đầu dùng trại này.`}
              </span>
            </span>
          </div>
        )}
        {create.error && (
          <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
            {create.error.message}
          </p>
        )}
      </div>
    </Dialog>
  );
};
