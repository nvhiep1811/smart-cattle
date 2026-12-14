import { Trans, useLingui } from '@lingui/react/macro';
import { useMutation } from '@tanstack/react-query';
import React, { useState } from 'react';
import { Check, Eye, EyeOff, KeyRound, ShieldAlert } from 'lucide-react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { changePassword } from '@/api/authApi';
import { ApiError } from '@/api/http';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { TextField } from '@/components/ui/TextField';
import {
  evaluatePasswordChange,
  evaluatePasswordStrength,
  PASSWORD_MIN_LENGTH,
} from '@/utils/passwordRules';

const Rule: React.FC<{ ok: boolean; warn?: boolean; children: React.ReactNode }> = ({
  ok,
  warn = false,
  children,
}) => (
  <li
    className={`flex items-center gap-2 text-xs leading-4 ${
      warn ? 'font-semibold text-danger' : ok ? 'text-brand-ink' : 'text-ink-muted'
    }`}
  >
    <span
      aria-hidden
      className={`flex h-4 w-4 shrink-0 items-center justify-center rounded-full border ${
        warn
          ? 'border-danger text-danger'
          : ok
            ? 'border-brand bg-brand text-on-brand'
            : 'border-line-strong'
      }`}
    >
      {ok && !warn && <Check className="h-2.5 w-2.5" strokeWidth={3} />}
    </span>
    {children}
  </li>
);

const EyeButton: React.FC<{ shown: boolean; onToggle: () => void; label: string }> = ({
  shown,
  onToggle,
  label,
}) => (
  <button
    type="button"
    onClick={onToggle}
    aria-label={label}
    className="flex h-8 w-8 cursor-pointer items-center justify-center rounded-lg border-0 bg-transparent text-ink-muted hover:text-ink focus-visible:outline-2 focus-visible:outline-focus"
  >
    {shown ? <EyeOff className="h-4 w-4" aria-hidden /> : <Eye className="h-4 w-4" aria-hidden />}
  </button>
);

/**
 * Self-service password change for the signed-in user (owner portal and Super Admin console). The server verifies
 * the current password, rotates `tokenVersion`, deletes every refresh token and clears session cookies; on success
 * the surface clears its local state (`onChanged`, no `/auth/logout`) and we go to `/login` for the new password.
 */
export const ChangePasswordDialog: React.FC<{
  onClose: () => void;
  /** Who is signed in: prefills the login form and keeps the name out of the new password. */
  account: { username?: string | null; email?: string | null } | null;
  /** Clears this surface's session after the server ended it. */
  onChanged: () => Promise<void>;
}> = ({ onClose, account, onChanged }) => {
  const { t } = useLingui();
  const navigate = useNavigate();
  const location = useLocation();

  const [currentPassword, setCurrentPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [showCurrent, setShowCurrent] = useState(false);
  const [showNew, setShowNew] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [currentError, setCurrentError] = useState<string | null>(null);

  const checks = evaluatePasswordChange(currentPassword, newPassword, confirmPassword);
  const strength = newPassword
    ? evaluatePasswordStrength(newPassword, { username: account?.username })
    : null;
  const overBytes = !checks.withinByteLimit;
  const sameAsCurrent = newPassword !== '' && !checks.differsFromCurrent;
  const mismatch = confirmPassword !== '' && !checks.matchesConfirm;

  const submit = useMutation({
    mutationFn: () => changePassword(currentPassword, newPassword),
    onSuccess: async () => {
      const prefillIdentifier = account?.email || account?.username || '';
      const from = { pathname: location.pathname, search: location.search };
      await onChanged();
      onClose();
      navigate('/login', {
        replace: true,
        state: {
          notice: 'password_changed',
          prefillIdentifier,
          from,
        },
      });
    },
    onError: (err) => {
      if (err instanceof ApiError && err.code === 'INVALID_OLD_PASSWORD') {
        const msg = t`Mật khẩu hiện tại chưa đúng. Vui lòng kiểm tra lại.`;
        setCurrentError(msg);
        setError(msg);
        requestAnimationFrame(() => {
          const input = document.getElementById(
            'change-password-current',
          ) as HTMLInputElement | null;
          input?.focus();
          input?.select();
        });
        return;
      }
      if (err instanceof ApiError && err.status === 429) {
        setError(t`Bạn nhập sai quá nhiều lần. Vui lòng đợi 15 phút hoặc chọn Quên mật khẩu.`);
        return;
      }
      if (err instanceof ApiError && err.code === 'INVALID_INPUT') {
        setError(t`Mật khẩu mới cần ít nhất 8 ký tự, không quá dài và khác mật khẩu đang dùng.`);
        return;
      }
      setError(t`Chưa kết nối được. Kiểm tra lại mạng rồi thử lại nhé.`);
    },
  });

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!checks.valid || submit.isPending) return;
    setError(null);
    setCurrentError(null);
    submit.mutate();
  };

  return (
    <Dialog
      title={t`Đổi mật khẩu`}
      description={t`Cập nhật mật khẩu đăng nhập cho tài khoản của bạn.`}
      onClose={submit.isPending ? () => undefined : onClose}
      width="460px"
      as="form"
      onSubmit={handleSubmit}
      footer={
        <>
          {error && (
            <p role="alert" className="m-0 min-w-0 flex-1 text-sm font-semibold text-danger">
              {error}
            </p>
          )}
          <span className={error ? '' : 'flex-1'} />
          <Button
            type="button"
            variant="ghost"
            size="compact"
            disabled={submit.isPending}
            onClick={onClose}
          >
            <Trans>Huỷ</Trans>
          </Button>
          <Button
            type="submit"
            variant="brand"
            size="compact"
            disabled={!checks.valid || submit.isPending}
            icon={<KeyRound className="h-[17px] w-[17px]" aria-hidden />}
          >
            {submit.isPending ? t`Đang cập nhật…` : t`Đổi mật khẩu`}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-4">
        <div className="flex flex-col gap-1">
          <div className="relative">
            <TextField
              id="change-password-current"
              label={t`Mật khẩu hiện tại`}
              placeholder={t`Nhập mật khẩu hiện tại`}
              type={showCurrent ? 'text' : 'password'}
              autoFocus
              autoComplete="current-password"
              value={currentPassword}
              error={currentError ?? undefined}
              onChange={(e) => {
                setCurrentPassword(e.target.value);
                if (currentError) setCurrentError(null);
                if (error) setError(null);
              }}
              trailing={
                <EyeButton
                  shown={showCurrent}
                  onToggle={() => setShowCurrent((v) => !v)}
                  label={showCurrent ? t`Ẩn mật khẩu hiện tại` : t`Hiện mật khẩu hiện tại`}
                />
              }
            />
            <Link
              to="/forgot-password"
              target="_blank"
              rel="noopener noreferrer"
              className="absolute right-0 top-0 text-xs font-semibold text-brand-ink no-underline hover:underline"
            >
              <Trans>Quên mật khẩu?</Trans>
            </Link>
          </div>
        </div>

        <TextField
          id="change-password-new"
          label={t`Mật khẩu mới`}
          placeholder={t`Nhập mật khẩu mới`}
          type={showNew ? 'text' : 'password'}
          autoComplete="new-password"
          value={newPassword}
          error={
            overBytes
              ? t`Mật khẩu quá dài, vui lòng rút ngắn bớt.`
              : sameAsCurrent
                ? t`Mật khẩu mới cần khác mật khẩu đang dùng.`
                : undefined
          }
          onChange={(e) => {
            setNewPassword(e.target.value);
            if (error) setError(null);
          }}
          trailing={
            <EyeButton
              shown={showNew}
              onToggle={() => setShowNew((v) => !v)}
              label={showNew ? t`Ẩn mật khẩu mới` : t`Hiện mật khẩu mới`}
            />
          }
        />

        <TextField
          id="change-password-confirm"
          label={t`Nhập lại mật khẩu mới`}
          placeholder={t`Nhập lại mật khẩu mới`}
          type={showNew ? 'text' : 'password'}
          autoComplete="new-password"
          value={confirmPassword}
          error={mismatch ? t`Mật khẩu nhập lại chưa khớp.` : undefined}
          onChange={(e) => {
            setConfirmPassword(e.target.value);
            if (error) setError(null);
          }}
        />

        {strength && (
          <div className="flex flex-col gap-1.5" aria-live="polite">
            <div className="flex items-center gap-1.5">
              {[1, 2, 3, 4].map((bar) => (
                <span
                  key={bar}
                  className={`h-1 flex-1 rounded-full transition-colors ${
                    bar <= strength.score
                      ? strength.level === 'weak'
                        ? 'bg-danger'
                        : strength.level === 'fair'
                          ? 'bg-amber-600'
                          : 'bg-brand'
                      : 'bg-line'
                  }`}
                />
              ))}
              <span
                className={`ml-1 text-xs font-semibold ${
                  strength.level === 'weak'
                    ? 'text-danger'
                    : strength.level === 'fair'
                      ? 'text-amber-700'
                      : 'text-brand-ink'
                }`}
              >
                {strength.level === 'weak'
                  ? t`Yếu`
                  : strength.level === 'fair'
                    ? t`Trung bình`
                    : strength.level === 'good'
                      ? t`Khá tốt`
                      : t`An toàn`}
              </span>
            </div>
            <p className="m-0 text-xs text-ink-muted">
              {strength.hint === 'short'
                ? t`Cần ít nhất 8 ký tự.`
                : strength.hint === 'contains_account'
                  ? t`Không nên dùng trùng số điện thoại hoặc tên đăng nhập.`
                  : strength.hint === 'common'
                    ? t`Mật khẩu này dễ đoán, nên đổi sang cụm từ dễ nhớ hơn.`
                    : strength.hint === 'simple'
                      ? t`Nên dùng từ 12 ký tự hoặc thêm chữ số để an toàn hơn.`
                      : strength.hint === 'good'
                        ? t`Mật khẩu dễ nhớ và đủ an toàn.`
                        : t`Mật khẩu rất an toàn.`}
            </p>
          </div>
        )}

        <ul className="m-0 flex list-none flex-col gap-1.5 rounded-xl bg-surface-sunken/70 px-3.5 py-2.5">
          <Rule ok={checks.longEnough}>{t`Ít nhất ${PASSWORD_MIN_LENGTH} ký tự`}</Rule>
          <Rule ok={checks.differsFromCurrent} warn={sameAsCurrent}>
            <Trans>Khác mật khẩu hiện tại</Trans>
          </Rule>
          <Rule ok={checks.matchesConfirm} warn={mismatch}>
            <Trans>Mật khẩu nhập lại khớp</Trans>
          </Rule>
          {overBytes && (
            <Rule ok={false} warn>
              {t`Mật khẩu quá dài, vui lòng rút ngắn bớt.`}
            </Rule>
          )}
        </ul>

        <div className="flex items-start gap-2.5 rounded-xl border border-line bg-surface-sunken/50 px-3.5 py-2.5 text-xs leading-5 text-ink-muted">
          <ShieldAlert className="mt-0.5 h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
          <span>
            <Trans>
              Sau khi đổi, tất cả thiết bị đang đăng nhập sẽ tự động đăng xuất để bạn đăng nhập lại
              bằng mật khẩu mới.
            </Trans>
          </span>
        </div>
      </div>
    </Dialog>
  );
};
