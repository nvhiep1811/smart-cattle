import { useLingui } from '@lingui/react/macro';
import React, { useState } from 'react';
import { CreditCard, Fingerprint, KeyRound, LogOut } from 'lucide-react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { saveMyDisplayName } from '@/api/authApi';
import { useAuth } from '@/hooks/useAuth';
import { accountKeys } from '@/hooks/queries/tenant/useAccount';
import type { AccountOverview } from '@/api/tenant/account';
import type { ServicePlan } from '@/api/tenant/subscription';
import { Button } from '@/components/ui/Button';
import { IosRow, IosSection, actionRowClass } from '@/components/ui/IosPanel';
import { brandHeaderClass, panelClass } from '@/components/ui/classes';
import { initialsOf } from '@/modules/tenant/billing/billingModel';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { formatDate, formatNumber, formatVnd } from '@/utils/format';
import { MeterRows } from './MeterRows';
import { RenewButton } from './RenewButton';

function DisplayNameEditor({ name }: { name: string }) {
  const { t } = useLingui();
  const { reloadUser } = useAuth();
  const client = useQueryClient();
  const [draft, setDraft] = useState<string | null>(null);
  const editButton = React.useRef<HTMLButtonElement>(null);
  const finish = () => {
    setDraft(null);
    requestAnimationFrame(() => editButton.current?.focus());
  };
  const save = useMutation({
    mutationFn: saveMyDisplayName,
    retry: false,
    onSuccess: async (user) => {
      // Account data spans farms. Do not leave a stale name behind when switching farms.
      const queryKey = [...accountKeys.all, 'overview'];
      await client.cancelQueries({ queryKey });
      client.setQueriesData<AccountOverview>({ queryKey }, (current) =>
        current && current.profile.email === user.email && user.displayName
          ? { ...current, profile: { ...current.profile, displayName: user.displayName } }
          : current,
      );
      finish();
      await Promise.allSettled([client.invalidateQueries({ queryKey }), reloadUser()]);
    },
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

const HEAD_CHIP =
  'flex h-8 items-center gap-2 rounded-2xl bg-white/18 px-3.5 text-[13px] font-bold text-white';

/** Tổng quan: the plan and what is used (left), who the owner is and how they sign in (right). */
export const OverviewTab: React.FC<{
  farmId: string | null;
  data: AccountOverview;
  /** The public catalog, for the plan version a renewal order must name. */
  plans: ServicePlan[];
  onChange: () => void;
  onSeePlans: () => void;
  onPasskeys: () => void;
  onPassword: () => void;
  onLogout: () => void;
}> = ({ farmId, data, plans, onChange, onSeePlans, onPasskeys, onPassword, onLogout }) => {
  const { t } = useLingui();
  const { plan, profile, isFree } = data;
  const cows = formatNumber(plan.cows);
  const planName = plan.name;
  const title = t`${planName} · ${cows} con`;
  const startedAt = formatDate(plan.startedAt);
  const endsAt = formatDate(plan.endsAt);
  const price = formatVnd(plan.priceVnd);
  const sub = isFree
    ? t`Dùng ngay khi tạo tài khoản, không hết hạn`
    : t`${price} / năm · Kỳ ${startedAt} – ${endsAt}`;
  const days = plan.daysLeft ?? 0;
  // After the grace week an unrenewed account reads as Free; OVER_LIMIT says it still uses more than Free allows.
  const chip =
    plan.state === 'OVER_LIMIT'
      ? t`Vượt hạn mức`
      : plan.state === 'GRACE'
        ? t`Đã quá hạn, đang ân hạn`
        : isFree
          ? t`Không hạn`
          : t`Còn ${days} ngày`;
  const farmCount = data.farms.length;
  const asideSub = t`Chủ trại · ${farmCount} trại`;
  const total = data.farms.reduce(
    (s, f) => ({
      cows: s.cows + f.cows,
      staff: s.staff + f.staff,
      scan: s.scan + f.scan,
      bot: s.bot + f.bot,
    }),
    { cows: 0, staff: 0, scan: 0, bot: 0 },
  );
  const grid =
    'grid grid-cols-[minmax(0,1fr)_90px_110px_110px_110px] items-center gap-4 px-6 max-md:grid-cols-[minmax(0,1fr)_70px_70px]';
  const cell = 'text-right tabular-nums max-md:[&:nth-child(n+4)]:hidden';
  const [note, setNote] = useState<{ text: string; done: boolean }>({ text: '', done: false });
  const nextEnds = formatDate(data.nextTerm?.endsAt);
  const bookedName = data.scheduledChange?.planName ?? '';
  const bookedCows = formatNumber(data.scheduledChange?.cows ?? 0);
  // The footer line: a paid next year first, then a booked downgrade, else the expiry.
  const footLine =
    plan.state === 'OVER_LIMIT'
      ? t`Đang dùng quá gói ${planName}: chưa thêm được bò, nhân viên, trại`
      : plan.state === 'GRACE'
        ? t`Hết hạn ${endsAt} · gia hạn trong 7 ngày để giữ gói`
        : isFree
          ? t`Gói miễn phí không hết hạn`
          : data.nextTerm
            ? t`Đã gia hạn đến ${nextEnds}`
            : data.scheduledChange
              ? t`Hạn ${endsAt} · lần gia hạn tới: ${bookedName} · ${bookedCows} con`
              : t`Hạn ${endsAt}`;

  return (
    <div className="grid min-h-0 flex-1 gap-4 px-4 pb-4 max-lg:auto-rows-max max-lg:overflow-y-auto md:pl-[calc(1rem+var(--platform-pill-inset,0px))] lg:grid-cols-[minmax(0,1fr)_clamp(340px,32vw,420px)]">
      <section
        aria-label={t`Gói đang dùng`}
        className={`${panelClass} flex min-h-0 min-w-0 flex-col bg-surface`}
      >
        <CarePanelHeader
          tile={<CreditCard className="h-[22px] w-[22px]" aria-hidden />}
          title={title}
          sub={sub}
          actions={
            <span className={HEAD_CHIP}>
              <span aria-hidden className="h-2 w-2 rounded bg-white" />
              {chip}
            </span>
          }
        />
        <div className="min-h-0 flex-1 overflow-auto [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
          <h3 className="m-0 px-6 pb-2 pt-5 text-[13px] font-semibold text-ink-muted">
            {t`Hạn mức đang dùng`}
          </h3>
          <MeterRows meters={data.meters} onSeePlans={onSeePlans} />

          <h3 className="m-0 border-t border-line px-6 pb-2 pt-6 text-[13px] font-semibold text-ink-muted">
            {t`Theo trại`}
          </h3>
          <div
            className={`${grid} h-10 border-y border-line bg-surface-sunken text-[11px] font-bold tracking-[.06em] text-ink-muted`}
          >
            <span>{t`TRẠI`}</span>
            <span className={cell}>{t`BÒ`}</span>
            <span className={cell}>{t`NHÂN VIÊN`}</span>
            <span className={cell}>{t`QUÉT DA AI`}</span>
            <span className={cell}>{t`TRỢ LÝ AI`}</span>
          </div>
          {data.farms.map((f) => (
            <div key={f.id} className={`${grid} h-14 border-b border-line text-sm`}>
              <span className="truncate font-semibold text-ink">{f.name}</span>
              <span className={cell}>{formatNumber(f.cows)}</span>
              <span className={cell}>{formatNumber(f.staff)}</span>
              <span className={cell}>{formatNumber(f.scan)}</span>
              <span className={cell}>{formatNumber(f.bot)}</span>
            </div>
          ))}
          <div className={`${grid} h-14 text-sm font-bold`}>
            <span>{t`Cộng`}</span>
            <span className={cell}>{formatNumber(total.cows)}</span>
            <span className={cell}>{formatNumber(total.staff)}</span>
            <span className={cell}>{formatNumber(total.scan)}</span>
            <span className={cell}>{formatNumber(total.bot)}</span>
          </div>
        </div>
        <footer className="flex h-[76px] shrink-0 items-center gap-3 border-t border-line px-5">
          {note.text ? (
            <span
              role={note.done ? 'status' : 'alert'}
              className={`min-w-0 flex-1 truncate text-[13px] font-semibold ${note.done ? 'text-brand' : 'text-danger'}`}
            >
              {note.text}
            </span>
          ) : (
            <span className="min-w-0 flex-1 truncate text-[13px] text-ink-muted">{footLine}</span>
          )}
          {isFree ? (
            <>
              <Button variant="secondary" size="compact" onClick={onSeePlans}>
                {t`Xem các gói`}
              </Button>
              <Button variant="brand" size="compact" onClick={onChange}>{t`Nâng gói`}</Button>
            </>
          ) : (
            <>
              <Button variant="secondary" size="compact" onClick={onChange}>
                {t`Đổi gói`}
              </Button>
              <RenewButton
                farmId={farmId}
                data={data}
                plans={plans}
                onNote={(text, done = false) => setNote({ text, done })}
              />
            </>
          )}
        </footer>
      </section>

      <aside
        aria-label={t`Tài khoản`}
        className={`${panelClass} flex min-h-0 min-w-0 flex-col bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))]`}
      >
        <header
          className={`flex min-h-20 shrink-0 items-center gap-3.5 px-5 py-3 ${brandHeaderClass}`}
        >
          <span
            aria-hidden
            className="flex h-[46px] w-[46px] shrink-0 items-center justify-center rounded-full bg-white/20 text-[15px] font-bold"
          >
            {initialsOf(profile.displayName)}
          </span>
          <span className="flex min-w-0 flex-col gap-0.5">
            <strong className="truncate text-xl font-extrabold leading-6">
              {profile.displayName}
            </strong>
            <span className="truncate text-[13px] text-white/80">{asideSub}</span>
          </span>
        </header>
        <div className="flex min-h-0 flex-1 flex-col gap-3 overflow-auto p-4 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
          <IosSection title={t`Thông tin`}>
            <DisplayNameEditor name={profile.displayName} />
            <IosRow label={t`Email`}>
              <span className="[overflow-wrap:anywhere]">{profile.email}</span>
            </IosRow>
            {profile.phone && <IosRow label={t`Số điện thoại`}>{profile.phone}</IosRow>}
          </IosSection>
          <IosSection title={t`Bảo mật`}>
            <button type="button" onClick={onPasskeys} className={actionRowClass}>
              <span className="flex items-center gap-2.5 text-[14.5px] font-semibold">
                <Fingerprint className="h-[17px] w-[17px]" aria-hidden />
                {t`Passkey`}
              </span>
            </button>
            <button type="button" onClick={onPassword} className={actionRowClass}>
              <span className="flex items-center gap-2.5 text-[14.5px] font-semibold">
                <KeyRound className="h-[17px] w-[17px]" aria-hidden />
                {t`Đổi mật khẩu`}
              </span>
            </button>
          </IosSection>
        </div>
        <footer className="shrink-0 border-t border-line bg-surface p-4">
          <Button
            variant="secondary"
            size="compact"
            block
            onClick={onLogout}
            className="text-danger"
          >
            <LogOut className="h-4 w-4" aria-hidden />
            {t`Đăng xuất`}
          </Button>
        </footer>
      </aside>
    </div>
  );
};
