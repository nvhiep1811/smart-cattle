import React, { useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { ApiError } from '../../../api/http';
import { useAuth } from '../../../hooks/useAuth';
import { useLanguage } from '../../../hooks/useLanguage';
import { Eye, EyeOff, LogIn } from 'lucide-react';

interface LoginFormProps {
  onSwitchToRegister: () => void;
  isDark?: boolean;
}

export const LoginForm: React.FC<LoginFormProps> = ({ onSwitchToRegister, isDark = false }) => {
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [rememberMe, setRememberMe] = useState(true);
  const [isLoading, setIsLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const { login } = useAuth();
  const { t } = useLanguage();
  const navigate = useNavigate();
  const location = useLocation();
  const from =
    (location.state as { from?: { pathname?: string } } | null)?.from?.pathname ?? '/app';

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setIsLoading(true);
    try {
      await login(email.trim(), password, rememberMe);
      navigate(from, { replace: true });
    } catch (err) {
      setError(
        err instanceof ApiError && (err.status === 401 || err.code === 'INVALID_CREDENTIALS')
          ? t('loginInvalid')
          : err instanceof ApiError && err.status === 429
            ? t('loginRateLimited')
            : t('loginFailed'),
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
          className={`text-2xl sm:text-3xl font-bold tracking-tight ${isDark ? 'text-white' : 'text-[#111827]'}`}
        >
          {t('loginWelcome')}
        </h1>
        <p
          className={`text-xs sm:text-sm mt-2.5 max-w-sm mx-auto leading-relaxed ${isDark ? 'text-zinc-400' : 'text-zinc-500'}`}
        >
          {t('loginSub')}
        </p>
      </div>

      {/* Form Đăng Nhập Chuẩn */}
      <form onSubmit={handleSubmit} className="space-y-4">
        {/* Email Input */}
        <div>
          <label
            className={`block text-xs font-bold mb-1.5 ${isDark ? 'text-zinc-300' : 'text-zinc-700'}`}
          >
            {t('emailLabel')}
          </label>
          <input
            type="text"
            autoComplete="username"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            required
            placeholder={t('emailPlaceholder')}
            className={`w-full px-4 py-3.5 rounded-2xl text-xs sm:text-sm font-medium focus:outline-none focus:ring-2 focus:ring-[#00875a] transition-all ${
              isDark
                ? 'bg-zinc-900 border border-zinc-700 text-white placeholder-zinc-500'
                : 'bg-zinc-50 border border-zinc-200 text-[#111827] placeholder-zinc-400 focus:bg-white'
            }`}
          />
        </div>

        {/* Password Input */}
        <div>
          <label
            className={`block text-xs font-bold mb-1.5 ${isDark ? 'text-zinc-300' : 'text-zinc-700'}`}
          >
            {t('passwordLabel')}
          </label>
          <div className="relative">
            <input
              type={showPassword ? 'text' : 'password'}
              autoComplete="current-password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              required
              placeholder="••••••••"
              className={`w-full pl-4 pr-11 py-3.5 rounded-2xl text-xs sm:text-sm font-medium focus:outline-none focus:ring-2 focus:ring-[#00875a] transition-all ${
                isDark
                  ? 'bg-zinc-900 border border-zinc-700 text-white placeholder-zinc-500'
                  : 'bg-zinc-50 border border-zinc-200 text-[#111827] placeholder-zinc-400 focus:bg-white'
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
              className="rounded border-zinc-300 text-[#00875a] focus:ring-[#00875a] cursor-pointer"
            />
            <span>{t('rememberMe')}</span>
          </label>
          <a
            href="#forgot"
            onClick={(e) => e.preventDefault()}
            className="text-[#00875a] font-semibold hover:underline"
          >
            {t('forgotPassword')}
          </a>
        </div>

        {error && (
          <p role="alert" className="text-xs sm:text-sm font-medium text-rose-600">
            {error}
          </p>
        )}

        {/* Nút Đăng Nhập bình thường (Màu đen #111827) */}
        <div className="pt-2">
          <button
            type="submit"
            disabled={isLoading}
            className="w-full py-3.5 px-4 rounded-2xl bg-[#111827] hover:bg-black text-white font-bold text-xs sm:text-sm flex items-center justify-center gap-2 shadow-md transition-all cursor-pointer active:scale-[0.98]"
          >
            <LogIn className="w-4 h-4" />
            <span>{isLoading ? t('loggingIn') : t('loginBtn')}</span>
          </button>
        </div>
      </form>

      {/* Footer Link chuyển sang Đăng ký */}
      <div className="mt-8 text-center">
        <p className={`text-xs sm:text-sm ${isDark ? 'text-zinc-400' : 'text-zinc-500'}`}>
          {t('noAccount')}{' '}
          <button
            type="button"
            onClick={onSwitchToRegister}
            className="font-bold text-[#00875a] hover:underline cursor-pointer ml-1"
          >
            {t('registerNow')}
          </button>
        </p>
      </div>
    </div>
  );
};
