import { useLingui } from '@lingui/react/macro';
import {
  awaitingMember,
  buildTicketThread,
  type TicketAttachment,
  MEMBER_CLOSE_TEXT,
  supportErrorText,
  TICKET_CATEGORY,
  TICKET_IMPACT,
  ticketCode,
  ticketStage,
} from '@smartcattle/support-core';
import { TicketPicker } from '../components/TicketPicker';
import { useTicketFiles } from '../utils/attachments';
import * as Sharing from 'expo-sharing';
import { File, Paths } from 'expo-file-system';
import * as Crypto from 'expo-crypto';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import {
  Check,
  Clock,
  Hand,
  Info,
  Paperclip,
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
  Image,
  Platform,
  Pressable,
  RefreshControl,
  ScrollView,
  Text,
  TextInput,
  View,
} from 'react-native';
import { colors } from '@/theme/colors';
import { calculateInitials } from '@/features/profile';
import { API_URL } from '@/config';
import { useProtectedImage, useImageHeaders } from '@/hooks';
import { MAX_SCALE, useDesign } from '@/theme';
import { EmptyState, KeyboardAwareView, ScreenHeader } from '@/components/ui';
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
      attachments: TicketAttachment[];
      timestamp: string;
      content: string;
      isInitialRequest?: boolean;
      title?: string;
      isReopenReason?: boolean;
    };

function TicketFile({ file }: { file: TicketAttachment }) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const url = API_URL + '/attachments/' + encodeURIComponent(file.id) + '/content';
  const headers = useImageHeaders();
  const image = useProtectedImage(file.mediaType.startsWith('image/') ? url : null);
  const [opening, setOpening] = useState(false);
  const [error, setError] = useState(false);
  const open = async () => {
    if (opening || !headers) return;
    setOpening(true);
    setError(false);
    let temp: File | undefined;
    try {
      if (!(await Sharing.isAvailableAsync())) throw Error('Unavailable');
      let uri = image.uri;
      if (!uri) {
        const response = await fetch(url, { headers });
        if (!response.ok) throw Error('Unavailable');
        const ext =
          file.mediaType === 'application/pdf'
            ? 'pdf'
            : file.mediaType === 'image/png'
              ? 'png'
              : 'jpg';
        temp = new File(Paths.cache, Crypto.randomUUID() + '.' + ext);
        temp.write(new Uint8Array(await response.arrayBuffer()));
        uri = temp.uri;
      }
      await Sharing.shareAsync(uri, { mimeType: file.mediaType, dialogTitle: file.fileName });
    } catch {
      setError(true);
    } finally {
      setOpening(false);
      if (temp?.exists) temp.delete();
    }
  };
  return (
    <Pressable
      onPress={() => void open()}
      disabled={opening || !headers}
      accessibilityRole="button"
      accessibilityLabel={tr`Mở ${file.fileName}`}
      style={{ minHeight: 44, justifyContent: 'center' }}
    >
      {image.uri ? (
        <Image
          source={{ uri: image.uri }}
          resizeMode="contain"
          style={{ width: '100%', height: u(160), borderRadius: u(10) }}
        />
      ) : null}
      <Text style={{ fontSize: u(14), color: colors.brandDeep }}>
        {opening ? tr`Đang tải…` : file.fileName}
      </Text>
      {error && (
        <Text accessibilityRole="alert" style={{ color: colors.danger }}>
          {tr`Không mở được tệp. Hãy thử lại.`}
        </Text>
      )}
    </Pressable>
  );
}

export function SupportTicketScreen({ id }: { id: string }) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  // A new ticket replaces the form, and a web refresh drops history, so there may be no screen behind.
  const backToList = () => (router.canGoBack() ? router.back() : router.replace('/support'));

  const ticketQuery = useTicket(id);
  const messagesQuery = useMessages(id);
  const replyMutation = useReply(id);
  const reopenMutation = useReopen();

  const [draft, setDraft] = useState('');
  const [reopeningMode, setReopeningMode] = useState(false);
  const [showRateModal, setShowRateModal] = useState(false);
  const uploads = useTicketFiles(id);
  const [showFiles, setShowFiles] = useState(false);
  const canSend = !!draft.trim() || (!reopeningMode && uploads.files.length > 0);
  const busy = uploads.busy || replyMutation.isPending || reopenMutation.isPending;

  const ticket = ticketQuery.data;

  // Format milestones for CircularStepTimeline
  const milestones: MilestoneStep[] = useMemo(() => {
    if (!ticket) return [];
    return [
      {
        key: 'send',
        label: tr`Đã gửi`,
        timestamp: stepStamp(ticket.createdAt),
        icon: Send,
      },
      {
        key: 'processing',
        label: tr`Đang xử lý`,
        timestamp: stepStamp(ticket.acceptedAt),
        icon: Wrench,
      },
      {
        key: 'resolved',
        label: tr`Giải quyết`,
        timestamp: stepStamp(ticket.resolvedAt),
        icon: Check,
      },
      {
        key: 'confirm',
        label: tr`Xác nhận`,
        timestamp: ticket.autoCloseAt ? tr`trước ${stepDay(ticket.autoCloseAt)}` : '',
        icon: Hand,
      },
      {
        key: 'closed',
        label: tr`Đã đóng`,
        timestamp: stepStamp(ticket.closedAt),
        icon: Star,
      },
    ];
  }, [ticket, tr]);

  // Construct real conversation events from ticket lifecycle + backend messages
  const conversationItems: ConversationItem[] = useMemo(() => {
    if (!ticket) return [];
    const list: ConversationItem[] = [];

    const { openingFiles, replies } = buildTicketThread(
      ticket.attachments,
      messagesQuery.data ?? [],
    );
    const memberName = ticket.createdByName?.trim() || tr`Bạn`;
    const memberInitials = calculateInitials(ticket.createdByName?.trim());
    list.push({
      id: `init-${ticket.id}`,
      type: 'message',
      senderRole: 'user',
      senderName: memberName,
      senderInitials: memberInitials,
      attachments: openingFiles,
      timestamp: ticket.createdAt,
      content: ticket.content,
      isInitialRequest: true,
      title: tr`NỘI DUNG YÊU CẦU BAN ĐẦU`,
    });

    // 2. Lifecycle status events
    if (ticket.acceptedAt) {
      list.push({
        id: `event-accepted-${ticket.id}`,
        type: 'event',
        title: tr`Hỗ trợ SmartCattle đã tiếp nhận phiếu`,
        timestamp: ticket.acceptedAt,
        icon: 'wrench',
      });
    }

    for (const msg of replies) {
      const isUser = msg.senderUserId === ticket.createdBy;
      list.push({
        id: msg.id,
        type: 'message',
        senderRole: isUser ? 'user' : 'support',
        senderName: isUser ? memberName : tr`Hỗ trợ SmartCattle`,
        senderInitials: isUser ? memberInitials : 'SC',
        attachments: msg.attachments,
        timestamp: msg.createdAt,
        content: msg.content,
        isReopenReason: msg.kind === 'REOPEN_REASON',
      });
    }

    if (ticket.resolvedAt) {
      list.push({
        id: `event-resolved-${ticket.id}`,
        type: 'event',
        title: tr`Hỗ trợ SmartCattle đã đánh dấu giải quyết`,
        timestamp: ticket.resolvedAt,
        icon: 'check',
      });
    }

    if (ticket.closedAt) {
      list.push({
        id: `event-closed-${ticket.id}`,
        type: 'event',
        title: ticket.closeReason ? MEMBER_CLOSE_TEXT[ticket.closeReason] : tr`Yêu cầu đã đóng`,
        timestamp: ticket.closedAt,
        icon: 'star',
      });
    }

    return list.sort((a, b) => Date.parse(a.timestamp) - Date.parse(b.timestamp));
  }, [ticket, messagesQuery.data, tr]);

  const handleSendReply = async () => {
    const text = draft.trim();
    if (!ticket || !canSend || busy || ticket.status === 'CLOSED') return;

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
      const attached = await uploads.prepare();
      if (!attached) return;
      replyMutation.mutate(
        { content: text, ...attached },
        {
          onSuccess: () => {
            uploads.clear();
            setShowFiles(false);
            setDraft('');
          },
        },
      );
    }
  };

  const renderHeader = (title: string, subtitle?: string) => (
    <ScreenHeader compact title={title} subtitle={subtitle} back={backToList} />
  );

  // 1. Loading state
  if (ticketQuery.isPending) {
    return (
      <View style={{ flex: 1, backgroundColor: '#ffffff' }}>
        <StatusBar style="dark" />
        {renderHeader(tr`Phiếu hỗ trợ`)}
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
        {renderHeader(tr`Phiếu hỗ trợ`)}
        <EmptyState
          icon={LifeBuoy}
          title={tr`Không tìm thấy phiếu hỗ trợ`}
          body={
            ticketQuery.error
              ? supportErrorText(ticketQuery.error)
              : tr`Phiếu này không tồn tại hoặc bạn không có quyền xem.`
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

  return (
    <View style={{ flex: 1, backgroundColor: '#ffffff' }}>
      <StatusBar style="dark" />

      {renderHeader(
        ticket.title,
        [
          ticketCode(ticket.id),
          TICKET_CATEGORY[ticket.category] || tr`Tài khoản`,
          TICKET_IMPACT[ticket.priority]?.label || tr`Bị ảnh hưởng`,
        ].join(' · '),
      )}

      <KeyboardAwareView style={{ flex: 1 }}>
        <ScrollView
          keyboardShouldPersistTaps="handled"
          keyboardDismissMode={Platform.OS === 'ios' ? 'interactive' : 'on-drag'}
          contentContainerStyle={{
            padding: u(16),
            paddingBottom: u(80),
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
                    fontWeight: '600',
                    letterSpacing: 0.6,
                    textTransform: 'uppercase',
                    color: reopeningMode ? '#111412' : '#6b716d',
                  }}
                >
                  {reopeningMode ? tr`SẼ MỞ LẠI PHIẾU` : tr`BƯỚC ${currentStepIndex + 1}/5`}
                </Text>
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{
                    fontSize: u(17),
                    lineHeight: u(22),
                    fontWeight: '600',
                    color: '#111412',
                    letterSpacing: -0.3,
                  }}
                >
                  {reopeningMode
                    ? tr`Quay về Đang xử lý`
                    : isWaiting
                      ? tr`Chờ bạn xác nhận`
                      : isClosed
                        ? tr`Đã đóng`
                        : stage.index === 0
                          ? tr`Chờ SmartCattle tiếp nhận`
                          : tr`SmartCattle đang xử lý`}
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
                      fontWeight: '600',
                      color: '#111412',
                    }}
                  >
                    {left(ticket.autoCloseAt)}
                  </Text>
                </View>
              )}
            </View>

            {/* 5-Step Circular Milestone Timeline (Exact Image 7 Style) */}
            <CircularStepTimeline currentStepIndex={currentStepIndex} steps={milestones} />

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
                    fontSize: u(13),
                    lineHeight: u(19),
                    color: '#2a302b',
                  }}
                >
                  {ticket.autoCloseAt
                    ? tr`Vấn đề đã được giải quyết chưa? Phiếu sẽ tự đóng lúc ${stepStamp(ticket.autoCloseAt)}.`
                    : tr`Vấn đề đã được giải quyết chưa? Phiếu sẽ tự đóng khi hết hạn.`}
                </Text>

                <View style={{ flexDirection: 'row', gap: u(8) }}>
                  <Pressable
                    accessibilityRole="button"
                    accessibilityLabel={tr`Chưa ổn`}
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
                        fontSize: u(15),
                        fontWeight: '400',
                        color: '#111412',
                      }}
                    >
                      {tr`Chưa ổn`}
                    </Text>
                  </Pressable>

                  <Pressable
                    accessibilityRole="button"
                    accessibilityLabel={tr`Đã ổn, đóng phiếu`}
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
                        fontSize: u(15),
                        fontWeight: '400',
                        color: '#ffffff',
                      }}
                    >
                      {tr`Đã ổn, đóng phiếu`}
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
                  {tr`Ghi lý do ở ô bên dưới. Gửi xong, phiếu quay lại trạng thái “Đang xử lý”.`}
                </Text>
                <Pressable onPress={() => setReopeningMode(false)} style={{ padding: u(4) }}>
                  <Text style={{ fontSize: u(13), fontWeight: '600', color: colors.brand }}>
                    {tr`Huỷ`}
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
                  fontSize: u(11),
                  fontWeight: '600',
                  letterSpacing: 0.6,
                  textTransform: 'uppercase',
                  color: '#6b716d',
                }}
              >
                {tr`TRAO ĐỔI VÀ CẬP NHẬT`}
              </Text>
              <View style={{ flex: 1, height: 1, backgroundColor: '#e6e8e6' }} />
              <Text style={{ fontSize: u(11), color: '#6b716d' }}>
                {tr`${conversationItems.filter((item) => item.type === 'message').length} tin`}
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
                          fontWeight: '400',
                          color: '#6b716d',
                        }}
                      >
                        {item.title}
                      </Text>
                      <Text
                        style={{
                          fontSize: u(11),
                          color: '#6b716d',
                          marginLeft: 'auto',
                        }}
                      >
                        {when(item.timestamp)}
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
                          fontSize: u(11),
                          fontWeight: '600',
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
                            flexShrink: 1,
                            fontSize: u(13),
                            fontWeight: '600',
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
                              fontSize: u(11),
                              fontWeight: '400',
                              color: isUser ? '#6b716d' : colors.brand,
                            }}
                          >
                            {item.isReopenReason
                              ? tr`Mở lại phiếu`
                              : isUser
                                ? tr`Người gửi`
                                : tr`Hỗ trợ`}
                          </Text>
                        </View>
                        <Text
                          style={{
                            fontSize: u(11),
                            color: '#6b716d',
                            marginLeft: 'auto',
                          }}
                        >
                          {when(item.timestamp)}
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
                                fontWeight: '600',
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
                              fontSize: u(15),
                              lineHeight: u(20),
                              color: '#111412',
                            }}
                          >
                            {item.content}
                          </Text>
                        </View>
                      ) : item.content ? (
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
                              fontSize: u(15),
                              lineHeight: u(20),
                              color: '#111412',
                            }}
                          >
                            {item.content}
                          </Text>
                        </View>
                      ) : null}
                      {item.attachments?.map((file) => (
                        <TicketFile key={file.id} file={file} />
                      ))}
                    </View>
                  </View>
                );
              })}
            </View>
          </View>
        </ScrollView>

        {/* Bottom Input or Resolution Notice Bar */}
        {isClosed ? (
          <Text style={{ padding: u(14), textAlign: 'center', color: colors.inkMuted }}>
            {tr`Yêu cầu đã đóng`}
          </Text>
        ) : isWaiting && !reopeningMode ? (
          <View
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              gap: u(8),
              marginHorizontal: u(16),
              marginBottom: u(10),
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
              {tr`Muốn trao đổi thêm? Chọn “Chưa ổn” ở trên.`}
            </Text>
          </View>
        ) : (
          <View
            style={{
              borderTopWidth: 1,
              borderTopColor: '#e6e8e6',
              paddingHorizontal: u(12),
              paddingTop: u(10),
              paddingBottom: u(10),
              backgroundColor: '#ffffff',
            }}
          >
            {!reopeningMode && (
              <TicketPicker uploads={uploads} expanded={showFiles} disabled={busy} />
            )}
            {replyMutation.isError && !reopeningMode && (
              <Text accessibilityRole="alert" style={{ color: colors.danger }}>
                {supportErrorText(replyMutation.error)}
              </Text>
            )}
            <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(8) }}>
              {!reopeningMode && (
                <Pressable
                  disabled={busy}
                  accessibilityLabel={tr`Đính kèm`}
                  accessibilityRole="button"
                  accessibilityState={{ expanded: showFiles }}
                  onPress={() => setShowFiles(!showFiles)}
                  style={{
                    minWidth: 44,
                    minHeight: 44,
                    alignItems: 'center',
                    justifyContent: 'center',
                  }}
                >
                  <Paperclip color={colors.brandDeep} size={u(21)} />
                </Pressable>
              )}
              <TextInput
                editable={!busy}
                accessibilityLabel={tr`Nhắn cho SmartCattle`}
                placeholder={reopeningMode ? tr`Nhập lý do` : tr`Nhập tin nhắn`}
                placeholderTextColor="#71717a"
                value={draft}
                onChangeText={setDraft}
                multiline
                maxLength={2000}
                style={{
                  flex: 1,
                  minHeight: Math.max(44, u(42)),
                  maxHeight: u(100),
                  paddingHorizontal: u(14),
                  paddingVertical: u(10),
                  borderRadius: u(21),
                  backgroundColor: '#f7f8f7',
                  borderWidth: 1,
                  borderColor: '#dfe3e0',
                  fontSize: u(15),
                  color: '#111412',
                  includeFontPadding: false,
                }}
              />
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={tr`Gửi tin nhắn`}
                disabled={!canSend || busy}
                onPress={() => void handleSendReply()}
                style={{
                  width: Math.max(44, u(42)),
                  height: Math.max(44, u(42)),
                  borderRadius: Math.max(22, u(21)),
                  alignItems: 'center',
                  justifyContent: 'center',
                  backgroundColor: canSend && !busy ? colors.brand : '#e6e8e6',
                }}
              >
                <SendHorizontal size={u(18)} color={canSend && !busy ? '#ffffff' : '#6b716d'} />
              </Pressable>
            </View>
          </View>
        )}
      </KeyboardAwareView>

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
