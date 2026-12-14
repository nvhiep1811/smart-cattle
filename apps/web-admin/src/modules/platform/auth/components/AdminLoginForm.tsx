import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { Link, useLocation } from 'react-router-dom';
import {
  AlertTriangle,
  CheckCircle2,
  Eye,
  EyeOff,
  Fingerprint,
  LogIn,
  ShieldCheck,
} from 'lucide-react';
import { ApiError } from '@/api/http';
import { passkeyCancelled, passkeysSupported } from '@/api/passkeyApi';
import { Button } from '../../../../components/ui/Button';
import { Checkbox } from '../../../../components/ui/Checkbox';
import { TextField } from '../../../../components/ui/TextField';
import { NotPlatformAdminError } from '../../../../contexts/platform-session-context';
import { usePlatformSession } from '../../../../hooks/usePlatformSession';

type LoginFailure = { title: string; detail: string };

const describeFailure = (error: unknown): LoginFailure => {
  if (error instanceof NotPlatformAdminError) {
    return {
      title: t`Tài khoản không có quyền quản trị`,
      detail: t`Tài khoản này không phải Super Admin. Chủ trại và nhân viên đăng nhập tại cổng trang trại.`,
    };
  }
  if (error instanceof ApiError) {
    if (error.status === 400 || error.status === 401) {
      return {
        title: t`Không đăng nhập được`,
        detail: t`Email, tên đăng nhập hoặc mật khẩu không đúng. Kiểm tra lại rồi thử lần nữa.`,
      };
    }
    if (error.status === 403) {
      return {
        title: t`Máy chủ từ chối yêu cầu`,
        detail: t`Tài khoản có thể đã bị khóa, hoặc địa chỉ trang này chưa được Core API cho phép.`,
      };
    }
    if (error.status === 429) {
      return {
        title: t`Thử quá nhiều lần`,
        detail: t`Hệ thống tạm khóa đăng nhập từ máy này. Đợi một phút rồi thử lại.`,
      };
    }
  }
  return {
    title: t`Không kết nối được máy chủ`,
    detail: t`Kiểm tra kết nối mạng hoặc trạng thái Core API rồi thử lại.`,
  };
};

// A Passkey the server refuses (unknown key, wrong site, removed): point back to the password.
const describePasskeyFailure = (error: unknown): LoginFailure =>
  error instanceof ApiError && error.status >= 400 && error.status < 500 && error.status !== 429
    ? {
        title: t`Passkey không dùng được`,
        detail: t`Passkey này không đăng nhập được vào cổng quản trị. Hãy đăng nhập bằng mật khẩu.`,
      }
    : describeFailure(error);

interface AdminLoginFormProps {
  onSuccess: () => void;
}

export const AdminLoginForm: React.FC<AdminLoginFormProps> = ({ onSuccess }) => {
  const { t } = useLingui();
  const { signIn, signInWithPasskey } = usePlatformSession();
  // After "Đổi mật khẩu" in Cài đặt: say so, and keep the account name typed in.
  const routeState = useLocation().state as {
    notice?: 'password_changed';
    prefillIdentifier?: string;
  } | null;
  const passwordChanged = routeState?.notice === 'password_changed';
  const [identity, setIdentity] = useState(() => routeState?.prefillIdentifier ?? '');
  const [password, setPassword] = useState('');
  const [remember, setRemember] = useState(true);
  const [showPassword, setShowPassword] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<LoginFailure | null>(null);

  const handleSubmit = async (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setSubmitting(true);
    setFailure(null);
    try {
      await signIn(identity.trim(), password, remember);
      onSuccess();
    } catch (error) {
      setFailure(describeFailure(error));
      setPassword('');
    } finally {
      setSubmitting(false);
    }
  };

  // The name typed above narrows the browser's prompt to that account; empty lets the device offer its keys.
  const handlePasskey = async () => {
    setSubmitting(true);
    setFailure(null);
    try {
      await signInWithPasskey(identity.trim() || undefined, remember);
      onSuccess();
    } catch (error) {
      if (!passkeyCancelled(error)) setFailure(describePasskeyFailure(error));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="flex flex-col gap-7">
      <div className="flex flex-col gap-2">
        <h1 className="m-0 font-display text-3xl leading-9 font-bold text-ink">
          <Trans>Đăng nhập cổng quản trị</Trans>
        </h1>
        <p className="m-0 text-sm leading-5 text-ink-muted">
          <Trans>Quản lý trang trại khách hàng, gói dịch vụ và hỗ trợ trên toàn nền tảng.</Trans>
        </p>
      </div>

      {passwordChanged && !failure && (
        <div
          role="status"
          className="flex gap-3 items-start py-3.5 px-4 rounded-2xl border border-brand/30 bg-brand/10 text-ink"
        >
          <CheckCircle2
            className="w-[18px] h-[18px] mt-px shrink-0 text-brand-ink"
            aria-hidden="true"
          />
          <span className="text-sm leading-5 font-medium">
            {t`Đổi mật khẩu thành công. Đăng nhập lại bằng mật khẩu mới để tiếp tục.`}
          </span>
        </div>
      )}

      {failure && (
        <div
          role="alert"
          className="flex gap-3 items-start py-3.5 px-4 rounded-2xl border border-danger/35 bg-danger/10 text-danger"
        >
          <AlertTriangle className="w-[18px] h-[18px] mt-px shrink-0" aria-hidden="true" />
          <div className="flex flex-col gap-0.5">
            <strong className="text-sm leading-5">{failure.title}</strong>
            <span className="text-xs leading-4 font-medium text-ink">{failure.detail}</span>
          </div>
        </div>
      )}

      <form onSubmit={handleSubmit} className="flex flex-col gap-4 m-0">
        <TextField
          id="admin-identity"
          label={t`Email hoặc tên đăng nhập`}
          autoComplete="username"
          placeholder={t`Nhập email hoặc tên đăng nhập`}
          value={identity}
          onChange={(e) => setIdentity(e.target.value)}
          required
          autoFocus={!(passwordChanged && identity)}
        />
        <TextField
          id="admin-password"
          label={t`Mật khẩu`}
          type={showPassword ? 'text' : 'password'}
          autoComplete="current-password"
          placeholder={t`Nhập mật khẩu`}
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          required
          autoFocus={passwordChanged && Boolean(identity)}
          trailing={
            <button
              type="button"
              onClick={() => setShowPassword((v) => !v)}
              aria-label={showPassword ? t`Ẩn mật khẩu` : t`Hiện mật khẩu`}
              aria-pressed={showPassword}
              className="flex p-1 rounded-lg text-ink-muted hover:text-ink cursor-pointer focus-visible:outline-2 focus-visible:outline-focus"
            >
              {showPassword ? <EyeOff className="w-4 h-4" /> : <Eye className="w-4 h-4" />}
            </button>
          }
        />
        <div className="flex items-center justify-between gap-3">
          <Checkbox
            label={t`Ghi nhớ trên thiết bị này`}
            checked={remember}
            onChange={(e) => setRemember(e.target.checked)}
          />
          <Link
            to="/forgot-password"
            className="shrink-0 text-xs font-semibold text-brand-ink no-underline hover:underline focus-visible:outline-2 focus-visible:outline-focus"
          >
            {t`Quên mật khẩu?`}
          </Link>
        </div>
        <Button
          type="submit"
          variant="action"
          block
          disabled={submitting}
          icon={<LogIn className="w-4 h-4" aria-hidden="true" />}
          className="mt-2"
        >
          {submitting ? t`Đang đăng nhập…` : t`Đăng nhập`}
        </Button>
        {passkeysSupported() && (
          <Button
            type="button"
            variant="secondary"
            block
            disabled={submitting}
            onClick={handlePasskey}
            icon={<Fingerprint className="w-4 h-4" aria-hidden="true" />}
          >
            {t`Đăng nhập bằng Passkey`}
          </Button>
        )}
      </form>

      <div className="flex items-center gap-2 pt-4 border-t border-line text-ink-muted text-xs leading-4 font-medium">
        <ShieldCheck className="w-3.5 h-3.5 shrink-0" aria-hidden="true" />
        <span>
          <Trans>
            Chỉ dành cho tài khoản Quản trị nền tảng. Mọi lần đăng nhập đều được ghi nhật ký.
          </Trans>
        </span>
      </div>
    </div>
  );
};
