import React, { useState, useEffect, useCallback } from 'react';
import {
  Text,
  View,
  TextInput,
  TouchableOpacity,
  ScrollView,
  ActivityIndicator,
  Platform,
} from 'react-native';
import '../../global.css';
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
  details?: unknown;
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
      (Platform.OS === 'web' ? 'http://localhost/api/v1' : 'http://192.168.1.5/api/v1'),
  );

  // Active Session State
  const [token, setToken] = useState<string | null>(null);
  const [user, setUser] = useState<User | null>(null);

  // Saved Biometric Account on device (Persists after Logout for quick unlock)
  const [savedBiometricAccount, setSavedBiometricAccount] = useState<SavedBiometricAccount | null>(
    null,
  );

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

  const addLog = useCallback((type: LogEntry['type'], message: string, details?: unknown) => {
    const entry: LogEntry = {
      id: Math.random().toString(36).substring(2, 9),
      timestamp: new Date().toLocaleTimeString('vi-VN'),
      type,
      message,
      details: details
        ? typeof details === 'string'
          ? details
          : JSON.stringify(details, null, 2)
        : undefined,
    };
    setLogs((prev) => [entry, ...prev]);
  }, []);

  // Check hardware biometrics & load saved biometric account from SecureStore on mount
  useEffect(() => {
    (async () => {
      try {
        let label = 'Sinh trắc học';
        // 1. Check Hardware Biometrics
        const compatible = await LocalAuthentication.hasHardwareAsync();
        setIsBiometricSupported(compatible);
        if (compatible) {
          const types = await LocalAuthentication.supportedAuthenticationTypesAsync();
          if (types.includes(LocalAuthentication.AuthenticationType.FACIAL_RECOGNITION)) {
            label = 'Face ID';
          } else if (types.includes(LocalAuthentication.AuthenticationType.FINGERPRINT)) {
            label = 'Vân tay';
          } else {
            label = 'Sinh trắc học';
          }
          setBiometricType(label);
        }

        // 2. Load Saved Biometric Account from SecureStore
        const storedData = await getStorageItem(SECURE_KEY_BIOMETRIC_ACCOUNT);
        if (storedData) {
          const parsed: SavedBiometricAccount = JSON.parse(storedData);
          setSavedBiometricAccount(parsed);
          addLog('info', `Thiết bị có sẵn khóa ${label} của tài khoản @${parsed.user.username}`);
        }
      } catch (e: unknown) {
        console.log('Error initializing biometrics/store:', e);
      }
    })();
  }, [addLog]);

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
      addLog('request', `POST ${serverUrl}/auth/register`, {
        username: regUsername,
        email: regEmail,
        deviceId,
      });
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
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Đăng ký thất bại';
      setErrorMsg(msg);
      addLog('error', 'Lỗi đăng ký', msg);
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
      if (
        savedBiometricAccount &&
        savedBiometricAccount.user.username !== data.data.user.username
      ) {
        await removeStorageItem(SECURE_KEY_BIOMETRIC_ACCOUNT);
        setSavedBiometricAccount(null);
        addLog(
          'info',
          `Tự động hủy liên kết Vân tay/Passkey cũ của @${savedBiometricAccount.user.username} do @${data.data.user.username} vừa đăng nhập.`,
        );
      }

      setSuccessMsg(`Đăng nhập mật khẩu thành công (@${data.data.user.username})!`);
      addLog('success', 'Đăng nhập mật khẩu thành công', data.data);
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Đăng nhập thất bại';
      setErrorMsg(msg);
      addLog('error', 'Lỗi đăng nhập', msg);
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

      setSuccessMsg(
        `🎉 Đã bật ${biometricType} cho tài khoản @${user.username}! Lần sau Đăng xuất bạn có thể mở app 1 chạm.`,
      );
      addLog('success', `Đã lưu khóa bảo mật ${biometricType} thiết bị cho @${user.username}`);
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Kích hoạt thất bại';
      setErrorMsg(msg);
      addLog('error', 'Lỗi kích hoạt', msg);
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
      addLog(
        'request',
        `Bật cảm biến quét ${biometricType} cho @${savedBiometricAccount.user.username}...`,
      );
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
          setSuccessMsg(
            `⚡ Đăng nhập bằng ${biometricType} thành công! Welcome back @${data.data.username}`,
          );
          addLog('success', `Đã khôi phục phiên làm việc qua ${biometricType}!`, data.data);
        } else {
          setToken(savedBiometricAccount.token);
          setUser(savedBiometricAccount.user);
          setSuccessMsg(
            `⚡ Đăng nhập bằng ${biometricType} thành công! Welcome back @${savedBiometricAccount.user.username}`,
          );
          addLog('success', `Đăng nhập sinh trắc học hoàn tất!`);
        }
      } catch {
        setToken(savedBiometricAccount.token);
        setUser(savedBiometricAccount.user);
        setSuccessMsg(
          `⚡ Đăng nhập bằng ${biometricType} thành công! Welcome back @${savedBiometricAccount.user.username}`,
        );
      }
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Xác thực sinh trắc học thất bại';
      setErrorMsg(msg);
      addLog('error', 'Lỗi đăng nhập sinh trắc học', msg);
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
  const isCurrentBioOwner =
    savedBiometricAccount && user && savedBiometricAccount.user.username === user.username;

  return (
    <SafeAreaView className="flex-1 bg-emerald-50/70">
      <ScrollView contentContainerStyle={{ padding: 16, gap: 14 }}>
        {/* App Header */}
        <View className="items-center my-2">
          <Text className="text-2xl font-extrabold text-emerald-800">🐄 SmartCattle Mobile</Text>
          <Text className="text-xs text-slate-500 mt-1">
            Xác thực Mật khẩu & Sinh trắc học (Passkey)
          </Text>
        </View>

        {/* Server Endpoint Config */}
        <View className="bg-white p-4 rounded-2xl border border-emerald-200 shadow-sm gap-2">
          <Text className="text-xs font-semibold text-slate-600 mb-1">📡 Server API Endpoint:</Text>
          <TextInput
            className="bg-slate-50 text-slate-950 p-2.5 rounded-xl text-xs border border-slate-200 placeholder:text-slate-400"
            value={serverUrl}
            onChangeText={setServerUrl}
            placeholder="http://192.168.1.x:8080/api/v1"
          />
        </View>

        {/* Alerts */}
        {errorMsg && (
          <View className="p-3 rounded-xl bg-red-50 border border-red-200">
            <Text className="text-xs text-red-700 font-medium">⚠️ {errorMsg}</Text>
          </View>
        )}
        {successMsg && (
          <View className="p-3 rounded-xl bg-emerald-100 border border-emerald-300">
            <Text className="text-xs text-emerald-800 font-medium">✅ {successMsg}</Text>
          </View>
        )}

        {/* MAIN VIEW: LOGGED IN (DASHBOARD) OR LOGGED OUT (LOGIN SCREEN) */}
        {token && user ? (
          /* ==================== 1. LOGGED IN DASHBOARD ==================== */
          <View className="bg-white rounded-2xl p-5 border border-emerald-200 shadow-sm gap-4">
            <View className="flex-row items-center gap-3">
              <View className="w-12 h-12 rounded-full bg-emerald-600 items-center justify-center shadow-md">
                <Text className="text-xl font-bold text-white">
                  {user.username.charAt(0).toUpperCase()}
                </Text>
              </View>
              <View className="flex-1">
                <Text className="text-lg font-bold text-slate-900">
                  {user.displayName || user.username}
                </Text>
                <Text className="text-xs text-slate-500">
                  @{user.username} • {user.email}
                </Text>
              </View>
            </View>

            {/* Passkey / Biometric Card */}
            <View className="bg-slate-50 border border-slate-200 rounded-xl p-3.5 gap-2.5 mt-2">
              <View className="flex-row justify-between items-center mb-1">
                <Text className="text-xs font-bold text-slate-800">
                  Đăng nhập Vân tay / Passkey:
                </Text>
                <View
                  className={`px-2.5 py-1 rounded-xl border ${
                    isCurrentBioOwner
                      ? 'bg-emerald-100 border-emerald-300'
                      : 'bg-amber-100 border-amber-200'
                  }`}
                >
                  <Text
                    className={`text-[10px] font-bold ${
                      isCurrentBioOwner ? 'text-emerald-800' : 'text-amber-800'
                    }`}
                  >
                    {isCurrentBioOwner
                      ? '🟢 Đã bật cho @' + user.username
                      : '🟠 Chưa bật cho @' + user.username}
                  </Text>
                </View>
              </View>

              {isCurrentBioOwner ? (
                /* Case A: Current logged in user is the owner of device biometrics */
                <View className="gap-2.5">
                  <Text className="text-xs text-slate-700 leading-5">
                    ✨ Điện thoại này đang bật Đăng nhập nhanh bằng {biometricType} cho tài khoản{' '}
                    <Text className="font-bold">@{user.username}</Text>. Khi bạn bấm Đăng xuất, màn
                    hình Login sẽ tự động hiển thị nút Đăng nhập bằng {biometricType}!
                  </Text>
                  <TouchableOpacity
                    className="border border-red-300 bg-red-50 py-2.5 rounded-xl items-center"
                    onPress={handleRemoveBiometricLink}
                  >
                    <Text className="text-xs text-red-800 font-semibold">
                      🗑️ Tắt / Hủy liên kết {biometricType}
                    </Text>
                  </TouchableOpacity>
                </View>
              ) : savedBiometricAccount ? (
                /* Case B: Device biometrics currently assigned to a DIFFERENT user -> Allows 1-tap instant takeover/switch! */
                <View className="gap-2.5">
                  <Text className="text-xs text-slate-700 leading-5">
                    💡 {biometricType} trên máy này hiện đang được gán cho tài khoản cũ{' '}
                    <Text className="font-bold">@{savedBiometricAccount.user.username}</Text>. Bạn
                    có thể bấm nút bên dưới để chuyển {biometricType} sang cho{' '}
                    <Text className="font-bold">@{user.username}</Text>!
                  </Text>
                  <TouchableOpacity
                    className="bg-emerald-600 py-3 rounded-xl items-center"
                    onPress={handleEnableBiometrics}
                    disabled={loading}
                  >
                    {loading ? (
                      <ActivityIndicator className="text-white" />
                    ) : (
                      <Text className="text-sm text-white font-bold">
                        🔄 Chuyển {biometricType} sang @{user.username}
                      </Text>
                    )}
                  </TouchableOpacity>
                </View>
              ) : (
                /* Case C: No biometrics linked yet on this device */
                <View className="gap-2.5">
                  <Text className="text-xs text-slate-700 leading-5">
                    🔒 Kích hoạt {biometricType} cho điện thoại này để khi Đăng xuất, bạn có thể bấm
                    1 chạm để Đăng nhập lại ngay lập tức mà không cần gõ lại mật khẩu!
                  </Text>
                  <TouchableOpacity
                    className="bg-emerald-600 py-3 rounded-xl items-center"
                    onPress={handleEnableBiometrics}
                    disabled={loading}
                  >
                    {loading ? (
                      <ActivityIndicator className="text-white" />
                    ) : (
                      <Text className="text-sm text-white font-bold">
                        🔑 Kích hoạt {biometricType} cho @{user.username}
                      </Text>
                    )}
                  </TouchableOpacity>
                </View>
              )}
            </View>

            <TouchableOpacity
              className="border border-slate-300 py-3 rounded-xl items-center mt-2"
              onPress={handleLogout}
            >
              <Text className="text-[13px] text-slate-700 font-semibold">
                🚪 Đăng xuất tài khoản
              </Text>
            </TouchableOpacity>
          </View>
        ) : (
          /* ==================== 2. LOGGED OUT LOGIN SCREEN ==================== */
          <View className="bg-white rounded-2xl p-5 border border-emerald-200 shadow-sm gap-4">
            {/* Mode Switcher: Login / Register */}
            <View className="flex-row bg-slate-100 p-1 rounded-xl mb-1">
              <TouchableOpacity
                className={`flex-1 py-2.5 items-center rounded-lg ${
                  mode === 'login' ? 'bg-white' : 'bg-transparent'
                }`}
                onPress={() => setMode('login')}
              >
                <Text
                  className={`text-sm ${
                    mode === 'login' ? 'text-emerald-700 font-bold' : 'text-slate-500 font-semibold'
                  }`}
                >
                  Đăng nhập
                </Text>
              </TouchableOpacity>
              <TouchableOpacity
                className={`flex-1 py-2.5 items-center rounded-lg ${
                  mode === 'register' ? 'bg-white' : 'bg-transparent'
                }`}
                onPress={() => setMode('register')}
              >
                <Text
                  className={`text-sm ${
                    mode === 'register'
                      ? 'text-emerald-700 font-bold'
                      : 'text-slate-500 font-semibold'
                  }`}
                >
                  Đăng ký
                </Text>
              </TouchableOpacity>
            </View>

            {mode === 'login' ? (
              <View className="gap-3.5">
                {/* PROMINENT QUICK BIOMETRIC LOGIN CARD */}
                {savedBiometricAccount && isBiometricSupported && (
                  <View className="bg-emerald-50 p-4 rounded-xl border border-emerald-300 mb-2 items-center gap-2">
                    <Text className="text-lg font-extrabold text-slate-900">👋 Welcome back!</Text>
                    <Text className="text-sm font-bold text-emerald-800">
                      {savedBiometricAccount.user.displayName ||
                        savedBiometricAccount.user.username}{' '}
                      (@{savedBiometricAccount.user.username})
                    </Text>
                    <Text className="text-xs text-slate-600 text-center mb-1">
                      Tài khoản @{savedBiometricAccount.user.username} đã bật {biometricType} trên
                      thiết bị này.
                    </Text>

                    <TouchableOpacity
                      className="bg-emerald-600 py-3.5 px-5 rounded-xl w-full items-center"
                      onPress={handleBiometricLoginFromLoggedOut}
                      disabled={loading}
                    >
                      {loading ? (
                        <ActivityIndicator className="text-white" />
                      ) : (
                        <Text className="text-[15px] text-white font-extrabold">
                          ⚡ Đăng nhập bằng {biometricType}
                        </Text>
                      )}
                    </TouchableOpacity>

                    <View className="mt-3 pt-2.5 border-t border-slate-300 w-full items-center">
                      <Text className="text-[10px] font-bold text-slate-400 tracking-wide">
                        HOẶC ĐĂNG NHẬP MẬT KHẨU TÀI KHOẢN KHÁC
                      </Text>
                    </View>
                  </View>
                )}

                {/* TRADITIONAL PASSWORD LOGIN FORM */}
                <View className="gap-3">
                  <View className="gap-1">
                    <Text className="text-xs font-semibold text-slate-700">
                      Tên đăng nhập / Email
                    </Text>
                    <TextInput
                      className="bg-slate-50 text-slate-900 p-3 rounded-xl text-[13px] border border-slate-300 placeholder:text-slate-400"
                      value={usernameOrEmail}
                      onChangeText={setUsernameOrEmail}
                      placeholder="Username hoặc email"
                      autoCapitalize="none"
                    />
                  </View>

                  <View className="gap-1">
                    <Text className="text-xs font-semibold text-slate-700">Mật khẩu</Text>
                    <TextInput
                      className="bg-slate-50 text-slate-900 p-3 rounded-xl text-[13px] border border-slate-300 placeholder:text-slate-400"
                      value={password}
                      onChangeText={setPassword}
                      placeholder="••••••••"
                      secureTextEntry
                    />
                  </View>

                  <TouchableOpacity
                    className="bg-emerald-700 py-3.5 rounded-xl items-center mt-1.5"
                    onPress={handlePasswordLogin}
                    disabled={loading}
                  >
                    {loading ? (
                      <ActivityIndicator className="text-white" />
                    ) : (
                      <Text className="text-sm text-white font-bold">Đăng nhập Mật khẩu</Text>
                    )}
                  </TouchableOpacity>
                </View>
              </View>
            ) : (
              /* REGISTRATION FORM */
              <View className="gap-3">
                <View className="gap-1">
                  <Text className="text-xs font-semibold text-slate-700">Tên đăng nhập *</Text>
                  <TextInput
                    className="bg-slate-50 text-slate-900 p-3 rounded-xl text-[13px] border border-slate-300 placeholder:text-slate-400"
                    value={regUsername}
                    onChangeText={setRegUsername}
                    placeholder="hiepnv"
                    autoCapitalize="none"
                  />
                </View>

                <View className="gap-1">
                  <Text className="text-xs font-semibold text-slate-700">Email *</Text>
                  <TextInput
                    className="bg-slate-50 text-slate-900 p-3 rounded-xl text-[13px] border border-slate-300 placeholder:text-slate-400"
                    value={regEmail}
                    onChangeText={setRegEmail}
                    placeholder="user@smartcattle.com"
                    keyboardType="email-address"
                    autoCapitalize="none"
                  />
                </View>

                <View className="gap-1">
                  <Text className="text-xs font-semibold text-slate-700">Họ và tên</Text>
                  <TextInput
                    className="bg-slate-50 text-slate-900 p-3 rounded-xl text-[13px] border border-slate-300 placeholder:text-slate-400"
                    value={regDisplayName}
                    onChangeText={setRegDisplayName}
                    placeholder="Nguyễn Võ Hiệp"
                  />
                </View>

                <View className="gap-1">
                  <Text className="text-xs font-semibold text-slate-700">Mật khẩu *</Text>
                  <TextInput
                    className="bg-slate-50 text-slate-900 p-3 rounded-xl text-[13px] border border-slate-300 placeholder:text-slate-400"
                    value={regPassword}
                    onChangeText={setRegPassword}
                    placeholder="••••••••"
                    secureTextEntry
                  />
                </View>

                <TouchableOpacity
                  className="bg-emerald-700 py-3.5 rounded-xl items-center mt-1.5"
                  onPress={handleRegister}
                  disabled={loading}
                >
                  {loading ? (
                    <ActivityIndicator className="text-white" />
                  ) : (
                    <Text className="text-sm text-white font-bold">Tạo tài khoản mới</Text>
                  )}
                </TouchableOpacity>
              </View>
            )}
          </View>
        )}

        {/* Live Debug Logs Window */}
        <View className="bg-slate-900 rounded-2xl p-4 h-80 mt-1 gap-2">
          <View className="flex-row justify-between items-center pb-2 border-b border-slate-800">
            <Text className="text-xs font-bold text-green-400">📡 Mobile Realtime Logs</Text>
            <TouchableOpacity onPress={() => setLogs([])}>
              <Text className="text-[11px] text-slate-400">Xóa log</Text>
            </TouchableOpacity>
          </View>
          <ScrollView className="flex-1">
            {logs.length === 0 ? (
              <Text className="text-xs text-slate-500 text-center mt-8">
                Chưa có log. Thực hiện Đăng nhập / Đăng xuất để theo dõi.
              </Text>
            ) : (
              logs.map((log) => (
                <View key={log.id} className="mb-2 p-2 rounded-md bg-white/[0.04]">
                  <Text className="text-[11px] text-slate-200 font-mono">
                    [{log.timestamp}] {log.type.toUpperCase()}: {log.message}
                  </Text>
                  {Boolean(log.details) && (
                    <Text className="text-[10px] text-emerald-200 mt-1 font-mono">
                      {typeof log.details === 'string'
                        ? log.details
                        : JSON.stringify(log.details, null, 2)}
                    </Text>
                  )}
                </View>
              ))
            )}
          </ScrollView>
        </View>
      </ScrollView>
    </SafeAreaView>
  );
}
