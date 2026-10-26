import React, { useMemo, useRef, useState } from 'react';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { Button } from '@/components/ui/Button';
import { FieldLabel, Input } from '@/components/ui/Input';
import {
  ArrowRight,
  Cake,
  Calendar,
  Check,
  HeartHandshake,
  KeyRound,
  Mail,
  MailCheck,
  Phone,
  Printer,
  QrCode,
  RotateCw,
  User,
} from 'lucide-react';
import { ApiError } from '@/api/http';
import type {
  ActivationCode,
  EmploymentType,
  Gender,
  Worker,
  WorkerProfileInput,
} from '@/api/tenant/workers';
import { useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import {
  useCreateWorker,
  useIssueActivationCode,
  useResendInvitation,
  useUpdateWorkerProfile,
} from '@/hooks/queries/tenant/useWorkers';
import { purposeLabel } from '../../barns/barnLabels';
import { EMPLOYMENT_META, EMPLOYMENT_ORDER, barnMark, barnTitle, todayIso } from '../staffLabels';
import { ActivationPanel, type ActivationPanelHandle } from './ActivationPanel';

type Form = {
  name: string;
  phone: string;
  email: string;
  gender: Gender | null;
  birthDate: string;
  employmentType: EmploymentType;
  startDate: string;
  endDate: string;
  barnIds: string[];
  emergencyName: string;
  emergencyRelation: string;
  emergencyPhone: string;
};

type Errors = Partial<Record<keyof Form | 'form', string>>;

const PHONE = /^\+?\d{9,15}$/;
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const digits = (phone: string) => phone.replace(/[\s.()-]/g, '');

const formOf = (w: Worker | null): Form => ({
  name: w ? (w.displayName ?? '') : '',
  phone: w?.phone ?? '',
  email: w?.email ?? '',
  gender: w?.gender ?? null,
  birthDate: w?.birthDate ?? '',
  employmentType: w?.employmentType ?? 'PERMANENT',
  startDate: w?.startDate ?? todayIso(),
  endDate: w?.endDate ?? '',
  barnIds: w?.barns.map((b) => b.id) ?? [],
  emergencyName: w?.emergency?.name ?? '',
  emergencyRelation: w?.emergency?.relation ?? '',
  emergencyPhone: w?.emergency?.phone ?? '',
});

const validate = (f: Form, creating: boolean): Errors => {
  const e: Errors = {};
  if (!f.name.trim()) e.name = 'Nhập họ và tên';
  if (!PHONE.test(digits(f.phone))) e.phone = 'Số điện thoại 9–15 chữ số';
  if (creating && f.email.trim() && !EMAIL.test(f.email.trim())) e.email = 'Email chưa đúng';
  if (f.birthDate && f.birthDate >= todayIso()) e.birthDate = 'Ngày sinh phải trước hôm nay';
  if (!f.startDate) e.startDate = 'Chọn ngày vào làm';
  if (f.employmentType !== 'PERMANENT' && !f.endDate) e.endDate = 'Chọn ngày kết thúc';
  if (f.endDate && f.startDate && f.endDate < f.startDate) e.endDate = 'Sau ngày vào làm';
  if (f.emergencyPhone.trim() && !PHONE.test(digits(f.emergencyPhone)))
    e.emergencyPhone = 'Số điện thoại 9–15 chữ số';
  return e;
};

const profileOf = (f: Form): WorkerProfileInput => ({
  displayName: f.name.trim(),
  phone: digits(f.phone),
  gender: f.gender ?? undefined,
  birthDate: f.birthDate || undefined,
  employmentType: f.employmentType,
  startDate: f.startDate || undefined,
  endDate: f.employmentType === 'PERMANENT' ? null : f.endDate || null,
  barnIds: f.barnIds,
  emergencyName: f.emergencyName.trim() || undefined,
  emergencyRelation: f.emergencyRelation.trim() || undefined,
  emergencyPhone: f.emergencyPhone.trim() ? digits(f.emergencyPhone) : undefined,
});

const serverErrors = (error: unknown): Errors => {
  if (!(error instanceof ApiError)) return { form: 'Không kết nối được máy chủ. Thử lại sau.' };
  if (error.code === 'USERNAME_ALREADY_EXISTS')
    return { phone: 'Số này đã có tài khoản SmartCattle' };
  if (error.code === 'EMAIL_ALREADY_EXISTS') return { email: 'Email này đã có tài khoản' };
  if (error.code === 'SUBSCRIPTION_LIMIT_EXCEEDED')
    return { form: 'Gói hiện tại đã dùng hết chỗ nhân viên.' };
  if (error.status === 409) return { phone: 'Số này đã dùng cho nhân viên khác' };
  if (error.status === 429) return { form: 'Thao tác quá nhanh. Đợi một phút rồi thử lại.' };
  if (error.status === 400) return { form: 'Thông tin chưa hợp lệ. Kiểm tra lại các ô.' };
  return { form: 'Không lưu được. Thử lại sau.' };
};

const Field: React.FC<{
  label: string;
  required?: boolean;
  hint?: string;
  error?: string;
  htmlFor?: string;
  children: React.ReactNode;
}> = ({ label, required, hint, error, htmlFor, children }) => (
  <div className="flex min-w-0 flex-col gap-2">
    <FieldLabel htmlFor={htmlFor}>
      {label}
      {required && <span className="text-danger"> *</span>}
      {hint && <span className="font-medium text-ink-muted"> · {hint}</span>}
    </FieldLabel>
    {children}
    {error && (
      <span role="alert" className="text-xs font-semibold text-danger">
        {error}
      </span>
    )}
  </div>
);

/** Input with a leading icon, like every field on the board. */
const IconInput: React.FC<
  React.InputHTMLAttributes<HTMLInputElement> & { icon: React.ElementType; invalid?: boolean }
> = ({ icon: Icon, invalid, className, ...props }) => (
  <span className="relative block">
    <Icon
      className="pointer-events-none absolute left-3.5 top-1/2 h-[18px] w-[18px] -translate-y-1/2 text-ink-muted"
      aria-hidden
    />
    <Input {...props} aria-invalid={invalid || undefined} className={`pl-11 ${className ?? ''}`} />
  </span>
);

const Segmented = <T extends string>({
  value,
  options,
  onChange,
  label,
}: {
  value: T | null;
  options: { key: T; label: string; icon?: React.ElementType }[];
  onChange: (key: T) => void;
  label: string;
}) => (
  <div
    role="radiogroup"
    aria-label={label}
    className="flex h-12 gap-1 rounded-xl bg-surface-sunken p-1"
  >
    {options.map((o) => {
      const on = o.key === value;
      const Icon = o.icon;
      return (
        <button
          key={o.key}
          type="button"
          role="radio"
          aria-checked={on}
          onClick={() => onChange(o.key)}
          className={`flex flex-1 cursor-pointer items-center justify-center gap-2 rounded-[10px] text-sm font-bold transition-colors focus-visible:outline-2 focus-visible:outline-focus ${
            on
              ? 'bg-surface text-ink shadow-[0_1px_3px_rgba(16,24,40,0.12)]'
              : 'text-ink-muted hover:text-ink'
          }`}
        >
          {Icon && <Icon className="h-4 w-4" aria-hidden />}
          {o.label}
        </button>
      );
    })}
  </div>
);

const Steps: React.FC<{ step: 1 | 2 }> = ({ step }) => (
  <ol className="m-0 flex list-none items-center gap-3 p-0" aria-label="Các bước">
    {[
      { n: 1, label: 'Thông tin', icon: User },
      { n: 2, label: 'Kích hoạt', icon: KeyRound },
    ].map((s, i) => {
      const done = s.n < step;
      const current = s.n === step;
      const Icon = done ? Check : s.icon;
      return (
        <React.Fragment key={s.n}>
          {i > 0 && (
            <li
              aria-hidden
              className={`h-0.5 w-12 rounded ${step > 1 ? 'bg-brand' : 'bg-line-strong'}`}
            />
          )}
          <li
            aria-current={current ? 'step' : undefined}
            className={`flex items-center gap-2.5 text-sm font-bold ${current || done ? 'text-ink' : 'text-ink-muted'}`}
          >
            <span
              className={`flex h-8 w-8 items-center justify-center rounded-full ${
                current || done
                  ? 'bg-brand text-on-brand shadow-[0_0_0_4px_color-mix(in_srgb,var(--color-brand)_18%,transparent)]'
                  : 'border border-line-strong text-ink-muted'
              }`}
            >
              <Icon className="h-4 w-4" aria-hidden />
            </span>
            {s.label}
          </li>
        </React.Fragment>
      );
    })}
  </ol>
);

/** Step 2: the worker activates with a code / QR handed over now, or with an emailed link. */
const ActivationStep: React.FC<{
  worker: Worker;
  code: ActivationCode | null;
  channel: 'CODE' | 'EMAIL';
  panel: React.Ref<ActivationPanelHandle>;
  onChoose: (channel: 'CODE' | 'EMAIL') => void;
  busy: boolean;
  error: string | null;
}> = ({ worker, code, channel, panel, onChoose, busy, error }) => {
  const options = [
    { key: 'CODE' as const, icon: QrCode, title: 'Mã QR trên app', sub: null, disabled: false },
    {
      key: 'EMAIL' as const,
      icon: Mail,
      title: 'Gửi email',
      sub: worker.email ?? 'Chưa có email',
      disabled: !worker.email,
    },
  ];
  return (
    <div className="flex flex-col gap-5">
      <div role="radiogroup" aria-label="Cách kích hoạt" className="grid gap-3 sm:grid-cols-2">
        {options.map((o) => {
          const on = channel === o.key;
          const Icon = o.icon;
          return (
            <button
              key={o.key}
              type="button"
              role="radio"
              aria-checked={on}
              disabled={o.disabled || busy}
              onClick={() => !on && onChoose(o.key)}
              className={`flex h-[72px] cursor-pointer items-center gap-3.5 rounded-2xl border px-4 text-left transition-colors focus-visible:outline-2 focus-visible:outline-focus disabled:cursor-not-allowed ${
                on
                  ? 'border-2 border-brand bg-[color-mix(in_srgb,var(--color-brand)_6%,var(--color-surface))]'
                  : 'border-line bg-surface hover:bg-surface-sunken disabled:opacity-60 disabled:hover:bg-surface'
              }`}
            >
              <span
                className={`flex h-[42px] w-[42px] shrink-0 items-center justify-center rounded-xl ${on ? 'bg-brand text-on-brand' : 'bg-surface-sunken text-ink-muted'}`}
              >
                <Icon className="h-5 w-5" aria-hidden />
              </span>
              <span className="flex min-w-0 flex-1 flex-col">
                <span className="text-base font-bold text-ink">{o.title}</span>
                {o.sub && <span className="truncate text-[13px] text-ink-muted">{o.sub}</span>}
              </span>
              {on && (
                <span className="flex h-6 w-6 items-center justify-center rounded-full bg-brand text-on-brand">
                  <Check className="h-4 w-4" aria-hidden />
                </span>
              )}
            </button>
          );
        })}
      </div>
      {channel === 'CODE' && code ? (
        <ActivationPanel ref={panel} worker={worker} code={code} />
      ) : channel === 'EMAIL' ? (
        <div className="flex items-center gap-4 rounded-[20px] bg-surface-sunken p-6">
          <span className="flex h-14 w-14 shrink-0 items-center justify-center rounded-2xl bg-[color-mix(in_srgb,var(--color-brand)_12%,var(--color-surface))] text-brand-ink">
            <MailCheck className="h-7 w-7" aria-hidden />
          </span>
          <span className="flex min-w-0 flex-col gap-1">
            <span className="text-lg font-bold text-ink">Đã gửi email</span>
            <span className="truncate text-sm text-ink-muted">
              {worker.email} · dùng được trong 24 giờ
            </span>
          </span>
        </div>
      ) : null}
      {error && (
        <p role="alert" className="m-0 text-sm font-semibold text-danger">
          {error}
        </p>
      )}
    </div>
  );
};

/**
 * Add (two steps: Thông tin → Kích hoạt) or edit a field worker. Adding creates the account with a code /
 * QR, which the owner can swap for an emailed link when the worker has an email.
 */
export const WorkerFormDialog: React.FC<{ worker?: Worker; onClose: () => void }> = ({
  worker,
  onClose,
}) => {
  const editing = !!worker;
  const create = useCreateWorker();
  const update = useUpdateWorkerProfile();
  const issue = useIssueActivationCode();
  const resend = useResendInvitation();
  const barns = useBarnOverview();
  const panel = useRef<ActivationPanelHandle>(null);
  const [form, setForm] = useState<Form>(() => formOf(worker ?? null));
  const [errors, setErrors] = useState<Errors>({});
  const [created, setCreated] = useState<Worker | null>(null);
  const [code, setCode] = useState<ActivationCode | null>(null);
  const [channel, setChannel] = useState<'CODE' | 'EMAIL'>('CODE');
  const [activationError, setActivationError] = useState<string | null>(null);

  const set = <K extends keyof Form>(key: K, value: Form[K]) => {
    setForm((f) => ({ ...f, [key]: value }));
    setErrors((e) => ({ ...e, [key]: undefined, form: undefined }));
  };

  const barnList = useMemo(
    () =>
      (barns.data?.barns ?? []).filter((b) => b.status === 'ACTIVE' || form.barnIds.includes(b.id)),
    [barns.data, form.barnIds],
  );

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    const found = validate(form, !editing);
    if (Object.keys(found).length > 0) {
      setErrors(found);
      return;
    }
    try {
      if (editing) {
        await update.mutateAsync({ id: worker.id, body: profileOf(form) });
        (e.target as HTMLElement).closest('dialog')?.close();
      } else {
        const made = await create.mutateAsync({
          ...profileOf(form),
          email: form.email.trim() || undefined,
          activation: 'CODE',
        });
        setCreated(made);
        setCode(made.activationCode ?? null);
      }
    } catch (err) {
      setErrors(serverErrors(err));
    }
  };

  const choose = async (next: 'CODE' | 'EMAIL') => {
    if (!created) return;
    setActivationError(null);
    try {
      if (next === 'EMAIL') {
        await resend.mutateAsync(created.id);
        setCode(null);
      } else {
        setCode(await issue.mutateAsync(created.id));
      }
      setChannel(next);
    } catch (err) {
      setActivationError(
        err instanceof ApiError && err.status === 429
          ? 'Đã đổi nhiều lần, thử lại sau 15 phút.'
          : err instanceof ApiError && err.status === 503
            ? 'Máy chủ chưa cấu hình gửi email.'
            : 'Không đổi được cách kích hoạt.',
      );
    }
  };

  const newCode = async () => {
    if (!created) return;
    setActivationError(null);
    try {
      setCode(await issue.mutateAsync(created.id));
    } catch {
      setActivationError('Không tạo được mã mới. Thử lại sau.');
    }
  };

  const saving = create.isPending || update.isPending;
  const busy = issue.isPending || resend.isPending;

  if (created) {
    return (
      <Dialog
        title="Thêm nhân viên"
        onClose={onClose}
        width="900px"
        header={<Steps step={2} />}
        footer={
          <>
            {channel === 'CODE' && code && (
              <Button
                type="button"
                onClick={() => panel.current?.print()}
                variant="secondary"
                size="compact"
              >
                <Printer className="h-[18px] w-[18px]" aria-hidden />
                In phiếu
              </Button>
            )}
            <span className="flex-1" />
            {channel === 'CODE' && (
              <Button
                type="button"
                onClick={() => void newCode()}
                disabled={busy}
                variant="secondary"
                size="compact"
              >
                <RotateCw
                  className={`h-[18px] w-[18px] ${busy ? 'animate-spin' : ''}`}
                  aria-hidden
                />
                Mã mới
              </Button>
            )}
            <Button type="button" onClick={closeDialog} variant="brand" size="compact">
              <Check className="h-[18px] w-[18px]" aria-hidden />
              Xong
            </Button>
          </>
        }
      >
        <ActivationStep
          worker={created}
          code={code}
          channel={channel}
          panel={panel}
          onChoose={(c) => void choose(c)}
          busy={busy}
          error={activationError}
        />
      </Dialog>
    );
  }

  const nonPermanent = form.employmentType !== 'PERMANENT';

  return (
    <Dialog
      title={editing ? 'Sửa thông tin' : 'Thêm nhân viên'}
      onClose={onClose}
      width="1120px"
      header={editing ? null : <Steps step={1} />}
      as="form"
      onSubmit={(e) => void submit(e)}
      footer={
        <>
          {errors.form && (
            <p role="alert" className="m-0 text-sm font-semibold text-danger">
              {errors.form}
            </p>
          )}
          <span className="flex-1" />
          <Button type="button" onClick={closeDialog} variant="secondary" size="compact">
            Huỷ
          </Button>
          <Button type="submit" disabled={saving} variant="brand" size="compact">
            {editing ? 'Lưu' : 'Tiếp tục'}
            {!editing && <ArrowRight className="h-[18px] w-[18px]" aria-hidden />}
          </Button>
        </>
      }
    >
      <div className="grid gap-x-9 gap-y-6 lg:grid-cols-[minmax(0,380px)_minmax(0,1fr)]">
        <fieldset className="m-0 flex min-w-0 flex-col gap-4 border-0 p-0">
          <legend className="mb-1 p-0 text-xs font-bold uppercase tracking-[0.1em] text-ink-muted">
            Cá nhân
          </legend>
          <Field label="Họ và tên" required error={errors.name} htmlFor="wf-name">
            <IconInput
              id="wf-name"
              icon={User}
              value={form.name}
              maxLength={150}
              autoComplete="off"
              invalid={!!errors.name}
              onChange={(e) => set('name', e.target.value)}
              placeholder="Nhập họ và tên"
            />
          </Field>
          <Field label="Số điện thoại" required error={errors.phone} htmlFor="wf-phone">
            <IconInput
              id="wf-phone"
              icon={Phone}
              inputMode="tel"
              value={form.phone}
              maxLength={20}
              invalid={!!errors.phone}
              onChange={(e) => set('phone', e.target.value)}
              placeholder="0912 345 678"
            />
          </Field>
          {!editing && (
            <Field label="Email" hint="không bắt buộc" error={errors.email} htmlFor="wf-email">
              <IconInput
                id="wf-email"
                icon={Mail}
                type="email"
                value={form.email}
                maxLength={150}
                invalid={!!errors.email}
                onChange={(e) => set('email', e.target.value)}
                placeholder="Nhập email"
              />
            </Field>
          )}
          <div className="grid grid-cols-2 gap-3">
            <Field label="Giới tính">
              <Segmented<Gender>
                label="Giới tính"
                value={form.gender}
                onChange={(g) => set('gender', g)}
                options={[
                  { key: 'MALE', label: 'Nam' },
                  { key: 'FEMALE', label: 'Nữ' },
                ]}
              />
            </Field>
            <Field label="Ngày sinh" error={errors.birthDate} htmlFor="wf-birth">
              <IconInput
                id="wf-birth"
                icon={Cake}
                type="date"
                value={form.birthDate}
                max={todayIso()}
                invalid={!!errors.birthDate}
                onChange={(e) => set('birthDate', e.target.value)}
              />
            </Field>
          </div>
        </fieldset>

        <fieldset className="m-0 flex min-w-0 flex-col gap-4 border-0 p-0">
          <legend className="mb-1 p-0 text-xs font-bold uppercase tracking-[0.1em] text-ink-muted">
            Công việc
          </legend>
          <Field label="Hình thức" required>
            <Segmented<EmploymentType>
              label="Hình thức"
              value={form.employmentType}
              onChange={(t) => set('employmentType', t)}
              options={EMPLOYMENT_ORDER.map((key) => ({
                key,
                label: EMPLOYMENT_META[key].label,
                icon: EMPLOYMENT_META[key].icon,
              }))}
            />
          </Field>
          <div className="grid grid-cols-2 gap-3">
            <Field label="Ngày vào làm" required error={errors.startDate} htmlFor="wf-start">
              <IconInput
                id="wf-start"
                icon={Calendar}
                type="date"
                value={form.startDate}
                invalid={!!errors.startDate}
                onChange={(e) => set('startDate', e.target.value)}
              />
            </Field>
            {nonPermanent && (
              <Field
                label={form.employmentType === 'SEASONAL' ? 'Thời vụ đến' : 'Thử việc đến'}
                required
                error={errors.endDate}
                htmlFor="wf-end"
              >
                <IconInput
                  id="wf-end"
                  icon={Calendar}
                  type="date"
                  value={form.endDate}
                  min={form.startDate || undefined}
                  invalid={!!errors.endDate}
                  onChange={(e) => set('endDate', e.target.value)}
                />
              </Field>
            )}
          </div>
          <Field label="Chuồng phụ trách">
            {barnList.length === 0 ? (
              <span className="text-sm text-ink-muted">
                {barns.isLoading ? 'Đang tải chuồng…' : 'Trang trại chưa có chuồng.'}
              </span>
            ) : (
              <div
                className="grid grid-cols-2 gap-2 sm:grid-cols-3 xl:grid-cols-4"
                role="group"
                aria-label="Chuồng phụ trách"
              >
                {barnList.map((b) => {
                  const on = form.barnIds.includes(b.id);
                  return (
                    <button
                      key={b.id}
                      type="button"
                      aria-pressed={on}
                      onClick={() =>
                        set(
                          'barnIds',
                          on ? form.barnIds.filter((id) => id !== b.id) : [...form.barnIds, b.id],
                        )
                      }
                      className={`flex h-[52px] min-w-0 cursor-pointer items-center gap-2.5 rounded-xl border px-2.5 text-left transition-colors focus-visible:outline-2 focus-visible:outline-focus ${
                        on
                          ? 'border-2 border-brand bg-[color-mix(in_srgb,var(--color-brand)_6%,var(--color-surface))]'
                          : 'border-line-strong bg-surface hover:bg-surface-sunken'
                      }`}
                    >
                      <span
                        className={`flex h-[30px] min-w-[30px] items-center justify-center rounded-lg px-1 text-[13px] font-extrabold ${on ? 'bg-brand text-on-brand' : 'bg-surface-sunken text-ink'}`}
                      >
                        {barnMark(b.name)}
                      </span>
                      <span className="flex min-w-0 flex-col">
                        <span className="truncate text-[13px] font-bold text-ink">
                          {purposeLabel(b.layout.purpose) ?? barnTitle(b.name)}
                        </span>
                        <span className="truncate text-[11px] text-ink-muted tabular-nums">
                          {b.occupancy} con
                        </span>
                      </span>
                    </button>
                  );
                })}
              </div>
            )}
          </Field>
          <Field label="Người thân" error={errors.emergencyPhone}>
            <div className="grid gap-2 sm:grid-cols-[minmax(0,1fr)_120px_minmax(0,1fr)]">
              <IconInput
                icon={HeartHandshake}
                aria-label="Tên người thân"
                value={form.emergencyName}
                maxLength={150}
                onChange={(e) => set('emergencyName', e.target.value)}
                placeholder="Họ tên"
              />
              <Input
                aria-label="Quan hệ"
                value={form.emergencyRelation}
                maxLength={50}
                onChange={(e) => set('emergencyRelation', e.target.value)}
                placeholder="Vợ, con…"
              />
              <IconInput
                icon={Phone}
                aria-label="Số điện thoại người thân"
                inputMode="tel"
                value={form.emergencyPhone}
                maxLength={20}
                invalid={!!errors.emergencyPhone}
                onChange={(e) => set('emergencyPhone', e.target.value)}
                placeholder="Số điện thoại"
              />
            </div>
          </Field>
        </fieldset>
      </div>
    </Dialog>
  );
};
