import React, { useState, useEffect, useCallback } from 'react';
import { View, Text, ScrollView, Platform } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import * as LocalAuthentication from 'expo-local-authentication';
import { getStorageItem, setStorageItem, removeStorageItem } from '@/lib/auth/token-storage';
import { getInstallationId } from '@/lib/device';
import { DevLogViewer, type LogEntry } from '../components/DevLogViewer';
import { DevServerConfig } from '../components/DevServerConfig';
import { DevUserProfile } from '../components/DevUserProfile';
import { DevAuthSection } from '../components/DevAuthSection';
import type { DevUser, SavedBiometricAccount } from '../types';

const SECURE_KEY_BIOMETRIC_ACCOUNT = 'smartcattle_biometric_acc';

export default function DevConsoleScreen() {
  const [serverUrl, setServerUrl] = useState(
    process.env.EXPO_PUBLIC_API_URL ||
      (Platform.OS === 'web' ? 'http://localhost:8080/api/v1' : 'http://192.168.23.9:8080/api/v1'),
  );

  const [token, setToken] = useState<string | null>(null);
  const [user, setUser] = useState<DevUser | null>(null);
  const [savedBiometricAccount, setSavedBiometricAccount] = useState<SavedBiometricAccount | null>(
    null,
  );
  const [mode, setMode] = useState<'login' | 'register'>('login');

  const [usernameOrEmail, setUsernameOrEmail] = useState('');
  const [password, setPassword] = useState('');
  const [regUsername, setRegUsername] = useState('');
  const [regEmail, setRegEmail] = useState('');
  const [regPassword, setRegPassword] = useState('');
  const [regDisplayName, setRegDisplayName] = useState('');

  const [isBiometricSupported, setIsBiometricSupported] = useState(false);
  const [biometricType, setBiometricType] = useState<string>('Sinh trắc học');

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

  useEffect(() => {
    (async () => {
      try {
        let label = 'Sinh trắc học';
        const compatible = await LocalAuthentication.hasHardwareAsync();
        setIsBiometricSupported(compatible);
        if (compatible) {
          const types = await LocalAuthentication.supportedAuthenticationTypesAsync();
          if (types.includes(LocalAuthentication.AuthenticationType.FACIAL_RECOGNITION)) {
            label = 'Face ID';
          } else if (types.includes(LocalAuthentication.AuthenticationType.FINGERPRINT)) {
            label = 'Vân tay';
          }
          setBiometricType(label);
        }

        const storedData = await getStorageItem(SECURE_KEY_BIOMETRIC_ACCOUNT);
        if (storedData) {
          const parsed: SavedBiometricAccount = JSON.parse(storedData);
          setSavedBiometricAccount(parsed);
          addLog('info', `Thiết bị có sẵn khóa ${label} của tài khoản @${parsed.user.username}`);
        }
      } catch (e: unknown) {
        console.warn('Error initializing biometrics/store in DevConsole:', e);
      }
    })();
  }, [addLog]);

  const handleRegister = async () => {
    if (!regUsername || !regEmail || !regPassword) {
      setErrorMsg('Vui lòng nhập Tên đăng nhập, Email và Mật khẩu.');
      return;
    }
    setErrorMsg(null);
    setSuccessMsg(null);
    setLoading(true);

    try {
      const deviceId = await getInstallationId();
      addLog('request', `POST ${serverUrl}/auth/register`, {
        username: regUsername,
        email: regEmail,
        deviceId,
      });
      const res = await fetch(`${serverUrl}/auth/register`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'X-Device-Id': deviceId },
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

  const handlePasswordLogin = async () => {
    if (!usernameOrEmail || !password) {
      setErrorMsg('Vui lòng nhập Username/Email và Mật khẩu.');
      return;
    }
    setErrorMsg(null);
    setSuccessMsg(null);
    setLoading(true);

    try {
      const deviceId = await getInstallationId();
      addLog('request', `POST ${serverUrl}/auth/login`, { usernameOrEmail, deviceId });
      const res = await fetch(`${serverUrl}/auth/login`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'X-Device-Id': deviceId },
        body: JSON.stringify({ usernameOrEmail, password, deviceId }),
      });

      const data = await res.json();
      if (!data.success) throw new Error(data.message);

      setToken(data.data.token);
      setUser(data.data.user);

      if (
        savedBiometricAccount &&
        savedBiometricAccount.user.username !== data.data.user.username
      ) {
        await removeStorageItem(SECURE_KEY_BIOMETRIC_ACCOUNT);
        setSavedBiometricAccount(null);
        addLog(
          'info',
          `Tự động hủy liên kết Vân tay cũ của @${savedBiometricAccount.user.username} do @${data.data.user.username} vừa đăng nhập.`,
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

      const updatedUser: DevUser = { ...user, hasPasskey: true };
      const biometricData: SavedBiometricAccount = { token, user: updatedUser };

      await setStorageItem(SECURE_KEY_BIOMETRIC_ACCOUNT, JSON.stringify(biometricData));
      setSavedBiometricAccount(biometricData);
      setUser(updatedUser);

      setSuccessMsg(`🎉 Đã bật ${biometricType} cho tài khoản @${user.username}!`);
      addLog('success', `Đã lưu khóa bảo mật ${biometricType} cho @${user.username}`);
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Kích hoạt thất bại';
      setErrorMsg(msg);
      addLog('error', 'Lỗi kích hoạt', msg);
    } finally {
      setLoading(false);
    }
  };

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

      try {
        const deviceId = await getInstallationId();
        const res = await fetch(`${serverUrl}/auth/me`, {
          headers: {
            Authorization: `Bearer ${savedBiometricAccount.token}`,
            'X-Device-Id': deviceId,
          },
        });
        const data = await res.json();
        const finalUser = data.success ? data.data : savedBiometricAccount.user;
        setToken(savedBiometricAccount.token);
        setUser(finalUser);
        setSuccessMsg(`⚡ Đăng nhập bằng ${biometricType} thành công! Chào @${finalUser.username}`);
        addLog('success', `Đã khôi phục phiên làm việc qua ${biometricType}!`, finalUser);
      } catch {
        setToken(savedBiometricAccount.token);
        setUser(savedBiometricAccount.user);
        setSuccessMsg(`⚡ Đăng nhập offline bằng ${biometricType} hoàn tất!`);
      }
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Xác thực sinh trắc học thất bại';
      setErrorMsg(msg);
      addLog('error', 'Lỗi đăng nhập sinh trắc học', msg);
    } finally {
      setLoading(false);
    }
  };

  const handleLogout = () => {
    setToken(null);
    setUser(null);
    setSuccessMsg('Đã đăng xuất tài khoản.');
    setErrorMsg(null);
    addLog('info', 'Đã đăng xuất khỏi Dev Console.');
  };

  const handleRemoveBiometricLink = async () => {
    await removeStorageItem(SECURE_KEY_BIOMETRIC_ACCOUNT);
    setSavedBiometricAccount(null);
    if (user) setUser({ ...user, hasPasskey: false });
    setSuccessMsg('Đã hủy liên kết Vân tay / Passkey khỏi thiết bị này.');
    addLog('info', 'Đã xóa khóa sinh trắc học khỏi thiết bị.');
  };

  const isCurrentBioOwner = Boolean(
    savedBiometricAccount && user && savedBiometricAccount.user.username === user.username,
  );

  return (
    <SafeAreaView style={{ flex: 1, backgroundColor: '#f1f5f9' }}>
      <ScrollView contentContainerStyle={{ padding: 16, gap: 14 }}>
        <View style={{ alignItems: 'center', marginVertical: 8 }}>
          <Text style={{ fontSize: 24, fontWeight: '800', color: '#065f46' }}>
            🐄 SmartCattle Dev Console
          </Text>
          <Text style={{ fontSize: 12, color: '#64748b', marginTop: 4 }}>
            Xác thực Mật khẩu & Sinh trắc học (Passkey Test Suite)
          </Text>
        </View>

        <DevServerConfig serverUrl={serverUrl} onChangeServerUrl={setServerUrl} />

        {errorMsg && (
          <View
            style={{
              padding: 12,
              borderRadius: 12,
              backgroundColor: '#fef2f2',
              borderWidth: 1,
              borderColor: '#fecaca',
            }}
          >
            <Text style={{ fontSize: 12, color: '#b91c1c', fontWeight: '500' }}>⚠️ {errorMsg}</Text>
          </View>
        )}
        {successMsg && (
          <View
            style={{
              padding: 12,
              borderRadius: 12,
              backgroundColor: '#d1fae5',
              borderWidth: 1,
              borderColor: '#6ee7b7',
            }}
          >
            <Text style={{ fontSize: 12, color: '#065f46', fontWeight: '500' }}>
              ✅ {successMsg}
            </Text>
          </View>
        )}

        {token && user ? (
          <DevUserProfile
            user={user}
            biometricType={biometricType}
            isCurrentBioOwner={isCurrentBioOwner}
            loading={loading}
            onEnableBiometrics={handleEnableBiometrics}
            onRemoveBiometricLink={handleRemoveBiometricLink}
            onLogout={handleLogout}
          />
        ) : (
          <DevAuthSection
            mode={mode}
            onChangeMode={setMode}
            loading={loading}
            savedBiometricAccount={savedBiometricAccount}
            isBiometricSupported={isBiometricSupported}
            biometricType={biometricType}
            onBiometricLogin={handleBiometricLoginFromLoggedOut}
            usernameOrEmail={usernameOrEmail}
            onChangeUsernameOrEmail={setUsernameOrEmail}
            password={password}
            onChangePassword={setPassword}
            onPasswordLogin={handlePasswordLogin}
            regUsername={regUsername}
            onChangeRegUsername={setRegUsername}
            regEmail={regEmail}
            onChangeRegEmail={setRegEmail}
            regDisplayName={regDisplayName}
            onChangeRegDisplayName={setRegDisplayName}
            regPassword={regPassword}
            onChangeRegPassword={setRegPassword}
            onRegister={handleRegister}
          />
        )}

        <DevLogViewer logs={logs} onClear={() => setLogs([])} />
      </ScrollView>
    </SafeAreaView>
  );
}
