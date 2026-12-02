import { useLingui } from '@lingui/react/macro';
import React, { useId, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { ApiError } from '../../../api/http';
import { resendFarmEmail, type HerdSize } from '../../../api/authApi';
import { useProvinceNames } from '../../../hooks/queries/tenant/useMyFarms';
import { useAuth } from '../../../hooks/useAuth';
import { useLanguage } from '../../../hooks/useLanguage';
import { ArrowRight, Check, Eye, EyeOff, MailCheck } from 'lucide-react';
import { CodeChip, SearchSelect, type SearchOption, type SearchSection } from './SearchSelect';
import { toE164Phone } from '@/utils/phone';
import { evaluateNewPassword } from '@/utils/passwordRules';
import { countries, dialOf, guessCountry, isE164, toE164 } from '../geo/countries';

/**
 * Onboarding needs a username ([A-Za-z0-9_.-]{3,50}); derive it from the email's local part plus a short
 * random tail, so an@gmail.com and an@yahoo.com do not collide. Owners sign in with their email.
 */
const usernameFromEmail = (email: string) => {
  const base = email
    .trim()
    .split('@')[0]
    .replace(/[^A-Za-z0-9_.-]/g, '')
    .slice(0, 40);
  const tail = Math.random().toString(36).slice(2, 6).padEnd(4, '0');
  return `${base.length >= 3 ? base : `${base}farm`}_${tail}`;
};

const HERD_SIZES: { value: HerdSize; label: string }[] = [
  { value: 'UNDER_50', label: '< 50' },
  { value: 'FROM_50_TO_200', label: '50–200' },
  { value: 'OVER_200', label: '> 200' },
];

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
  const [countryCode, setCountryCode] = useState(guessCountry);
  const [provinceCode, setProvinceCode] = useState('');
  // Outside Vietnam there is no region catalogue yet; the typed state/province goes into the farm address.
  const [region, setRegion] = useState('');
  const [phone, setPhone] = useState('');
  // The calling code follows the country until the person picks one themselves.
  const [dialCountry, setDialCountry] = useState<string | null>(null);
  const [herdSize, setHerdSize] = useState<HerdSize | null>(null);
  const [acceptedTerms, setAcceptedTerms] = useState(false);
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [isLoading, setIsLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // Registration waits for the emailed link; this holds the address it was sent to.
  const [sentTo, setSentTo] = useState<string | null>(null);
  const [resend, setResend] = useState<'idle' | 'sending' | 'sent' | 'error'>('idle');
  const { register } = useAuth();
  const { t } = useLingui();
  const { language } = useLanguage();
  const provinces = useProvinceNames();
  const inVietnam = countryCode === 'VN';
  const dialCode = dialCountry ?? countryCode;

  const countrySections = useMemo<SearchSection[]>(() => {
    const { suggested, all } = countries(language);
    const english =
      language === 'en' ? null : new Map(countries('en').all.map((c) => [c.code, c.name]));
    const option = (c: { code: string; name: string; dial: string }): SearchOption => ({
      value: c.code,
      label: c.name,
      hint: `+${c.dial}`,
      keywords: `${c.code} ${english?.get(c.code) ?? ''}`,
      leading: <CodeChip code={c.code} isDark={isDark} />,
    });
    return [
      { title: t`Gợi ý`, options: suggested.map(option) },
      { title: t`Tất cả quốc gia`, options: all.map(option) },
    ];
  }, [language, isDark, t]);

  // "Thành phố Hà Nội" reads as "Hà Nội · Thành phố", sorted by name the way people look for it.
  const provinceSections = useMemo<SearchSection[]>(() => {
    const collator = new Intl.Collator('vi');
    const options = [...(provinces.data ?? new Map<string, string>())]
      .map(([code, full]): SearchOption => {
        // The catalogue names are Vietnamese ("Thành phố Hà Nội"); only the type word is shown translated.
        const prefix = /^(Thành phố|Tỉnh) /.exec(full);
        const hint = !prefix ? '' : prefix[1] === 'Tỉnh' ? t`Tỉnh` : t`Thành phố`;
        return {
          value: code,
          label: prefix ? full.slice(prefix[0].length) : full,
          hint,
          keywords: full,
        };
      })
      .sort((a, b) => collator.compare(a.label, b.label));
    return [{ options }];
  }, [provinces.data, t]);
  // The layout mounts this form twice (desktop panel and mobile sheet), so ids must be per instance.
  const uid = useId();
  const id = (name: string) => `${uid}-${name}`;

  const handleRegister = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    const e164 = toE164(dialOf(dialCode), phone);
    // A +84 number must also be a Vietnamese mobile or landline (utils/phone, as the server checks).
    if (e164 && (!isE164(e164) || (e164.startsWith('+84') && !toE164Phone(e164, false)))) {
      setError(t`Số điện thoại chưa đúng. Chọn mã vùng rồi nhập số, ví dụ 0912 345 678.`);
      return;
    }
    const passwordChecks = evaluateNewPassword(password, password);
    if (!passwordChecks.longEnough) {
      setError(t`Mật khẩu cần ít nhất 8 ký tự (không chỉ gồm khoảng trắng).`);
      return;
    }
    if (!passwordChecks.withinByteLimit) {
      setError(t`Mật khẩu quá dài, vui lòng rút ngắn bớt.`);
      return;
    }
    setIsLoading(true);
    try {
      await register({
        username: usernameFromEmail(email),
        email: email.trim(),
        password,
        displayName: ownerName.trim() || undefined,
        farmName: farmName.trim(),
        countryCode,
        provinceCode: inVietnam ? provinceCode || null : null,
        address: inVietnam ? undefined : region.trim() || undefined,
        phone: e164,
        herdSize,
        acceptedTerms,
      });
      setSentTo(email.trim());
      setResend('idle');
    } catch (err) {
      setError(
        err instanceof ApiError && err.status === 409
          ? t`Email hoặc tên đăng nhập đã được dùng.`
          : err instanceof ApiError && err.status === 400
            ? t`Thông tin chưa hợp lệ: kiểm tra số điện thoại, mật khẩu cần ít nhất 8 ký tự.`
            : t`Không tạo được trang trại, vui lòng thử lại.`,
      );
    } finally {
      setIsLoading(false);
    }
  };

  const sendAgain = async () => {
    if (!sentTo) return;
    setResend('sending');
    try {
      await resendFarmEmail(sentTo);
      setResend('sent');
    } catch {
      setResend('error');
    }
  };

  const labelClass = `block text-xs font-bold mb-1.5 ${isDark ? 'text-zinc-300' : 'text-zinc-700'}`;
  const fieldClass = `w-full px-4 py-3.5 rounded-2xl text-xs sm:text-sm font-medium focus:outline-none focus:ring-2 focus:ring-mkt-green transition-all ${
    isDark
      ? 'bg-zinc-900 border border-zinc-700 text-white placeholder-zinc-500'
      : 'bg-zinc-50 border border-zinc-200 text-mkt-ink placeholder-zinc-400 focus:bg-white'
  }`;

  if (sentTo) {
    return (
      <div className="w-full max-w-sm sm:max-w-md mx-auto flex flex-col items-center justify-center text-center">
        <div className="mb-6 flex h-14 w-14 items-center justify-center rounded-2xl bg-mkt-green/10 text-mkt-green">
          <MailCheck className="h-7 w-7" aria-hidden />
        </div>
        <h1
          className={`text-2xl sm:text-3xl font-bold tracking-tight ${isDark ? 'text-white' : 'text-mkt-ink'}`}
        >
          {t`Kiểm tra email của bạn`}
        </h1>
        <p className={`mt-3 text-sm leading-relaxed ${isDark ? 'text-zinc-300' : 'text-zinc-600'}`}>
          {t`Chúng tôi đã gửi liên kết xác nhận tới ${sentTo}. Bấm liên kết trong 24 giờ để hoàn tất đăng ký trang trại.`}
        </p>
        <p className={`mt-2 text-xs ${isDark ? 'text-zinc-400' : 'text-zinc-500'}`}>
          {t`Không thấy email? Xem thư mục Spam hoặc gửi lại.`}
        </p>
        <div className="mt-8 flex w-full flex-col gap-2.5">
          <button
            type="button"
            onClick={() => void sendAgain()}
            disabled={resend === 'sending'}
            className="w-full py-3.5 px-4 rounded-2xl bg-mkt-green hover:bg-mkt-green-hover text-white font-bold text-xs sm:text-sm cursor-pointer disabled:cursor-wait disabled:opacity-70"
          >
            {t`Gửi lại email`}
          </button>
          <button
            type="button"
            onClick={() => setSentTo(null)}
            className={`w-full py-3 px-4 rounded-2xl border font-bold text-xs sm:text-sm cursor-pointer ${
              isDark
                ? 'border-zinc-700 text-zinc-200 hover:bg-zinc-900'
                : 'border-zinc-200 text-zinc-700 hover:bg-zinc-50'
            }`}
          >
            {t`Dùng email khác`}
          </button>
        </div>
        {resend === 'sent' && (
          <p role="status" className="mt-4 text-xs font-medium text-mkt-green">
            {t`Đã gửi lại. Liên kết cũ không còn dùng được.`}
          </p>
        )}
        {resend === 'error' && (
          <p role="alert" className="mt-4 text-xs font-medium text-rose-600">
            {t`Không tạo được trang trại, vui lòng thử lại.`}
          </p>
        )}
      </div>
    );
  }

  return (
    <div className="w-full max-w-sm sm:max-w-md mx-auto flex flex-col justify-center">
      {/* Tiêu đề chính (Chuẩn Apple Human Interface Guidelines: font-bold, thanh thoát, dấu tiếng Việt sắc nét) */}
      <div className="text-center mb-6">
        <h1
          className={`text-2xl sm:text-3xl font-bold tracking-tight ${isDark ? 'text-white' : 'text-mkt-ink'}`}
        >
          {t`Tạo Trang Trại Mới`}
        </h1>
        <p
          className={`text-xs sm:text-sm mt-2.5 max-w-sm mx-auto leading-relaxed ${isDark ? 'text-zinc-400' : 'text-zinc-500'}`}
        >
          {t`Miễn phí với gói Thường, nâng gói khi cần.`}
        </p>
      </div>

      <form onSubmit={handleRegister} className="space-y-4">
        <div>
          <label htmlFor={id('farm')} className={labelClass}>
            {t`Tên trang trại`}
          </label>
          <input
            id={id('farm')}
            type="text"
            value={farmName}
            onChange={(e) => setFarmName(e.target.value)}
            required
            maxLength={150}
            autoComplete="organization"
            placeholder={t`Nhập tên trang trại`}
            className={fieldClass}
          />
        </div>

        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <label htmlFor={id('country')} className={labelClass}>
              {t`Quốc gia / khu vực`}
            </label>
            <SearchSelect
              id={id('country')}
              value={countryCode}
              onChange={(code) => {
                setCountryCode(code);
                setProvinceCode('');
              }}
              sections={countrySections}
              placeholder={t`Chọn quốc gia`}
              searchPlaceholder={t`Tìm quốc gia hoặc mã vùng`}
              emptyText={t`Không tìm thấy`}
              isDark={isDark}
              triggerClass={fieldClass}
              menuWidth={320}
              required
            />
          </div>
          <div>
            <label htmlFor={id('province')} className={labelClass}>
              {inVietnam ? t`Tỉnh / thành phố` : t`Bang / tỉnh, thành phố`}
            </label>
            {inVietnam ? (
              <SearchSelect
                id={id('province')}
                value={provinceCode}
                onChange={setProvinceCode}
                sections={provinceSections}
                placeholder={t`Chọn tỉnh / thành phố`}
                searchPlaceholder={t`Tìm tỉnh, thành phố`}
                emptyText={t`Không tìm thấy`}
                isDark={isDark}
                triggerClass={fieldClass}
                menuWidth={320}
                required
              />
            ) : (
              <input
                id={id('province')}
                type="text"
                value={region}
                onChange={(e) => setRegion(e.target.value)}
                required
                maxLength={200}
                autoComplete="address-level1"
                placeholder={t`Nhập tỉnh / thành phố`}
                className={fieldClass}
              />
            )}
          </div>
        </div>

        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <label htmlFor={id('owner')} className={labelClass}>
              {t`Họ tên chủ trại / Quản lý`}
            </label>
            <input
              id={id('owner')}
              type="text"
              value={ownerName}
              onChange={(e) => setOwnerName(e.target.value)}
              required
              maxLength={150}
              autoComplete="name"
              placeholder={t`Nhập họ và tên`}
              className={fieldClass}
            />
          </div>
          <div>
            <label htmlFor={id('phone')} className={labelClass}>
              {t`Số điện thoại`}{' '}
              <span className="font-medium text-zinc-400">· {t`không bắt buộc`}</span>
            </label>
            <div className="flex">
              <div className="w-[92px] shrink-0">
                <SearchSelect
                  aria-label={t`Mã vùng điện thoại`}
                  value={dialCode}
                  onChange={setDialCountry}
                  sections={countrySections}
                  renderValue={(o) => <span className="tabular-nums">{o.hint}</span>}
                  placeholder="+"
                  searchPlaceholder={t`Tìm quốc gia hoặc mã vùng`}
                  emptyText={t`Không tìm thấy`}
                  isDark={isDark}
                  triggerClass={`${fieldClass} !rounded-r-none !px-3 [&>span:first-child]:hidden`}
                  menuWidth={320}
                />
              </div>
              <input
                id={id('phone')}
                type="tel"
                inputMode="tel"
                value={phone}
                onChange={(e) => setPhone(e.target.value)}
                maxLength={20}
                autoComplete="tel-national"
                placeholder={t`Nhập số`}
                className={`${fieldClass} !rounded-l-none -ml-px min-w-0`}
              />
            </div>
          </div>
        </div>

        <fieldset>
          <legend className={labelClass}>
            {t`Quy mô đàn`} <span className="font-medium text-zinc-400">· {t`không bắt buộc`}</span>
          </legend>
          <div className="grid grid-cols-3 gap-2">
            {HERD_SIZES.map((size) => {
              const on = herdSize === size.value;
              return (
                <button
                  key={size.value}
                  type="button"
                  aria-pressed={on}
                  onClick={() => setHerdSize(on ? null : size.value)}
                  className={`py-3 rounded-2xl border text-xs sm:text-sm font-bold tabular-nums cursor-pointer transition-colors focus:outline-none focus-visible:ring-2 focus-visible:ring-mkt-green ${
                    on
                      ? 'border-mkt-green bg-mkt-green/10 text-mkt-green'
                      : isDark
                        ? 'border-zinc-700 bg-zinc-900 text-zinc-300 hover:border-zinc-500'
                        : 'border-zinc-200 bg-zinc-50 text-zinc-700 hover:border-zinc-300'
                  }`}
                >
                  {size.label} {t`con`}
                </button>
              );
            })}
          </div>
        </fieldset>

        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <label htmlFor={id('email')} className={labelClass}>
              {t`Email`}
            </label>
            <input
              id={id('email')}
              type="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              required
              maxLength={150}
              autoComplete="email"
              placeholder={t`Nhập email`}
              className={fieldClass}
            />
          </div>

          <div>
            <label htmlFor={id('password')} className={labelClass}>
              {t`Mật khẩu`}{' '}
              <span className="font-medium text-zinc-400">· {t`ít nhất 8 ký tự`}</span>
            </label>
            <div className="relative">
              <input
                id={id('password')}
                type={showPassword ? 'text' : 'password'}
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                required
                minLength={8}
                maxLength={72}
                autoComplete="new-password"
                placeholder={t`Nhập mật khẩu`}
                className={`${fieldClass} pr-11`}
              />
              <button
                type="button"
                onClick={() => setShowPassword(!showPassword)}
                aria-label={showPassword ? t`Ẩn mật khẩu` : t`Hiện mật khẩu`}
                className="absolute right-3.5 top-1/2 -translate-y-1/2 text-zinc-400 hover:text-zinc-600 cursor-pointer p-1"
              >
                {showPassword ? <EyeOff className="w-4 h-4" /> : <Eye className="w-4 h-4" />}
              </button>
            </div>
          </div>
        </div>

        <label className="flex items-start gap-3 cursor-pointer select-none pt-1">
          <input
            type="checkbox"
            checked={acceptedTerms}
            onChange={(e) => setAcceptedTerms(e.target.checked)}
            required
            className="peer sr-only"
          />
          <span
            aria-hidden
            className={`mt-0.5 flex h-5 w-5 shrink-0 items-center justify-center rounded-md border transition-colors peer-focus-visible:ring-2 peer-focus-visible:ring-mkt-green ${
              acceptedTerms
                ? 'border-mkt-green bg-mkt-green text-white'
                : isDark
                  ? 'border-zinc-600 bg-zinc-900'
                  : 'border-zinc-300 bg-white'
            }`}
          >
            {acceptedTerms && <Check className="h-3.5 w-3.5" strokeWidth={3} />}
          </span>
          <span
            className={`text-xs sm:text-sm leading-5 ${isDark ? 'text-zinc-300' : 'text-zinc-600'}`}
          >
            {t`Tôi đồng ý với`}{' '}
            <Link to="/terms" target="_blank" className="font-bold text-mkt-green hover:underline">
              {t`Điều khoản sử dụng`}
            </Link>{' '}
            {t`và`}{' '}
            <Link
              to="/privacy"
              target="_blank"
              className="font-bold text-mkt-green hover:underline"
            >
              {t`Chính sách bảo mật`}
            </Link>
          </span>
        </label>

        {error && (
          <p role="alert" className="text-xs sm:text-sm font-medium text-rose-600">
            {error}
          </p>
        )}

        <div className="pt-2">
          <button
            type="submit"
            disabled={isLoading || !acceptedTerms}
            className="w-full py-3.5 px-4 rounded-2xl bg-mkt-green hover:bg-mkt-green-hover text-white font-bold text-xs sm:text-sm flex items-center justify-center gap-2 shadow-md transition-all cursor-pointer active:scale-[0.98] disabled:cursor-not-allowed disabled:opacity-60 disabled:active:scale-100"
          >
            <span>{isLoading ? t`Đang khởi tạo không gian...` : t`Tạo Trang Trại & Bắt Đầu`}</span>
            <ArrowRight className="w-4 h-4" />
          </button>
        </div>
      </form>

      {/* Footer Link chuyển sang Đăng nhập */}
      <div className="mt-8 text-center">
        <p className={`text-xs sm:text-sm ${isDark ? 'text-zinc-400' : 'text-zinc-500'}`}>
          {t`Đã có tài khoản trang trại?`}{' '}
          <button
            type="button"
            onClick={onSwitchToLogin}
            className="font-bold text-mkt-green hover:underline cursor-pointer ml-1"
          >
            {t`Đăng nhập ngay`}
          </button>
        </p>
      </div>
    </div>
  );
};
