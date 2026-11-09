import {
  awaitingMember,
  MEMBER_CLOSE_TEXT,
  supportErrorText,
  TICKET_CATEGORY,
  TICKET_IMPACT,
  ticketCode,
  ticketStage,
} from '@smartcattle/support-core';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import {
  Check,
  ChevronLeft,
  Clock,
  Hand,
  Info,
  LifeBuoy,
  RotateCcw,
  Send,
  SendHorizontal,
  Star,
  Wrench,
} from 'lucide-react-native';
import { useMemo, useState } from 'react';
import {
  ActivityIndicator,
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
import { colors } from '@/theme/colors';
import { useProfile } from '@/features/auth';
import { MAX_SCALE, useDesign } from '@/theme';
import { EmptyState } from '@/components/ui';
import { CircularStepTimeline, type MilestoneStep } from '../components/CircularStepTimeline';
import { RateSheet } from '../components/ResolveSheets';
import { useMessages, useReopen, useReply, useTicket } from '../hooks';
import { left, stepDay, stepStamp, when } from '../utils/visual';

type ConversationItem =
  | {
      id: string;
      type: 'event';
      title: string;
      timestamp: string;
      icon: 'wrench' | 'check' | 'star';
    }
  | {
      id: string;
      type: 'message';
      senderRole: 'user' | 'support';
      senderName: string;
      senderInitials: string;
      timestamp: string;
      content: string;
      isInitialRequest?: boolean;
      title?: string;
      isReopenReason?: boolean;
    };

export function SupportTicketScreen({ id }: { id: string }) {
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const { userId } = useProfile();
  // A new ticket replaces the form, and a web refresh drops history, so there may be no screen behind.
  const backToList = () => (router.canGoBack() ? router.back() : router.replace('/support'));

  const ticketQuery = useTicket(id);
  const messagesQuery = useMessages(id);
  const replyMutation = useReply(id);
  const reopenMutation = useReopen();

  const [draft, setDraft] = useState('');
  const [reopeningMode, setReopeningMode] = useState(false);
  const [showRateModal, setShowRateModal] = useState(false);

  const ticket = ticketQuery.data;

  // Format milestones for CircularStepTimeline
  const milestones: MilestoneStep[] = useMemo(() => {
    if (!ticket) return [];
    return [
      {
        key: 'send',
        label: 'Đã gửi',
        timestamp: stepStamp(ticket.createdAt),
        icon: Send,
      },
      {
        key: 'processing',
        label: 'Đang xử lý',
        timestamp: stepStamp(ticket.acceptedAt),
        icon: Wrench,
      },
      {
        key: 'resolved',
        label: 'Giải quyết',
        timestamp: stepStamp(ticket.resolvedAt),
        icon: Check,
      },
      {
        key: 'confirm',
        label: 'Xác nhận',
        timestamp: ticket.autoCloseAt ? `trước ${stepDay(ticket.autoCloseAt)}` : '',
        icon: Hand,
      },
      {
        key: 'closed',
        label: 'Đã đóng',
        timestamp: stepStamp(ticket.closedAt),
        icon: Star,
      },
    ];
  }, [ticket]);

  // Construct real conversation events from ticket lifecycle + backend messages
  const conversationItems: ConversationItem[] = useMemo(() => {
    if (!ticket) return [];
    const list: ConversationItem[] = [];

    // 1. Initial ticket creation
    list.push({
      id: `init-${ticket.id}`,
      type: 'message',
      senderRole: 'user',
      senderName: ticket.createdByName || 'Bạn',
      senderInitials: (ticket.createdByName ? ticket.createdByName.slice(0, 2) : 'BẠ').toUpperCase(),
      timestamp: when(ticket.createdAt),
      content: ticket.content,
      isInitialRequest: true,
      title: 'NỘI DUNG YÊU CẦU BAN ĐẦU',
    });

    // 2. Lifecycle status events
    if (ticket.acceptedAt) {
      list.push({
        id: `event-accepted-${ticket.id}`,
        type: 'event',
        title: 'Hỗ trợ SmartCattle đã tiếp nhận phiếu',
        timestamp: when(ticket.acceptedAt),
        icon: 'wrench',
      });
    }

    // 3. Real messages from messagesQuery
    const msgs = messagesQuery.data ?? [];
    for (const msg of msgs) {
      const isUser = msg.senderUserId === userId;
      list.push({
        id: msg.id,
        type: 'message',
        senderRole: isUser ? 'user' : 'support',
        senderName: isUser ? (ticket.createdByName || 'Bạn') : 'Hỗ trợ SmartCattle',
        senderInitials: isUser ? 'BẠ' : 'SC',
        timestamp: when(msg.createdAt),
        content: msg.content,
        isReopenReason: msg.kind === 'REOPEN_REASON',
      });
    }

    if (ticket.resolvedAt) {
      list.push({
        id: `event-resolved-${ticket.id}`,
        type: 'event',
        title: 'Hỗ trợ SmartCattle đã đánh dấu giải quyết',
        timestamp: when(ticket.resolvedAt),
        icon: 'check',
      });
    }

    if (ticket.closedAt) {
      list.push({
        id: `event-closed-${ticket.id}`,
        type: 'event',
        title: ticket.closeReason ? MEMBER_CLOSE_TEXT[ticket.closeReason] : 'Yêu cầu đã đóng',
        timestamp: when(ticket.closedAt),
        icon: 'star',
      });
    }

    return list;
  }, [ticket, messagesQuery.data, userId]);

  const handleSendReply = () => {
    const text = draft.trim();
    if (!text || !ticket) return;

    if (reopeningMode) {
      reopenMutation.mutate(
        { ticket, reason: text },
        {
          onSuccess: () => {
            setDraft('');
            setReopeningMode(false);
          },
        },
      );
    } else {
      replyMutation.mutate(text, {
        onSuccess: () => {
          setDraft('');
        },
      });
    }
  };

  // Top header with Back button
  const renderHeader = (title: string, subtitle?: string) => (
    <View
      style={{
        paddingTop: insets.top + u(6),
        paddingBottom: u(10),
        paddingHorizontal: u(12),
        flexDirection: 'row',
        alignItems: 'center',
        gap: u(8),
        backgroundColor: 'rgba(255, 255, 255, 0.95)',
        borderBottomWidth: 1,
        borderBottomColor: '#f1f3f1',
        zIndex: 10,
      }}
    >
      <Pressable
        accessibilityRole="button"
        accessibilityLabel="Quay lại danh sách"
        hitSlop={12}
        onPress={backToList}
        style={{
          width: u(38),
          height: u(38),
          alignItems: 'center',
          justifyContent: 'center',
          borderRadius: u(19),
        }}
      >
        <ChevronLeft size={u(24)} color="#111412" strokeWidth={2.2} />
      </Pressable>

      <View style={{ flex: 1, minWidth: 0 }}>
        <Text
          numberOfLines={1}
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            fontSize: u(17),
            lineHeight: u(22),
            fontWeight: '700',
            color: '#111412',
            letterSpacing: -0.2,
          }}
        >
          {title}
        </Text>
        {subtitle && (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              fontSize: u(12),
              lineHeight: u(16),
              color: '#6b716d',
              marginTop: u(1),
            }}
          >
            {subtitle}
          </Text>
        )}
      </View>
    </View>
  );

  // 1. Loading state
  if (ticketQuery.isPending) {
    return (
      <View style={{ flex: 1, backgroundColor: '#ffffff' }}>
        <StatusBar style="dark" />
        {renderHeader('Đang tải phiếu hỗ trợ...')}
        <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center' }}>
          <ActivityIndicator size="large" color={colors.brand} />
        </View>
      </View>
    );
  }

  // 2. Error or Not Found state
  if (ticketQuery.isError || !ticket) {
    return (
      <View style={{ flex: 1, backgroundColor: '#ffffff' }}>
        <StatusBar style="dark" />
        {renderHeader('Phiếu hỗ trợ')}
        <EmptyState
          icon={LifeBuoy}
          title="Không tìm thấy phiếu hỗ trợ"
          body={
            ticketQuery.error
              ? supportErrorText(ticketQuery.error)
              : 'Phiếu này không tồn tại hoặc bạn không có quyền xem.'
          }
        />
      </View>
    );
  }

  const stage = ticketStage(ticket.status);
  const isWaiting = awaitingMember(ticket.status);
  const isClosed = ticket.status === 'CLOSED';

  // Current milestone index:
  // When reopening: step 1 ("Đang xử lý")
  // When waiting for member: step 3 ("Bạn xác nhận")
  // When closed: step 4 ("Đã đóng")
  const currentStepIndex = reopeningMode ? 1 : isWaiting ? 3 : isClosed ? 4 : stage.index;

  const subtitleText = (
    <>
      <Text style={{ fontFamily: Platform.OS === 'ios' ? 'Menlo' : 'monospace', fontWeight: '700', color: '#4f5b52' }}>
        {ticketCode(ticket.id)}
      </Text>
      {' · '}
      {TICKET_CATEGORY[ticket.category] || 'Tài khoản'}
      {' · '}
      {TICKET_IMPACT[ticket.priority]?.label || 'Bị ảnh hưởng'}
    </>
  );

  return (
    <View style={{ flex: 1, backgroundColor: '#ffffff' }}>
      <StatusBar style="dark" />

      {/* Top Header matching SupportTicket.dc.html */}
      <View
        style={{
          paddingTop: insets.top + u(6),
          paddingBottom: u(10),
          paddingHorizontal: u(12),
          flexDirection: 'row',
          alignItems: 'center',
          gap: u(8),
          backgroundColor: 'rgba(255, 255, 255, 0.95)',
          borderBottomWidth: 1,
          borderBottomColor: '#f1f3f1',
          zIndex: 10,
        }}
      >
        <Pressable
          accessibilityRole="button"
          accessibilityLabel="Quay lại danh sách"
          hitSlop={12}
          onPress={backToList}
          style={{
            width: u(38),
            height: u(38),
            alignItems: 'center',
            justifyContent: 'center',
            borderRadius: u(19),
          }}
        >
          <ChevronLeft size={u(24)} color="#111412" strokeWidth={2.2} />
        </Pressable>

        <View style={{ flex: 1, minWidth: 0 }}>
          <Text
            numberOfLines={1}
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              fontSize: u(17),
              lineHeight: u(22),
              fontWeight: '700',
              color: '#111412',
              letterSpacing: -0.2,
            }}
          >
            {ticket.title}
          </Text>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              fontSize: u(12),
              lineHeight: u(16),
              color: '#6b716d',
              marginTop: u(1),
            }}
          >
            {subtitleText}
          </Text>
        </View>
      </View>

      <KeyboardAvoidingView
        behavior={Platform.OS === 'ios' ? 'padding' : undefined}
        style={{ flex: 1 }}
      >
        <ScrollView
          keyboardShouldPersistTaps="handled"
          contentContainerStyle={{
            padding: u(16),
            paddingBottom: insets.bottom + u(80),
            gap: u(16),
          }}
          refreshControl={
            <RefreshControl
              refreshing={ticketQuery.isRefetching}
              onRefresh={() => {
                void ticketQuery.refetch();
                void messagesQuery.refetch();
              }}
            />
          }
        >
          {/* 1. Main Status & Stepper Card (Matching Image 7 / CircularStepTimeline) */}
          <View
            style={{
              borderRadius: u(22),
              backgroundColor: '#ffffff',
              padding: u(16),
              borderWidth: 1,
              borderColor: '#eef0ee',
              shadowColor: '#111412',
              shadowOffset: { width: 0, height: u(4) },
              shadowOpacity: 0.06,
              shadowRadius: u(14),
              elevation: 3,
              gap: u(14),
            }}
          >
            {/* Kicker & Title Header */}
            <View
              style={{
                flexDirection: 'row',
                alignItems: 'center',
                justifyContent: 'space-between',
              }}
            >
              <View style={{ gap: u(2) }}>
                <Text
                  style={{
                    fontSize: u(11),
                    fontWeight: '700',
                    letterSpacing: 0.6,
                    textTransform: 'uppercase',
                    color: reopeningMode ? '#111412' : '#6b716d',
                  }}
                >
                  {reopeningMode ? 'SẼ MỞ LẠI PHIẾU' : `BƯỚC ${currentStepIndex + 1}/5`}
                </Text>
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{
                    fontSize: u(17),
                    lineHeight: u(22),
                    fontWeight: '700',
                    color: '#111412',
                    letterSpacing: -0.3,
                  }}
                >
                  {reopeningMode
                    ? 'Quay về Đang xử lý'
                    : isWaiting
                      ? 'Chờ bạn xác nhận'
                      : isClosed
                        ? 'Đã đóng'
                        : stage.index === 0
                          ? 'Chờ SmartCattle tiếp nhận'
                          : 'SmartCattle đang xử lý'}
                </Text>
              </View>

              {/* Deadline countdown pill */}
              {isWaiting && ticket.autoCloseAt && (
                <View
                  style={{
                    flexDirection: 'row',
                    alignItems: 'center',
                    gap: u(5),
                    height: u(28),
                    paddingHorizontal: u(10),
                    borderRadius: u(14),
                    backgroundColor: '#f3f4f3',
                  }}
                >
                  <Clock size={u(13)} color="#111412" strokeWidth={2.4} />
                  <Text
                    style={{
                      fontSize: u(12),
                      fontWeight: '700',
                      color: '#111412',
                    }}
                  >
                    {left(ticket.autoCloseAt)}
                  </Text>
                </View>
              )}
            </View>

            {/* 5-Step Circular Milestone Timeline (Exact Image 7 Style) */}
            <CircularStepTimeline
              currentStepIndex={currentStepIndex}
              steps={milestones}
            />

            {/* Awaiting Confirmation Call-to-Action (Image 1 & HTML) */}
            {isWaiting && !reopeningMode && (
              <View
                style={{
                  borderTopWidth: 1,
                  borderTopColor: '#eef0ee',
                  paddingTop: u(12),
                  gap: u(10),
                }}
              >
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{
                    fontSize: u(13.5),
                    lineHeight: u(19),
                    color: '#2a302b',
                  }}
                >
                  Vấn đề đã được giải quyết chưa? Quá{' '}
                  <Text style={{ fontWeight: '700', color: '#111412' }}>
                    {ticket.autoCloseAt ? when(ticket.autoCloseAt) : 'thời hạn'}
                  </Text>{' '}
                  phiếu tự đóng.
                </Text>

                <View style={{ flexDirection: 'row', gap: u(8) }}>
                  <Pressable
                    accessibilityRole="button"
                    accessibilityLabel="Chưa ổn"
                    onPress={() => setReopeningMode(true)}
                    style={{
                      flex: 1,
                      minHeight: u(44),
                      borderRadius: u(14),
                      backgroundColor: '#eef0ee',
                      alignItems: 'center',
                      justifyContent: 'center',
                    }}
                  >
                    <Text
                      style={{
                        fontSize: u(14.5),
                        fontWeight: '600',
                        color: '#111412',
                      }}
                    >
                      Chưa ổn
                    </Text>
                  </Pressable>

                  <Pressable
                    accessibilityRole="button"
                    accessibilityLabel="Đã ổn, đóng phiếu"
                    onPress={() => setShowRateModal(true)}
                    style={{
                      flex: 1.35,
                      minHeight: u(44),
                      borderRadius: u(14),
                      backgroundColor: colors.brand,
                      alignItems: 'center',
                      justifyContent: 'center',
                    }}
                  >
                    <Text
                      style={{
                        fontSize: u(14.5),
                        fontWeight: '600',
                        color: '#ffffff',
                      }}
                    >
                      Đã ổn, đóng phiếu
                    </Text>
                  </Pressable>
                </View>
              </View>
            )}

            {/* Reopening prompt banner */}
            {reopeningMode && (
              <View
                style={{
                  borderTopWidth: 1,
                  borderTopColor: '#eef0ee',
                  paddingTop: u(12),
                  flexDirection: 'row',
                  alignItems: 'center',
                  gap: u(10),
                }}
              >
                <RotateCcw size={u(16)} color={colors.brand} strokeWidth={2.2} />
                <Text
                  style={{
                    flex: 1,
                    fontSize: u(13),
                    lineHeight: u(18),
                    color: '#2a302b',
                  }}
                >
                  Ghi lý do ở ô bên dưới. Gửi xong, phiếu quay lại{' '}
                  <Text style={{ fontWeight: '700', color: '#111412' }}>Đang xử lý</Text>.
                </Text>
                <Pressable
                  onPress={() => setReopeningMode(false)}
                  style={{ padding: u(4) }}
                >
                  <Text style={{ fontSize: u(13.5), fontWeight: '700', color: colors.brand }}>
                    Huỷ
                  </Text>
                </Pressable>
              </View>
            )}
          </View>

          {/* 2. Trao đổi và cập nhật (Message Timeline) */}
          <View style={{ marginTop: u(6), gap: u(12) }}>
            {/* Section Header with Line */}
            <View
              style={{
                flexDirection: 'row',
                alignItems: 'center',
                gap: u(10),
                paddingHorizontal: u(4),
              }}
            >
              <Text
                style={{
                  fontSize: u(11.5),
                  fontWeight: '700',
                  letterSpacing: 0.6,
                  textTransform: 'uppercase',
                  color: '#6b716d',
                }}
              >
                TRAO ĐỔI VÀ CẬP NHẬT
              </Text>
              <View style={{ flex: 1, height: 1, backgroundColor: '#e6e8e6' }} />
              <Text style={{ fontSize: u(11.5), color: '#6b716d' }}>
                {conversationItems.length} tin
              </Text>
            </View>

            {/* Vertical Timeline Thread */}
            <View style={{ position: 'relative', paddingLeft: u(4), gap: u(16) }}>
              {/* Vertical connector guide line */}
              <View
                style={{
                  position: 'absolute',
                  left: u(17.5),
                  top: u(20),
                  bottom: u(20),
                  width: 1,
                  backgroundColor: '#dfe3e0',
                }}
              />

              {/* Timeline Messages & Events */}
              {conversationItems.map((item) => {
                if (item.type === 'event') {
                  const IconComponent =
                    item.icon === 'check' ? Check : item.icon === 'star' ? Star : Wrench;

                  return (
                    <View
                      key={item.id}
                      style={{
                        flexDirection: 'row',
                        alignItems: 'center',
                        gap: u(10),
                      }}
                    >
                      <View
                        style={{
                          width: u(26),
                          height: u(26),
                          borderRadius: u(13),
                          backgroundColor: '#eef0ee',
                          borderWidth: 3,
                          borderColor: '#ffffff',
                          alignItems: 'center',
                          justifyContent: 'center',
                          zIndex: 2,
                        }}
                      >
                        <IconComponent size={u(12)} color="#6b716d" strokeWidth={2.4} />
                      </View>
                      <Text
                        style={{
                          fontSize: u(13),
                          fontWeight: '600',
                          color: '#6b716d',
                        }}
                      >
                        {item.title}
                      </Text>
                      <Text
                        style={{
                          fontSize: u(11.5),
                          color: '#6b716d',
                          marginLeft: 'auto',
                        }}
                      >
                        {item.timestamp}
                      </Text>
                    </View>
                  );
                }

                const isUser = item.senderRole === 'user';

                return (
                  <View
                    key={item.id}
                    style={{
                      flexDirection: 'row',
                      alignItems: 'flex-start',
                      gap: u(10),
                    }}
                  >
                    {/* User / Support Avatar Node */}
                    <View
                      style={{
                        width: u(28),
                        height: u(28),
                        borderRadius: u(14),
                        backgroundColor: isUser ? '#e7f3ed' : colors.brand,
                        alignItems: 'center',
                        justifyContent: 'center',
                        zIndex: 2,
                        marginTop: u(2),
                      }}
                    >
                      <Text
                        style={{
                          fontSize: u(10.5),
                          fontWeight: '700',
                          color: isUser ? colors.brand : '#ffffff',
                        }}
                      >
                        {item.senderInitials}
                      </Text>
                    </View>

                    {/* Message Bubble Content */}
                    <View style={{ flex: 1, minWidth: 0, gap: u(4) }}>
                      {/* Name + Role Badge + Time */}
                      <View
                        style={{
                          flexDirection: 'row',
                          alignItems: 'center',
                          gap: u(6),
                        }}
                      >
                        <Text
                          style={{
                            fontSize: u(13),
                            fontWeight: '700',
                            color: '#111412',
                          }}
                        >
                          {item.senderName}
                        </Text>
                        <View
                          style={{
                            paddingHorizontal: u(6),
                            height: u(18),
                            borderRadius: u(5),
                            backgroundColor: isUser ? '#eef0ee' : '#e7f3ed',
                            alignItems: 'center',
                            justifyContent: 'center',
                          }}
                        >
                          <Text
                            style={{
                              fontSize: u(10.5),
                              fontWeight: '600',
                              color: isUser ? '#6b716d' : colors.brand,
                            }}
                          >
                            {item.isReopenReason
                              ? 'Mở lại phiếu'
                              : isUser
                                ? 'Người gửi'
                                : 'Hỗ trợ'}
                          </Text>
                        </View>
                        <Text
                          style={{
                            fontSize: u(11.5),
                            color: '#6b716d',
                            marginLeft: 'auto',
                          }}
                        >
                          {item.timestamp}
                        </Text>
                      </View>

                      {/* Opening Request Card vs Standard Message */}
                      {item.isInitialRequest ? (
                        <View
                          style={{
                            padding: u(11),
                            borderRadius: u(12),
                            backgroundColor: '#ffffff',
                            borderWidth: 1,
                            borderColor: '#e6e8e6',
                            gap: u(4),
                          }}
                        >
                          {item.title && (
                            <Text
                              style={{
                                fontSize: u(11),
                                fontWeight: '700',
                                letterSpacing: 0.5,
                                textTransform: 'uppercase',
                                color: '#6b716d',
                              }}
                            >
                              {item.title}
                            </Text>
                          )}
                          <Text
                            maxFontSizeMultiplier={MAX_SCALE}
                            style={{
                              fontSize: u(14),
                              lineHeight: u(20),
                              color: '#111412',
                            }}
                          >
                            {item.content}
                          </Text>
                        </View>
                      ) : (
                        <View
                          style={{
                            padding: u(10),
                            borderRadius: u(12),
                            backgroundColor: isUser ? '#f6f8f6' : '#f0fdf4',
                            borderWidth: 1,
                            borderColor: isUser ? '#eef0ee' : '#dcfce7',
                          }}
                        >
                          <Text
                            maxFontSizeMultiplier={MAX_SCALE}
                            style={{
                              fontSize: u(14),
                              lineHeight: u(20),
                              color: '#111412',
                            }}
                          >
                            {item.content}
                          </Text>
                        </View>
                      )}
                    </View>
                  </View>
                );
              })}
            </View>
          </View>
        </ScrollView>

        {/* Bottom Input or Resolution Notice Bar */}
        {isWaiting && !reopeningMode ? (
          <View
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              gap: u(8),
              marginHorizontal: u(16),
              marginBottom: insets.bottom + u(10),
              padding: u(12),
              borderRadius: u(14),
              backgroundColor: '#f6f8f6',
              borderWidth: 1,
              borderColor: '#eef0ee',
            }}
          >
            <Info size={u(16)} color="#6b716d" />
            <Text
              style={{
                flex: 1,
                fontSize: u(13),
                color: '#6b716d',
              }}
            >
              Muốn trao đổi thêm? Chọn{' '}
              <Text style={{ fontWeight: '700', color: '#111412' }}>Chưa ổn</Text> ở trên.
            </Text>
          </View>
        ) : (
          <View
            style={{
              borderTopWidth: 1,
              borderTopColor: '#e6e8e6',
              paddingHorizontal: u(12),
              paddingTop: u(10),
              paddingBottom: Math.max(insets.bottom, u(10)),
              backgroundColor: '#ffffff',
            }}
          >
            <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(8) }}>
              <TextInput
                accessibilityLabel="Nhắn cho SmartCattle"
                placeholder={
                  reopeningMode
                    ? 'Ghi rõ lý do bạn thấy chưa ổn...'
                    : 'Nhắn cho SmartCattle'
                }
                placeholderTextColor="#a7ada9"
                value={draft}
                onChangeText={setDraft}
                multiline
                maxLength={2000}
                style={{
                  flex: 1,
                  minHeight: u(42),
                  maxHeight: u(100),
                  paddingHorizontal: u(14),
                  paddingVertical: u(10),
                  borderRadius: u(21),
                  backgroundColor: '#f7f8f7',
                  borderWidth: 1,
                  borderColor: '#dfe3e0',
                  fontSize: u(14),
                  color: '#111412',
                }}
              />
              <Pressable
                accessibilityRole="button"
                accessibilityLabel="Gửi tin nhắn"
                disabled={!draft.trim() || replyMutation.isPending || reopenMutation.isPending}
                onPress={handleSendReply}
                style={{
                  width: u(42),
                  height: u(42),
                  borderRadius: u(21),
                  alignItems: 'center',
                  justifyContent: 'center',
                  backgroundColor: draft.trim() ? colors.brand : '#e6e8e6',
                }}
              >
                <SendHorizontal
                  size={u(18)}
                  color={draft.trim() ? '#ffffff' : '#6b716d'}
                />
              </Pressable>
            </View>
          </View>
        )}
      </KeyboardAvoidingView>

      {/* Rating Sheet Modal (Exact match with SupportTicket.dc.html) */}
      <RateSheet
        // Only a ticket still waiting for the member can be rated; one that auto-closed (or was
        // reopened) meanwhile drops the sheet instead of leaving a send button that can only 409.
        ticket={showRateModal && isWaiting ? ticket : null}
        onClose={() => setShowRateModal(false)}
      />
    </View>
  );
}
