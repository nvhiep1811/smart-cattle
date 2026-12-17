import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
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
  Users,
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
import { vnMobile, vnPhone } from '@/utils/phone';
import {
  useCreateWorker,
  useIssueActivationCode,
  useResendInvitation,
  useUpdateWorkerProfile,
  useWorkers,
} from '@/hooks/queries/tenant/useWorkers';
import { purposeLabel } from '../../barns/barnLabels';
import { EMPLOYMENT_META, EMPLOYMENT_ORDER, barnMark, barnTitle, todayIso } from '../staffLabels';
import { ActivationPanel, type ActivationPanelHandle } from './ActivationPanel';
import { useDialogDraft } from '@/hooks/useDialogDraft';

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

const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
/** Youngest a field worker may be on their first day (Bộ luật Lao động 2019), as the server checks. */
const MIN_WORKING_AGE = 15;

/** The date `years` before an ISO date (yyyy-mm-dd), for the working-age check. */
const yearsBefore = (iso: string, years: number) =>
  `${String(Number(iso.slice(0, 4)) - years).padStart(4, '0')}${iso.slice(4)}`;

const formOf = (w: Worker | null): Form => ({
  // Editing: the farm's own name for the worker (the account's name is the worker's to change).
  name: w ? w.farmDisplayName || w.displayName || '' : '',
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
  if (!f.name.trim()) e.name = t`Nhập họ và tên`;
  if (!vnMobile(f.phone)) e.phone = t`Số di động 10 số, đầu 03, 05, 07, 08 hoặc 09`;
  if (creating && f.email.trim() && !EMAIL.test(f.email.trim())) e.email = t`Email chưa đúng`;
  if (f.birthDate) {
    // At least 15 on the first day of work (else today), born after 1900 — as the server checks.
    const on = f.startDate || todayIso();
    if (f.birthDate < '1900-01-01') e.birthDate = t`Ngày sinh chưa đúng`;
    else if (f.birthDate > yearsBefore(on, MIN_WORKING_AGE))
      e.birthDate = t`Phải đủ 15 tuổi khi vào làm`;
  }
  if (!f.startDate) e.startDate = t`Chọn ngày vào làm`;
  if (f.employmentType !== 'PERMANENT' && !f.endDate) e.endDate = t`Chọn ngày kết thúc`;
  if (f.endDate && f.startDate && f.endDate < f.startDate) e.endDate = t`Sau ngày vào làm`;
  if (f.emergencyPhone.trim() && !vnPhone(f.emergencyPhone))
    e.emergencyPhone = t`Số di động 10 số hoặc máy bàn 11 số`;
  // A relative is someone to call: a phone without a name, or a name without a phone, is half a contact.
  if (f.emergencyPhone.trim() && !f.emergencyName.trim())
    e.emergencyName = t`Nhập họ và tên người thân`;
  if (f.emergencyName.trim() && !f.emergencyPhone.trim())
    e.emergencyPhone = t`Nhập số điện thoại người thân`;
  return e;
};

/** The fields in the order the form shows them: the summary lists what is left to fix in this order. */
const FIELD_ORDER: (keyof Form)[] = [
  'name',
  'phone',
  'email',
  'birthDate',
  'employmentType',
  'startDate',
  'endDate',
  'barnIds',
  'emergencyName',
  'emergencyPhone',
];

/** Where each field's input is, to focus it from the summary. */
const FIELD_ID: Partial<Record<keyof Form, string>> = {
  name: 'wf-name',
  phone: 'wf-phone',
  email: 'wf-email',
  birthDate: 'wf-birth',
  startDate: 'wf-start',
  endDate: 'wf-end',
  barnIds: 'wf-barns',
  emergencyName: 'wf-em-name',
  emergencyPhone: 'wf-em-phone',
};

const fieldLabel = (key: keyof Form) =>
  ({
    name: t`Họ và tên`,
    phone: t`Số điện thoại`,
    email: 'Email',
    gender: t`Giới tính`,
    birthDate: t`Ngày sinh`,
    employmentType: t`Hình thức`,
    startDate: t`Ngày vào làm`,
    endDate: t`Ngày kết thúc`,
    barnIds: t`Chuồng phụ trách`,
    emergencyName: t`Tên người thân`,
    emergencyRelation: t`Quan hệ`,
    emergencyPhone: t`Số người thân`,
  })[key];

/** Fields with an error, in form order. */
const invalidFields = (errors: Errors) => FIELD_ORDER.filter((k) => !!errors[k]);

const focusField = (key: keyof Form) => {
  const el = document.getElementById(FIELD_ID[key] ?? '');
  if (!el) return;
  el.scrollIntoView({ block: 'center', behavior: 'smooth' });
  (el as HTMLElement).focus({ preventScroll: true });
};

/** The profile keys of the PATCH (the account's name is not one of them: see farmDisplayName). */
const profileOf = (f: Form): Omit<WorkerProfileInput, 'displayName'> => ({
  phone: vnMobile(f.phone) ?? f.phone.trim(),
  gender: f.gender ?? undefined,
  birthDate: f.birthDate || undefined,
  employmentType: f.employmentType,
  startDate: f.startDate || undefined,
  endDate: f.employmentType === 'PERMANENT' ? null : f.endDate || null,
  barnIds: f.barnIds,
  emergencyName: f.emergencyName.trim() || undefined,
  emergencyRelation: f.emergencyRelation.trim() || undefined,
  emergencyPhone: f.emergencyPhone.trim()
    ? (vnPhone(f.emergencyPhone) ?? f.emergencyPhone.trim())
    : undefined,
});

/** A server field name ("phone", "profile.birthDate") to the form's field. */
const SERVER_FIELD: Record<string, keyof Form> = {
  displayName: 'name',
  farmDisplayName: 'name',
  phone: 'phone',
  email: 'email',
  birthDate: 'birthDate',
  employmentType: 'employmentType',
  startDate: 'startDate',
  endDate: 'endDate',
  barnIds: 'barnIds',
  emergencyName: 'emergencyName',
  emergencyRelation: 'emergencyRelation',
  emergencyPhone: 'emergencyPhone',
};

/** What the server said about one field, in the form's words. */
const serverFieldMessage = (key: keyof Form): string =>
  key === 'birthDate'
    ? t`Phải đủ 15 tuổi khi vào làm`
    : key === 'phone'
      ? t`Số di động 10 số, đầu 03, 05, 07, 08 hoặc 09`
      : key === 'emergencyPhone'
        ? t`Số di động 10 số hoặc máy bàn 11 số`
        : key === 'emergencyName'
          ? t`Nhập họ và tên người thân`
          : key === 'endDate'
            ? t`Sau ngày vào làm`
            : key === 'barnIds'
              ? t`Có chuồng không còn trong trại, chọn lại`
              : t`Giá trị chưa đúng`;

/** A 400 points at its fields: Bean Validation names them in data, the service in its message. */
const badRequestErrors = (error: ApiError): Errors => {
  const out: Errors = {};
  const data = error.data;
  if (data && typeof data === 'object' && !Array.isArray(data)) {
    for (const raw of Object.keys(data as Record<string, unknown>)) {
      const key = SERVER_FIELD[raw.split('.').at(-1) ?? raw];
      if (key) out[key] = serverFieldMessage(key);
    }
  }
  const said = error.serverMessage ?? '';
  // The service names the field in its message ("Invalid emergencyPhone number", "emergencyName is required…").
  if (/emergencyName/i.test(said)) out.emergencyName = serverFieldMessage('emergencyName');
  else if (/emergencyPhone/i.test(said)) out.emergencyPhone = serverFieldMessage('emergencyPhone');
  else if (/phone/i.test(said) && !out.phone) out.phone = serverFieldMessage('phone');
  if (/endDate/i.test(said)) out.endDate = serverFieldMessage('endDate');
  if (/barn/i.test(said)) out.barnIds = serverFieldMessage('barnIds');
  if (/birth/i.test(said)) out.birthDate = serverFieldMessage('birthDate');
  if (Object.keys(out).length === 0)
    out.form = t`Máy chủ chưa nhận thông tin này. Kiểm tra lại rồi lưu lại.`;
  return out;
};

const serverErrors = (error: unknown): Errors => {
  if (!(error instanceof ApiError)) return { form: t`Không kết nối được máy chủ. Thử lại sau.` };
  if (error.code === 'USERNAME_ALREADY_EXISTS')
    return { phone: t`Số này đã có tài khoản SmartCattle` };
  if (error.code === 'EMAIL_ALREADY_EXISTS') return { email: t`Email này đã có tài khoản` };
  if (error.code === 'SUBSCRIPTION_LIMIT_EXCEEDED')
    return { form: t`Gói hiện tại đã dùng hết chỗ nhân viên.` };
  if (error.status === 409) return { phone: t`Số này đã dùng cho nhân viên khác` };
  if (error.status === 429) return { form: t`Thao tác quá nhanh. Đợi một phút rồi thử lại.` };
  if (error.status === 400) return badRequestErrors(error);
  return { form: t`Không lưu được. Thử lại sau.` };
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
    className="flex h-12 gap-1 rounded-xl bg-surface-sunken p-1 dark:bg-black/30 dark:ring-1 dark:ring-inset dark:ring-white/10"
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
          className={`flex flex-1 cursor-pointer items-center justify-center gap-2 rounded-[10px] text-sm font-bold transition-all focus-visible:outline-2 focus-visible:outline-focus ${
            on
              ? 'bg-surface text-ink shadow-[0_1px_3px_rgba(16,24,40,0.12)] dark:bg-white/16 dark:text-white dark:shadow-[inset_0_1px_0_rgba(255,255,255,.2)]'
              : 'text-ink-muted hover:text-ink dark:text-white/60 dark:hover:text-white'
          }`}
        >
          {Icon && <Icon className="h-4 w-4" aria-hidden />}
          {o.label}
        </button>
      );
    })}
  </div>
);

const Steps: React.FC<{ step: 1 | 2 }> = ({ step }) => {
  const { t } = useLingui();
  return (
    <ol className="m-0 flex list-none items-center gap-3 p-0" aria-label={t`Các bước`}>
      {[
        { n: 1, label: t`Thông tin`, icon: User },
        { n: 2, label: t`Kích hoạt`, icon: KeyRound },
      ].map((s, i) => {
        const done = s.n < step;
        const current = s.n === step;
        const Icon = done ? Check : s.icon;
        return (
          <React.Fragment key={s.n}>
            {i > 0 && (
              <li
                aria-hidden
                className={`h-0.5 w-12 rounded ${step > 1 ? 'bg-white' : 'bg-white/35'}`}
              />
            )}
            <li
              aria-current={current ? 'step' : undefined}
              className={`flex items-center gap-2.5 text-sm font-bold ${current || done ? 'text-white' : 'text-white/65'}`}
            >
              <span
                className={`flex h-8 w-8 items-center justify-center rounded-full ${
                  current || done
                    ? 'bg-white text-brand-ink shadow-[0_0_0_4px_rgba(255,255,255,.22)]'
                    : 'border border-white/45 text-white/75'
                }`}
              >
                {/* On the white disc the icon keeps its green, even inside the night glass that whitens all text. */}
                <Icon
                  className={`h-4 w-4 ${current || done ? '[&&]:text-brand-ink! [&&_*]:text-brand-ink!' : ''}`}
                  aria-hidden
                />
              </span>
              {s.label}
            </li>
          </React.Fragment>
        );
      })}
    </ol>
  );
};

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
  const { t } = useLingui();
  const options = [
    { key: 'CODE' as const, icon: QrCode, title: t`Mã QR trên app`, sub: null, disabled: false },
    {
      key: 'EMAIL' as const,
      icon: Mail,
      title: t`Gửi email`,
      sub: worker.email ?? t`Chưa có email`,
      disabled: !worker.email,
    },
  ];
  return (
    <div className="flex flex-col gap-5">
      <div role="radiogroup" aria-label={t`Cách kích hoạt`} className="grid gap-3 sm:grid-cols-2">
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
                  ? 'border-2 border-brand bg-[color-mix(in_srgb,var(--color-brand)_6%,var(--color-surface))] dark:border-brand dark:bg-[color-mix(in_srgb,var(--color-brand)_15%,transparent)] dark:shadow-[0_0_12px_rgba(16,185,129,.18)]'
                  : 'border-line bg-surface hover:bg-surface-sunken disabled:opacity-60 disabled:hover:bg-surface dark:border-white/10 dark:bg-white/[.04] dark:hover:bg-white/[.08]'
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
            <span className="text-lg font-bold text-ink">
              <Trans>Đã gửi email</Trans>
            </span>
            <span className="truncate text-sm text-ink-muted">
              {worker.email} <Trans>· dùng được trong 24 giờ</Trans>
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
export const WorkerFormDialog: React.FC<{
  worker?: Worker;
  onClose: () => void;
  /** Told once the profile is saved, or once a new worker is created (with them). */
  onSaved?: (worker: Worker) => void;
}> = ({ worker, onClose, onSaved }) => {
  const draft = useDialogDraft(`worker-form:${worker?.id ?? 'new'}`);
  const { t } = useLingui();
  const editing = !!worker;
  const create = useCreateWorker();
  const update = useUpdateWorkerProfile();
  const issue = useIssueActivationCode();
  const resend = useResendInvitation();
  const barns = useBarnOverview();
  const team = useWorkers();
  const panel = useRef<ActivationPanelHandle>(null);
  const [form, setForm] = draft.useField<Form>('form', () => formOf(worker ?? null));
  const [errors, setErrors] = useState<Errors>({});
  const [created, setCreated] = useState<Worker | null>(null);
  const [code, setCode] = useState<ActivationCode | null>(null);
  const [channel, setChannel] = useState<'CODE' | 'EMAIL'>('CODE');
  const [activationError, setActivationError] = useState<string | null>(null);

  const set = <K extends keyof Form>(key: K, value: Form[K]) => {
    setForm((f) => ({ ...f, [key]: value }));
    setErrors((e) => ({ ...e, [key]: undefined, form: undefined }));
  };

  // Who else looks after each barn (people still on the farm), so no barn is left without anyone.
  const keepers = useMemo(() => {
    const out = new Map<string, string[]>();
    for (const w of team.data?.items ?? []) {
      if (w.id === worker?.id || w.state === 'LEFT') continue;
      const short =
        (w.farmDisplayName || w.displayName || w.username).trim().split(/\s+/).at(-1) ?? '';
      for (const b of w.barns) out.set(b.id, [...(out.get(b.id) ?? []), short]);
    }
    return out;
  }, [team.data, worker?.id]);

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
      const first = invalidFields(found)[0];
      if (first) focusField(first);
      return;
    }
    try {
      if (editing) {
        // "Họ và tên" here is the farm's own name for the worker (the account's name is theirs to change): kept as
        // no alias while it equals the account name. The version guards against overwriting someone else's edit.
        const name = form.name.trim();
        const alias =
          !worker.farmDisplayName && name === (worker.displayName ?? '').trim() ? null : name;
        const saved = await update.mutateAsync({
          id: worker.id,
          body: {
            farmDisplayName: alias,
            expectedVersion: worker.version,
            ...profileOf(form),
          },
        });
        draft.clear();
        onSaved?.(saved);
        (e.target as HTMLElement).closest('dialog')?.close();
      } else {
        const made = await create.mutateAsync({
          displayName: form.name.trim(),
          ...profileOf(form),
          email: form.email.trim() || undefined,
          activation: 'CODE',
        });
        setCreated(made);
        setCode(made.activationCode ?? null);
        draft.clear();
        onSaved?.(made);
      }
    } catch (err) {
      const found = serverErrors(err);
      setErrors(found);
      const first = invalidFields(found)[0];
      if (first) focusField(first);
    }
  };

  // What is left to fix, in the form's order; each name jumps to its field.
  const remaining = invalidFields(errors);
  const remainingCount = remaining.length;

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
          ? t`Đã đổi nhiều lần, thử lại sau 15 phút.`
          : err instanceof ApiError && err.status === 503
            ? t`Máy chủ chưa cấu hình gửi email.`
            : t`Không đổi được cách kích hoạt.`,
      );
    }
  };

  const newCode = async () => {
    if (!created) return;
    setActivationError(null);
    try {
      setCode(await issue.mutateAsync(created.id));
    } catch {
      setActivationError(t`Không tạo được mã mới. Thử lại sau.`);
    }
  };

  const saving = create.isPending || update.isPending;
  const busy = issue.isPending || resend.isPending;

  if (created) {
    return (
      <Dialog
        title={t`Thêm nhân viên`}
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

                <Trans>In phiếu</Trans>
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

                <Trans>Mã mới</Trans>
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
      title={editing ? t`Sửa thông tin` : t`Thêm nhân viên`}
      onClose={onClose}
      width="1120px"
      header={editing ? null : <Steps step={1} />}
      as="form"
      onSubmit={(e) => void submit(e)}
      footer={
        <>
          {remaining.length > 0 ? (
            <p
              role="alert"
              className="m-0 flex min-w-0 flex-wrap items-center gap-x-1.5 text-sm font-semibold text-danger"
            >
              <span>{t`Còn ${remainingCount} chỗ cần sửa:`}</span>
              {remaining.map((k, i) => (
                <React.Fragment key={k}>
                  {i > 0 && <span aria-hidden>·</span>}
                  <button
                    type="button"
                    onClick={() => focusField(k)}
                    className="cursor-pointer border-0 bg-transparent p-0 text-sm font-semibold text-danger underline decoration-danger/40 underline-offset-2 hover:decoration-danger focus-visible:outline-2 focus-visible:outline-focus"
                  >
                    {fieldLabel(k)}
                  </button>
                </React.Fragment>
              ))}
            </p>
          ) : (
            errors.form && (
              <p role="alert" className="m-0 text-sm font-semibold text-danger">
                {errors.form}
              </p>
            )
          )}
          <span className="flex-1" />
          <Button type="button" onClick={closeDialog} variant="secondary" size="compact">
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="submit" disabled={saving} variant="brand" size="compact">
            {editing ? t`Lưu` : t`Tiếp tục`}
            {!editing && <ArrowRight className="h-4 w-4 shrink-0" aria-hidden />}
          </Button>
        </>
      }
    >
      <div className="grid gap-x-9 gap-y-6 lg:grid-cols-[minmax(0,380px)_minmax(0,1fr)]">
        <fieldset className="m-0 flex min-w-0 flex-col gap-4 border-0 p-0">
          <legend className="mb-1 p-0 text-xs font-bold uppercase tracking-[0.1em] text-ink-muted">
            <Trans>Cá nhân</Trans>
          </legend>
          <Field label={t`Họ và tên`} required error={errors.name} htmlFor="wf-name">
            <IconInput
              id="wf-name"
              icon={User}
              value={form.name}
              maxLength={150}
              autoComplete="off"
              invalid={!!errors.name}
              onChange={(e) => set('name', e.target.value)}
              placeholder={t`Nhập họ và tên`}
            />
          </Field>
          <Field label={t`Số điện thoại`} required error={errors.phone} htmlFor="wf-phone">
            <IconInput
              id="wf-phone"
              icon={Phone}
              inputMode="tel"
              value={form.phone}
              maxLength={20}
              invalid={!!errors.phone}
              onChange={(e) => set('phone', e.target.value)}
              placeholder={t`Nhập số điện thoại`}
            />
          </Field>
          {!editing && (
            <Field label="Email" hint={t`không bắt buộc`} error={errors.email} htmlFor="wf-email">
              <IconInput
                id="wf-email"
                icon={Mail}
                type="email"
                value={form.email}
                maxLength={150}
                invalid={!!errors.email}
                onChange={(e) => set('email', e.target.value)}
                placeholder={t`Nhập email`}
              />
            </Field>
          )}
          <div className="grid grid-cols-2 gap-3">
            <Field label={t`Giới tính`}>
              <Segmented<Gender>
                label={t`Giới tính`}
                value={form.gender}
                onChange={(g) => set('gender', g)}
                options={[
                  { key: 'MALE', label: 'Nam' },
                  { key: 'FEMALE', label: t`Nữ` },
                ]}
              />
            </Field>
            <Field label={t`Ngày sinh`} error={errors.birthDate} htmlFor="wf-birth">
              <IconInput
                id="wf-birth"
                icon={Cake}
                type="date"
                value={form.birthDate}
                min="1900-01-01"
                max={yearsBefore(form.startDate || todayIso(), MIN_WORKING_AGE)}
                invalid={!!errors.birthDate}
                onChange={(e) => set('birthDate', e.target.value)}
              />
            </Field>
          </div>
        </fieldset>

        <fieldset className="m-0 flex min-w-0 flex-col gap-4 border-0 p-0">
          <legend className="mb-1 p-0 text-xs font-bold uppercase tracking-[0.1em] text-ink-muted">
            <Trans>Công việc</Trans>
          </legend>
          <Field label={t`Hình thức`} required>
            <Segmented<EmploymentType>
              label={t`Hình thức`}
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
            <Field label={t`Ngày vào làm`} required error={errors.startDate} htmlFor="wf-start">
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
                label={form.employmentType === 'SEASONAL' ? t`Thời vụ đến` : t`Thử việc đến`}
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
          <Field label={t`Chuồng phụ trách`} error={errors.barnIds}>
            {barnList.length === 0 ? (
              <span className="text-sm text-ink-muted">
                {barns.isLoading ? t`Đang tải chuồng…` : t`Trang trại chưa có chuồng.`}
              </span>
            ) : (
              <div
                id="wf-barns"
                tabIndex={-1}
                className="grid grid-cols-2 gap-2 rounded-xl sm:grid-cols-3 xl:grid-cols-4 focus-visible:outline-2 focus-visible:outline-focus"
                role="group"
                aria-label={t`Chuồng phụ trách`}
              >
                {barnList.map((b) => {
                  const on = form.barnIds.includes(b.id);
                  const others = keepers.get(b.id) ?? [];
                  const nobody = others.length === 0 && !on && b.occupancy > 0;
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
                      title={
                        others.length
                          ? t`Đang phụ trách: ${{ otherNames: others.join(', ') }}`
                          : on
                            ? undefined
                            : t`Chưa ai phụ trách chuồng này`
                      }
                      className={`flex min-h-[60px] min-w-0 cursor-pointer items-center gap-2.5 rounded-xl border px-2.5 py-2 text-left transition-colors focus-visible:outline-2 focus-visible:outline-focus ${
                        on
                          ? 'border-2 border-brand bg-[color-mix(in_srgb,var(--color-brand)_6%,var(--color-surface))] dark:border-brand dark:bg-[color-mix(in_srgb,var(--color-brand)_15%,transparent)] dark:shadow-[0_0_12px_rgba(16,185,129,.18)]'
                          : 'border-line-strong bg-surface hover:bg-surface-sunken dark:border-white/10 dark:bg-white/[.04] dark:hover:bg-white/[.08]'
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
                          {b.occupancy} {t`con`}
                        </span>
                        {others.length > 0 ? (
                          <span className="flex min-w-0 items-center gap-1 text-[11px] font-semibold text-ink-muted">
                            <Users className="h-3 w-3 shrink-0" aria-hidden />
                            <span className="truncate">
                              {on ? t`cùng ` : ''}
                              {others.join(', ')}
                            </span>
                          </span>
                        ) : (
                          nobody && (
                            <span className="truncate text-[11px] font-semibold text-[#c2410c] dark:text-[#fdba74]">
                              <Trans>Chưa có người</Trans>
                            </span>
                          )
                        )}
                      </span>
                    </button>
                  );
                })}
              </div>
            )}
          </Field>
          <Field label={t`Người thân`} error={errors.emergencyName ?? errors.emergencyPhone}>
            <div className="grid gap-2 sm:grid-cols-[minmax(0,1fr)_120px_minmax(0,1fr)]">
              <IconInput
                id="wf-em-name"
                icon={HeartHandshake}
                aria-label={t`Tên người thân`}
                value={form.emergencyName}
                maxLength={150}
                invalid={!!errors.emergencyName}
                onChange={(e) => set('emergencyName', e.target.value)}
                placeholder={t`Nhập họ và tên`}
              />
              <Input
                aria-label={t`Quan hệ`}
                value={form.emergencyRelation}
                maxLength={50}
                onChange={(e) => set('emergencyRelation', e.target.value)}
                placeholder={t`Nhập quan hệ`}
              />
              <IconInput
                id="wf-em-phone"
                icon={Phone}
                aria-label={t`Số điện thoại người thân`}
                inputMode="tel"
                value={form.emergencyPhone}
                maxLength={20}
                invalid={!!errors.emergencyPhone}
                onChange={(e) => set('emergencyPhone', e.target.value)}
                placeholder={t`Nhập số điện thoại`}
              />
            </div>
          </Field>
        </fieldset>
      </div>
    </Dialog>
  );
};
