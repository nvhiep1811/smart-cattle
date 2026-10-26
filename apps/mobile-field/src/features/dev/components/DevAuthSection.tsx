import React from 'react';
import { View, Text, TextInput, TouchableOpacity, ActivityIndicator } from 'react-native';
import type { SavedBiometricAccount } from '../types';

interface Props {
  mode: 'login' | 'register';
  onChangeMode: (mode: 'login' | 'register') => void;
  loading: boolean;
  savedBiometricAccount: SavedBiometricAccount | null;
  isBiometricSupported: boolean;
  biometricType: string;
  onBiometricLogin: () => Promise<void>;
  usernameOrEmail: string;
  onChangeUsernameOrEmail: (val: string) => void;
  password: string;
  onChangePassword: (val: string) => void;
  onPasswordLogin: () => Promise<void>;
  regUsername: string;
  onChangeRegUsername: (val: string) => void;
  regEmail: string;
  onChangeRegEmail: (val: string) => void;
  regDisplayName: string;
  onChangeRegDisplayName: (val: string) => void;
  regPassword: string;
  onChangeRegPassword: (val: string) => void;
  onRegister: () => Promise<void>;
}

export function DevAuthSection({
  mode,
  onChangeMode,
  loading,
  savedBiometricAccount,
  isBiometricSupported,
  biometricType,
  onBiometricLogin,
  usernameOrEmail,
  onChangeUsernameOrEmail,
  password,
  onChangePassword,
  onPasswordLogin,
  regUsername,
  onChangeRegUsername,
  regEmail,
  onChangeRegEmail,
  regDisplayName,
  onChangeRegDisplayName,
  regPassword,
  onChangeRegPassword,
  onRegister,
}: Props) {
  return (
    <View className="bg-white rounded-2xl p-5 border border-emerald-200 shadow-sm gap-4">
      <View className="flex-row bg-slate-100 p-1 rounded-xl mb-1">
        <TouchableOpacity
          className={`flex-1 py-2.5 items-center rounded-lg ${
            mode === 'login' ? 'bg-white' : 'bg-transparent'
          }`}
          onPress={() => onChangeMode('login')}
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
          onPress={() => onChangeMode('register')}
        >
          <Text
            className={`text-sm ${
              mode === 'register' ? 'text-emerald-700 font-bold' : 'text-slate-500 font-semibold'
            }`}
          >
            Đăng ký
          </Text>
        </TouchableOpacity>
      </View>

      {mode === 'login' ? (
        <View className="gap-3.5">
          {savedBiometricAccount && isBiometricSupported && (
            <View className="bg-emerald-50 p-4 rounded-xl border border-emerald-300 mb-2 items-center gap-2">
              <Text className="text-lg font-extrabold text-slate-900">👋 Welcome back!</Text>
              <Text className="text-sm font-bold text-emerald-800">
                {savedBiometricAccount.user.displayName || savedBiometricAccount.user.username} (@
                {savedBiometricAccount.user.username})
              </Text>
              <Text className="text-xs text-slate-600 text-center mb-1">
                Tài khoản @{savedBiometricAccount.user.username} đã bật {biometricType}.
              </Text>

              <TouchableOpacity
                className="bg-emerald-600 py-3.5 px-5 rounded-xl w-full items-center"
                onPress={onBiometricLogin}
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
                  HOẶC ĐĂNG NHẬP MẬT KHẨU
                </Text>
              </View>
            </View>
          )}

          <View className="gap-3">
            <View className="gap-1">
              <Text className="text-xs font-semibold text-slate-700">Tên đăng nhập / Email</Text>
              <TextInput
                className="bg-slate-50 text-slate-900 p-3 rounded-xl text-[13px] border border-slate-300 placeholder:text-slate-400"
                value={usernameOrEmail}
                onChangeText={onChangeUsernameOrEmail}
                placeholder="Username hoặc email"
                autoCapitalize="none"
              />
            </View>

            <View className="gap-1">
              <Text className="text-xs font-semibold text-slate-700">Mật khẩu</Text>
              <TextInput
                className="bg-slate-50 text-slate-900 p-3 rounded-xl text-[13px] border border-slate-300 placeholder:text-slate-400"
                value={password}
                onChangeText={onChangePassword}
                placeholder="••••••••"
                secureTextEntry
              />
            </View>

            <TouchableOpacity
              className="bg-emerald-700 py-3.5 rounded-xl items-center mt-1.5"
              onPress={onPasswordLogin}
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
        <View className="gap-3">
          <View className="gap-1">
            <Text className="text-xs font-semibold text-slate-700">Tên đăng nhập *</Text>
            <TextInput
              className="bg-slate-50 text-slate-900 p-3 rounded-xl text-[13px] border border-slate-300 placeholder:text-slate-400"
              value={regUsername}
              onChangeText={onChangeRegUsername}
              placeholder="worker01"
              autoCapitalize="none"
            />
          </View>

          <View className="gap-1">
            <Text className="text-xs font-semibold text-slate-700">Email *</Text>
            <TextInput
              className="bg-slate-50 text-slate-900 p-3 rounded-xl text-[13px] border border-slate-300 placeholder:text-slate-400"
              value={regEmail}
              onChangeText={onChangeRegEmail}
              placeholder="worker@smartcattle.com"
              keyboardType="email-address"
              autoCapitalize="none"
            />
          </View>

          <View className="gap-1">
            <Text className="text-xs font-semibold text-slate-700">Họ và tên</Text>
            <TextInput
              className="bg-slate-50 text-slate-900 p-3 rounded-xl text-[13px] border border-slate-300 placeholder:text-slate-400"
              value={regDisplayName}
              onChangeText={onChangeRegDisplayName}
              placeholder="Nguyễn Văn A"
            />
          </View>

          <View className="gap-1">
            <Text className="text-xs font-semibold text-slate-700">Mật khẩu *</Text>
            <TextInput
              className="bg-slate-50 text-slate-900 p-3 rounded-xl text-[13px] border border-slate-300 placeholder:text-slate-400"
              value={regPassword}
              onChangeText={onChangeRegPassword}
              placeholder="••••••••"
              secureTextEntry
            />
          </View>

          <TouchableOpacity
            className="bg-emerald-700 py-3.5 rounded-xl items-center mt-1.5"
            onPress={onRegister}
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
  );
}
