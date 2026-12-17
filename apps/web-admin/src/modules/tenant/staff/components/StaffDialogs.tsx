import { useLingui, Trans } from '@lingui/react/macro';
import React, { useRef, useState } from 'react';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { Button } from '@/components/ui/Button';
import { Check, Copy, KeyRound, Mail, MailCheck, Printer, QrCode, RotateCw } from 'lucide-react';
import { ApiError } from '@/api/http';
import type { ActivationCode, PasswordResetCode, Worker } from '@/api/tenant/workers';
import {
  useIssueActivationCode,
  useIssuePasswordResetCode,
  useResendInvitation,
} from '@/hooks/queries/tenant/useWorkers';
import { useLanguage } from '@/hooks/useLanguage';
import { nameOf } from '../staffLabels';
import { ActivationPanel, type ActivationPanelHandle } from './ActivationPanel';

/** Short yes / no for one action (suspend, restore, sign out). */
export const ConfirmDialog: React.FC<{
  title: string;
  body: string;
  confirm: string;
  icon: React.ElementType;
  danger?: boolean;
  onConfirm: () => Promise<unknown>;
  onClose: () => void;
}> = ({ title, body, confirm, icon: Icon, danger, onConfirm, onClose }) => {
  const { t } = useLingui();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const run = async (e: React.MouseEvent<HTMLButtonElement>) => {
    const dialog = e.currentTarget.closest('dialog');
    setBusy(true);
    setError(null);
    try {
      await onConfirm();
      dialog?.close();
    } catch (err) {
      setError(
        err instanceof ApiError && err.code === 'SUBSCRIPTION_LIMIT_EXCEEDED'
          ? t`Gói đã hết chỗ nhân viên.`
          : err instanceof ApiError && err.status === 409
            ? t`Thông tin vừa thay đổi, đã tải lại. Thử lại.`
            : t`Không thực hiện được. Thử lại sau.`,
      );
    } finally {
      setBusy(false);
    }
  };
  return (
    <Dialog
      title={title}
      onClose={onClose}
      width="480px"
      footer={
        <>
          {error && (
            <p role="alert" className="m-0 text-sm font-semibold text-danger">
              {error}
            </p>
          )}
          <span className="flex-1" />
          <Button type="button" onClick={closeDialog} variant="secondary" size="compact">
            <Trans>Huỷ</Trans>
          </Button>
          <Button
            variant={danger ? 'danger' : 'brand'}
            size="compact"
            disabled={busy}
            onClick={(e) => void run(e)}
            icon={<Icon className="h-[18px] w-[18px]" aria-hidden />}
          >
            {confirm}
          </Button>
        </>
      }
    >
      <p className="m-0 text-[15px] leading-6 text-ink-muted">{body}</p>
    </Dialog>
  );
};

/**
 * Activation for a worker who has not set a password yet. A code is only visible when issued, so showing the
 * QR means issuing a new one; the old code or link stops working.
 */
export const ActivationDialog: React.FC<{ worker: Worker; onClose: () => void }> = ({
  worker,
  onClose,
}) => {
  const { t } = useLingui();
  const issue = useIssueActivationCode();
  const resend = useResendInvitation();
  const panel = useRef<ActivationPanelHandle>(null);
  const [code, setCode] = useState<ActivationCode | null>(null);
  const [mailed, setMailed] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const busy = issue.isPending || resend.isPending;

  const failure = (err: unknown) =>
    err instanceof ApiError && err.status === 429
      ? t`Đã tạo nhiều lần, thử lại sau 15 phút.`
      : err instanceof ApiError && err.code === 'SUBSCRIPTION_LIMIT_EXCEEDED'
        ? t`Gói đã hết chỗ nhân viên.`
        : err instanceof ApiError && err.status === 503
          ? t`Máy chủ chưa cấu hình gửi email.`
          : t`Không thực hiện được. Thử lại sau.`;

  const makeCode = async () => {
    setError(null);
    try {
      setCode(await issue.mutateAsync(worker.id));
      setMailed(false);
    } catch (err) {
      setError(failure(err));
    }
  };

  const mail = async () => {
    setError(null);
    try {
      await resend.mutateAsync(worker.id);
      setMailed(true);
      setCode(null);
    } catch (err) {
      setError(failure(err));
    }
  };

  return (
    <Dialog
      title={t`Kích hoạt tài khoản`}
      onClose={onClose}
      width="900px"
      footer={
        <>
          {code && (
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
          {error && (
            <p role="alert" className="m-0 text-sm font-semibold text-danger">
              {error}
            </p>
          )}
          <span className="flex-1" />
          {worker.email && !mailed && (
            <Button
              type="button"
              disabled={busy}
              onClick={() => void mail()}
              variant="secondary"
              size="compact"
            >
              <Mail className="h-[18px] w-[18px]" aria-hidden />

              <Trans>Gửi email</Trans>
            </Button>
          )}
          {code || mailed ? (
            <>
              {code && (
                <Button
                  type="button"
                  disabled={busy}
                  onClick={() => void makeCode()}
                  variant="secondary"
                  size="compact"
                >
                  <RotateCw className="h-[18px] w-[18px]" aria-hidden />

                  <Trans>Mã mới</Trans>
                </Button>
              )}
              <Button type="button" onClick={closeDialog} variant="brand" size="compact">
                <Check className="h-[18px] w-[18px]" aria-hidden />
                Xong
              </Button>
            </>
          ) : (
            <Button
              type="button"
              disabled={busy}
              onClick={() => void makeCode()}
              variant="brand"
              size="compact"
            >
              <QrCode className="h-[18px] w-[18px]" aria-hidden />

              <Trans>Tạo mã QR</Trans>
            </Button>
          )}
        </>
      }
    >
      {code ? (
        <ActivationPanel ref={panel} worker={worker} code={code} />
      ) : mailed ? (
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
      ) : (
        <div className="flex items-center gap-4 rounded-[20px] bg-surface-sunken p-6">
          <span className="flex h-14 w-14 shrink-0 items-center justify-center rounded-2xl bg-surface text-ink">
            <QrCode className="h-7 w-7" aria-hidden />
          </span>
          <span className="flex min-w-0 flex-col gap-1">
            <span className="text-lg font-bold text-ink">
              {nameOf(worker)} <Trans>chưa đặt mật khẩu</Trans>
            </span>
            <span className="text-sm text-ink-muted">
              <Trans>Mã hoặc email cũ sẽ ngừng dùng được.</Trans>
            </span>
          </span>
        </div>
      )}
    </Dialog>
  );
};

/**
 * A worker who forgot their password: the owner makes a one-time code (24 hours) and reads or shows it to them; they
 * open the field app, "Quên mật khẩu?", and enter it with a new password. A new code voids the previous one, and the
 * reset signs them out everywhere. An account shared with another farm is refused: that worker resets by email.
 */
export const ResetCodeDialog: React.FC<{ worker: Worker; onClose: () => void }> = ({
  worker,
  onClose,
}) => {
  const { t } = useLingui();
  const { format } = useLanguage();
  const issue = useIssuePasswordResetCode();
  const [code, setCode] = useState<PasswordResetCode | null>(null);
  const [copied, setCopied] = useState(false);
  const name = nameOf(worker);
  const error = !issue.error
    ? null
    : issue.error instanceof ApiError && issue.error.status === 429
      ? t`Đã tạo nhiều lần, thử lại sau 15 phút.`
      : issue.error instanceof ApiError && issue.error.status === 409
        ? t`${name} còn làm ở trang trại khác nên không cấp mã ở đây được. Nhân viên tự đặt lại qua email (Quên mật khẩu? → Nhận liên kết qua email).`
        : t`Không tạo được mã. Thử lại sau.`;

  const make = async () => {
    setCopied(false);
    try {
      setCode(await issue.mutateAsync(worker.id));
    } catch {
      // Shown from issue.error.
    }
  };

  const copy = async () => {
    if (!code) return;
    try {
      await navigator.clipboard.writeText(code.code);
      setCopied(true);
    } catch {
      setCopied(false);
    }
  };

  return (
    <Dialog
      title={t`Đặt lại mật khẩu`}
      size="sm"
      onClose={onClose}
      footer={
        <>
          {error && (
            <p role="alert" className="m-0 min-w-0 flex-1 text-[13px] font-semibold text-danger">
              {error}
            </p>
          )}
          <span className="flex-1" />
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            {code ? t`Xong` : t`Huỷ`}
          </Button>
          <Button
            variant="brand"
            size="compact"
            disabled={issue.isPending}
            onClick={() => void make()}
          >
            {code ? (
              <RotateCw className="h-4 w-4" aria-hidden />
            ) : (
              <KeyRound className="h-4 w-4" aria-hidden />
            )}
            {code ? t`Mã mới` : t`Tạo mã`}
          </Button>
        </>
      }
    >
      {code ? (
        <div className="flex flex-col items-center gap-3 text-center">
          <span className="text-[13px] text-ink-muted">{t`Mã đặt lại mật khẩu của ${name}`}</span>
          <button
            type="button"
            onClick={() => void copy()}
            title={t`Chép mã`}
            className="flex cursor-pointer items-center gap-3 rounded-xl border border-line bg-surface-sunken px-5 py-3 font-mono text-[28px] font-bold tracking-[.12em] text-ink"
          >
            {code.code}
            {copied ? (
              <Check className="h-5 w-5 text-brand-ink" aria-label={t`Đã chép`} />
            ) : (
              <Copy className="h-5 w-5 text-ink-muted" aria-hidden />
            )}
          </button>
          <span className="text-[13px] text-ink-muted">
            {t`Dùng một lần, hết hạn lúc ${{ expiresAt: format.date(code.expiresAt, 'dateTime') }}.`}
          </span>
          <p className="m-0 text-[14px] leading-[21px] text-ink">
            {t`Nhân viên mở app SmartCattle → Quên mật khẩu? → nhập mã này và mật khẩu mới. Mọi điện thoại đang đăng nhập sẽ bị đăng xuất.`}
          </p>
        </div>
      ) : (
        <p className="m-0 text-[14px] leading-[21px] text-ink">
          {t`Tạo một mã dùng một lần để ${name} tự đặt mật khẩu mới trên app. Mã trước đó (nếu có) sẽ hết hiệu lực.`}
        </p>
      )}
    </Dialog>
  );
};
