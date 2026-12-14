import { useLingui } from '@lingui/react/macro';
import { awaitingMember, supportErrorText, type TicketSummary } from '@smartcattle/support-core';
import { router } from 'expo-router';
import { LifeBuoy, Plus, RotateCcw } from 'lucide-react-native';
import { useEffect, useMemo, useRef, useState } from 'react';
import { RefreshControl, ScrollView, type ScrollViewInstance, View } from 'react-native';
import { colors } from '@/theme/colors';
import { useDesign } from '@/theme';
import {
  EmptyState,
  GuideTarget,
  IconCircleButton,
  ScreenHeader,
  Segmented,
  SkeletonListCard,
  useGuideRef,
} from '@/components/ui';
import { InlineRetryButton } from '@/components/ui/InlineRetryButton';
import { useSafeRefresh } from '@/hooks/useSafeRefresh';
import { subscribeTabScrollToTop } from '@/utils/tabScrollToTop';
import { useTickets } from '../hooks';
import { RateSheet, ReopenSheet } from '../components/ResolveSheets';
import { TicketCard } from '../components/TicketCard';

type Tab = 'all' | 'working' | 'confirm';

/**
 * "Hỗ trợ" tab matching SupportList.dc.html:
 * Clean white canvas with top blurred-feel header (History & Plus round buttons),
 * 3-tab segmented pill bar (Tất cả, Đang xử lý, Cần xác nhận),
 * and ticket cards with quick resolution & SC response snippets.
 */
export function SupportListScreen() {
  const { t } = useLingui();
  const { u, contentMaxWidth } = useDesign();
  const guideRef = useGuideRef();
  const tickets = useTickets();
  const scrollRef = useRef<ScrollViewInstance>(null);
  const { refreshing, refresh } = useSafeRefresh(() => tickets.refetch(), {
    label: 'Support refresh',
  });
  const [tab, setTab] = useState<Tab>('all');
  const [rate, setRate] = useState<TicketSummary | null>(null);
  const [reopen, setReopen] = useState<TicketSummary | null>(null);

  useEffect(
    () =>
      subscribeTabScrollToTop('support', () => {
        scrollRef.current?.scrollTo({ y: 0, animated: true });
      }),
    [],
  );

  // Real backend tickets from query
  const rawTickets = useMemo(() => {
    return tickets.data ?? [];
  }, [tickets.data]);

  const open = useMemo(() => rawTickets.filter((t) => t.status !== 'CLOSED'), [rawTickets]);
  const working = useMemo(
    () => open.filter((t) => t.status === 'OPEN' || t.status === 'IN_PROGRESS'),
    [open],
  );
  const confirm = useMemo(() => open.filter((t) => awaitingMember(t.status)), [open]);

  const shown = tab === 'working' ? working : tab === 'confirm' ? confirm : open;

  return (
    <View
      style={{
        flex: 1,
        backgroundColor: '#ffffff',
        maxWidth: contentMaxWidth,
        width: '100%',
        alignSelf: 'center',
      }}
    >
      <ScreenHeader
        title={t`Hỗ trợ`}
        actions={
          <>
            <GuideTarget name="support.history">
              <IconCircleButton
                icon={RotateCcw}
                label={t`Lịch sử hỗ trợ`}
                onPress={() => router.push('/support/history')}
              />
            </GuideTarget>
            <GuideTarget name="support.new">
              <IconCircleButton
                icon={Plus}
                variant="primary"
                label={t`Gửi yêu cầu mới`}
                onPress={() => router.push('/support/new')}
              />
            </GuideTarget>
          </>
        }
      />

      <View ref={guideRef('support.filter')} style={{ marginHorizontal: u(16), marginTop: u(4) }}>
        <Segmented<Tab>
          label={t`Lọc yêu cầu`}
          countLabel={(count) => t`${count} phiếu`}
          value={tab}
          onChange={setTab}
          options={[
            { key: 'all', label: t`Tất cả`, count: open.length },
            { key: 'working', label: t`Đang xử lý`, count: working.length },
            { key: 'confirm', label: t`Cần xác nhận`, count: confirm.length },
          ]}
        />
      </View>

      {/* Ticket Cards Scrollable List */}
      <ScrollView
        ref={scrollRef}
        contentContainerStyle={{
          paddingHorizontal: u(16),
          paddingTop: u(14),
          paddingBottom: u(24),
          gap: u(12),
        }}
        directionalLockEnabled
        showsVerticalScrollIndicator={false}
        refreshControl={
          <RefreshControl
            refreshing={refreshing}
            onRefresh={() => void refresh()}
            tintColor={colors.brand}
          />
        }
      >
        {tickets.isLoading ? (
          <SkeletonListCard rows={4} />
        ) : tickets.isError && (!rawTickets || rawTickets.length === 0) ? (
          <View>
            <EmptyState
              icon={LifeBuoy}
              title={t`Chưa tải được yêu cầu`}
              body={supportErrorText(tickets.error)}
            />
            <InlineRetryButton loading={refreshing} onPress={() => void refresh()} />
          </View>
        ) : shown.length === 0 ? (
          <EmptyState
            icon={LifeBuoy}
            title={tab === 'confirm' ? t`Không có yêu cầu chờ bạn` : t`Chưa có yêu cầu nào`}
            body={t`Gặp lỗi app, đăng nhập hay đồng bộ? Bấm + để nhắn SmartCattle.`}
          />
        ) : (
          shown.map((t) => (
            <TicketCard key={t.id} ticket={t} onAccept={setRate} onReopen={setReopen} />
          ))
        )}
      </ScrollView>

      {/* Modal Sheets */}
      <RateSheet ticket={rate} onClose={() => setRate(null)} />
      <ReopenSheet ticket={reopen} onClose={() => setReopen(null)} />
    </View>
  );
}
