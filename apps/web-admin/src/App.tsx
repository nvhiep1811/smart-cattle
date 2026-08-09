import React, { useState, useEffect, useCallback } from 'react';
import { startRegistration, startAuthentication } from '@simplewebauthn/browser';
import './App.css';

const API_BASE_URL = import.meta.env.VITE_API_URL || '/api/v1';

// Hoist static header producer to module scope (Vercel server-hoist-static-io rule)
const GET_CLIENT_HEADERS = () => ({
  'X-Client-Host': window.location.hostname,
  'X-Client-Origin': window.location.origin,
});

const parseJsonResponse = async (res: Response) => {
  const text = await res.text();
  if (!text || text.trim() === '') {
    throw new Error(
      `Server returned empty response (HTTP ${res.status} ${res.statusText || 'Error'}). Please check if Backend & PostgreSQL DB are running.`,
    );
  }
  try {
    return JSON.parse(text);
  } catch {
    throw new Error(
      `Server response is not valid JSON (HTTP ${res.status}): ${text.substring(0, 100)}`,
    );
  }
};

interface User {
  id: string;
  username: string;
  email: string;
  displayName: string;
  hasPasskey: boolean;
}

interface LogEntry {
  id: string;
  timestamp: string;
  type: 'info' | 'success' | 'error' | 'request';
  message: string;
  details?: unknown;
}

export default function App() {
  // Theme state (System / Light / Dark)
  const [theme, setTheme] = useState<'system' | 'light' | 'dark'>(() => {
    return (localStorage.getItem('sc_theme') as 'system' | 'light' | 'dark') || 'system';
  });

  useEffect(() => {
    document.documentElement.setAttribute('data-theme', theme);
    localStorage.setItem('sc_theme', theme);
  }, [theme]);

  // Auth state
  const [token, setToken] = useState<string | null>(localStorage.getItem('sc_token'));
  const [user, setUser] = useState<User | null>(null);

  // Form states
  const [mode, setMode] = useState<'login' | 'register'>('login');
  const [loginMethod, setLoginMethod] = useState<'password' | 'passkey'>('password');

  // Input fields
  const [usernameOrEmail, setUsernameOrEmail] = useState('');
  const [password, setPassword] = useState('');
  const [regUsername, setRegUsername] = useState('');
  const [regEmail, setRegEmail] = useState('');
  const [regPassword, setRegPassword] = useState('');
  const [regDisplayName, setRegDisplayName] = useState('');

  // UI feedback
  const [loading, setLoading] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [successMsg, setSuccessMsg] = useState<string | null>(null);

  // Debug logs
  const [logs, setLogs] = useState<LogEntry[]>([]);

  const addLog = useCallback((type: LogEntry['type'], message: string, details?: unknown) => {
    const entry: LogEntry = {
      id: crypto.randomUUID(),
      timestamp: new Date().toLocaleTimeString('vi-VN'),
      type,
      message,
      details,
    };
    setLogs((prev) => [entry, ...prev]);
  }, []);

  const logout = useCallback(() => {
    localStorage.removeItem('sc_token');
    setToken(null);
    setUser(null);
    addLog('info', 'Đã đăng xuất tài khoản');
  }, [addLog]);

  // Fetch current user if token exists
  useEffect(() => {
    if (!token) return;
    let isSubscribed = true;

    const loadUser = async () => {
      try {
        addLog('request', 'Gửi request /api/v1/auth/me để lấy thông tin phiên đăng nhập...');
        const res = await fetch(`${API_BASE_URL}/auth/me`, {
          headers: {
            Authorization: `Bearer ${token}`,
            ...GET_CLIENT_HEADERS(),
          },
        });
        const data = await parseJsonResponse(res);
        if (!isSubscribed) return;

        if (data.success) {
          setUser(data.data);
          addLog('success', 'Tải thông tin người dùng thành công', data.data);
        } else {
          addLog('error', 'Phiên làm việc hết hạn hoặc token không hợp lệ');
          logout();
        }
      } catch (err: unknown) {
        if (!isSubscribed) return;
        const msg = err instanceof Error ? err.message : String(err);
        addLog('error', 'Lỗi kết nối tới Server API core-service', msg);
      }
    };

    void loadUser();

    return () => {
      isSubscribed = false;
    };
  }, [token, addLog, logout]);

  // 1. Password Registration
  const handleRegister = async (e: React.FormEvent) => {
    e.preventDefault();
    setErrorMsg(null);
    setSuccessMsg(null);
    setLoading(true);

    try {
      addLog('request', 'Đang đăng ký tài khoản mới...', {
        username: regUsername,
        email: regEmail,
      });
      const res = await fetch(`${API_BASE_URL}/auth/register`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', ...GET_CLIENT_HEADERS() },
        body: JSON.stringify({
          username: regUsername,
          email: regEmail,
          password: regPassword,
          displayName: regDisplayName || regUsername,
        }),
      });

      const data = await parseJsonResponse(res);
      if (!data.success) throw new Error(data.message);

      localStorage.setItem('sc_token', data.data.token);
      setToken(data.data.token);
      setUser(data.data.user);
      setSuccessMsg('Đăng ký tài khoản thành công!');
      addLog('success', 'Đăng ký thành công và nhận JWT Token', data.data);
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : String(err);
      setErrorMsg(msg);
      addLog('error', 'Đăng ký thất bại', msg);
    } finally {
      setLoading(false);
    }
  };

  // 2. Password Login
  const handlePasswordLogin = async (e: React.FormEvent) => {
    e.preventDefault();
    setErrorMsg(null);
    setSuccessMsg(null);
    setLoading(true);

    try {
      addLog('request', 'Đang đăng nhập bằng Mật khẩu...', { usernameOrEmail });
      const res = await fetch(`${API_BASE_URL}/auth/login`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', ...GET_CLIENT_HEADERS() },
        body: JSON.stringify({ usernameOrEmail, password }),
      });

      const data = await parseJsonResponse(res);
      if (!data.success) throw new Error(data.message);

      localStorage.setItem('sc_token', data.data.token);
      setToken(data.data.token);
      setUser(data.data.user);
      setSuccessMsg('Đăng nhập bằng mật khẩu thành công!');
      addLog('success', 'Đăng nhập mật khẩu thành công', data.data);
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : String(err);
      setErrorMsg(msg);
      addLog('error', 'Đăng nhập thất bại', msg);
    } finally {
      setLoading(false);
    }
  };

  // 3. Register Passkey (for logged-in user)
  const handleEnablePasskey = async () => {
    if (!token) return;
    setErrorMsg(null);
    setSuccessMsg(null);
    setLoading(true);

    try {
      addLog('request', 'Bước 1: Yêu cầu Challenge Đăng ký Passkey từ Backend...');
      const optRes = await fetch(`${API_BASE_URL}/auth/passkey/register-options`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${token}`, ...GET_CLIENT_HEADERS() },
      });
      const optData = await parseJsonResponse(optRes);
      if (!optData.success) throw new Error(optData.message);

      const parsedOptions = JSON.parse(optData.data.optionsJson);
      const options = parsedOptions.publicKey || parsedOptions;
      addLog('info', 'Bước 2: Nhận Challenge & mở hộp thoại WebAuthn sinh trắc học...', options);

      // Call browser WebAuthn API
      const attestationResponse = await startRegistration({ optionsJSON: options });
      addLog('info', 'Bước 3: Thu thập Attestation từ thiết bị thành công', attestationResponse);

      addLog('request', 'Bước 4: Gửi Attestation lên Backend để xác minh & lưu trữ...');
      const verifyRes = await fetch(`${API_BASE_URL}/auth/passkey/register-verify`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${token}`,
          ...GET_CLIENT_HEADERS(),
        },
        body: JSON.stringify({
          registrationId: optData.data.registrationId,
          credentialJson: JSON.stringify(attestationResponse),
          credentialName: 'Passkey ' + (navigator.platform || 'Device'),
        }),
      });

      const verifyData = await parseJsonResponse(verifyRes);
      if (!verifyData.success) throw new Error(verifyData.message);

      setUser(verifyData.data);
      setSuccessMsg(
        '🎉 Kích hoạt Passkey thành công! Giờ đây bạn có thể đăng nhập bằng sinh trắc học.',
      );
      addLog('success', 'Passkey đã được lưu an toàn vào database!', verifyData.data);
    } catch (err: unknown) {
      console.error(err);
      const msg = err instanceof Error ? err.message : String(err);
      setErrorMsg('Kích hoạt Passkey thất bại: ' + msg);
      addLog('error', 'Lỗi kích hoạt Passkey', msg);
    } finally {
      setLoading(false);
    }
  };

  // 4. Login with Passkey
  const handlePasskeyLogin = async (e?: React.FormEvent) => {
    if (e) e.preventDefault();
    setErrorMsg(null);
    setSuccessMsg(null);
    setLoading(true);

    try {
      addLog('request', 'Bước 1: Yêu cầu Assertion Challenge cho Passkey Login...', {
        usernameOrEmail,
      });
      const optRes = await fetch(`${API_BASE_URL}/auth/passkey/login-options`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', ...GET_CLIENT_HEADERS() },
        body: JSON.stringify({ usernameOrEmail }),
      });
      const optData = await parseJsonResponse(optRes);
      if (!optData.success) throw new Error(optData.message);

      const parsedOptions = JSON.parse(optData.data.optionsJson);
      const options = parsedOptions.publicKey || parsedOptions;
      addLog('info', 'Bước 2: Mở hộp thoại sinh trắc học / Passkey của trình duyệt...', options);

      // Call browser WebAuthn API
      const assertionResponse = await startAuthentication({ optionsJSON: options });
      addLog('info', 'Bước 3: Người dùng đã xác thực sinh trắc học thành công!', assertionResponse);

      addLog('request', 'Bước 4: Gửi Assertion signature lên Backend xác minh...');
      const verifyRes = await fetch(`${API_BASE_URL}/auth/passkey/login-verify`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', ...GET_CLIENT_HEADERS() },
        body: JSON.stringify({
          assertionId: optData.data.assertionId,
          credentialJson: JSON.stringify(assertionResponse),
        }),
      });

      const verifyData = await parseJsonResponse(verifyRes);
      if (!verifyData.success) throw new Error(verifyData.message);

      localStorage.setItem('sc_token', verifyData.data.token);
      setToken(verifyData.data.token);
      setUser(verifyData.data.user);
      setSuccessMsg('⚡ Đăng nhập bằng Passkey thành công!');
      addLog('success', 'Đăng nhập bằng Passkey hoàn tất, cấp JWT Token', verifyData.data);
    } catch (err: unknown) {
      console.error(err);
      const msg = err instanceof Error ? err.message : String(err);
      setErrorMsg('Đăng nhập bằng Passkey không thành công: ' + msg);
      addLog('error', 'Lỗi đăng nhập Passkey', msg);
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="app-container">
      {/* Operations Dashboard Header */}
      <header className="app-header">
        <div className="brand">
          <span className="logo-icon">🐄</span>
          <div>
            <h1>SmartCattle Ops Admin</h1>
            <p className="subtitle">
              Hệ thống Quản lý Trang trại Bò Thịt & Phân Tích AI Bệnh Ngoài Da
            </p>
          </div>
        </div>
        <div className="header-status">
          {/* Theme Switcher (System / Light / Dark) */}
          <div className="theme-switcher" title="Tùy chỉnh Giao diện Nền">
            <button
              type="button"
              className={`theme-btn ${theme === 'system' ? 'active' : ''}`}
              onClick={() => setTheme('system')}
            >
              🖥️ Hệ thống
            </button>
            <button
              type="button"
              className={`theme-btn ${theme === 'light' ? 'active' : ''}`}
              onClick={() => setTheme('light')}
            >
              ☀️ Sáng
            </button>
            <button
              type="button"
              className={`theme-btn ${theme === 'dark' ? 'active' : ''}`}
              onClick={() => setTheme('dark')}
            >
              🌙 Tối
            </button>
          </div>

          <span className="badge badge-success">🌐 NGINX Gateway Online</span>
          <span className="system-time">10/08/2026</span>
        </div>
      </header>

      {/* Farm Telemetry Metrics Cards */}
      <section className="telemetry-grid">
        <div className="telemetry-card">
          <div className="telemetry-icon">🐄</div>
          <div className="telemetry-info">
            <span className="telemetry-label">Tổng Đàn Bò Thịt</span>
            <span className="telemetry-value">
              248 <small>con</small>
            </span>
            <span className="telemetry-sub">12 Chuồng hoạt động</span>
          </div>
        </div>

        <div className="telemetry-card">
          <div className="telemetry-icon">🛡️</div>
          <div className="telemetry-info">
            <span className="telemetry-label">Chỉ Số Sức Khỏe</span>
            <span className="telemetry-value text-success">98.4%</span>
            <span className="telemetry-sub">Đạt chuẩn chăn nuôi</span>
          </div>
        </div>

        <div className="telemetry-card">
          <div className="telemetry-icon">🩺</div>
          <div className="telemetry-info">
            <span className="telemetry-label">Cảnh Báo AI Bệnh Da</span>
            <span className="telemetry-value text-warning">
              01 <small>nghi ngờ</small>
            </span>
            <span className="telemetry-sub">Phát hiện nấm da nhẹ</span>
          </div>
        </div>

        <div className="telemetry-card">
          <div className="telemetry-icon">💉</div>
          <div className="telemetry-info">
            <span className="telemetry-label">Lịch Tiêm Phòng</span>
            <span className="telemetry-value">
              03 <small>liều</small>
            </span>
            <span className="telemetry-sub">Đến hạn tuần này</span>
          </div>
        </div>
      </section>

      {/* Main Content Grid */}
      <main className="main-content">
        {/* Left Column: Auth Forms or User Dashboard */}
        <section className="auth-section">
          {errorMsg && <div className="alert alert-error">⚠️ {errorMsg}</div>}
          {successMsg && <div className="alert alert-success">✅ {successMsg}</div>}

          {token && user ? (
            /* User Dashboard View */
            <div className="card user-card">
              <div className="user-header">
                <div className="user-avatar">
                  {user.displayName ? user.displayName.charAt(0).toUpperCase() : 'U'}
                </div>
                <div>
                  <h2>Xin chào, {user.displayName}!</h2>
                  <p className="user-email">
                    @{user.username} • {user.email}
                  </p>
                </div>
              </div>

              <div className="passkey-status-box">
                <div className="status-header">
                  <span>Trạng thái Passkey</span>
                  {user.hasPasskey ? (
                    <span className="badge badge-success">🟢 Đã kích hoạt</span>
                  ) : (
                    <span className="badge badge-warning">🟠 Chưa bật Passkey</span>
                  )}
                </div>

                {!user.hasPasskey ? (
                  <div className="passkey-enable-prompt">
                    <p>
                      🔒 <strong>Kích hoạt Passkey cho thiết bị này:</strong> Giúp bạn đăng nhập cực
                      nhanh bằng vân tay (Touch ID), khuôn mặt (Face ID / Windows Hello) mà không
                      cần nhớ hay nhập mật khẩu.
                    </p>
                    <button
                      className="btn btn-primary btn-block"
                      onClick={handleEnablePasskey}
                      disabled={loading}
                    >
                      {loading ? 'Đang xác thực WebAuthn...' : '🔑 Kích hoạt Passkey ngay'}
                    </button>
                  </div>
                ) : (
                  <div className="passkey-active-info">
                    <p>
                      ✨ Bạn đã thiết lập Passkey! Lần tới đăng nhập, bạn có thể chọn nút{' '}
                      <strong>"Đăng nhập bằng Passkey"</strong> để vào trực tiếp.
                    </p>
                    <button
                      className="btn btn-secondary btn-sm"
                      onClick={handleEnablePasskey}
                      disabled={loading}
                    >
                      ➕ Thêm Passkey cho thiết bị mới
                    </button>
                  </div>
                )}
              </div>

              <div className="user-actions">
                <button className="btn btn-outline" onClick={logout}>
                  🚪 Đăng xuất
                </button>
              </div>
            </div>
          ) : (
            /* Auth Login / Register Forms */
            <div className="card auth-card">
              {/* Tab Navigation */}
              <div className="tab-buttons">
                <button
                  className={`tab-btn ${mode === 'login' ? 'active' : ''}`}
                  onClick={() => setMode('login')}
                >
                  Đăng nhập
                </button>
                <button
                  className={`tab-btn ${mode === 'register' ? 'active' : ''}`}
                  onClick={() => setMode('register')}
                >
                  Tạo tài khoản
                </button>
              </div>

              {mode === 'login' ? (
                <div>
                  {/* Login Sub-methods */}
                  <div className="method-switcher">
                    <button
                      type="button"
                      className={`sub-tab ${loginMethod === 'password' ? 'active' : ''}`}
                      onClick={() => setLoginMethod('password')}
                    >
                      🔑 Mật khẩu
                    </button>
                    <button
                      type="button"
                      className={`sub-tab ${loginMethod === 'passkey' ? 'active' : ''}`}
                      onClick={() => setLoginMethod('passkey')}
                    >
                      ⚡ Passkey (Sinh trắc học)
                    </button>
                  </div>

                  {loginMethod === 'password' ? (
                    <form onSubmit={handlePasswordLogin} className="form">
                      <div className="form-group">
                        <label>Tên đăng nhập hoặc Email</label>
                        <input
                          type="text"
                          required
                          placeholder="Nhập username hoặc email"
                          value={usernameOrEmail}
                          onChange={(e) => setUsernameOrEmail(e.target.value)}
                        />
                      </div>

                      <div className="form-group">
                        <label>Mật khẩu</label>
                        <input
                          type="password"
                          required
                          placeholder="••••••••"
                          value={password}
                          onChange={(e) => setPassword(e.target.value)}
                        />
                      </div>

                      <button
                        type="submit"
                        className="btn btn-primary btn-block"
                        disabled={loading}
                      >
                        {loading ? 'Đang xử lý...' : 'Đăng nhập'}
                      </button>

                      <div className="divider">HOẶC</div>

                      <button
                        type="button"
                        className="btn btn-passkey btn-block"
                        onClick={() => handlePasskeyLogin()}
                        disabled={loading}
                      >
                        ⚡ Đăng nhập nhanh với Passkey
                      </button>
                    </form>
                  ) : (
                    <form onSubmit={handlePasskeyLogin} className="form">
                      <p className="form-help">
                        Đăng nhập an toàn không cần mật khẩu bằng vân tay, khuôn mặt hoặc mã PIN
                        thiết bị.
                      </p>
                      <div className="form-group">
                        <label>Tên đăng nhập (Tùy chọn)</label>
                        <input
                          type="text"
                          placeholder="Nhập username để lọc Passkey (nếu có)"
                          value={usernameOrEmail}
                          onChange={(e) => setUsernameOrEmail(e.target.value)}
                        />
                      </div>

                      <button
                        type="submit"
                        className="btn btn-passkey btn-block btn-lg"
                        disabled={loading}
                      >
                        {loading
                          ? 'Đang chờ sinh trắc học...'
                          : '🔐 Đăng nhập bằng Passkey thiết bị'}
                      </button>
                    </form>
                  )}
                </div>
              ) : (
                /* Registration Form */
                <form onSubmit={handleRegister} className="form">
                  <div className="form-group">
                    <label>Tên đăng nhập *</label>
                    <input
                      type="text"
                      required
                      placeholder="ví dụ: hiepnv"
                      value={regUsername}
                      onChange={(e) => setRegUsername(e.target.value)}
                    />
                  </div>

                  <div className="form-group">
                    <label>Địa chỉ Email *</label>
                    <input
                      type="email"
                      required
                      placeholder="user@smartcattle.com"
                      value={regEmail}
                      onChange={(e) => setRegEmail(e.target.value)}
                    />
                  </div>

                  <div className="form-group">
                    <label>Họ và tên / Hiển thị</label>
                    <input
                      type="text"
                      placeholder="Nguyễn Võ Hiệp"
                      value={regDisplayName}
                      onChange={(e) => setRegDisplayName(e.target.value)}
                    />
                  </div>

                  <div className="form-group">
                    <label>Mật khẩu *</label>
                    <input
                      type="password"
                      required
                      placeholder="Tối thiểu 6 ký tự"
                      value={regPassword}
                      onChange={(e) => setRegPassword(e.target.value)}
                    />
                  </div>

                  <button type="submit" className="btn btn-primary btn-block" disabled={loading}>
                    {loading ? 'Đang tạo tài khoản...' : 'Đăng ký tài khoản mới'}
                  </button>
                </form>
              )}
            </div>
          )}
        </section>

        {/* Right Column: Console Log Window */}
        <section className="console-section">
          <div className="card console-card">
            <div className="console-header">
              <h3>📡 WebAuthn & API Live Logs</h3>
              <button className="btn btn-sm btn-outline" onClick={() => setLogs([])}>
                Xóa log
              </button>
            </div>
            <div className="console-body">
              {logs.length === 0 ? (
                <div className="console-empty">
                  Chưa có thao tác nào. Hãy thực hiện Đăng ký hoặc Đăng nhập để theo dõi quá trình
                  giao tiếp giữa WebAuthn Browser API và Backend Spring Boot.
                </div>
              ) : (
                logs.map((log) => (
                  <div key={log.id} className={`log-entry log-${log.type}`}>
                    <div className="log-meta">
                      <span className="log-time">[{log.timestamp}]</span>
                      <span className="log-tag">{log.type.toUpperCase()}</span>
                      <span className="log-msg">{log.message}</span>
                    </div>
                    {Boolean(log.details) && (
                      <pre className="log-details">
                        {typeof log.details === 'string'
                          ? log.details
                          : JSON.stringify(log.details, null, 2)}
                      </pre>
                    )}
                  </div>
                ))
              )}
            </div>
          </div>
        </section>
      </main>
    </div>
  );
}
