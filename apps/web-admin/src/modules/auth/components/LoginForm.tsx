import { useLingui } from '@lingui/react/macro';
import React, { useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { ApiError } from '../../../api/http';
import { useAuth } from '../../../hooks/useAuth';
import { NotOwnerError } from '../../../contexts/ownerOnly';
import { CheckCircle2, Eye, EyeOff, Fingerprint, LogIn } from 'lucide-react';
import { passkeyCancelled, passkeysSupported } from '../../../api/passkeyApi';

interface LoginLocationState {
  from?: { pathname?: string; search?: string };
  notice?: 'password_changed';
  prefillIdentifier?: string;
}

interface LoginFormProps {
  onSwitchToRegister: () => void;
  isDark?: boolean;
}

export const LoginForm: React.FC<LoginFormProps> = ({ onSwitchToRegister, isDark = false }) => {
  const location = useLocation();
  const routeState = (location.state as LoginLocationState | null) ?? null;
  const passwordChangedNotice = routeState?.notice === 'password_changed';
  const [email, setEmail] = useState(() => routeState?.prefillIdentifier ?? '');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [rememberMe, setRememberMe] = useState(true);
  const [isLoading, setIsLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const { login, loginPasskey } = useAuth();
  const { t } = useLingui();
  const navigate = useNavigate();
  const rawFrom = routeState?.from;
  const candidateFrom = rawFrom?.pathname
    ? `${rawFrom.pathname}${rawFrom.search ?? ''}`
    : '/app';
  const from =
    candidateFrom.startsWith('/') &&
    !candidateFrom.startsWith('//') &&
    !candidateFrom.startsWith('/login')
      ? candidateFrom
      : '/app';

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setIsLoading(true);
    try {
      await login(email.trim(), password, rememberMe);
      navigate(from, { replace: true });
    } catch (err) {
      setError(
        err instanceof NotOwnerError
          ? notOwnerText
          : err instanceof ApiError && (err.status === 401 || err.code === 'INVALID_CREDENTIALS')
            ? t`Sai tên đăng nhập hoặc mật khẩu.`
            : err instanceof ApiError && err.status === 429
              ? t`Bạn thử quá nhiều lần. Đợi vài phút (tối đa 15 phút) rồi thử lại.`
              : t`Không đăng nhập được, vui lòng thử lại.`,
      );
    } finally {
      setIsLoading(false);
    }
  };

  const notOwnerText = t`Tài khoản nhân viên không đăng nhập ở web. Hãy dùng app SmartCattle trên điện thoại; web chỉ dành cho chủ trại.`;

  // Passkey: the name typed above narrows the browser's prompt to that account; empty lets the device offer its keys.
  const handlePasskey = async () => {
    setError(null);
    setIsLoading(true);
    try {
      await loginPasskey(email.trim() || undefined, rememberMe);
      navigate(from, { replace: true });
    } catch (err) {
      if (passkeyCancelled(err)) return;
      setError(
        err instanceof NotOwnerError
          ? notOwnerText
          : err instanceof ApiError && err.status === 429
            ? t`Bạn thử quá nhiều lần. Đợi vài phút (tối đa 15 phút) rồi thử lại.`
            : err instanceof ApiError && err.status < 500
              ? t`Passkey này không đăng nhập được. Hãy đăng nhập bằng mật khẩu.`
              : t`Không đăng nhập được, vui lòng thử lại.`,
      );
    } finally {
      setIsLoading(false);
    }
  };

  return (
    <div className="w-full max-w-sm sm:max-w-md mx-auto flex flex-col justify-center">
      {/* Tiêu đề chính (Chuẩn Apple Human Interface Guidelines: font-bold, thanh thoát, dấu tiếng Việt sắc nét) */}
      <div className="text-center mb-8">
        <h1
          className={`text-2xl sm:text-3xl font-bold tracking-tight ${isDark ? 'text-white' : 'text-mkt-ink'}`}
        >
          {t`Chào Mừng!`}
        </h1>
        <p
          className={`text-xs sm:text-sm mt-2.5 max-w-sm mx-auto leading-relaxed ${isDark ? 'text-zinc-400' : 'text-zinc-500'}`}
        >
          {t`Nhập thông tin tài khoản để truy cập không gian quản lý trang trại của bạn.`}
        </p>
      </div>

      {/* Form Đăng Nhập Chuẩn */}
      {passwordChangedNotice && (
        <div
          role="status"
          className={`mb-4 flex items-start gap-2.5 rounded-2xl border px-4 py-3 text-xs sm:text-sm font-medium leading-relaxed ${
            isDark
              ? 'border-emerald-500/30 bg-emerald-500/12 text-emerald-200'
              : 'border-emerald-600/20 bg-emerald-50 text-emerald-900'
          }`}
        >
          <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-[#00875a]" aria-hidden />
          <span>{t`Đổi mật khẩu thành công. Đăng nhập lại bằng mật khẩu mới để tiếp tục.`}</span>
        </div>
      )}
      <form onSubmit={handleSubmit} className="space-y-4">
        {/* Email Input */}
        <div>
          <label
            className={`block text-xs font-bold mb-1.5 ${isDark ? 'text-zinc-300' : 'text-zinc-700'}`}
          >
            {t`Email hoặc tên đăng nhập`}
          </label>
          <input
            type="text"
            autoComplete="username"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            required
            placeholder={t`Nhập email hoặc tên đăng nhập`}
            className={`w-full px-4 py-3.5 rounded-2xl text-xs sm:text-sm font-medium focus:outline-none focus:ring-2 focus:ring-mkt-green transition-all ${
              isDark
                ? 'bg-zinc-900 border border-zinc-700 text-white placeholder-zinc-500'
                : 'bg-zinc-50 border border-zinc-200 text-mkt-ink placeholder-zinc-400 focus:bg-white'
            }`}
          />
        </div>

        {/* Password Input */}
        <div>
          <label
            className={`block text-xs font-bold mb-1.5 ${isDark ? 'text-zinc-300' : 'text-zinc-700'}`}
          >
            {t`Mật khẩu`}
          </label>
          <div className="relative">
            <input
              type={showPassword ? 'text' : 'password'}
              autoComplete="current-password"
              autoFocus={passwordChangedNotice && Boolean(email)}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              required
              placeholder={t`Nhập mật khẩu`}
              className={`w-full pl-4 pr-11 py-3.5 rounded-2xl text-xs sm:text-sm font-medium focus:outline-none focus:ring-2 focus:ring-mkt-green transition-all ${
                isDark
                  ? 'bg-zinc-900 border border-zinc-700 text-white placeholder-zinc-500'
                  : 'bg-zinc-50 border border-zinc-200 text-mkt-ink placeholder-zinc-400 focus:bg-white'
              }`}
            />
            <button
              type="button"
              onClick={() => setShowPassword(!showPassword)}
              className="absolute right-3.5 top-1/2 -translate-y-1/2 text-zinc-400 hover:text-zinc-600 cursor-pointer p-1"
            >
              {showPassword ? <EyeOff className="w-4 h-4" /> : <Eye className="w-4 h-4" />}
            </button>
          </div>
        </div>

        {/* Remember me & Forgot password */}
        <div className="flex items-center justify-between text-xs sm:text-sm pt-0.5">
          <label
            className={`flex items-center gap-2 cursor-pointer select-none ${isDark ? 'text-zinc-400' : 'text-zinc-600'}`}
          >
            <input
              type="checkbox"
              checked={rememberMe}
              onChange={(e) => setRememberMe(e.target.checked)}
              className="rounded border-zinc-300 text-mkt-green focus:ring-mkt-green cursor-pointer"
            />
            <span>{t`Ghi nhớ`}</span>
          </label>
          <Link to="/forgot-password" className="text-mkt-green font-semibold hover:underline">
            {t`Quên mật khẩu?`}
          </Link>
        </div>

        {error && (
          <p role="alert" className="text-xs sm:text-sm font-medium text-rose-600">
            {error}
          </p>
        )}

        {/* Nút Đăng Nhập bình thường (màu mkt-ink) */}
        <div className="pt-2">
          <button
            type="submit"
            disabled={isLoading}
            className="w-full py-3.5 px-4 rounded-2xl bg-mkt-ink hover:bg-black text-white font-bold text-xs sm:text-sm flex items-center justify-center gap-2 shadow-md transition-all cursor-pointer active:scale-[0.98]"
          >
            <LogIn className="w-4 h-4" />
            <span>{isLoading ? t`Đang đăng nhập...` : t`Đăng Nhập`}</span>
          </button>
          {passkeysSupported() && (
            <button
              type="button"
              disabled={isLoading}
              onClick={handlePasskey}
              className={`mt-3 w-full py-3.5 px-4 rounded-2xl font-bold text-xs sm:text-sm flex items-center justify-center gap-2 transition-all cursor-pointer active:scale-[0.98] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-mkt-green ${
                isDark
                  ? 'bg-zinc-900 border border-zinc-700 text-white hover:bg-zinc-800'
                  : 'bg-white border border-zinc-200 text-mkt-ink hover:bg-zinc-50'
              }`}
            >
              <Fingerprint className="w-4 h-4" aria-hidden />
              <span>{t`Đăng nhập bằng Passkey`}</span>
            </button>
          )}
        </div>
      </form>

      {/* Footer Link chuyển sang Đăng ký */}
      <div className="mt-8 text-center">
        <p className={`text-xs sm:text-sm ${isDark ? 'text-zinc-400' : 'text-zinc-500'}`}>
          {t`Chưa có tài khoản trang trại?`}{' '}
          <button
            type="button"
            onClick={onSwitchToRegister}
            className="font-bold text-mkt-green hover:underline cursor-pointer ml-1"
          >
            {t`Đăng ký ngay`}
          </button>
        </p>
      </div>
    </div>
  );
};
