import { useQueryClient } from '@tanstack/react-query';
import Constants from 'expo-constants';
import * as Device from 'expo-device';
import * as Notifications from 'expo-notifications';
import { router } from 'expo-router';
import { useEffect, useRef } from 'react';
import { Platform } from 'react-native';
import { eventDestination } from '@/api/push.api';
import { PUSH_ENVIRONMENT } from '@/config';
import { useProfile } from '@/hooks/useAuth';
import { registerThisPhone } from '@/lib/push';
import { pushRoute } from '../utils/notice';

// A push that arrives while the app is open still shows, like one from the lock screen.
Notifications.setNotificationHandler({
  handleNotification: async () => ({
    shouldShowBanner: true,
    shouldShowList: true,
    shouldPlaySound: true,
    shouldSetBadge: false,
  }),
});

/** The Expo project this build pushes through (app.json extra.eas.projectId, written by `eas init`). */
const projectId = (): string | undefined =>
  Constants.expoConfig?.extra?.eas?.projectId ?? Constants.easConfig?.projectId;

/**
 * Push for the signed-in worker: asks once for permission, registers this phone with the server (again when the
 * token or the language changes) and, allowed, turns the push channel on in their notification choices; refreshes the bell when a push arrives, and opens what a tapped push is about,
 * asking the server where it leads (the push itself carries only an event id). Off on the web, on a simulator and in a
 * build without an Expo project; a server with push turned off simply refuses, and nothing changes.
 */
export function usePushNotifications() {
  const { farmId, locale } = useProfile();
  const client = useQueryClient();
  const opened = useRef<string | null>(null);

  useEffect(() => {
    const project = projectId();
    if (Platform.OS === 'web' || !Device.isDevice || !project) return;
    const register = (pushToken: string) =>
      registerThisPhone(
        {
          projectId: project,
          environment: PUSH_ENVIRONMENT,
          platform: Platform.OS === 'ios' ? 'IOS' : 'ANDROID',
          locale: locale ?? 'vi',
          pushToken,
        },
        farmId,
      ).catch(() => undefined);
    let live = true;
    void (async () => {
      if (Platform.OS === 'android') {
        await Notifications.setNotificationChannelAsync('default', {
          name: 'Thông báo SmartCattle',
          // Android NotificationManager.IMPORTANCE_HIGH = 4 (heads-up banner + sound).
          importance: 4,
          vibrationPattern: [0, 250, 250, 250],
          lightColor: '#00875a',
        }).catch(() => undefined);
      }
      let { status } = await Notifications.getPermissionsAsync();
      if (status !== 'granted') ({ status } = await Notifications.requestPermissionsAsync());
      if (status !== 'granted' || !live) return;
      const token = await Notifications.getExpoPushTokenAsync({ projectId: project });
      if (live) await register(token.data);
    })().catch(() => undefined);
    const renewed = Notifications.addPushTokenListener(
      () =>
        void Notifications.getExpoPushTokenAsync({ projectId: project })
          .then((t) => register(t.data))
          .catch(() => undefined),
    );
    return () => {
      live = false;
      renewed.remove();
    };
  }, [locale, farmId]);

  useEffect(() => {
    const arrived = Notifications.addNotificationReceivedListener(
      () => void client.invalidateQueries({ queryKey: ['notices', farmId] }),
    );
    return () => arrived.remove();
  }, [client, farmId]);

  const tapped = Notifications.useLastNotificationResponse();
  useEffect(() => {
    const eventId = tapped?.notification.request.content.data?.eventId;
    if (typeof eventId !== 'string' || opened.current === eventId) return;
    opened.current = eventId;
    void client.invalidateQueries({ queryKey: ['notices', farmId] });
    eventDestination(eventId)
      .then((to) => router.push(pushRoute(to, farmId)))
      .catch(() => router.push({ pathname: '/bell', params: {} }))
      .finally(
        () => void Notifications.clearLastNotificationResponseAsync().catch(() => undefined),
      );
  }, [tapped, client, farmId]);
}

/** Mounted once behind sign-in. */
export function PushNotifications() {
  usePushNotifications();
  return null;
}
