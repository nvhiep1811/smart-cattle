import { i18n } from '@lingui/core';
import { msg } from '@lingui/core/macro';
import { useLingui, Trans } from '@lingui/react/macro';
import React, { useEffect, useState } from 'react';
import { Input } from '@/components/ui/Input';
import { Check, Eye, EyeOff, KeyRound, LinkIcon, ScanQrCode, Smartphone } from 'lucide-react';
import {
  acceptWorkerActivation,
  acceptWorkerInvitation,
  previewWorkerActivation,
  takeHashSecrets,
  type WorkerActivationPreview,
} from '@/api/authApi';
import { ApiError } from '@/api/http';
import { LinkPageIcon, LinkPageShell } from '../components/LinkPageShell';

// Opened from the invitation email ({APP_PUBLIC_WEB_ORIGIN}/worker-invitation#token=...) or by scanning the
// activation QR (#code=...); with neither, the worker can type the code. Contract:
// docs/api/openapi-farm-workers-v1.yaml. The worker chooses the password here, then signs in to the
// SmartCattle field app; no session is created.

const MIN = 8;
/** The server caps passwords at 72 UTF-8 bytes (bcrypt); Vietnamese letters take 2–3 bytes each. */
const MAX_BYTES = 72;
const bytes = (value: string) => new TextEncoder().encode(value).length;

type Phase = 'enter' | 'checking' | 'form' | 'done' | 'invalid';

const previewError = (err: unknown) =>
  i18n._(
    err instanceof ApiError && err.status === 400
      ? msg`Mã không đúng hoặc đã hết hạn.`
      : err instanceof ApiError && err.status === 429
        ? msg`Bạn thử quá nhiều lần. Đợi vài phút rồi thử lại.`
        : msg`Không kết nối được máy chủ. Kiểm tra mạng rồi thử lại.`,
  );

/** Shown in groups of four like the owner's screen: "K7QM-4XPA". */
const formatCode = (raw: string) => {
  const clean = raw
    .replace(/[^A-Za-z0-9]/g, '')
    .toUpperCase()
    .slice(0, 8);
  return clean.length > 4 ? `${clean.slice(0, 4)}-${clean.slice(4)}` : clean;
};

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

export const WorkerInvitationPage: React.FC = () => {
  const { t } = useLingui();
  // Read once, then the fragment is removed from the address bar.
  const [secrets] = useState(takeHashSecrets);
  const token = secrets.token;
  const [code, setCode] = useState(secrets.code ?? '');
  const [who, setWho] = useState<WorkerActivationPreview | null>(null);
  const [phase, setPhase] = useState<Phase>(token ? 'form' : secrets.code ? 'checking' : 'enter');
  const [password, setPassword] = useState('');
  const [repeat, setRepeat] = useState('');
  const [show, setShow] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const longEnough = password.length >= MIN;
  const shortEnough = bytes(password) <= MAX_BYTES;
  const matches = password !== '' && password === repeat;
  const canSubmit = longEnough && shortEnough && matches && !busy;

  const check = async (value: string) => {
    setBusy(true);
    setError(null);
    try {
      setWho(await previewWorkerActivation(value));
      setPhase('form');
    } catch (err) {
      setError(previewError(err));
    } finally {
      setBusy(false);
    }
  };

  // A scanned QR is checked once on arrival; a dead code shows the "ask for a new code" screen.
  useEffect(() => {
    if (!secrets.code) return;
    let live = true;
    previewWorkerActivation(secrets.code).then(
      (preview) => {
        if (!live) return;
        setWho(preview);
        setPhase('form');
      },
      (err: unknown) => {
        if (!live) return;
        setPhase(err instanceof ApiError && err.status === 400 ? 'invalid' : 'enter');
        setError(previewError(err));
      },
    );
    return () => {
      live = false;
    };
  }, [secrets.code]);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!(token || who) || !canSubmit) return;
    setBusy(true);
    setError(null);
    try {
      if (token) await acceptWorkerInvitation(token, password);
      else await acceptWorkerActivation(code, password);
      setPhase('done');
    } catch (err) {
      // The password already passed the same rules here, so a 400 means the link is spent or expired.
      if (err instanceof ApiError && err.status === 400) {
        setPhase('invalid');
      } else if (err instanceof ApiError && err.status === 429) {
        setError(t`Bạn thử quá nhiều lần. Đợi vài phút rồi thử lại.`);
      } else {
        setError(t`Không kết nối được máy chủ. Kiểm tra mạng rồi thử lại.`);
      }
    } finally {
      setBusy(false);
    }
  };

  // Named for the translations: "Chào {displayName}", "Tên đăng nhập: {username}".
  const displayName = who?.displayName ?? '';
  const username = who?.username ?? '';
  const farmName = who?.farmName ?? '';

  if (phase === 'invalid') {
    return (
      <LinkPageShell>
        <LinkPageIcon tone="danger">
          <LinkIcon className="h-6 w-6" aria-hidden />
        </LinkPageIcon>
        <h1 className="m-0 text-xl font-black tracking-[-0.02em]">
          {token ? t`Liên kết không còn dùng được` : t`Mã không còn dùng được`}
        </h1>
        <p className="mb-0 mt-2 text-sm leading-6 text-ink-muted">
          {token ? (
            <Trans>
              Liên kết mời chỉ dùng được một lần và hết hạn sau 24 giờ. Nhờ chủ trại mở mục{' '}
              <strong className="text-ink">Nhân viên</strong> và tạo{' '}
              <strong className="text-ink">mã kích hoạt</strong> mới.
            </Trans>
          ) : (
            <Trans>
              Mã kích hoạt chỉ dùng được một lần và hết hạn sau 24 giờ. Nhờ chủ trại mở mục{' '}
              <strong className="text-ink">Nhân viên</strong> và tạo{' '}
              <strong className="text-ink">mã kích hoạt</strong> mới.
            </Trans>
          )}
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
        <h1 className="m-0 text-xl font-black tracking-[-0.02em]">{t`Đã tạo mật khẩu`}</h1>
        <p className="mb-0 mt-2 text-sm leading-6 text-ink-muted">
          {t`Tài khoản của bạn đã sẵn sàng. Đăng nhập ứng dụng SmartCattle trên điện thoại để bắt đầu làm việc.`}
        </p>
        <ol className="mb-0 mt-5 flex list-none flex-col gap-3 rounded-2xl bg-surface-sunken p-4">
          {[
            t`Mở ứng dụng SmartCattle trên điện thoại.`,
            who
              ? t`Đăng nhập bằng tên đăng nhập ${username}.`
              : t`Đăng nhập bằng email đã nhận thư mời này.`,
            t`Nhập mật khẩu vừa tạo và bấm Đăng nhập.`,
          ].map((step, i) => (
            <li key={step} className="flex items-start gap-3 text-sm leading-5 text-ink">
              <span className="flex h-5 w-5 shrink-0 items-center justify-center rounded-full bg-brand text-[11px] font-bold text-on-brand">
                {i + 1}
              </span>
              {step}
            </li>
          ))}
        </ol>
        <p className="mb-0 mt-4 flex items-center gap-2 text-xs text-ink-muted">
          <Smartphone className="h-3.5 w-3.5 shrink-0" aria-hidden />
          {who
            ? t`Có thể đóng trang này. Mã kích hoạt đã hết hiệu lực.`
            : t`Có thể đóng trang này. Liên kết mời đã hết hiệu lực.`}
        </p>
      </LinkPageShell>
    );
  }

  if (phase === 'checking') {
    return (
      <LinkPageShell>
        <LinkPageIcon>
          <ScanQrCode className="h-6 w-6" aria-hidden />
        </LinkPageIcon>
        <h1 className="m-0 text-xl font-black tracking-[-0.02em]">{t`Đang kiểm tra mã…`}</h1>
      </LinkPageShell>
    );
  }

  if (phase === 'enter') {
    return (
      <LinkPageShell>
        <LinkPageIcon>
          <ScanQrCode className="h-6 w-6" aria-hidden />
        </LinkPageIcon>
        <h1 className="m-0 text-xl font-black tracking-[-0.02em]">{t`Nhập mã kích hoạt`}</h1>
        <p className="mb-0 mt-2 text-sm leading-6 text-ink-muted">
          {t`Mã gồm 8 ký tự trên phiếu chủ trại đưa cho bạn.`}
        </p>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void check(code);
          }}
          className="mt-6 flex flex-col gap-4"
        >
          <input
            aria-label={t`Mã kích hoạt`}
            value={formatCode(code)}
            onChange={(e) => setCode(e.target.value.replace(/[^A-Za-z0-9]/g, '').slice(0, 8))}
            autoFocus
            autoComplete="one-time-code"
            autoCapitalize="characters"
            spellCheck={false}
            placeholder="XXXX-XXXX"
            className="h-14 w-full rounded-xl border border-line-strong bg-surface text-center font-mono text-2xl font-bold tracking-[0.12em] text-ink placeholder:text-ink-placeholder focus:border-focus focus:outline-none focus:ring-2 focus:ring-focus/25"
          />
          {error && (
            <p role="alert" className="m-0 text-xs font-semibold text-danger">
              {error}
            </p>
          )}
          <button
            type="submit"
            disabled={code.length !== 8 || busy}
            className="h-11 cursor-pointer rounded-xl bg-brand text-sm font-bold text-on-brand hover:enabled:bg-brand-hover focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus disabled:cursor-not-allowed disabled:opacity-50"
          >
            {busy ? t`Đang kiểm tra…` : t`Tiếp tục`}
          </button>
        </form>
      </LinkPageShell>
    );
  }

  return (
    <LinkPageShell>
      <LinkPageIcon>
        <KeyRound className="h-6 w-6" aria-hidden />
      </LinkPageIcon>
      <h1 className="m-0 text-xl font-black tracking-[-0.02em]">
        {who ? t`Chào ${displayName}` : t`Tạo mật khẩu đăng nhập`}
      </h1>
      <p className="mb-0 mt-2 text-sm leading-6 text-ink-muted">
        {who ? (
          <>
            <Trans>
              Bạn làm việc tại <strong className="text-ink">{farmName}</strong>. Tên đăng nhập:{' '}
              <strong className="font-mono text-ink">{username}</strong>. Đặt mật khẩu để đăng nhập
              ứng dụng trên điện thoại.
            </Trans>
          </>
        ) : (
          t`Bạn được mời làm việc tại một trang trại trên SmartCattle. Đặt mật khẩu để đăng nhập ứng dụng trên điện thoại.`
        )}
      </p>
      <form onSubmit={(e) => void submit(e)} className="mt-6 flex flex-col gap-4">
        <div className="flex flex-col gap-1.5">
          <label htmlFor="invite-password" className="text-xs font-bold text-ink">
            {t`Mật khẩu mới`}
          </label>
          <div className="relative">
            <Input
              id="invite-password"
              className="pr-11"
              type={show ? 'text' : 'password'}
              autoComplete="new-password"
              autoFocus
              value={password}
              placeholder={t`Nhập mật khẩu mới`}
              onChange={(e) => setPassword(e.target.value)}
            />
            <button
              type="button"
              onClick={() => setShow((v) => !v)}
              aria-label={show ? t`Ẩn mật khẩu` : t`Hiện mật khẩu`}
              className="absolute right-1.5 top-1/2 flex h-8 w-8 -translate-y-1/2 cursor-pointer items-center justify-center rounded-lg text-ink-muted hover:bg-surface-sunken hover:text-ink"
            >
              {show ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
            </button>
          </div>
        </div>
        <div className="flex flex-col gap-1.5">
          <label htmlFor="invite-repeat" className="text-xs font-bold text-ink">
            {t`Nhập lại mật khẩu`}
          </label>
          <Input
            id="invite-repeat"
            type={show ? 'text' : 'password'}
            autoComplete="new-password"
            value={repeat}
            placeholder={t`Nhập lại mật khẩu`}
            onChange={(e) => setRepeat(e.target.value)}
          />
        </div>
        <ul className="m-0 flex list-none flex-col gap-1.5 p-0" aria-label={t`Yêu cầu mật khẩu`}>
          <Rule ok={longEnough}>{t`Từ ${MIN} ký tự trở lên`}</Rule>
          {!shortEnough && <Rule ok={false}>{t`Mật khẩu quá dài, hãy rút ngắn lại`}</Rule>}
          <Rule ok={matches}>{t`Hai lần nhập giống nhau`}</Rule>
        </ul>
        {error && (
          <p role="alert" className="m-0 text-xs font-semibold text-danger">
            {error}
          </p>
        )}
        <button
          type="submit"
          disabled={!canSubmit}
          className="h-11 cursor-pointer rounded-xl bg-brand text-sm font-bold text-on-brand hover:enabled:bg-brand-hover focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus disabled:cursor-not-allowed disabled:opacity-50"
        >
          {busy ? t`Đang tạo…` : t`Tạo mật khẩu`}
        </button>
      </form>
    </LinkPageShell>
  );
};
