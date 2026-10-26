import { createContext } from 'react';

export type Language = 'vi' | 'en';

export interface LanguageContextType {
  language: Language;
  setLanguage: (lang: Language) => void;
  toggleLanguage: () => void;
  t: (key: string) => string;
}

export const translations: Record<Language, Record<string, string>> = {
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
    emailLabel: 'Email hoặc tên đăng nhập',
    emailPlaceholder: 'demo.owner',
    loginInvalid: 'Sai tên đăng nhập hoặc mật khẩu.',
    loginRateLimited: 'Bạn thử quá nhiều lần, vui lòng đợi một phút.',
    loginFailed: 'Không đăng nhập được, vui lòng thử lại.',
    registerTaken: 'Email hoặc tên đăng nhập đã được dùng.',
    registerInvalid: 'Thông tin chưa hợp lệ, mật khẩu cần ít nhất 8 ký tự.',
    registerFailed: 'Không tạo được trang trại, vui lòng thử lại.',
    registerCheckTitle: 'Kiểm tra email của bạn',
    registerCheckBody:
      'Chúng tôi đã gửi liên kết xác nhận tới {email}. Bấm liên kết trong 24 giờ để hoàn tất đăng ký trang trại.',
    registerCheckHint: 'Không thấy email? Xem thư mục Spam hoặc gửi lại.',
    registerResend: 'Gửi lại email',
    registerResent: 'Đã gửi lại. Liên kết cũ không còn dùng được.',
    registerChangeEmail: 'Dùng email khác',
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
    emailLabel: 'Email or username',
    emailPlaceholder: 'demo.owner',
    loginInvalid: 'Wrong username or password.',
    loginRateLimited: 'Too many attempts, please wait a minute.',
    loginFailed: 'Could not sign in, please try again.',
    registerTaken: 'That email or username is already in use.',
    registerInvalid: 'Please check the details; the password needs at least 8 characters.',
    registerFailed: 'Could not create the farm, please try again.',
    registerCheckTitle: 'Check your email',
    registerCheckBody:
      'We sent a confirmation link to {email}. Open it within 24 hours to finish registering your farm.',
    registerCheckHint: 'No email? Check your spam folder or send it again.',
    registerResend: 'Send again',
    registerResent: 'Sent again. The previous link no longer works.',
    registerChangeEmail: 'Use another email',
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

export const LanguageContext = createContext<LanguageContextType | undefined>(undefined);
