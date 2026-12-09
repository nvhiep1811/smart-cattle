import { awaitingMember, supportErrorText, type TicketSummary } from '@smartcattle/support-core';
import { router } from 'expo-router';
import { LifeBuoy, Plus, RotateCcw } from 'lucide-react-native';
import { useEffect, useMemo, useRef, useState } from 'react';
import {
  Pressable,
  RefreshControl,
  ScrollView,
  type ScrollViewInstance,
  Text,
  View,
} from 'react-native';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme';
import { EmptyState, IconCircleButton, ScreenHeader, SkeletonListCard } from '@/components/ui';
import { InlineRetryButton } from '@/components/ui/InlineRetryButton';
import { useSafeRefresh } from '@/hooks/useSafeRefresh';
import { subscribeTabScrollToTop } from '@/utils/tabScrollToTop';
import { useTickets } from '../hooks';
import { RateSheet, ReopenSheet } from '../components/ResolveSheets';
import { TicketCard } from '../components/TicketCard';

type Tab = 'all' | 'working' | 'confirm';

interface TabConfig {
  id: Tab;
  label: string;
  count: number;
}

/**
 * "Hỗ trợ" tab matching SupportList.dc.html:
 * Clean white canvas with top blurred-feel header (History & Plus round buttons),
 * 3-tab segmented pill bar (Tất cả, Đang xử lý, Cần xác nhận),
 * and ticket cards with quick resolution & SC response snippets.
 */
export function SupportListScreen() {
  const { u, contentMaxWidth } = useDesign();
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

  const tabDefs: TabConfig[] = [
    { id: 'all', label: 'Tất cả', count: open.length },
    { id: 'working', label: 'Đang xử lý', count: working.length },
    { id: 'confirm', label: 'Cần xác nhận', count: confirm.length },
  ];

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
        title="Hỗ trợ"
        actions={
          <>
            <IconCircleButton
              icon={RotateCcw}
              label="Lịch sử hỗ trợ"
              onPress={() => router.push('/support/history')}
            />
            <IconCircleButton
              icon={Plus}
              variant="primary"
              label="Gửi yêu cầu mới"
              onPress={() => router.push('/support/new')}
            />
          </>
        }
      />

      {/* 3-Tab Filter Bar (bg #eef0ee) */}
      <View
        accessibilityRole="tablist"
        accessibilityLabel="Lọc yêu cầu"
        style={{
          marginHorizontal: u(16),
          marginTop: u(4),
          flexDirection: 'row',
          padding: u(3),
          borderRadius: u(13),
          backgroundColor: '#eef0ee',
          gap: u(2),
        }}
      >
        {tabDefs.map((d) => {
          const isSelected = d.id === tab;
          return (
            <Pressable
              key={d.id}
              accessibilityRole="tab"
              accessibilityState={{ selected: isSelected }}
              accessibilityLabel={`${d.label}, ${d.count} phiếu`}
              onPress={() => setTab(d.id)}
              style={{
                flex: 1,
                minWidth: 0,
                minHeight: u(38),
                flexDirection: 'row',
                alignItems: 'center',
                justifyContent: 'center',
                gap: u(4),
                paddingHorizontal: u(4),
                borderRadius: u(10),
                backgroundColor: isSelected ? '#ffffff' : 'transparent',
                shadowColor: '#111412',
                shadowOpacity: isSelected ? 0.08 : 0,
                shadowRadius: u(4),
                shadowOffset: { width: 0, height: 1 },
                elevation: isSelected ? 2 : 0,
              }}
            >
              <Text
                numberOfLines={1}
                adjustsFontSizeToFit
                minimumFontScale={0.82}
                maxFontSizeMultiplier={MAX_SCALE}
                style={{
                  flexShrink: 1,
                  fontSize: u(12.5),
                  fontWeight: isSelected ? '600' : '500',
                  color: isSelected ? '#111412' : '#6b716d',
                }}
              >
                {d.label}
              </Text>

              <View
                style={{
                  flexShrink: 0,
                  minWidth: u(17),
                  height: u(17),
                  paddingHorizontal: u(4),
                  borderRadius: u(8.5),
                  alignItems: 'center',
                  justifyContent: 'center',
                  backgroundColor: isSelected ? colors.brand : '#dfe3e0',
                }}
              >
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{
                    fontSize: u(11),
                    fontWeight: '600',
                    color: isSelected ? '#ffffff' : '#4f5551',
                    lineHeight: u(14),
                  }}
                >
                  {d.count}
                </Text>
              </View>
            </Pressable>
          );
        })}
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
              title="Chưa tải được yêu cầu"
              body={supportErrorText(tickets.error)}
            />
            <InlineRetryButton loading={refreshing} onPress={() => void refresh()} />
          </View>
        ) : shown.length === 0 ? (
          <EmptyState
            icon={LifeBuoy}
            title={tab === 'confirm' ? 'Không có yêu cầu chờ bạn' : 'Chưa có yêu cầu nào'}
            body="Gặp lỗi app, đăng nhập hay đồng bộ? Bấm + để nhắn SmartCattle."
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
