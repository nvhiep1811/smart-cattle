import React, { useState, useEffect } from 'react';
import {
  StyleSheet,
  Text,
  View,
  TextInput,
  TouchableOpacity,
  ScrollView,
  ActivityIndicator,
  Platform,
} from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import * as LocalAuthentication from 'expo-local-authentication';
import * as SecureStore from 'expo-secure-store';

interface User {
  id: string;
  username: string;
  email: string;
  displayName: string;
  hasPasskey: boolean;
}

interface SavedBiometricAccount {
  token: string;
  user: User;
}

interface LogEntry {
  id: string;
  timestamp: string;
  type: 'info' | 'success' | 'error' | 'request';
  message: string;
  details?: string;
}

const SECURE_KEY_BIOMETRIC_ACCOUNT = 'smartcattle_biometric_acc';
const SECURE_KEY_DEVICE_ID = 'smartcattle_device_id';

const getOrCreateDeviceId = async (): Promise<string> => {
  let devId = await getStorageItem(SECURE_KEY_DEVICE_ID);
  if (!devId) {
    devId = 'mobile-' + Math.random().toString(36).substring(2, 11) + '-' + Date.now();
    await setStorageItem(SECURE_KEY_DEVICE_ID, devId);
  }
  return devId;
};

// Helper storage functions for cross-platform compatibility (iOS, Android, Web)
const getStorageItem = async (key: string): Promise<string | null> => {
  if (Platform.OS !== 'web') {
    return await SecureStore.getItemAsync(key);
  }
  return localStorage.getItem(key);
};

const setStorageItem = async (key: string, value: string): Promise<void> => {
  if (Platform.OS !== 'web') {
    await SecureStore.setItemAsync(key, value);
  } else {
    localStorage.setItem(key, value);
  }
};

const removeStorageItem = async (key: string): Promise<void> => {
  if (Platform.OS !== 'web') {
    await SecureStore.deleteItemAsync(key);
  } else {
    localStorage.removeItem(key);
  }
};

export default function App() {
  // Server Config
  const [serverUrl, setServerUrl] = useState(
    process.env.EXPO_PUBLIC_API_URL ||
    (Platform.OS === 'web' ? 'http://localhost/api/v1' : 'http://192.168.1.5/api/v1')
  );

  // Active Session State
  const [token, setToken] = useState<string | null>(null);
  const [user, setUser] = useState<User | null>(null);

  // Saved Biometric Account on device (Persists after Logout for quick unlock)
  const [savedBiometricAccount, setSavedBiometricAccount] = useState<SavedBiometricAccount | null>(null);

  // Form Mode
  const [mode, setMode] = useState<'login' | 'register'>('login');

  // Input Fields
  const [usernameOrEmail, setUsernameOrEmail] = useState('');
  const [password, setPassword] = useState('');
  const [regUsername, setRegUsername] = useState('');
  const [regEmail, setRegEmail] = useState('');
  const [regPassword, setRegPassword] = useState('');
  const [regDisplayName, setRegDisplayName] = useState('');

  // Hardware Biometrics Support
  const [isBiometricSupported, setIsBiometricSupported] = useState(false);
  const [biometricType, setBiometricType] = useState<string>('Sinh trắc học');

  // UI Feedback
  const [loading, setLoading] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [successMsg, setSuccessMsg] = useState<string | null>(null);
  const [logs, setLogs] = useState<LogEntry[]>([]);

  const addLog = (type: LogEntry['type'], message: string, details?: any) => {
    const entry: LogEntry = {
      id: Math.random().toString(36).substring(2, 9),
      timestamp: new Date().toLocaleTimeString('vi-VN'),
      type,
      message,
      details: details ? (typeof details === 'string' ? details : JSON.stringify(details, null, 2)) : undefined,
    };
    setLogs((prev) => [entry, ...prev]);
  };

  // Check hardware biometrics & load saved biometric account from SecureStore on mount
  useEffect(() => {
    (async () => {
      try {
        // 1. Check Hardware Biometrics
        const compatible = await LocalAuthentication.hasHardwareAsync();
        setIsBiometricSupported(compatible);
        if (compatible) {
          const types = await LocalAuthentication.supportedAuthenticationTypesAsync();
          if (types.includes(LocalAuthentication.AuthenticationType.FACIAL_RECOGNITION)) {
            setBiometricType('Face ID');
          } else if (types.includes(LocalAuthentication.AuthenticationType.FINGERPRINT)) {
            setBiometricType('Vân tay');
          } else {
            setBiometricType('Sinh trắc học');
          }
        }

        // 2. Load Saved Biometric Account from SecureStore
        const storedData = await getStorageItem(SECURE_KEY_BIOMETRIC_ACCOUNT);
        if (storedData) {
          const parsed: SavedBiometricAccount = JSON.parse(storedData);
          setSavedBiometricAccount(parsed);
          addLog('info', `Thiết bị có sẵn khóa ${biometricType} của tài khoản @${parsed.user.username}`);
        }
      } catch (e: any) {
        console.log('Error initializing biometrics/store:', e);
      }
    })();
  }, []);

  // 1. Password Registration
  const handleRegister = async () => {
    if (!regUsername || !regEmail || !regPassword) {
      setErrorMsg('Vui lòng nhập Tên đăng nhập, Email và Mật khẩu.');
      return;
    }
    setErrorMsg(null);
    setSuccessMsg(null);
    setLoading(true);

    try {
      const deviceId = await getOrCreateDeviceId();
      addLog('request', `POST ${serverUrl}/auth/register`, { username: regUsername, email: regEmail, deviceId });
      const res = await fetch(`${serverUrl}/auth/register`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'X-Device-Id': deviceId,
        },
        body: JSON.stringify({
          username: regUsername,
          email: regEmail,
          password: regPassword,
          displayName: regDisplayName || regUsername,
        }),
      });

      const data = await res.json();
      if (!data.success) throw new Error(data.message);

      setToken(data.data.token);
      setUser(data.data.user);

      if (savedBiometricAccount) {
        await removeStorageItem(SECURE_KEY_BIOMETRIC_ACCOUNT);
        setSavedBiometricAccount(null);
      }

      setSuccessMsg('Đăng ký tài khoản thành công!');
      addLog('success', 'Đăng ký thành công và đã đăng nhập', data.data);
    } catch (err: any) {
      setErrorMsg(err.message || 'Đăng ký thất bại');
      addLog('error', 'Lỗi đăng ký', err.message);
    } finally {
      setLoading(false);
    }
  };

  // 2. Password Login
  const handlePasswordLogin = async () => {
    if (!usernameOrEmail || !password) {
      setErrorMsg('Vui lòng nhập Username/Email và Mật khẩu.');
      return;
    }
    setErrorMsg(null);
    setSuccessMsg(null);
    setLoading(true);

    try {
      const deviceId = await getOrCreateDeviceId();
      addLog('request', `POST ${serverUrl}/auth/login`, { usernameOrEmail, deviceId });
      const res = await fetch(`${serverUrl}/auth/login`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'X-Device-Id': deviceId,
        },
        body: JSON.stringify({ usernameOrEmail, password, deviceId }),
      });

      const data = await res.json();
      if (!data.success) throw new Error(data.message);

      setToken(data.data.token);
      setUser(data.data.user);

      // Auto-purge old biometric link if a DIFFERENT user logs into this device
      if (savedBiometricAccount && savedBiometricAccount.user.username !== data.data.user.username) {
        await removeStorageItem(SECURE_KEY_BIOMETRIC_ACCOUNT);
        setSavedBiometricAccount(null);
        addLog('info', `Tự động hủy liên kết Vân tay/Passkey cũ của @${savedBiometricAccount.user.username} do @${data.data.user.username} vừa đăng nhập.`);
      }

      setSuccessMsg(`Đăng nhập mật khẩu thành công (@${data.data.user.username})!`);
      addLog('success', 'Đăng nhập mật khẩu thành công', data.data);
    } catch (err: any) {
      setErrorMsg(err.message || 'Đăng nhập thất bại');
      addLog('error', 'Lỗi đăng nhập', err.message);
    } finally {
      setLoading(false);
    }
  };

  // 3. Enable or Update Biometric Link for Current Logged-In User
  const handleEnableBiometrics = async () => {
    if (!token || !user) return;
    setErrorMsg(null);
    setSuccessMsg(null);
    setLoading(true);

    try {
      addLog('request', `Yêu cầu quét ${biometricType} để gán cho tài khoản @${user.username}...`);
      const auth = await LocalAuthentication.authenticateAsync({
        promptMessage: `Xác nhận ${biometricType} để bật Đăng nhập nhanh cho @${user.username}`,
        fallbackLabel: 'Sử dụng Mật khẩu',
      });

      if (!auth.success) {
        throw new Error('Xác thực sinh trắc học thiết bị không thành công');
      }

      addLog('success', `Đã quét thành công ${biometricType} thiết bị`);

      const updatedUser: User = { ...user, hasPasskey: true };
      const biometricData: SavedBiometricAccount = { token, user: updatedUser };

      // Save into encrypted SecureStore (Overwrites any previous biometric link cleanly)
      await setStorageItem(SECURE_KEY_BIOMETRIC_ACCOUNT, JSON.stringify(biometricData));

      setSavedBiometricAccount(biometricData);
      setUser(updatedUser);

      setSuccessMsg(`🎉 Đã bật ${biometricType} cho tài khoản @${user.username}! Lần sau Đăng xuất bạn có thể mở app 1 chạm.`);
      addLog('success', `Đã lưu khóa bảo mật ${biometricType} thiết bị cho @${user.username}`);
    } catch (err: any) {
      setErrorMsg(err.message || 'Kích hoạt thất bại');
      addLog('error', 'Lỗi kích hoạt', err.message);
    } finally {
      setLoading(false);
    }
  };

  // 4. BIOMETRIC QUICK LOGIN FROM LOGGED-OUT STATE
  const handleBiometricLoginFromLoggedOut = async () => {
    if (!savedBiometricAccount) {
      setErrorMsg('Chưa có tài khoản nào được bật Vân tay trên thiết bị này.');
      return;
    }
    setErrorMsg(null);
    setSuccessMsg(null);
    setLoading(true);

    try {
      addLog('request', `Bật cảm biến quét ${biometricType} cho @${savedBiometricAccount.user.username}...`);
      const auth = await LocalAuthentication.authenticateAsync({
        promptMessage: `Đăng nhập SmartCattle bằng ${biometricType} (@${savedBiometricAccount.user.username})`,
        fallbackLabel: 'Nhập Mật khẩu',
      });

      if (!auth.success) {
        throw new Error('Xác thực sinh trắc học bị hủy');
      }

      addLog('success', `Cảm biến thiết bị xác nhận ${biometricType} hợp lệ!`);

      // Validate token with backend /me if available
      addLog('request', 'Kiểm tra token bảo mật với Backend Server...');
      try {
        const deviceId = await getOrCreateDeviceId();
        const res = await fetch(`${serverUrl}/auth/me`, {
          headers: {
            Authorization: `Bearer ${savedBiometricAccount.token}`,
            'X-Device-Id': deviceId,
          },
        });
        const data = await res.json();

        if (data.success) {
          setToken(savedBiometricAccount.token);
          setUser(data.data);
          setSuccessMsg(`⚡ Đăng nhập bằng ${biometricType} thành công! Welcome back @${data.data.username}`);
          addLog('success', `Đã khôi phục phiên làm việc qua ${biometricType}!`, data.data);
        } else {
          setToken(savedBiometricAccount.token);
          setUser(savedBiometricAccount.user);
          setSuccessMsg(`⚡ Đăng nhập bằng ${biometricType} thành công! Welcome back @${savedBiometricAccount.user.username}`);
          addLog('success', `Đăng nhập sinh trắc học hoàn tất!`);
        }
      } catch (apiErr) {
        setToken(savedBiometricAccount.token);
        setUser(savedBiometricAccount.user);
        setSuccessMsg(`⚡ Đăng nhập bằng ${biometricType} thành công! Welcome back @${savedBiometricAccount.user.username}`);
      }
    } catch (err: any) {
      setErrorMsg(err.message || 'Xác thực sinh trắc học thất bại');
      addLog('error', 'Lỗi đăng nhập sinh trắc học', err.message);
    } finally {
      setLoading(false);
    }
  };

  // 5. Logout User
  const handleLogout = () => {
    setToken(null);
    setUser(null);
    setSuccessMsg('Đã đăng xuất tài khoản.');
    setErrorMsg(null);
    addLog('info', 'Đã đăng xuất khỏi Dashboard.');
  };

  // 6. Explicitly Clear / Remove Biometric Link from device
  const handleRemoveBiometricLink = async () => {
    await removeStorageItem(SECURE_KEY_BIOMETRIC_ACCOUNT);
    setSavedBiometricAccount(null);
    if (user) {
      setUser({ ...user, hasPasskey: false });
    }
    setSuccessMsg('Đã hủy liên kết Vân tay / Passkey khỏi thiết bị này.');
    addLog('info', 'Đã xóa khóa sinh trắc học khỏi thiết bị.');
  };

  // Check if current logged-in user is the owner of the saved biometric account
  const isCurrentBioOwner = savedBiometricAccount && user && savedBiometricAccount.user.username === user.username;

  return (
    <SafeAreaView style={styles.safeArea}>
      <ScrollView contentContainerStyle={styles.container}>
        {/* App Header */}
        <View style={styles.header}>
          <Text style={styles.logo}>🐄 SmartCattle Mobile</Text>
          <Text style={styles.subtitle}>Xác thực Mật khẩu & Sinh trắc học (Passkey)</Text>
        </View>

        {/* Server Endpoint Config */}
        <View style={styles.serverCard}>
          <Text style={styles.serverLabel}>📡 Server API Endpoint:</Text>
          <TextInput
            style={styles.serverInput}
            value={serverUrl}
            onChangeText={setServerUrl}
            placeholder="http://192.168.1.x:8080/api/auth"
            placeholderTextColor="#6b7280"
          />
        </View>

        {/* Alerts */}
        {errorMsg && (
          <View style={[styles.alert, styles.alertError]}>
            <Text style={styles.alertErrorText}>⚠️ {errorMsg}</Text>
          </View>
        )}
        {successMsg && (
          <View style={[styles.alert, styles.alertSuccess]}>
            <Text style={styles.alertSuccessText}>✅ {successMsg}</Text>
          </View>
        )}

        {/* MAIN VIEW: LOGGED IN (DASHBOARD) OR LOGGED OUT (LOGIN SCREEN) */}
        {token && user ? (
          /* ==================== 1. LOGGED IN DASHBOARD ==================== */
          <View style={styles.card}>
            <View style={styles.userHeader}>
              <View style={styles.avatar}>
                <Text style={styles.avatarText}>{user.username.charAt(0).toUpperCase()}</Text>
              </View>
              <View style={{ flex: 1 }}>
                <Text style={styles.userName}>{user.displayName || user.username}</Text>
                <Text style={styles.userEmail}>@{user.username} • {user.email}</Text>
              </View>
            </View>

            {/* Passkey / Biometric Card */}
            <View style={styles.passkeyBox}>
              <View style={styles.passkeyRow}>
                <Text style={styles.boxTitle}>Đăng nhập Vân tay / Passkey:</Text>
                <Text style={[styles.badge, isCurrentBioOwner ? styles.badgeSuccess : styles.badgeWarning]}>
                  {isCurrentBioOwner ? '🟢 Đã kích hoạt cho @' + user.username : '🟠 Chưa bật cho @' + user.username}
                </Text>
              </View>

              {isCurrentBioOwner ? (
                /* Case A: Current logged in user is the owner of device biometrics */
                <View>
                  <Text style={styles.boxDesc}>
                    ✨ Điện thoại này đang bật Đăng nhập nhanh bằng {biometricType} cho tài khoản **@{user.username}**. Khi bạn bấm Đăng xuất, màn hình Login sẽ tự động hiển thị nút Đăng nhập bằng {biometricType}!
                  </Text>
                  <TouchableOpacity style={styles.btnDangerOutline} onPress={handleRemoveBiometricLink}>
                    <Text style={styles.btnDangerText}>🗑️ Tắt / Hủy liên kết {biometricType}</Text>
                  </TouchableOpacity>
                </View>
              ) : savedBiometricAccount ? (
                /* Case B: Device biometrics currently assigned to a DIFFERENT user -> Allows 1-tap instant takeover/switch! */
                <View>
                  <Text style={styles.boxDesc}>
                    💡 {biometricType} trên máy này hiện đang được gán cho tài khoản cũ **@{savedBiometricAccount.user.username}**. Bạn có thể bấm nút bên dưới để chuyển {biometricType} sang cho **@{user.username}**!
                  </Text>
                  <TouchableOpacity style={styles.btnPasskey} onPress={handleEnableBiometrics} disabled={loading}>
                    {loading ? (
                      <ActivityIndicator color="#fff" />
                    ) : (
                      <Text style={styles.btnText}>🔄 Chuyển {biometricType} sang @{user.username}</Text>
                    )}
                  </TouchableOpacity>
                </View>
              ) : (
                /* Case C: No biometrics linked yet on this device */
                <View>
                  <Text style={styles.boxDesc}>
                    🔒 Kích hoạt {biometricType} cho điện thoại này để khi Đăng xuất, bạn có thể bấm 1 chạm để Đăng nhập lại ngay lập tức mà không cần gõ lại mật khẩu!
                  </Text>
                  <TouchableOpacity style={styles.btnPasskey} onPress={handleEnableBiometrics} disabled={loading}>
                    {loading ? (
                      <ActivityIndicator color="#fff" />
                    ) : (
                      <Text style={styles.btnText}>🔑 Kích hoạt {biometricType} cho @{user.username}</Text>
                    )}
                  </TouchableOpacity>
                </View>
              )}
            </View>

            <TouchableOpacity style={styles.btnOutline} onPress={handleLogout}>
              <Text style={styles.btnOutlineText}>🚪 Đăng xuất tài khoản</Text>
            </TouchableOpacity>
          </View>
        ) : (
          /* ==================== 2. LOGGED OUT LOGIN SCREEN ==================== */
          <View style={styles.card}>
            {/* Mode Switcher: Login / Register */}
            <View style={styles.tabContainer}>
              <TouchableOpacity
                style={[styles.tabBtn, mode === 'login' && styles.tabActive]}
                onPress={() => setMode('login')}
              >
                <Text style={[styles.tabText, mode === 'login' && styles.tabTextActive]}>Đăng nhập</Text>
              </TouchableOpacity>
              <TouchableOpacity
                style={[styles.tabBtn, mode === 'register' && styles.tabActive]}
                onPress={() => setMode('register')}
              >
                <Text style={[styles.tabText, mode === 'register' && styles.tabTextActive]}>Đăng ký</Text>
              </TouchableOpacity>
            </View>

            {mode === 'login' ? (
              <View>
                {/* PROMINENT QUICK BIOMETRIC LOGIN CARD (Standard Banking App Pattern: MoMo / Vietcombank / Techcombank) */}
                {savedBiometricAccount && isBiometricSupported && (
                  <View style={styles.biometricPromptCard}>
                    <Text style={styles.biometricTitle}>👋 Welcome back!</Text>
                    <Text style={styles.biometricUserText}>
                      {savedBiometricAccount.user.displayName || savedBiometricAccount.user.username} (@{savedBiometricAccount.user.username})
                    </Text>
                    <Text style={styles.biometricSubtext}>
                      Tài khoản @{savedBiometricAccount.user.username} đã bật {biometricType} trên thiết bị này.
                    </Text>

                    <TouchableOpacity
                      style={styles.btnBiometricBig}
                      onPress={handleBiometricLoginFromLoggedOut}
                      disabled={loading}
                    >
                      {loading ? (
                        <ActivityIndicator color="#fff" />
                      ) : (
                        <Text style={styles.btnBiometricBigText}>
                          ⚡ Đăng nhập bằng {biometricType}
                        </Text>
                      )}
                    </TouchableOpacity>

                    <View style={styles.divider}>
                      <Text style={styles.dividerText}>HOẶC ĐĂNG NHẬP MẬT KHẨU TÀI KHOẢN KHÁC</Text>
                    </View>
                  </View>
                )}

                {/* TRADITIONAL PASSWORD LOGIN FORM */}
                <View style={styles.form}>
                  <View style={styles.field}>
                    <Text style={styles.label}>Tên đăng nhập / Email</Text>
                    <TextInput
                      style={styles.input}
                      value={usernameOrEmail}
                      onChangeText={setUsernameOrEmail}
                      placeholder="Username hoặc email"
                      placeholderTextColor="#6b7280"
                      autoCapitalize="none"
                    />
                  </View>

                  <View style={styles.field}>
                    <Text style={styles.label}>Mật khẩu</Text>
                    <TextInput
                      style={styles.input}
                      value={password}
                      onChangeText={setPassword}
                      placeholder="••••••••"
                      placeholderTextColor="#6b7280"
                      secureTextEntry
                    />
                  </View>

                  <TouchableOpacity style={styles.btnPrimary} onPress={handlePasswordLogin} disabled={loading}>
                    {loading ? (
                      <ActivityIndicator color="#fff" />
                    ) : (
                      <Text style={styles.btnText}>Đăng nhập Mật khẩu</Text>
                    )}
                  </TouchableOpacity>
                </View>
              </View>
            ) : (
              /* REGISTRATION FORM */
              <View style={styles.form}>
                <View style={styles.field}>
                  <Text style={styles.label}>Tên đăng nhập *</Text>
                  <TextInput
                    style={styles.input}
                    value={regUsername}
                    onChangeText={setRegUsername}
                    placeholder="hiepnv"
                    placeholderTextColor="#6b7280"
                    autoCapitalize="none"
                  />
                </View>

                <View style={styles.field}>
                  <Text style={styles.label}>Email *</Text>
                  <TextInput
                    style={styles.input}
                    value={regEmail}
                    onChangeText={setRegEmail}
                    placeholder="user@smartcattle.com"
                    placeholderTextColor="#6b7280"
                    keyboardType="email-address"
                    autoCapitalize="none"
                  />
                </View>

                <View style={styles.field}>
                  <Text style={styles.label}>Họ và tên</Text>
                  <TextInput
                    style={styles.input}
                    value={regDisplayName}
                    onChangeText={setRegDisplayName}
                    placeholder="Nguyễn Võ Hiệp"
                    placeholderTextColor="#6b7280"
                  />
                </View>

                <View style={styles.field}>
                  <Text style={styles.label}>Mật khẩu *</Text>
                  <TextInput
                    style={styles.input}
                    value={regPassword}
                    onChangeText={setRegPassword}
                    placeholder="••••••••"
                    placeholderTextColor="#6b7280"
                    secureTextEntry
                  />
                </View>

                <TouchableOpacity style={styles.btnPrimary} onPress={handleRegister} disabled={loading}>
                  {loading ? (
                    <ActivityIndicator color="#fff" />
                  ) : (
                    <Text style={styles.btnText}>Tạo tài khoản mới</Text>
                  )}
                </TouchableOpacity>
              </View>
            )}
          </View>
        )}

        {/* Live Debug Logs Window */}
        <View style={[styles.card, styles.consoleCard]}>
          <View style={styles.consoleHeader}>
            <Text style={styles.consoleTitle}>📡 Mobile Realtime Logs</Text>
            <TouchableOpacity onPress={() => setLogs([])}>
              <Text style={styles.clearBtn}>Xóa log</Text>
            </TouchableOpacity>
          </View>
          <View style={styles.consoleBody}>
            {logs.length === 0 ? (
              <Text style={styles.emptyLog}>Chưa có log. Thực hiện Đăng nhập / Đăng xuất để theo dõi.</Text>
            ) : (
              logs.map((log) => (
                <View key={log.id} style={styles.logItem}>
                  <Text style={styles.logMeta}>
                    [{log.timestamp}] {log.type.toUpperCase()}: {log.message}
                  </Text>
                  {log.details && <Text style={styles.logDetails}>{log.details}</Text>}
                </View>
              ))
            )}
          </View>
        </View>
      </ScrollView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
    backgroundColor: '#0b0f19',
  },
  container: {
    padding: 16,
    gap: 14,
  },
  header: {
    alignItems: 'center',
    marginVertical: 10,
  },
  logo: {
    fontSize: 22,
    fontWeight: '800',
    color: '#a5b4fc',
  },
  subtitle: {
    fontSize: 12,
    color: '#9ca3af',
    marginTop: 4,
  },
  serverCard: {
    backgroundColor: '#161e31',
    padding: 12,
    borderRadius: 12,
    borderWidth: 1,
    borderColor: 'rgba(255, 255, 255, 0.08)',
  },
  serverLabel: {
    fontSize: 12,
    fontWeight: '600',
    color: '#9ca3af',
    marginBottom: 6,
  },
  serverInput: {
    backgroundColor: '#0f172a',
    color: '#6366f1',
    padding: 10,
    borderRadius: 8,
    fontSize: 13,
    borderWidth: 1,
    borderColor: '#374151',
  },
  alert: {
    padding: 12,
    borderRadius: 10,
  },
  alertError: {
    backgroundColor: 'rgba(239, 68, 68, 0.15)',
    borderWidth: 1,
    borderColor: 'rgba(239, 68, 68, 0.3)',
  },
  alertErrorText: {
    color: '#fca5a5',
    fontSize: 13,
  },
  alertSuccess: {
    backgroundColor: 'rgba(16, 185, 129, 0.15)',
    borderWidth: 1,
    borderColor: 'rgba(16, 185, 129, 0.3)',
  },
  alertSuccessText: {
    color: '#6ee7b7',
    fontSize: 13,
  },
  card: {
    backgroundColor: '#161e31',
    borderRadius: 16,
    padding: 18,
    borderWidth: 1,
    borderColor: 'rgba(255, 255, 255, 0.08)',
  },
  tabContainer: {
    flexDirection: 'row',
    backgroundColor: '#0f172a',
    borderRadius: 10,
    padding: 4,
    marginBottom: 16,
  },
  tabBtn: {
    flex: 1,
    paddingVertical: 10,
    alignItems: 'center',
    borderRadius: 8,
  },
  tabActive: {
    backgroundColor: '#6366f1',
  },
  tabText: {
    color: '#9ca3af',
    fontWeight: '600',
    fontSize: 14,
  },
  tabTextActive: {
    color: '#ffffff',
  },
  biometricPromptCard: {
    backgroundColor: '#0f172a',
    padding: 16,
    borderRadius: 14,
    borderWidth: 1,
    borderColor: '#6366f1',
    marginBottom: 16,
    alignItems: 'center',
  },
  biometricTitle: {
    fontSize: 18,
    fontWeight: '800',
    color: '#ffffff',
  },
  biometricUserText: {
    fontSize: 14,
    fontWeight: '700',
    color: '#a5b4fc',
    marginTop: 4,
  },
  biometricSubtext: {
    fontSize: 12,
    color: '#9ca3af',
    textAlign: 'center',
    marginTop: 6,
    marginBottom: 14,
  },
  btnBiometricBig: {
    backgroundColor: '#10b981',
    paddingVertical: 14,
    paddingHorizontal: 20,
    borderRadius: 12,
    width: '100%',
    alignItems: 'center',
    boxShadow: '0 4px 12px rgba(16, 185, 129, 0.3)',
  },
  btnBiometricBigText: {
    color: '#ffffff',
    fontWeight: '800',
    fontSize: 15,
  },
  divider: {
    marginTop: 16,
    paddingTop: 12,
    borderTopWidth: 1,
    borderTopColor: '#374151',
    width: '100%',
    alignItems: 'center',
  },
  dividerText: {
    fontSize: 10,
    fontWeight: '700',
    color: '#6b7280',
    letterSpacing: 1,
  },
  form: {
    gap: 12,
  },
  field: {
    gap: 5,
  },
  label: {
    color: '#d1d5db',
    fontSize: 12,
    fontWeight: '600',
  },
  input: {
    backgroundColor: '#0f172a',
    color: '#f3f4f6',
    padding: 12,
    borderRadius: 10,
    fontSize: 14,
    borderWidth: 1,
    borderColor: '#374151',
  },
  btnPrimary: {
    backgroundColor: '#6366f1',
    padding: 14,
    borderRadius: 10,
    alignItems: 'center',
    marginTop: 6,
  },
  btnPasskey: {
    backgroundColor: '#059669',
    padding: 12,
    borderRadius: 10,
    alignItems: 'center',
    marginTop: 10,
  },
  btnText: {
    color: '#ffffff',
    fontWeight: '700',
    fontSize: 14,
  },
  btnOutline: {
    borderWidth: 1,
    borderColor: '#374151',
    padding: 12,
    borderRadius: 10,
    alignItems: 'center',
    marginTop: 14,
  },
  btnOutlineText: {
    color: '#9ca3af',
    fontWeight: '600',
  },
  btnDangerOutline: {
    borderWidth: 1,
    borderColor: 'rgba(239, 68, 68, 0.4)',
    padding: 10,
    borderRadius: 8,
    alignItems: 'center',
    marginTop: 8,
  },
  btnDangerText: {
    color: '#fca5a5',
    fontSize: 12,
    fontWeight: '600',
  },
  userHeader: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    marginBottom: 16,
  },
  avatar: {
    width: 46,
    height: 46,
    borderRadius: 23,
    backgroundColor: '#6366f1',
    alignItems: 'center',
    justifyContent: 'center',
  },
  avatarText: {
    color: '#fff',
    fontSize: 18,
    fontWeight: '800',
  },
  userName: {
    color: '#f3f4f6',
    fontSize: 16,
    fontWeight: '700',
  },
  userEmail: {
    color: '#9ca3af',
    fontSize: 12,
  },
  passkeyBox: {
    backgroundColor: '#0f172a',
    padding: 14,
    borderRadius: 12,
    borderWidth: 1,
    borderColor: '#374151',
    gap: 10,
  },
  passkeyRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  boxTitle: {
    color: '#e5e7eb',
    fontWeight: '600',
    fontSize: 13,
  },
  boxDesc: {
    color: '#9ca3af',
    fontSize: 12,
    lineHeight: 18,
  },
  badge: {
    paddingHorizontal: 8,
    paddingVertical: 4,
    borderRadius: 12,
    fontSize: 11,
    fontWeight: '700',
    overflow: 'hidden',
  },
  badgeSuccess: {
    backgroundColor: 'rgba(16, 185, 129, 0.2)',
    color: '#34d399',
  },
  badgeWarning: {
    backgroundColor: 'rgba(245, 158, 11, 0.2)',
    color: '#fbbf24',
  },
  consoleCard: {
    marginTop: 4,
  },
  consoleHeader: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginBottom: 10,
  },
  consoleTitle: {
    color: '#e5e7eb',
    fontSize: 13,
    fontWeight: '700',
  },
  clearBtn: {
    color: '#6366f1',
    fontSize: 12,
  },
  consoleBody: {
    backgroundColor: '#0a0e17',
    borderRadius: 8,
    padding: 10,
    minHeight: 120,
  },
  emptyLog: {
    color: '#4b5563',
    fontSize: 12,
    textAlign: 'center',
    marginTop: 30,
  },
  logItem: {
    marginBottom: 8,
  },
  logMeta: {
    color: '#a5b4fc',
    fontSize: 11,
    fontFamily: Platform.OS === 'ios' ? 'Courier' : 'monospace',
  },
  logDetails: {
    color: '#34d399',
    fontSize: 10,
    fontFamily: Platform.OS === 'ios' ? 'Courier' : 'monospace',
    marginTop: 2,
  },
});
