import { useLingui } from '@lingui/react/macro';
import { shortDate } from '@/i18n/fieldDate';
import { router } from 'expo-router';
import {
  Bell,
  ClipboardCheck,
  LifeBuoy,
  ShieldAlert,
  Stethoscope,
  type LucideIcon,
} from 'lucide-react-native';
import { useState } from 'react';
import { ActivityIndicator, RefreshControl, ScrollView, Text, View } from 'react-native';
import type { Notice } from '@/api/notifications.api';
import {
  Group,
  GroupRow,
  GroupTitle,
  ScreenHeader,
  Segmented,
  type TileTone,
} from '@/components/ui';
import { MyRequests, useMyRequests } from '@/features/requests';
import { listReadState } from '@/lib/listReadState';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { useMarkRead, useNotices } from '../hooks/useNotices';
import { noticeKind, noticeLink, splitNotices, type NoticeKind } from '../utils/notice';

type Tab = 'unread' | 'all' | 'requests';

const KIND: Record<NoticeKind, { icon: LucideIcon; tone: TileTone }> = {
  task: { icon: ClipboardCheck, tone: 'brand' },
  health: { icon: Stethoscope, tone: 'danger' },
  request: { icon: ShieldAlert, tone: 'warning' },
  support: { icon: LifeBuoy, tone: 'plain' },
  other: { icon: Bell, tone: 'plain' },
};

const pad = (n: number) => String(n).padStart(2, '0');
function when(iso: string, now = new Date()) {
  const d = new Date(iso);
  const hm = `${pad(d.getHours())}:${pad(d.getMinutes())}`;
  return d.toDateString() === now.toDateString()
    ? hm
    : shortDate(pad(d.getDate()), pad(d.getMonth() + 1));
}

/** Chuông của nhân viên: what the owner and the system sent, and the worker's own requests with their answers. */
export function BellScreen({ tab: initial }: { tab?: Tab }) {
  const { t } = useLingui();
  const { u, contentMaxWidth } = useDesign();
  const notices = useNotices();
  const markRead = useMarkRead();
  const [tab, setTab] = useState<Tab>(initial ?? 'unread');
  const [prevInitial, setPrevInitial] = useState(initial);
  if (initial !== prevInitial) {
    setPrevInitial(initial);
    setTab(initial ?? 'unread');
  }
  const requests = useMyRequests(tab === 'requests');
  const activeQuery = tab === 'requests' ? requests : notices;
  const rows = notices.data?.items ?? [];
  const readStatus = listReadState(notices);
  const unread = rows.filter((n) => !n.readAt);
  const shown = tab === 'unread' ? unread : rows;
  const { now, rest } = splitNotices(shown);

  const open = (n: Notice) => {
    if (!n.readAt) markRead.mutate(n.id);
    const link = noticeLink(n.relatedResourceType, n.relatedResourceId);
    if (link?.to === 'task') router.push({ pathname: '/task/[id]', params: { id: link.id } });
    else if (link?.to === 'support')
      router.push({ pathname: '/support/[id]', params: { id: link.id } });
    else if (link?.to === 'requests') setTab('requests');
  };

  const row = (n: Notice) => {
    const k = KIND[noticeKind(n.relatedResourceType, n.priority)];
    return (
      <GroupRow
        key={n.id}
        icon={k.icon}
        tone={n.priority === 'HIGH' || n.priority === 'URGENT' ? 'danger' : k.tone}
        title={n.title}
        sub={n.content}
        onPress={() => open(n)}
        chevron={false}
        right={
          <View style={{ alignItems: 'flex-end', gap: u(6) }}>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(12), color: colors.inkMuted }}
            >
              {when(n.sentAt)}
            </Text>
            {!n.readAt && (
              <View
                style={{
                  width: u(8),
                  height: u(8),
                  borderRadius: u(4),
                  backgroundColor: colors.brand,
                }}
              />
            )}
          </View>
        }
      />
    );
  };

  return (
    <View
      style={{
        flex: 1,
        backgroundColor: colors.ground,
        maxWidth: contentMaxWidth,
        width: '100%',
        alignSelf: 'center',
      }}
    >
      <ScreenHeader compact title={t`Thông báo`} back />
      <View style={{ paddingHorizontal: u(20), paddingTop: u(14) }}>
        <Segmented
          label={t`Lọc thông báo`}
          value={tab}
          onChange={setTab}
          options={[
            { key: 'unread', label: t`Chưa đọc`, count: notices.data ? unread.length : undefined },
            { key: 'all', label: t`Tất cả` },
            { key: 'requests', label: t`Yêu cầu` },
          ]}
        />
      </View>
      <ScrollView
        contentContainerStyle={{ padding: u(20), paddingBottom: u(40) }}
        refreshControl={
          <RefreshControl
            refreshing={activeQuery.isRefetching}
            onRefresh={() => void activeQuery.refetch()}
          />
        }
      >
        {tab === 'requests' ? (
          <MyRequests query={requests} />
        ) : readStatus === 'loading' ? (
          <ActivityIndicator color={colors.brand} style={{ marginTop: u(32) }} />
        ) : shown.length === 0 ? (
          <Text
            accessibilityLiveRegion="polite"
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              textAlign: 'center',
              marginTop: u(40),
              fontSize: u(15),
              color: colors.inkMuted,
            }}
          >
            {readStatus === 'offline'
              ? t`Kết nối mạng để tải thông báo.`
              : readStatus === 'error'
                ? t`Chưa tải được. Kéo xuống để thử lại.`
                : tab === 'unread'
                  ? t`Đã đọc hết`
                  : t`Chưa có thông báo`}
          </Text>
        ) : (
          <View style={{ gap: u(22) }}>
            {now.length > 0 && (
              <View>
                <GroupTitle>{t`CẦN LÀM NGAY`}</GroupTitle>
                <Group>{now.map(row)}</Group>
              </View>
            )}
            {rest.length > 0 && (
              <View>
                {now.length > 0 && (
                  <GroupTitle>{tab === 'unread' ? t`MỚI` : t`TRƯỚC ĐÓ`}</GroupTitle>
                )}
                <Group>{rest.map(row)}</Group>
              </View>
            )}
          </View>
        )}
      </ScrollView>
    </View>
  );
}
