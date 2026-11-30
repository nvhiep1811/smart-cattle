import { useLingui } from '@lingui/react/macro';
import React, { useState } from 'react';
import { KeyRound, MailCheck } from 'lucide-react';
import { Link } from 'react-router-dom';
import { requestPasswordReset } from '@/api/authApi';
import { ApiError } from '@/api/http';
import { LinkPageIcon, LinkPageShell } from '../components/LinkPageShell';

const field =
  'h-11 rounded-xl border border-line-strong bg-surface px-3.5 text-sm font-semibold text-ink placeholder:font-medium placeholder:text-ink-placeholder focus:border-focus focus:outline-none focus:ring-2 focus:ring-focus/25';

/**
 * Quên mật khẩu (owner, from the login page): asks for the email or username and sends a reset link to the account's
 * email. The answer is the same whether or not the account exists or can be recovered by email, so it never tells
 * who has an account. Workers without a usable email ask their owner for a reset code in the field app instead.
 */
export const ForgotPasswordPage: React.FC = () => {
  const { t } = useLingui();
  const [identifier, setIdentifier] = useState('');
  const [phase, setPhase] = useState<'form' | 'sending' | 'sent'>('form');
  const [error, setError] = useState<string | null>(null);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    const value = identifier.trim();
    if (!value || phase === 'sending') return;
    setPhase('sending');
    setError(null);
    try {
      await requestPasswordReset(value);
      setPhase('sent');
    } catch (err) {
      setPhase('form');
      setError(
        err instanceof ApiError && err.status === 429
          ? t`Bạn đã yêu cầu nhiều lần. Đợi 15 phút rồi thử lại.`
          : err instanceof ApiError && err.status === 503
            ? t`Máy chủ chưa gửi được email lúc này. Thử lại sau.`
            : t`Không kết nối được máy chủ. Kiểm tra mạng rồi thử lại.`,
      );
    }
  };

  if (phase === 'sent') {
    return (
      <LinkPageShell>
        <LinkPageIcon>
          <MailCheck className="h-6 w-6" aria-hidden />
        </LinkPageIcon>
        <h1 className="m-0 text-xl font-black tracking-[-0.02em]">{t`Kiểm tra email của bạn`}</h1>
        <p className="mb-0 mt-2 text-sm leading-6 text-ink-muted">
          {t`Nếu tài khoản này lấy lại được qua email, liên kết đặt lại mật khẩu đã được gửi tới email của tài khoản. Liên kết dùng một lần và hết hạn sau 15 phút.`}
        </p>
        <Link
          to="/login"
          className="mt-5 flex h-11 items-center justify-center rounded-xl bg-brand text-sm font-bold text-on-brand no-underline hover:bg-brand-hover"
        >
          {t`Về trang đăng nhập`}
        </Link>
      </LinkPageShell>
    );
  }

  return (
    <LinkPageShell>
      <LinkPageIcon>
        <KeyRound className="h-6 w-6" aria-hidden />
      </LinkPageIcon>
      <h1 className="m-0 text-xl font-black tracking-[-0.02em]">{t`Quên mật khẩu`}</h1>
      <p className="mb-0 mt-2 text-sm leading-6 text-ink-muted">
        {t`Nhập email hoặc tên đăng nhập. SmartCattle gửi liên kết đặt lại mật khẩu tới email của tài khoản.`}
      </p>
      <form onSubmit={(e) => void submit(e)} className="mt-5 flex flex-col gap-3">
        <label htmlFor="forgot-identifier" className="text-xs font-bold text-ink">
          {t`Email hoặc tên đăng nhập`}
        </label>
        <input
          id="forgot-identifier"
          required
          autoFocus
          autoComplete="username"
          value={identifier}
          placeholder={t`Nhập email hoặc tên đăng nhập`}
          onChange={(e) => setIdentifier(e.target.value)}
          className={field}
        />
        {error && (
          <p role="alert" className="m-0 text-xs font-semibold text-danger">
            {error}
          </p>
        )}
        <button
          type="submit"
          disabled={phase === 'sending' || !identifier.trim()}
          className="h-11 cursor-pointer rounded-xl bg-brand text-sm font-bold text-on-brand hover:enabled:bg-brand-hover disabled:cursor-not-allowed disabled:opacity-60"
        >
          {phase === 'sending' ? t`Đang gửi…` : t`Gửi liên kết`}
        </button>
        <Link
          to="/login"
          className="text-center text-xs font-semibold text-brand-ink no-underline hover:underline"
        >
          {t`Nhớ ra mật khẩu? Đăng nhập`}
        </Link>
      </form>
    </LinkPageShell>
  );
};

export default ForgotPasswordPage;
