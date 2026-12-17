import type { NoticePreferences } from '../../../api/notifications.api';

/** Change only push. In-app work notices and every other stored choice are left as-is. */
export function withPushChoice(current: NoticePreferences, enabled: boolean): NoticePreferences {
  if (current.channels.includes('PUSH') === enabled) return current;
  return {
    ...current,
    channels: enabled
      ? [...current.channels, 'PUSH']
      : current.channels.filter((c) => c !== 'PUSH'),
  };
}
