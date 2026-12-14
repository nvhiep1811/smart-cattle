import type { components } from '../../api/generated/platform-admin.ts';

type PlatformNotice = components['schemas']['PlatformNotice'];

export const noticeLink = ({
  group,
  subjectId,
  farmId,
}: Pick<PlatformNotice, 'group' | 'subjectId' | 'farmId'>) => {
  if (group === 'TICKETS') return `/tickets/${encodeURIComponent(subjectId)}`;
  if (group === 'MESSAGES') return `/messages/${encodeURIComponent(subjectId)}`;
  return farmId ? `/users/farms/${encodeURIComponent(farmId)}` : '/users/log';
};

export const subjectToRead = (path: string) =>
  /^\/(?:tickets|messages)\/([a-f\d]{8}-(?:[a-f\d]{4}-){3}[a-f\d]{12})\/?$/i.exec(path)?.[1] ??
  null;
