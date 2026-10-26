import {
  awaitingMember,
  supportErrorText,
  TICKET_CATEGORY,
  TICKET_IMPACT,
  TICKET_STAGES,
  ticketCode,
  ticketStage,
  type TicketMessage,
} from '@smartcattle/support-core';
import { StatusBar } from 'expo-status-bar';
import { CircleCheck, Clock, Info, LifeBuoy, SendHorizontal } from 'lucide-react-native';
import { useState } from 'react';
import {
  KeyboardAvoidingView,
  Platform,
  Pressable,
  RefreshControl,
  ScrollView,
  Text,
  TextInput,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { useProfile } from '@/features/auth';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { Card, EmptyState, ScreenHeader, SecondaryButton, StepBar } from '@/ui';
import { useMessages, useReply, useTicket } from './hooks';
import { RateSheet, ReopenSheet } from './components/ResolveSheets';
import { clock, left } from './visual';

function Bubble({ m, mine }: { m: TicketMessage; mine: boolean }) {
  const { u } = useDesign();
  return (
    <View style={{ flexDirection: 'row', gap: u(10) }}>
      <View
        style={{
          width: u(32),
          height: u(32),
          borderRadius: 99,
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: mine ? colors.brandSoft : colors.brandDeep,
        }}
      >
        <Text
          style={[type(u, 11, 14), { fontWeight: '800', color: mine ? colors.brandDeep : '#fff' }]}
        >
          {mine ? 'Bạn' : 'SC'}
        </Text>
      </View>
      <View style={{ flex: 1, gap: u(4) }}>
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(8) }}>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 14.5, 19), { fontWeight: '700', color: colors.ink }]}
          >
            {mine ? 'Bạn' : 'Hỗ trợ SmartCattle'}
          </Text>
          {m.kind === 'REOPEN_REASON' ? (
            <Text style={[type(u, 11.5, 15), { fontWeight: '700', color: colors.warning }]}>
              Chưa ổn
            </Text>
          ) : null}
          <Text style={[type(u, 12.5, 16), { marginLeft: 'auto', color: colors.inkMuted }]}>
            {clock(m.createdAt)}
          </Text>
        </View>
        <Text maxFontSizeMultiplier={MAX_SCALE} style={[type(u, 15, 21), { color: colors.ink }]}>
          {m.content}
        </Text>
        {m.attachments.length ? (
          <Text style={[type(u, 12.5, 16), { color: colors.inkMuted }]}>
            {m.attachments.length} ảnh đính kèm
          </Text>
        ) : null}
      </View>
    </View>
  );
}

/** One ticket: where it stands, the member's turn (Đã ổn / Chưa ổn), then the conversation. */
export function SupportTicketScreen({ id }: { id: string }) {
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const { userId } = useProfile();
  const ticket = useTicket(id);
  const messages = useMessages(id);
  const reply = useReply(id);
  const [draft, setDraft] = useState('');
  const [rate, setRate] = useState(false);
  const [reopen, setReopen] = useState(false);

  const t = ticket.data;
  if (ticket.isError || (!t && !ticket.isPending)) {
    return (
      <View style={{ flex: 1, backgroundColor: colors.ground }}>
        <ScreenHeader title="Yêu cầu hỗ trợ" back />
        <EmptyState
          icon={LifeBuoy}
          title="Không mở được yêu cầu"
          body={supportErrorText(ticket.error)}
        />
      </View>
    );
  }
  if (!t) return <View style={{ flex: 1, backgroundColor: colors.ground }} />;

  const stage = ticketStage(t.status);
  const waiting = awaitingMember(t.status);
  const closed = t.status === 'CLOSED';
  const list = messages.data ?? [];

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <ScreenHeader
        title={t.title}
        subtitle={`${ticketCode(t.id)} · ${TICKET_CATEGORY[t.category]} · ${TICKET_IMPACT[t.priority].label}`}
        back
      />
      <KeyboardAvoidingView
        behavior={Platform.OS === 'ios' ? 'padding' : undefined}
        style={{ flex: 1 }}
      >
        <ScrollView
          keyboardShouldPersistTaps="handled"
          contentContainerStyle={{ padding: u(16), gap: u(18), paddingBottom: u(24) }}
          refreshControl={
            <RefreshControl
              refreshing={ticket.isRefetching}
              onRefresh={() => {
                void ticket.refetch();
                void messages.refetch();
              }}
            />
          }
        >
          <Card style={{ gap: u(14) }}>
            <View
              style={{
                flexDirection: 'row',
                alignItems: 'flex-start',
                justifyContent: 'space-between',
              }}
            >
              <View>
                <Text
                  style={[type(u, 11.5, 15, 0.06), { fontWeight: '700', color: colors.inkMuted }]}
                >
                  BƯỚC {stage.index + 1}/{stage.total}
                </Text>
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[type(u, 18, 24), { fontWeight: '700', color: colors.ink }]}
                >
                  {waiting
                    ? 'Chờ bạn xác nhận'
                    : closed
                      ? 'Đã đóng'
                      : t.status === 'OPEN'
                        ? 'Đã gửi, chờ tiếp nhận'
                        : 'SmartCattle đang xử lý'}
                </Text>
              </View>
              {waiting && t.autoCloseAt ? (
                <View
                  style={{
                    flexDirection: 'row',
                    alignItems: 'center',
                    gap: u(4),
                    paddingHorizontal: u(10),
                    height: u(28),
                    borderRadius: 99,
                    backgroundColor: colors.fill,
                  }}
                >
                  <Clock size={u(13)} color={colors.ink} />
                  <Text style={[type(u, 12.5, 16), { fontWeight: '600', color: colors.ink }]}>
                    {left(t.autoCloseAt)}
                  </Text>
                </View>
              ) : null}
            </View>
            <StepBar steps={TICKET_STAGES} current={stage.index} />
            {waiting ? (
              <>
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[type(u, 14.5, 20), { color: colors.ink }]}
                >
                  Vấn đề đã được giải quyết chưa? Nếu bạn không trả lời, yêu cầu sẽ tự đóng.
                </Text>
                <View style={{ flexDirection: 'row', gap: u(10) }}>
                  <SecondaryButton grow label="Chưa ổn" onPress={() => setReopen(true)} />
                  <SecondaryButton
                    grow
                    variant="primary"
                    label="Đã ổn, đóng yêu cầu"
                    onPress={() => setRate(true)}
                  />
                </View>
              </>
            ) : null}
            {closed && t.rating ? (
              <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(6) }}>
                <CircleCheck size={u(16)} color={colors.brandDeep} />
                <Text style={[type(u, 13.5, 18), { color: colors.ink }]}>
                  Bạn đã đánh giá {t.rating}/5
                </Text>
              </View>
            ) : null}
          </Card>

          <View style={{ gap: u(14) }}>
            <Text style={[type(u, 12, 16, 0.06), { fontWeight: '700', color: colors.inkMuted }]}>
              TRAO ĐỔI VÀ CẬP NHẬT · {list.length + 1} TIN
            </Text>
            <Bubble
              mine
              m={{
                id: 'opening',
                ticketId: t.id,
                senderUserId: userId,
                content: t.content,
                sequence: -1,
                createdAt: t.createdAt,
                kind: 'REPLY',
                attachments: t.attachments,
              }}
            />
            {list.map((m) => (
              <Bubble key={m.id} m={m} mine={m.senderUserId === userId} />
            ))}
          </View>
        </ScrollView>

        {closed ? null : waiting ? (
          <View
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              gap: u(8),
              margin: u(16),
              marginBottom: insets.bottom + u(10),
              padding: u(12),
              borderRadius: u(12),
              backgroundColor: colors.fill,
            }}
          >
            <Info size={u(16)} color={colors.inkMuted} />
            <Text style={[type(u, 13.5, 18), { flex: 1, color: colors.inkMuted }]}>
              Muốn trao đổi thêm? Chọn Chưa ổn ở trên.
            </Text>
          </View>
        ) : (
          <View
            style={{
              borderTopWidth: 1,
              borderTopColor: colors.line,
              paddingHorizontal: u(12),
              paddingTop: u(10),
              paddingBottom: insets.bottom + u(10),
              backgroundColor: colors.surface,
              gap: u(6),
            }}
          >
            {reply.error ? (
              <Text style={[type(u, 12.5, 16), { color: colors.danger }]}>
                {supportErrorText(reply.error)}
              </Text>
            ) : null}
            <View style={{ flexDirection: 'row', alignItems: 'flex-end', gap: u(8) }}>
              <TextInput
                accessibilityLabel="Nhắn cho SmartCattle"
                placeholder="Nhắn cho SmartCattle"
                placeholderTextColor={colors.faint}
                value={draft}
                onChangeText={setDraft}
                multiline
                maxLength={5000}
                maxFontSizeMultiplier={MAX_SCALE}
                style={[
                  type(u, 15, 20),
                  {
                    flex: 1,
                    maxHeight: u(120),
                    minHeight: 44,
                    paddingHorizontal: u(14),
                    paddingVertical: u(11),
                    borderRadius: u(22),
                    backgroundColor: colors.fill,
                    color: colors.ink,
                  },
                ]}
              />
              <Pressable
                accessibilityRole="button"
                accessibilityLabel="Gửi"
                disabled={!draft.trim() || reply.isPending}
                onPress={() => reply.mutate(draft.trim(), { onSuccess: () => setDraft('') })}
                style={{
                  width: 44,
                  height: 44,
                  borderRadius: 99,
                  alignItems: 'center',
                  justifyContent: 'center',
                  backgroundColor: draft.trim() ? colors.brandDeep : colors.lineStrong,
                }}
              >
                <SendHorizontal size={u(18)} color="#fff" />
              </Pressable>
            </View>
          </View>
        )}
      </KeyboardAvoidingView>
      <RateSheet ticket={rate ? t : null} onClose={() => setRate(false)} />
      <ReopenSheet ticket={reopen ? t : null} onClose={() => setReopen(false)} />
    </View>
  );
}
