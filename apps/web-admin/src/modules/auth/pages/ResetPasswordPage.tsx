import { useLingui } from '@lingui/react/macro';
import React, { useState } from 'react';
import { Check, Eye, EyeOff, KeyRound, LinkIcon } from 'lucide-react';
import { Link, useNavigate } from 'react-router-dom';
import { resetPassword, takeHashToken } from '@/api/authApi';
import { ApiError } from '@/api/http';
import { useAuth } from '@/hooks/useAuth';
import { usePlatformSession } from '@/hooks/usePlatformSession';
import { LinkPageIcon, LinkPageShell } from '../components/LinkPageShell';
import { evaluateNewPassword, PASSWORD_MIN_LENGTH } from '@/utils/passwordRules';

// Opened from the reset email: {PASSWORD_RESET_URL}#token=... (default /reset-password). The token is read once and
// dropped from the address bar. Setting the password ends every session; the person signs in again afterwards.

const field =
  'h-11 w-full rounded-xl border border-line-strong bg-surface px-3.5 text-sm font-semibold text-ink placeholder:font-medium placeholder:text-ink-placeholder focus:border-focus focus:outline-none focus:ring-2 focus:ring-focus/25';

const Rule: React.FC<{ ok: boolean; children: React.ReactNode }> = ({ ok, children }) => (
  <li
    className={`flex items-center gap-2 text-xs leading-4 ${ok ? 'text-brand-ink' : 'text-ink-muted'}`}
  >
    <span
      aria-hidden
      className={`flex h-4 w-4 items-center justify-center rounded-full border ${
        ok ? 'border-brand bg-brand text-on-brand' : 'border-line-strong'
      }`}
    >
      {ok && <Check className="h-2.5 w-2.5" strokeWidth={3} />}
    </span>
    {children}
  </li>
);

interface ResetPasswordViewProps {
  /** A session is open in this browser, maybe for another account. */
  isAuthenticated: boolean;
  logout: () => Promise<void>;
  /** Where "Về tài khoản đang dùng" goes on this surface. */
  homePath: string;
}

const ResetPasswordView: React.FC<ResetPasswordViewProps> = ({
  isAuthenticated,
  logout,
  homePath,
}) => {
  const { t } = useLingui();
  const navigate = useNavigate();
  const [token] = useState(takeHashToken);
  const [phase, setPhase] = useState<'form' | 'done' | 'invalid'>(token ? 'form' : 'invalid');
  const [password, setPassword] = useState('');
  const [repeat, setRepeat] = useState('');
  const [show, setShow] = useState(false);
  const [busy, setBusy] = useState(false);
  const [signingOut, setSigningOut] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const checks = evaluateNewPassword(password, repeat);
  const { longEnough, withinByteLimit: shortEnough, matchesConfirm: matches } = checks;

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!token || !checks.valid || busy) return;
    setBusy(true);
    setError(null);
    try {
      await resetPassword(token, password);
      setPhase('done');
    } catch (err) {
      if (err instanceof ApiError && err.code === 'INVALID_INPUT') {
        setError(t`Mật khẩu mới cần ít nhất 8 ký tự và không quá dài.`);
      } else if (err instanceof ApiError && err.status === 400) {
        setPhase('invalid');
      } else if (err instanceof ApiError && err.status === 429) {
        setError(t`Bạn thử quá nhiều lần. Đợi 15 phút rồi thử lại.`);
      } else {
        setError(t`Chưa kết nối được. Kiểm tra lại mạng rồi thử lại nhé.`);
      }
    } finally {
      setBusy(false);
    }
  };

  if (phase === 'invalid') {
    return (
      <LinkPageShell>
        <LinkPageIcon tone="danger">
          <LinkIcon className="h-6 w-6" aria-hidden />
        </LinkPageIcon>
        <h1 className="m-0 text-xl font-black tracking-[-0.02em]">{t`Liên kết không còn dùng được`}</h1>
        <p className="mb-0 mt-2 text-sm leading-6 text-ink-muted">
          {t`Liên kết đặt lại mật khẩu chỉ dùng được một lần và hết hạn sau 15 phút. Yêu cầu một liên kết mới.`}
        </p>
        <Link
          to="/forgot-password"
          className="mt-5 flex h-11 items-center justify-center rounded-xl bg-brand text-sm font-bold text-on-brand no-underline hover:bg-brand-hover"
        >
          {t`Gửi liên kết mới`}
        </Link>
      </LinkPageShell>
    );
  }

  if (phase === 'done') {
    const signInChanged = async () => {
      if (signingOut) return;
      setSigningOut(true);
      await logout();
      navigate('/login', { replace: true });
    };

    return (
      <LinkPageShell>
        <LinkPageIcon>
          <Check className="h-6 w-6" strokeWidth={2.5} aria-hidden />
        </LinkPageIcon>
        <h1 className="m-0 text-xl font-black tracking-[-0.02em]">{t`Đã đặt mật khẩu mới`}</h1>
        <p className="mb-0 mt-2 text-sm leading-6 text-ink-muted">
          {t`Mọi thiết bị đang đăng nhập đã bị đăng xuất. Đăng nhập lại bằng mật khẩu mới.`}
        </p>
        {isAuthenticated ? (
          <div className="mt-5 flex flex-col gap-2.5">
            <button
              type="button"
              disabled={signingOut}
              onClick={() => void signInChanged()}
              className="h-11 cursor-pointer rounded-xl border-0 bg-brand text-sm font-bold text-on-brand hover:enabled:bg-brand-hover disabled:cursor-wait disabled:opacity-60"
            >
              {t`Đăng nhập tài khoản vừa đổi`}
            </button>
            <Link
              to={homePath}
              replace
              className="flex h-11 items-center justify-center rounded-xl border border-line-strong bg-transparent text-sm font-bold text-ink no-underline hover:bg-surface-sunken"
            >
              {t`Về tài khoản đang dùng`}
            </Link>
          </div>
        ) : (
          <Link
            to="/login"
            className="mt-5 flex h-11 items-center justify-center rounded-xl bg-brand text-sm font-bold text-on-brand no-underline hover:bg-brand-hover"
          >
            {t`Đăng nhập`}
          </Link>
        )}
      </LinkPageShell>
    );
  }

  return (
    <LinkPageShell>
      <LinkPageIcon>
        <KeyRound className="h-6 w-6" aria-hidden />
      </LinkPageIcon>
      <h1 className="m-0 text-xl font-black tracking-[-0.02em]">{t`Đặt mật khẩu mới`}</h1>
      <form onSubmit={(e) => void submit(e)} className="mt-5 flex flex-col gap-3">
        <label htmlFor="reset-password" className="text-xs font-bold text-ink">
          {t`Mật khẩu mới`}
        </label>
        <span className="relative">
          <input
            id="reset-password"
            type={show ? 'text' : 'password'}
            required
            autoFocus
            autoComplete="new-password"
            value={password}
            placeholder={t`Nhập mật khẩu mới`}
            onChange={(e) => setPassword(e.target.value)}
            className={`${field} pr-11`}
          />
          <button
            type="button"
            onClick={() => setShow((v) => !v)}
            aria-label={show ? t`Ẩn mật khẩu` : t`Hiện mật khẩu`}
            className="absolute right-1.5 top-1.5 flex h-8 w-8 cursor-pointer items-center justify-center rounded-lg border-0 bg-transparent text-ink-muted hover:text-ink"
          >
            {show ? (
              <EyeOff className="h-4 w-4" aria-hidden />
            ) : (
              <Eye className="h-4 w-4" aria-hidden />
            )}
          </button>
        </span>
        <label htmlFor="reset-repeat" className="text-xs font-bold text-ink">
          {t`Nhập lại mật khẩu`}
        </label>
        <input
          id="reset-repeat"
          type={show ? 'text' : 'password'}
          required
          autoComplete="new-password"
          value={repeat}
          placeholder={t`Nhập lại mật khẩu`}
          onChange={(e) => setRepeat(e.target.value)}
          className={field}
        />
        <ul className="m-0 flex list-none flex-col gap-1.5 p-0">
          <Rule ok={longEnough}>{t`Ít nhất ${PASSWORD_MIN_LENGTH} ký tự`}</Rule>
          {!shortEnough && <Rule ok={false}>{t`Mật khẩu quá dài, vui lòng rút ngắn bớt.`}</Rule>}
          <Rule ok={matches}>{t`Hai lần nhập giống nhau`}</Rule>
        </ul>
        {error && (
          <p role="alert" className="m-0 text-xs font-semibold text-danger">
            {error}
          </p>
        )}
        <button
          type="submit"
          disabled={busy || !longEnough || !shortEnough || !matches}
          className="h-11 cursor-pointer rounded-xl bg-brand text-sm font-bold text-on-brand hover:enabled:bg-brand-hover disabled:cursor-not-allowed disabled:opacity-60"
        >
          {busy ? t`Đang lưu…` : t`Đặt mật khẩu`}
        </button>
      </form>
    </LinkPageShell>
  );
};

/** Owner portal: the link from PASSWORD_RESET_URL. */
export const ResetPasswordPage: React.FC = () => {
  const { isAuthenticated, logout } = useAuth();
  return <ResetPasswordView isAuthenticated={isAuthenticated} logout={logout} homePath="/app" />;
};

/** Super Admin console (admin.*): the link from ADMIN_PASSWORD_RESET_URL. */
export const PlatformResetPasswordPage: React.FC = () => {
  const { status, signOut } = usePlatformSession();
  return (
    <ResetPasswordView
      isAuthenticated={status === 'authenticated'}
      logout={signOut}
      homePath="/dashboard"
    />
  );
};

export default ResetPasswordPage;
