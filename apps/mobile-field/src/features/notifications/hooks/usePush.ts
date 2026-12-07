import { useQueryClient } from '@tanstack/react-query';
import Constants from 'expo-constants';
import * as Device from 'expo-device';
import * as Notifications from 'expo-notifications';
import { router } from 'expo-router';
import { useEffect, useRef } from 'react';
import { Platform } from 'react-native';
import { markNoticeRead } from '@/api/notifications.api';
import { eventDestination } from '@/api/push.api';
import { PUSH_ENVIRONMENT } from '@/config';
import { useProfile } from '@/hooks/useAuth';
import { registerThisPhone } from '@/lib/push';
import { createPushTokenTracker, type PushTokenTracker } from '@/lib/pushInstallation';
import { openTappedPush } from '../utils/notice';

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
  const { userId, farmId, locale } = useProfile();
  const client = useQueryClient();
  const opened = useRef<string | null>(null);
  const trackerRef = useRef<PushTokenTracker | null>(null);
  const expoTokenRef = useRef<{ projectId: string; expoToken: string } | null>(null);

  useEffect(() => {
    const project = projectId();
    if (Platform.OS === 'web' || !Device.isDevice || !project) return;
    const tracker = (trackerRef.current ??= createPushTokenTracker());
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
        userId,
      ).catch(() => undefined);
    let live = true;
    const renewed = Notifications.addPushTokenListener((devicePushToken) => {
      if (!live || !tracker.shouldHandleListenerToken(devicePushToken)) return;
      // Pass devicePushToken explicitly so getExpoPushTokenAsync does not call getDevicePushTokenAsync()
      // again and emit another onDevicePushToken event (which otherwise loops indefinitely).
      void Notifications.getExpoPushTokenAsync({ projectId: project, devicePushToken })
        .then((t) => {
          if (!live) return;
          expoTokenRef.current = { projectId: project, expoToken: t.data };
          return register(t.data);
        })
        .catch(() => tracker.releaseListenerToken(devicePushToken));
    });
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

      const cached = expoTokenRef.current;
      if (cached && cached.projectId === project) {
        await register(cached.expoToken);
        return;
      }

      tracker.beginInitialFetch();
      try {
        const deviceToken = await Notifications.getDevicePushTokenAsync();
        if (!live) return;
        tracker.markInitialToken(deviceToken);
        const token = await Notifications.getExpoPushTokenAsync({
          projectId: project,
          devicePushToken: deviceToken,
        });
        if (!live) return;
        expoTokenRef.current = { projectId: project, expoToken: token.data };
        await register(token.data);
      } finally {
        if (live) tracker.endInitialFetch();
      }
    })().catch(() => undefined);
    return () => {
      live = false;
      tracker.endInitialFetch();
      renewed.remove();
    };
  }, [userId, farmId, locale]);

  useEffect(() => {
    const arrived = Notifications.addNotificationReceivedListener(() => {
      void client.invalidateQueries({ queryKey: ['notices', farmId] });
      void client.invalidateQueries({ queryKey: ['work-tasks', farmId] });
      void client.invalidateQueries({ queryKey: ['support', farmId] });
      void client.invalidateQueries({ queryKey: ['field-requests', farmId] });
    });
    return () => arrived.remove();
  }, [client, farmId]);

  const tapped = Notifications.useLastNotificationResponse();
  useEffect(() => {
    const eventId = tapped?.notification.request.content.data?.eventId;
    if (typeof eventId !== 'string' || opened.current === eventId) return;
    opened.current = eventId;
    void openTappedPush(eventId, farmId, {
      resolveDestination: eventDestination,
      navigate: (route) => router.push(route),
      markRead: markNoticeRead,
      invalidateNotices: (targetFarmId) =>
        client.invalidateQueries({ queryKey: ['notices', targetFarmId] }),
      invalidateTarget: (queryKey) => client.invalidateQueries({ queryKey }),
    }).finally(
      () => void Notifications.clearLastNotificationResponseAsync().catch(() => undefined),
    );
  }, [tapped, client, farmId]);
}

/** Mounted once behind sign-in. */
export function PushNotifications() {
  usePushNotifications();
  return null;
}
