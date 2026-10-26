import React from 'react';
import { View, Text, TouchableOpacity, ActivityIndicator } from 'react-native';
import type { DevUser } from '../types';

interface Props {
  user: DevUser;
  biometricType: string;
  isCurrentBioOwner: boolean;
  loading: boolean;
  onEnableBiometrics: () => Promise<void>;
  onRemoveBiometricLink: () => Promise<void>;
  onLogout: () => void;
}

export function DevUserProfile({
  user,
  biometricType,
  isCurrentBioOwner,
  loading,
  onEnableBiometrics,
  onRemoveBiometricLink,
  onLogout,
}: Props) {
  return (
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

      <View className="bg-slate-50 border border-slate-200 rounded-xl p-3.5 gap-2.5 mt-2">
        <View className="flex-row justify-between items-center mb-1">
          <Text className="text-xs font-bold text-slate-800">Đăng nhập Vân tay / Passkey:</Text>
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
                ? `🟢 Đã bật cho @${user.username}`
                : `🟠 Chưa bật cho @${user.username}`}
            </Text>
          </View>
        </View>

        {isCurrentBioOwner ? (
          <View className="gap-2.5">
            <Text className="text-xs text-slate-700 leading-5">
              ✨ Điện thoại này đang bật Đăng nhập nhanh bằng {biometricType} cho tài khoản{' '}
              <Text className="font-bold">@{user.username}</Text>.
            </Text>
            <TouchableOpacity
              className="border border-red-300 bg-red-50 py-2.5 rounded-xl items-center"
              onPress={onRemoveBiometricLink}
            >
              <Text className="text-xs text-red-800 font-semibold">
                🗑️ Tắt / Hủy liên kết {biometricType}
              </Text>
            </TouchableOpacity>
          </View>
        ) : (
          <View className="gap-2.5">
            <Text className="text-xs text-slate-700 leading-5">
              🔒 Kích hoạt {biometricType} cho thiết bị này để mở app 1 chạm.
            </Text>
            <TouchableOpacity
              className="bg-emerald-600 py-3 rounded-xl items-center"
              onPress={onEnableBiometrics}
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
        onPress={onLogout}
      >
        <Text className="text-[13px] text-slate-700 font-semibold">🚪 Đăng xuất tài khoản</Text>
      </TouchableOpacity>
    </View>
  );
}
