import { t as ui } from '@lingui/core/macro';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { isRunningInExpoGo } from 'expo';
import Constants, { ExecutionEnvironment } from 'expo-constants';
import * as Device from 'expo-device';
import * as Notifications from 'expo-notifications';
import { Platform } from 'react-native';

export const pushProjectId =
  Constants.expoConfig?.extra?.eas?.projectId ?? Constants.easConfig?.projectId;
export const supportsPush =
  Platform.OS !== 'web' &&
  !isRunningInExpoGo() &&
  Device.isDevice &&
  !!pushProjectId &&
  Constants.executionEnvironment !== ExecutionEnvironment.StoreClient;

export const devicePushPermissionKey = ['device-push-permission'] as const;

export async function ensureDevicePushChannel() {
  if (Platform.OS !== 'android') return;
  await Notifications.setNotificationChannelAsync('default', {
    name: ui`Thông báo SmartCattle`,
    // Android NotificationManager.IMPORTANCE_HIGH (heads-up banner and sound).
    importance: 4,
    vibrationPattern: [0, 250, 150, 250],
    lightColor: '#00875a',
  });
}

/** Reads quietly on launch; only an explicit settings action calls request(). */
export function useDevicePushPermission() {
  const client = useQueryClient();
  const { data: permission } = useQuery({
    queryKey: devicePushPermissionKey,
    queryFn: Notifications.getPermissionsAsync,
    enabled: supportsPush,
    // Signed-in root revalidates on foreground, including return from system Settings.
    staleTime: Infinity,
    retry: false,
    networkMode: 'always',
    meta: { offline: false },
  });

  async function request() {
    if (!supportsPush) return;
    const result = await Notifications.getPermissionsAsync();
    if (result.granted || !result.canAskAgain) {
      client.setQueryData(devicePushPermissionKey, result);
      return;
    }
    // Android requires a channel before requesting the notification permission.
    await ensureDevicePushChannel();
    client.setQueryData(devicePushPermissionKey, await Notifications.requestPermissionsAsync());
  }

  return { supported: supportsPush, permission, request };
}
