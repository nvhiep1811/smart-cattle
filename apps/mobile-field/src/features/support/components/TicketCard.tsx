import {
  awaitingMember,
  MEMBER_STATUS_TEXT,
  ticketCode,
  type TicketSummary,
} from '@smartcattle/support-core';
import { router } from 'expo-router';
import { ChevronRight, MessageCircle } from 'lucide-react-native';
import { Text, View } from 'react-native';
import { useProfile } from '@/features/auth';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { Card, SecondaryButton } from '@/ui';
import { CATEGORY_ICON, clock, STATUS_COLOR, when } from '../visual';

type Props = {
  ticket: TicketSummary;
  onAccept: (t: TicketSummary) => void;
  onReopen: (t: TicketSummary) => void;
};

/** One ticket on the list: category tile, title, code · date, status; resolved tickets ask to confirm. */
export function TicketCard({ ticket: t, onAccept, onReopen }: Props) {
  const { u } = useDesign();
  const { userId } = useProfile();
  const Icon = CATEGORY_ICON[t.category];
  const waiting = awaitingMember(t.status);
  const supportReplied =
    t.status === 'IN_PROGRESS' && t.lastMessageAt && t.lastMessageBy && t.lastMessageBy !== userId;
  return (
    <Card
      onPress={() => router.push({ pathname: '/support/[id]', params: { id: t.id } })}
      accessibilityLabel={`${t.title}, ${MEMBER_STATUS_TEXT[t.status]}`}
      style={{ gap: u(14) }}
    >
      <View style={{ flexDirection: 'row', gap: u(14), alignItems: 'flex-start' }}>
        <View
          style={{
            width: u(44),
            height: u(44),
            borderRadius: u(12),
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: colors.brandSoft,
          }}
        >
          <Icon size={u(20)} strokeWidth={1.9} color={colors.brandDeep} />
        </View>
        <View style={{ flex: 1, minWidth: 0, gap: u(2) }}>
          <Text
            numberOfLines={2}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 16.5, 22), { fontWeight: '600', color: colors.ink }]}
          >
            {t.title}
          </Text>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 13, 18), { color: colors.inkMuted }]}
          >
            {ticketCode(t.id)} · {when(t.createdAt)}
          </Text>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[
              type(u, 13, 18),
              { fontWeight: waiting ? '700' : '600', color: STATUS_COLOR[t.status] },
            ]}
          >
            {MEMBER_STATUS_TEXT[t.status]}
          </Text>
        </View>
        <ChevronRight size={u(18)} color={colors.faint} />
      </View>
      {waiting ? (
        <View style={{ flexDirection: 'row', gap: u(10) }}>
          <SecondaryButton grow variant="primary" label="Đã ổn" onPress={() => onAccept(t)} />
          <SecondaryButton grow label="Chưa ổn" onPress={() => onReopen(t)} />
        </View>
      ) : null}
      {supportReplied ? (
        <View
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(8),
            paddingHorizontal: u(12),
            paddingVertical: u(10),
            borderRadius: u(12),
            backgroundColor: colors.fill,
          }}
        >
          <MessageCircle size={u(16)} color={colors.brandDeep} />
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 13.5, 18), { color: colors.ink }]}
          >
            SmartCattle trả lời lúc {clock(t.lastMessageAt as string)}
          </Text>
        </View>
      ) : null}
    </Card>
  );
}
