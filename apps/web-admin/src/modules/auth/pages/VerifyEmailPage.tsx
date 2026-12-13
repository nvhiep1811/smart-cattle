import { useLingui } from '@lingui/react/macro';
import React, { useEffect, useRef, useState } from 'react';
import { ArrowLeftRight, Eye, EyeOff, Check, Loader2, MailWarning } from 'lucide-react';
import { Link, useNavigate } from 'react-router-dom';
import { evaluateNewPassword } from '@/utils/passwordRules';
import {
  previewFarmEmail,
  type RegistrationReview,
  resendFarmEmail,
  takeHashToken,
} from '@/api/authApi';
import { ApiError } from '@/api/http';
import { useAuth } from '@/hooks/useAuth';
import { LinkPageIcon, LinkPageShell } from '../components/LinkPageShell';

// Opened from the registration email: {APP_PUBLIC_WEB_ORIGIN}/verify-email#token=...
// Confirming creates the owner, farm and subscription and returns a session (core-email-module-handoff.md).

type Phase = 'idle' | 'review' | 'unavailable' | 'checking' | 'done' | 'invalid';

export const VerifyEmailPage: React.FC = () => {
  const { t } = useLingui();
  const { confirmEmail, isAuthenticated, isLoading, apiUser } = useAuth();
  const navigate = useNavigate();
  const [token] = useState(takeHashToken);
  const [phase, setPhase] = useState<Phase>(token ? 'idle' : 'invalid');
  const [rateLimited, setRateLimited] = useState(false);
  const [email, setEmail] = useState('');
  const [resend, setResend] = useState<'idle' | 'sending' | 'sent' | 'error'>('idle');
  const [review, setReview] = useState<RegistrationReview | null>(null);
  const [switchAccount, setSwitchAccount] = useState(false);
  const [password, setPassword] = useState('');
  const [confirmation, setConfirmation] = useState('');
  const [showConfirmation, setShowConfirmation] = useState(false);
  const [confirmationBlurred, setConfirmationBlurred] = useState(false);
  const [showPassword, setShowPassword] = useState(false);
  const [accepted, setAccepted] = useState(false);
  const [failed, setFailed] = useState(false);
  const submitting = useRef(false);

  useEffect(() => {
    if (!token || isLoading || (isAuthenticated && !switchAccount) || phase !== 'idle') return;
    let stale = false;
    previewFarmEmail(token)
      .then((details) => {
        if (stale) return;
        setReview(details);
        setPhase('review');
      })
      .catch((err) => {
        if (stale) return;
        setRateLimited(err instanceof ApiError && err.status === 429);
        setPhase(err instanceof ApiError && err.status < 500 ? 'invalid' : 'unavailable');
      });
    return () => {
      stale = true;
    };
  }, [token, isLoading, isAuthenticated, switchAccount, phase]);

  useEffect(() => {
    if (phase !== 'done') return;
    const timer = window.setTimeout(() => navigate('/app', { replace: true }), 1200);
    return () => window.clearTimeout(timer);
  }, [phase, navigate]);

  const checks = evaluateNewPassword(password, confirmation);
  const mismatch =
    confirmation.length > 0 &&
    !checks.matchesConfirm &&
    (confirmationBlurred || confirmation.length >= password.length);
  const canConfirm = accepted && checks.valid;
  const submit = async (event: React.FormEvent) => {
    event.preventDefault();
    if (!token || !review || !canConfirm || submitting.current) return;
    submitting.current = true;
    setPhase('checking');
    try {
      await confirmEmail(token, password, accepted);
      setPassword('');
      setConfirmation('');
      setPhase('done');
    } catch (err) {
      submitting.current = false;
      setShowPassword(false);
      setShowConfirmation(false);
      if (err instanceof ApiError && [400, 409, 410, 429].includes(err.status)) {
        setRateLimited(err.status === 429);
        setPhase('invalid');
      } else {
        setFailed(true);
        setPhase('review');
      }
    }
  };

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

  if (phase === 'idle' && !isLoading && isAuthenticated && !switchAccount) {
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
          {t`Sau khi xác nhận đăng ký, bạn sẽ chuyển sang tài khoản mới.`}
        </p>
        <div className="mt-5 flex flex-col gap-2.5">
          <button
            type="button"
            onClick={() => setSwitchAccount(true)}
            className="h-11 cursor-pointer rounded-xl border-0 bg-brand text-sm font-bold text-on-brand hover:bg-brand-hover"
          >
            {t`Tiếp tục`}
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

  if (phase === 'unavailable') {
    return (
      <LinkPageShell>
        <p role="alert">{t`Chưa tải được thông tin đăng ký.`}</p>
        <button
          type="button"
          className="h-11 font-bold text-brand-ink"
          onClick={() => setPhase('idle')}
        >{t`Thử lại`}</button>
      </LinkPageShell>
    );
  }

  if (phase === 'review' && review) {
    return (
      <LinkPageShell>
        <h1 className="m-0 text-xl font-black">{t`Xác nhận đăng ký`}</h1>
        <p className="text-sm text-ink-muted">{t`Chỉ tiếp tục nếu bạn đã đăng ký và thông tin dưới đây chính xác.`}</p>
        <div className="break-words rounded-xl bg-surface-sunken p-3 text-left text-sm [overflow-wrap:anywhere]">
          <strong>{review.farmName}</strong>
          <div>{[review.displayName, review.username].filter(Boolean).join(' · ')}</div>
          <div>{review.email}</div>
          <div>{review.phone}</div>
          <div>
            {[review.address, review.provinceCode, review.countryCode].filter(Boolean).join(', ')}
          </div>
          {review.herdSize && (
            <div>
              {review.herdSize === 'UNDER_50'
                ? t`Dưới 50 con`
                : review.herdSize === 'OVER_200'
                  ? t`Trên 200 con`
                  : t`Từ 50 đến 200 con`}
            </div>
          )}
        </div>
        <form className="mt-4 flex flex-col gap-3 text-left text-sm" onSubmit={submit}>
          <label htmlFor="new-password">
            {t`Mật khẩu`} · {t`ít nhất 8 ký tự`}
          </label>
          <div className="relative">
            <input
              id="new-password"
              type={showPassword ? 'text' : 'password'}
              autoComplete="new-password"
              required
              minLength={8}
              maxLength={72}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              className="h-11 w-full rounded-xl border border-line-strong bg-surface pl-3 pr-12 text-ink"
            />
            <button
              type="button"
              className="absolute right-0 top-0 h-11 w-11"
              onClick={() => setShowPassword(!showPassword)}
              aria-label={showPassword ? t`Ẩn mật khẩu` : t`Hiện mật khẩu`}
            >
              {showPassword ? (
                <EyeOff className="mx-auto h-4 w-4" />
              ) : (
                <Eye className="mx-auto h-4 w-4" />
              )}
            </button>
          </div>
          {password && (!checks.withinByteLimit || !checks.longEnough) && (
            <span role="alert" className="text-danger">
              {!checks.withinByteLimit
                ? t`Mật khẩu quá dài, vui lòng rút ngắn bớt.`
                : t`Mật khẩu cần ít nhất 8 ký tự (không chỉ gồm khoảng trắng).`}
            </span>
          )}
          <label htmlFor="confirm-password">{t`Nhập lại mật khẩu`}</label>
          <div className="relative">
            <input
              id="confirm-password"
              type={showConfirmation ? 'text' : 'password'}
              autoComplete="new-password"
              required
              maxLength={72}
              value={confirmation}
              onChange={(e) => setConfirmation(e.target.value)}
              onBlur={() => setConfirmationBlurred(true)}
              aria-invalid={mismatch}
              aria-describedby={mismatch ? 'password-mismatch' : undefined}
              className="h-11 w-full rounded-xl border border-line-strong bg-surface pl-3 pr-12 text-ink aria-invalid:border-danger"
            />
            <button
              type="button"
              className="absolute right-0 top-0 h-11 w-11"
              onClick={() => setShowConfirmation((visible) => !visible)}
              aria-controls="confirm-password"
              aria-label={showConfirmation ? t`Ẩn mật khẩu` : t`Hiện mật khẩu`}
            >
              {showConfirmation ? (
                <EyeOff className="mx-auto h-4 w-4" />
              ) : (
                <Eye className="mx-auto h-4 w-4" />
              )}
            </button>
          </div>
          {mismatch && (
            <span id="password-mismatch" role="alert" className="text-danger">
              {t`Mật khẩu nhập lại chưa khớp.`}
            </span>
          )}
          <label className="flex items-start gap-2">
            <input
              type="checkbox"
              required
              checked={accepted}
              onChange={(e) => setAccepted(e.target.checked)}
            />
            <span>
              {t`Tôi đồng ý với`}{' '}
              <Link className="underline" target="_blank" to="/terms">{t`Điều khoản sử dụng`}</Link>{' '}
              {t`và`}{' '}
              <Link
                className="underline"
                target="_blank"
                to="/privacy"
              >{t`Chính sách bảo mật`}</Link>
            </span>
          </label>
          {failed && (
            <p
              role="alert"
              className="text-danger"
            >{t`Không tạo được trang trại, vui lòng thử lại.`}</p>
          )}
          <button
            type="submit"
            disabled={!canConfirm}
            className="min-h-11 rounded-xl bg-brand font-bold text-on-brand disabled:opacity-60"
          >{t`Xác nhận đăng ký`}</button>
        </form>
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
          {phase === 'checking' && t`SmartCattle đang tạo trang trại của bạn.`}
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
