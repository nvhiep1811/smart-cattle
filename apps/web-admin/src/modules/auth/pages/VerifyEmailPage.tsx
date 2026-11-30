import { useLingui } from '@lingui/react/macro';
import React, { useEffect, useRef, useState } from 'react';
import { ArrowLeftRight, Check, Loader2, MailWarning } from 'lucide-react';
import { useNavigate } from 'react-router-dom';
import { resendFarmEmail, takeHashToken } from '@/api/authApi';
import { ApiError } from '@/api/http';
import { useAuth } from '@/hooks/useAuth';
import { LinkPageIcon, LinkPageShell } from '../components/LinkPageShell';

// Opened from the registration email: {APP_PUBLIC_WEB_ORIGIN}/verify-email#token=...
// Confirming creates the owner, farm and subscription and returns a session (core-email-module-handoff.md).

type Phase = 'idle' | 'checking' | 'done' | 'invalid';

export const VerifyEmailPage: React.FC = () => {
  const { t } = useLingui();
  const { confirmEmail, isAuthenticated, isLoading, apiUser } = useAuth();
  const navigate = useNavigate();
  const [token] = useState(takeHashToken);
  const [phase, setPhase] = useState<Phase>(token ? 'idle' : 'invalid');
  const [rateLimited, setRateLimited] = useState(false);
  const [email, setEmail] = useState('');
  const [resend, setResend] = useState<'idle' | 'sending' | 'sent' | 'error'>('idle');
  // The token is single-use: React's development double effect must not spend it twice.
  const started = useRef(false);

  const runConfirm = (verificationToken: string) => {
    if (started.current) return;
    started.current = true;
    setPhase('checking');
    confirmEmail(verificationToken)
      .then(() => {
        setPhase('done');
        window.setTimeout(() => navigate('/app', { replace: true }), 1200);
      })
      .catch((err) => {
        setRateLimited(err instanceof ApiError && err.status === 429);
        setPhase('invalid');
      });
  };

  useEffect(() => {
    if (!token || isLoading || isAuthenticated || started.current) return;
    started.current = true;
    confirmEmail(token)
      .then(() => {
        setPhase('done');
        window.setTimeout(() => navigate('/app', { replace: true }), 1200);
      })
      .catch((err) => {
        setRateLimited(err instanceof ApiError && err.status === 429);
        setPhase('invalid');
      });
  }, [token, isLoading, isAuthenticated, confirmEmail, navigate]);

  const sendAgain = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!email.trim()) return;
    setResend('sending');
    try {
      await resendFarmEmail(email.trim());
      setResend('sent');
    } catch {
      setResend('error');
    }
  };

  if (phase === 'idle' && !isLoading && isAuthenticated) {
    const currentName = apiUser?.displayName || apiUser?.username || '';
    const currentEmail = apiUser?.email || '';
    return (
      <LinkPageShell>
        <LinkPageIcon>
          <ArrowLeftRight className="h-6 w-6" aria-hidden />
        </LinkPageIcon>
        <h1 className="m-0 text-xl font-black tracking-[-0.02em]">
          {t`Bạn đang đăng nhập bằng tài khoản khác`}
        </h1>
        {(currentName || currentEmail) && (
          <div className="mt-4 rounded-xl border border-line bg-surface-sunken px-3.5 py-3">
            {currentName && <div className="text-sm font-bold text-ink">{currentName}</div>}
            {currentEmail && <div className="mt-0.5 text-xs text-ink-muted">{currentEmail}</div>}
          </div>
        )}
        <p className="mb-0 mt-3 text-sm leading-6 text-ink-muted">
          {t`Tiếp tục sẽ đăng xuất tài khoản này và vào tài khoản mới.`}
        </p>
        <div className="mt-5 flex flex-col gap-2.5">
          <button
            type="button"
            onClick={() => token && runConfirm(token)}
            className="h-11 cursor-pointer rounded-xl border-0 bg-brand text-sm font-bold text-on-brand hover:bg-brand-hover"
          >
            {t`Đăng xuất và tiếp tục`}
          </button>
          <button
            type="button"
            onClick={() => navigate('/app', { replace: true })}
            className="h-11 cursor-pointer rounded-xl border border-line-strong bg-transparent text-sm font-bold text-ink hover:bg-surface-sunken"
          >
            {t`Ở lại tài khoản này`}
          </button>
        </div>
      </LinkPageShell>
    );
  }

  if (phase === 'checking' || phase === 'idle') {
    return (
      <LinkPageShell>
        <LinkPageIcon>
          <Loader2 className="h-6 w-6 animate-spin" aria-hidden />
        </LinkPageIcon>
        <h1 className="m-0 text-xl font-black tracking-[-0.02em]">{t`Đang xác nhận email…`}</h1>
        <p className="mb-0 mt-2 text-sm leading-6 text-ink-muted">
          {t`SmartCattle đang tạo trang trại của bạn.`}
        </p>
      </LinkPageShell>
    );
  }

  if (phase === 'done') {
    return (
      <LinkPageShell>
        <LinkPageIcon>
          <Check className="h-6 w-6" strokeWidth={2.5} aria-hidden />
        </LinkPageIcon>
        <h1 className="m-0 text-xl font-black tracking-[-0.02em]">{t`Đã xác nhận email`}</h1>
        <p className="mb-0 mt-2 text-sm leading-6 text-ink-muted">
          {t`Trang trại đã sẵn sàng. Đang mở trang quản lý…`}
        </p>
      </LinkPageShell>
    );
  }

  return (
    <LinkPageShell>
      <LinkPageIcon tone="danger">
        <MailWarning className="h-6 w-6" aria-hidden />
      </LinkPageIcon>
      <h1 className="m-0 text-xl font-black tracking-[-0.02em]">
        {rateLimited ? t`Thử lại sau ít phút` : t`Liên kết không còn dùng được`}
      </h1>
      <p className="mb-0 mt-2 text-sm leading-6 text-ink-muted">
        {rateLimited
          ? t`Có quá nhiều lần thử. Đợi vài phút rồi mở lại liên kết trong email.`
          : t`Liên kết xác nhận chỉ dùng được một lần và hết hạn sau 24 giờ. Nhập email đã đăng ký để nhận liên kết mới.`}
      </p>
      {!rateLimited && (
        <form onSubmit={(e) => void sendAgain(e)} className="mt-5 flex flex-col gap-3">
          <label htmlFor="verify-email" className="text-xs font-bold text-ink">
            {t`Email đăng ký`}
          </label>
          <input
            id="verify-email"
            type="email"
            required
            autoComplete="email"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            placeholder={t`Nhập email`}
            className="h-11 rounded-xl border border-line-strong bg-surface px-3.5 text-sm font-semibold text-ink placeholder:font-medium placeholder:text-ink-placeholder focus:border-focus focus:outline-none focus:ring-2 focus:ring-focus/25"
          />
          <button
            type="submit"
            disabled={resend === 'sending'}
            className="h-11 cursor-pointer rounded-xl bg-brand text-sm font-bold text-on-brand hover:enabled:bg-brand-hover disabled:cursor-wait disabled:opacity-60"
          >
            {t`Gửi liên kết mới`}
          </button>
          {resend === 'sent' && (
            <p role="status" className="m-0 text-xs font-semibold text-brand-ink">
              {t`Nếu email này đang chờ xác nhận, liên kết mới đã được gửi.`}
            </p>
          )}
          {resend === 'error' && (
            <p role="alert" className="m-0 text-xs font-semibold text-danger">
              {t`Không gửi được. Thử lại sau ít phút.`}
            </p>
          )}
        </form>
      )}
    </LinkPageShell>
  );
};
