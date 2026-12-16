import { useLingui } from '@lingui/react/macro';
import {
  awaitingMember,
  MEMBER_STATUS_TEXT,
  ticketCode,
  type TicketSummary,
} from '@smartcattle/support-core';
import { router } from 'expo-router';
import { ChevronRight } from 'lucide-react-native';
import { Pressable, Text, View } from 'react-native';
import { colors } from '@/theme/colors';
import { useProfile } from '@/features/auth';
import { MAX_SCALE, useDesign } from '@/theme';
import { CATEGORY_ICON, clock, when } from '../utils/visual';

type Props = {
  ticket: TicketSummary & { lastMessagePreview?: string };
  onAccept: (t: TicketSummary) => void;
  onReopen: (t: TicketSummary) => void;
};

/**
 * Ticket card matching SupportList.dc.html:
 * Category tile, title, code · date, status;
 * Quick "Đã ổn" / "Chưa ổn" buttons when resolved;
 * "SC" avatar snippet when support has replied.
 */
export function TicketCard({ ticket: t, onAccept, onReopen }: Props) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const { userId } = useProfile();
  const Icon = CATEGORY_ICON[t.category];
  const waiting = awaitingMember(t.status);
  const supportReplied =
    t.status === 'IN_PROGRESS' && t.lastMessageAt && t.lastMessageBy && t.lastMessageBy !== userId;
  const openTicket = () => router.push({ pathname: '/support/[id]', params: { id: t.id } });

  // The card is a plain View: on web a button-role Pressable renders <button>, and the
  // "Đã ổn" / "Chưa ổn" buttons must not be nested inside it.
  return (
    <View
      style={{
        display: 'flex',
        flexDirection: 'column',
        gap: u(12),
        padding: u(14),
        backgroundColor: '#ffffff',
        borderRadius: u(20),
        borderWidth: 1,
        borderColor: 'rgba(17, 20, 18, 0.05)',
        shadowColor: '#111412',
        shadowOpacity: 0.06,
        shadowRadius: u(12),
        shadowOffset: { width: 0, height: u(3) },
        elevation: 2,
      }}
    >
      {/* Top Header: Icon box + Title/Meta + Chevron */}
      <Pressable
        onPress={openTicket}
        accessibilityRole="button"
        accessibilityLabel={`${t.title}, ${MEMBER_STATUS_TEXT[t.status]}`}
        style={{ flexDirection: 'row', gap: u(12), alignItems: 'flex-start' }}
      >
        <View
          style={{
            width: u(40),
            height: u(40),
            borderRadius: u(12),
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: '#e7f3ed',
          }}
        >
          <Icon size={u(20)} strokeWidth={1.8} color={colors.brand} />
        </View>

        <View style={{ flex: 1, minWidth: 0, gap: u(2) }}>
          <Text
            numberOfLines={2}
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              fontSize: u(15),
              lineHeight: u(21),
              fontWeight: '400',
              color: '#111412',
              letterSpacing: -0.2,
            }}
          >
            {t.title}
          </Text>

          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              fontSize: u(12),
              lineHeight: u(17),
              color: '#6b716d',
            }}
          >
            {ticketCode(t.id)} · {when(t.createdAt)}
          </Text>

          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              fontSize: u(12),
              lineHeight: u(17),
              fontWeight: '400',
              color: waiting ? '#111412' : t.status === 'IN_PROGRESS' ? colors.brand : '#6b716d',
            }}
          >
            {MEMBER_STATUS_TEXT[t.status]}
          </Text>
        </View>

        <View style={{ marginTop: u(6) }}>
          <ChevronRight size={u(16)} strokeWidth={2} color="#a7ada9" />
        </View>
      </Pressable>

      {/* Quick Action Buttons: Only shown when waiting for member confirmation */}
      {waiting && (
        <View style={{ flexDirection: 'row', gap: u(8), marginTop: u(2) }}>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={tr`Đã ổn`}
            onPress={() => onAccept(t)}
            style={{
              flex: 1,
              minHeight: u(44),
              alignItems: 'center',
              justifyContent: 'center',
              borderRadius: u(14),
              backgroundColor: colors.brand,
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(15),
                fontWeight: '400',
                color: '#ffffff',
              }}
            >
              {tr`Đã ổn`}
            </Text>
          </Pressable>

          <Pressable
            accessibilityRole="button"
            accessibilityLabel={tr`Chưa ổn`}
            onPress={() => onReopen(t)}
            style={{
              flex: 1,
              minHeight: u(44),
              alignItems: 'center',
              justifyContent: 'center',
              borderRadius: u(14),
              backgroundColor: '#eef0ee',
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(15),
                fontWeight: '400',
                color: '#111412',
              }}
            >
              {tr`Chưa ổn`}
            </Text>
          </Pressable>
        </View>
      )}

      {/* Support Reply Preview (SC avatar snippet matching HTML design) */}
      {supportReplied && (
        <Pressable
          onPress={openTicket}
          accessible={false}
          style={{
            flexDirection: 'row',
            alignItems: 'flex-start',
            gap: u(10),
            paddingVertical: u(10),
            paddingHorizontal: u(12),
            borderRadius: u(14),
            backgroundColor: '#ffffff',
            borderWidth: 1,
            borderColor: '#f1f3f1',
          }}
        >
          <View
            style={{
              width: u(22),
              height: u(22),
              borderRadius: u(11),
              backgroundColor: colors.brand,
              alignItems: 'center',
              justifyContent: 'center',
              marginTop: u(1),
            }}
          >
            <Text style={{ fontSize: u(9.5), fontWeight: '600', color: '#ffffff' }}>SC</Text>
          </View>

          <Text
            numberOfLines={2}
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              flex: 1,
              fontSize: u(13),
              lineHeight: u(19),
              color: '#2a302b',
              fontWeight: '400',
            }}
          >
            {t.lastMessagePreview ||
              tr`Đã nhận, đang kiểm tra hàng chờ của máy bạn (${clock(t.lastMessageAt as string)}).`}
          </Text>
        </Pressable>
      )}
    </View>
  );
}
