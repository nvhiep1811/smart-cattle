import React, { createContext, useContext, useState, useEffect } from 'react';

export type Language = 'vi' | 'en';

interface LanguageContextType {
  language: Language;
  setLanguage: (lang: Language) => void;
  toggleLanguage: () => void;
  t: (key: string) => string;
}

const translations: Record<Language, Record<string, string>> = {
  vi: {
    backToHome: 'Quay về Trang chủ',
    support: 'Hỗ trợ: support@smartcattle.vn',
    copyright: '© 2026 SmartCattle Inc.',
    themeLight: 'Chuyển sang Chế độ Sáng',
    themeDark: 'Chuyển sang Chế độ Tối',
    switchLang: 'Chuyển ngôn ngữ',
    sloganPill: 'SmartCattle Community',
    sloganTitle: 'Quản lý Thông minh.',
    sloganHighlight: 'Chuẩn hóa từng cá thể.',
    sloganDesc: 'Cộng đồng số hóa trang trại • Đồng hành cùng chủ trại & nhân viên chuồng',
    
    // Login Form
    loginWelcome: 'Chào Mừng!',
    loginSub: 'Nhập thông tin tài khoản để truy cập không gian quản lý trang trại của bạn.',
    emailLabel: 'Email',
    emailPlaceholder: 'chutrai@bavifarm.vn',
    passwordLabel: 'Mật khẩu',
    rememberMe: 'Ghi nhớ',
    forgotPassword: 'Quên mật khẩu?',
    loginBtn: 'Đăng Nhập',
    loggingIn: 'Đang đăng nhập...',
    noAccount: 'Chưa có tài khoản trang trại?',
    registerNow: 'Đăng ký ngay',

    // Register Form
    registerWelcome: 'Tạo Trang Trại Mới',
    registerSub: 'Đăng ký miễn phí 14 ngày • Cấp 10 tài khoản ứng dụng di động.',
    farmNameLabel: 'Tên trang trại',
    farmNamePlaceholder: 'VD: Trang Trại Bò Ba Vì Eco',
    ownerNameLabel: 'Họ tên chủ trại / Quản lý',
    ownerNamePlaceholder: 'Nguyễn Văn Hiệp',
    phoneLabel: 'Số điện thoại liên hệ',
    phonePlaceholder: '0912 345 678',
    registerBtn: 'Tạo Trang Trại & Bắt Đầu',
    creating: 'Đang khởi tạo không gian...',
    haveAccount: 'Đã có tài khoản trang trại?',
    loginNow: 'Đăng nhập ngay',
  },
  en: {
    backToHome: 'Back to Home',
    support: 'Support: support@smartcattle.vn',
    copyright: '© 2026 SmartCattle Inc.',
    themeLight: 'Switch to Light Mode',
    themeDark: 'Switch to Dark Mode',
    switchLang: 'Switch Language',
    sloganPill: 'SmartCattle Community',
    sloganTitle: 'Smart Management.',
    sloganHighlight: 'Standardize Each Cattle.',
    sloganDesc: 'Farm Digitization Community • Partnering with Ranchers & Herd Technicians',

    // Login Form
    loginWelcome: 'Welcome Back!',
    loginSub: 'Enter your account credentials to access your farm management workspace.',
    emailLabel: 'Email Address',
    emailPlaceholder: 'owner@bavifarm.vn',
    passwordLabel: 'Password',
    rememberMe: 'Remember me',
    forgotPassword: 'Forgot password?',
    loginBtn: 'Sign In',
    loggingIn: 'Signing in...',
    noAccount: "Don't have a farm account?",
    registerNow: 'Register now',

    // Register Form
    registerWelcome: 'Create New Farm',
    registerSub: '14-day free trial • Includes 10 mobile app accounts.',
    farmNameLabel: 'Farm / Ranch Name',
    farmNamePlaceholder: 'e.g. Ba Vi Eco Cattle Farm',
    ownerNameLabel: 'Owner / Manager Full Name',
    ownerNamePlaceholder: 'Nguyen Van Hiep',
    phoneLabel: 'Contact Phone Number',
    phonePlaceholder: '+84 912 345 678',
    registerBtn: 'Create Farm & Get Started',
    creating: 'Initializing farm workspace...',
    haveAccount: 'Already have a farm account?',
    loginNow: 'Sign in now',
  },
};

const LanguageContext = createContext<LanguageContextType | undefined>(undefined);

export const LanguageProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [language, setLanguageState] = useState<Language>(() => {
    const saved = localStorage.getItem('smartcattle_lang');
    return (saved === 'en' || saved === 'vi') ? saved : 'vi';
  });

  useEffect(() => {
    localStorage.setItem('smartcattle_lang', language);
  }, [language]);

  const setLanguage = (lang: Language) => {
    setLanguageState(lang);
  };

  const toggleLanguage = () => {
    setLanguageState((prev) => (prev === 'vi' ? 'en' : 'vi'));
  };

  const t = (key: string): string => {
    return translations[language]?.[key] || translations.vi[key] || key;
  };

  return (
    <LanguageContext.Provider value={{ language, setLanguage, toggleLanguage, t }}>
      {children}
    </LanguageContext.Provider>
  );
};

export const useLanguage = (): LanguageContextType => {
  const context = useContext(LanguageContext);
  if (!context) {
    // Fallback nếu component nằm ngoài Provider
    const fallbackT = (key: string) => translations.vi[key] || key;
    return {
      language: 'vi',
      setLanguage: () => {},
      toggleLanguage: () => {},
      t: fallbackT,
    };
  }
  return context;
};

