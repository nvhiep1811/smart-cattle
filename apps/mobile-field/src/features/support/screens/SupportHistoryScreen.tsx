import { useI18n } from '@/i18n';
import { useLingui } from '@lingui/react/macro';
import {
  matchesQuery,
  supportErrorText,
  ticketCode,
  type TicketSummary,
} from '@smartcattle/support-core';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { ChevronRight, History, Search } from 'lucide-react-native';
import { useMemo, useState } from 'react';
import { Pressable, ScrollView, Text, TextInput, View } from 'react-native';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { Card, EmptyState, ScreenHeader, Stars } from '@/components/ui';
import { useHistory } from '../hooks';
import { monthOf, when } from '../utils/visual';

/** Closed tickets, newest first, grouped by month, with the rating the member gave. */
export function SupportHistoryScreen() {
  const { locale } = useI18n();
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const history = useHistory();
  const [q, setQ] = useState('');

  const groups = useMemo(() => {
    const out: { month: string; items: TicketSummary[] }[] = [];
    for (const t of (history.data ?? []).filter((x) => matchesQuery(x, q))) {
      const month = monthOf(t.closedAt ?? t.updatedAt, locale);
      const last = out[out.length - 1];
      if (last?.month === month) last.items.push(t);
      else out.push({ month, items: [t] });
    }
    return out;
  }, [history.data, q, locale]);

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <ScreenHeader compact title={tr`Lịch sử hỗ trợ`} back />
      <ScrollView
        keyboardShouldPersistTaps="handled"
        keyboardDismissMode="on-drag"
        contentContainerStyle={{ padding: u(16), gap: u(16), paddingBottom: u(32) }}
      >
        <View
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(8),
            height: Math.max(44, u(44)),
            paddingHorizontal: u(14),
            borderRadius: u(12),
            backgroundColor: colors.fill,
          }}
        >
          <Search size={u(17)} color={colors.inkMuted} />
          <TextInput
            accessibilityLabel={tr`Tìm theo tiêu đề hoặc mã phiếu`}
            placeholder={tr`Tìm tiêu đề, mã phiếu`}
            placeholderTextColor={colors.faint}
            value={q}
            onChangeText={setQ}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 15, 20), { flex: 1, color: colors.ink, padding: 0 }]}
          />
        </View>
        {history.isError ? (
          <EmptyState
            icon={History}
            title={tr`Chưa tải được lịch sử`}
            body={supportErrorText(history.error)}
          />
        ) : history.isPending ? null : groups.length === 0 ? (
          <EmptyState
            icon={History}
            title={q ? tr`Không thấy yêu cầu nào khớp` : tr`Chưa có yêu cầu đã đóng`}
          />
        ) : (
          groups.map((g) => (
            <View key={g.month} style={{ gap: u(8) }}>
              <Text
                style={[
                  type(u, 12, 16, 0.06),
                  { fontWeight: '500', color: colors.inkMuted, textTransform: 'uppercase' },
                ]}
              >
                {g.month}
              </Text>
              <Card padding={0} style={{ overflow: 'hidden' }}>
                {g.items.map((t, i) => (
                  <Pressable
                    key={t.id}
                    accessibilityRole="button"
                    accessibilityLabel={t.title}
                    onPress={() => router.push({ pathname: '/support/[id]', params: { id: t.id } })}
                    // NativeWind wraps every Pressable on native and drops a function style; opt out.
                    cssInterop={false}
                    style={({ pressed }) => ({
                      flexDirection: 'row',
                      alignItems: 'center',
                      gap: u(10),
                      minHeight: u(64),
                      paddingHorizontal: u(16),
                      borderTopWidth: i ? 1 : 0,
                      borderTopColor: colors.line,
                      backgroundColor: pressed ? colors.fill : colors.surface,
                    })}
                  >
                    <View style={{ flex: 1, minWidth: 0 }}>
                      <Text
                        numberOfLines={1}
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={[type(u, 15, 21), { fontWeight: '400', color: colors.ink }]}
                      >
                        {t.title}
                      </Text>
                      <Text style={[type(u, 12, 17), { color: colors.inkMuted }]}>
                        {ticketCode(t.id)} {tr`· đóng`} {when(t.closedAt)}
                      </Text>
                    </View>
                    {t.rating ? (
                      <Stars value={t.rating} />
                    ) : (
                      <Text style={[type(u, 12, 17), { color: colors.inkMuted }]}>
                        {tr`Không đánh giá`}
                      </Text>
                    )}
                    <ChevronRight size={u(16)} color={colors.faint} />
                  </Pressable>
                ))}
              </Card>
            </View>
          ))
        )}
      </ScrollView>
    </View>
  );
}
