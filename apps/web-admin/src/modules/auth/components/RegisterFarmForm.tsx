import React, { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { ApiError } from '../../../api/http';

/** Onboarding needs a username ([A-Za-z0-9_.-]{3,50}); derive it from the email's local part. */
const usernameFromEmail = (email: string) => {
  const base = email
    .trim()
    .split('@')[0]
    .replace(/[^A-Za-z0-9_.-]/g, '')
    .slice(0, 50);
  return base.length >= 3 ? base : `${base}_farm`.slice(0, 50);
};
import { useAuth } from '../../../hooks/useAuth';
import { useLanguage } from '../../../hooks/useLanguage';
import { ArrowRight, Eye, EyeOff } from 'lucide-react';

interface RegisterFarmFormProps {
  onSwitchToLogin: () => void;
  isDark?: boolean;
}

export const RegisterFarmForm: React.FC<RegisterFarmFormProps> = ({
  onSwitchToLogin,
  isDark = false,
}) => {
  const [farmName, setFarmName] = useState('');
  const [ownerName, setOwnerName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [isLoading, setIsLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const { register } = useAuth();
  const { t } = useLanguage();
  const navigate = useNavigate();

  const handleRegister = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setIsLoading(true);
    try {
      await register({
        username: usernameFromEmail(email),
        email: email.trim(),
        password,
        displayName: ownerName.trim() || undefined,
        farmName: farmName.trim(),
      });
      navigate('/app', { replace: true });
    } catch (err) {
      setError(
        err instanceof ApiError && err.status === 409
          ? t('registerTaken')
          : err instanceof ApiError && err.status === 400
            ? t('registerInvalid')
            : t('registerFailed'),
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
          {t('registerWelcome')}
        </h1>
        <p
          className={`text-xs sm:text-sm mt-2.5 max-w-sm mx-auto leading-relaxed ${isDark ? 'text-zinc-400' : 'text-zinc-500'}`}
        >
          {t('registerSub')}
        </p>
      </div>

      {/* Form Đăng Ký Chuẩn */}
      <form onSubmit={handleRegister} className="space-y-4">
        <div>
          <label
            className={`block text-xs font-bold mb-1.5 ${isDark ? 'text-zinc-300' : 'text-zinc-700'}`}
          >
            {t('farmNameLabel')}
          </label>
          <input
            type="text"
            value={farmName}
            onChange={(e) => setFarmName(e.target.value)}
            required
            placeholder={t('farmNamePlaceholder')}
            className={`w-full px-4 py-3.5 rounded-2xl text-xs sm:text-sm font-medium focus:outline-none focus:ring-2 focus:ring-[#00875a] transition-all ${
              isDark
                ? 'bg-zinc-900 border border-zinc-700 text-white placeholder-zinc-500'
                : 'bg-zinc-50 border border-zinc-200 text-[#111827] placeholder-zinc-400 focus:bg-white'
            }`}
          />
        </div>

        <div>
          <label
            className={`block text-xs font-bold mb-1.5 ${isDark ? 'text-zinc-300' : 'text-zinc-700'}`}
          >
            {t('ownerNameLabel')}
          </label>
          <input
            type="text"
            value={ownerName}
            onChange={(e) => setOwnerName(e.target.value)}
            required
            placeholder={t('ownerNamePlaceholder')}
            className={`w-full px-4 py-3.5 rounded-2xl text-xs sm:text-sm font-medium focus:outline-none focus:ring-2 focus:ring-[#00875a] transition-all ${
              isDark
                ? 'bg-zinc-900 border border-zinc-700 text-white placeholder-zinc-500'
                : 'bg-zinc-50 border border-zinc-200 text-[#111827] placeholder-zinc-400 focus:bg-white'
            }`}
          />
        </div>

        <div>
          <label
            className={`block text-xs font-bold mb-1.5 ${isDark ? 'text-zinc-300' : 'text-zinc-700'}`}
          >
            {t('emailLabel')}
          </label>
          <input
            type="email"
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

        <div>
          <label
            className={`block text-xs font-bold mb-1.5 ${isDark ? 'text-zinc-300' : 'text-zinc-700'}`}
          >
            {t('passwordLabel')}
          </label>
          <div className="relative">
            <input
              type={showPassword ? 'text' : 'password'}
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

        {/* Nút Đăng Ký bình thường (Màu xanh ngọc #00875a) */}
        {error && (
          <p role="alert" className="text-xs sm:text-sm font-medium text-rose-600">
            {error}
          </p>
        )}

        <div className="pt-2">
          <button
            type="submit"
            disabled={isLoading}
            className="w-full py-3.5 px-4 rounded-2xl bg-[#00875a] hover:bg-[#00704a] text-white font-bold text-xs sm:text-sm flex items-center justify-center gap-2 shadow-md transition-all cursor-pointer active:scale-[0.98]"
          >
            <span>{isLoading ? t('creating') : t('registerBtn')}</span>
            <ArrowRight className="w-4 h-4" />
          </button>
        </div>
      </form>

      {/* Footer Link chuyển sang Đăng nhập */}
      <div className="mt-8 text-center">
        <p className={`text-xs sm:text-sm ${isDark ? 'text-zinc-400' : 'text-zinc-500'}`}>
          {t('haveAccount')}{' '}
          <button
            type="button"
            onClick={onSwitchToLogin}
            className="font-bold text-[#00875a] hover:underline cursor-pointer ml-1"
          >
            {t('loginNow')}
          </button>
        </p>
      </div>
    </div>
  );
};
