import { awaitingMember, supportErrorText, type TicketSummary } from '@smartcattle/support-core';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { LifeBuoy, Plus, RotateCcw } from 'lucide-react-native';
import { useMemo, useState } from 'react';
import { Pressable, RefreshControl, ScrollView, Text, View } from 'react-native';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme';
import { EmptyState, IconCircleButton, ScreenHeader } from '@/components/ui';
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
  const { u } = useDesign();
  const tickets = useTickets();
  const [tab, setTab] = useState<Tab>('all');
  const [rate, setRate] = useState<TicketSummary | null>(null);
  const [reopen, setReopen] = useState<TicketSummary | null>(null);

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
    <View style={{ flex: 1, backgroundColor: '#ffffff' }}>
      <StatusBar style="dark" />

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
                // Size each tab to its label: "Cần xác nhận" needs more room than "Tất cả", so equal
                // thirds would cut it to "Cần xác n…" on a 390-wide phone.
                flexGrow: 1,
                flexShrink: 1,
                flexBasis: 'auto',
                minHeight: u(38),
                flexDirection: 'row',
                alignItems: 'center',
                justifyContent: 'center',
                gap: u(6),
                paddingHorizontal: u(6),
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
                maxFontSizeMultiplier={MAX_SCALE}
                style={{
                  fontSize: u(13),
                  fontWeight: isSelected ? '600' : '500',
                  color: isSelected ? '#111412' : '#6b716d',
                }}
              >
                {d.label}
              </Text>

              <View
                style={{
                  minWidth: u(18),
                  height: u(18),
                  paddingHorizontal: u(5),
                  borderRadius: u(9),
                  alignItems: 'center',
                  justifyContent: 'center',
                  backgroundColor: isSelected ? colors.brand : '#dfe3e0',
                }}
              >
                <Text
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
        contentContainerStyle={{
          paddingHorizontal: u(16),
          paddingTop: u(14),
          paddingBottom: u(24),
          gap: u(12),
        }}
        showsVerticalScrollIndicator={false}
        refreshControl={
          <RefreshControl
            refreshing={tickets.isRefetching}
            onRefresh={() => void tickets.refetch()}
            tintColor={colors.brand}
          />
        }
      >
        {tickets.isError && (!rawTickets || rawTickets.length === 0) ? (
          <EmptyState
            icon={LifeBuoy}
            title="Chưa tải được yêu cầu"
            body={supportErrorText(tickets.error)}
          />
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
