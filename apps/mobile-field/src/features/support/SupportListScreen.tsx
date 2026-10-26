import { awaitingMember, supportErrorText, type TicketSummary } from '@smartcattle/support-core';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { History, LifeBuoy, Plus } from 'lucide-react-native';
import { useMemo, useState } from 'react';
import { RefreshControl, ScrollView, View } from 'react-native';
import { colors, useDesign } from '@/theme';
import { EmptyState, IconCircleButton, ScreenHeader, Segmented } from '@/ui';
import { useTickets } from './hooks';
import { RateSheet, ReopenSheet } from './components/ResolveSheets';
import { TicketCard } from './components/TicketCard';

type Tab = 'all' | 'working' | 'confirm';

/** "Hỗ trợ" tab: the member's own open tickets; closed ones live in the history. */
export function SupportListScreen() {
  const { u } = useDesign();
  const tickets = useTickets();
  const [tab, setTab] = useState<Tab>('all');
  const [rate, setRate] = useState<TicketSummary | null>(null);
  const [reopen, setReopen] = useState<TicketSummary | null>(null);

  const open = useMemo(
    () => (tickets.data ?? []).filter((t) => t.status !== 'CLOSED'),
    [tickets.data],
  );
  const working = open.filter((t) => t.status === 'OPEN' || t.status === 'IN_PROGRESS');
  const confirm = open.filter((t) => awaitingMember(t.status));
  const shown = tab === 'working' ? working : tab === 'confirm' ? confirm : open;

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <ScreenHeader
        title="Hỗ trợ SmartCattle"
        actions={
          <>
            <IconCircleButton
              icon={History}
              label="Lịch sử hỗ trợ"
              onPress={() => router.push('/support/history')}
            />
            <IconCircleButton
              icon={Plus}
              label="Tạo yêu cầu hỗ trợ"
              variant="primary"
              onPress={() => router.push('/support/new')}
            />
          </>
        }
      />
      <ScrollView
        contentContainerStyle={{ padding: u(16), gap: u(14), paddingBottom: u(32) }}
        refreshControl={
          <RefreshControl
            refreshing={tickets.isRefetching}
            onRefresh={() => void tickets.refetch()}
          />
        }
      >
        <Segmented
          label="Lọc yêu cầu"
          value={tab}
          onChange={setTab}
          options={[
            { key: 'all', label: 'Tất cả', count: open.length },
            { key: 'working', label: 'Đang xử lý', count: working.length },
            { key: 'confirm', label: 'Cần xác nhận', count: confirm.length },
          ]}
        />
        {tickets.isError ? (
          <EmptyState
            icon={LifeBuoy}
            title="Chưa tải được yêu cầu"
            body={supportErrorText(tickets.error)}
          />
        ) : tickets.isPending ? null : shown.length === 0 ? (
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
      <RateSheet ticket={rate} onClose={() => setRate(null)} />
      <ReopenSheet ticket={reopen} onClose={() => setReopen(null)} />
    </View>
  );
}
