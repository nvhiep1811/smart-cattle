import { useLingui } from '@lingui/react/macro';
import { useQuery } from '@tanstack/react-query';
import { router } from 'expo-router';
import {
  Camera,
  ListChecks,
  PackageOpen,
  Package,
  Scale,
  Send,
  SquarePen,
  Syringe,
  Tag,
  X,
  type LucideIcon,
} from 'lucide-react-native';
import {
  memo,
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ComponentRef,
  type RefObject,
} from 'react';
import {
  ActivityIndicator,
  Keyboard,
  Modal,
  Platform,
  Pressable,
  ScrollView,
  Text,
  View,
  useWindowDimensions,
  type LayoutChangeEvent,
} from 'react-native';
import {
  GestureDetector,
  GestureHandlerRootView,
  usePanGesture,
} from 'react-native-gesture-handler';
import Animated, {
  useAnimatedStyle,
  useSharedValue,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { scheduleOnRN } from 'react-native-worklets';
import type { AgentMessage } from '@/api/agent.api';
import { listActiveCattle, listCattle, type Cow } from '@/api/cattle.api';
import { ApiError } from '@/api/errors';
import { listBarns } from '@/api/farm.api';
import { useProfile } from '@/hooks/useAuth';
import { useAndroidBack } from '@/hooks/useAndroidBack';
import { useKeyboardOverlap } from '@/hooks/useKeyboardOverlap';
import { computeSheetBounds, modalKeyboardOverlap } from '@/utils/keyboardOverlap';
import { TagScanner } from '@/features/tasks';
import { useOnline } from '@/sync';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { AiQuotaNotice } from '@/components/AiQuotaNotice';
import { useAssistant, type HandoffTurn, type Pending } from '../hooks/useAssistant';
import { classifyAgentFailure, type AgentFailure } from '../utils/agentView';
import {
  fieldShortcuts,
  mergeConversationTimeline,
  type AssistantScreenContext,
  type FieldHandoff,
  type ReadDestination,
  type TodayTaskHint,
} from '../utils/fieldHandoff';
import { Composer, type ComposerHandle } from './Composer';
import { HandoffCard } from './HandoffCard';
import { Mascot } from '@/components/ui/Mascot';
import { AssistantMessage, AssistantText, AssistantTurn, UserBubble } from './Turns';

type Suggestion = { icon: LucideIcon; text: string; tone: string };

/** Firm, no bounce: the sheet lands where the finger left it heading. */
const SPRING = { damping: 26, stiffness: 260, mass: 0.9 } as const;

function useSheetMotion(half: number, full: number, onClosed: () => void) {
  const height = useSharedValue(half);
  const maxHeightSV = useSharedValue(full);
  const slide = useSharedValue(half);
  const start = useSharedValue(half);
  const expandedRef = useRef(false);

  // Sync live ceiling whenever keyboard opens/closes so the sheet shrinks cleanly below the status bar.
  useEffect(() => {
    maxHeightSV.set(full);
    const target = expandedRef.current ? full : Math.min(height.get(), full);
    height.set(withTiming(target, { duration: 160 }));
  }, [full, height, maxHeightSV]);

  const close = useCallback(() => {
    slide.set(
      withTiming(height.get(), { duration: 200 }, (done) => {
        if (done) scheduleOnRN(onClosed);
      }),
    );
  }, [height, slide, onClosed]);

  const open = useCallback(() => {
    expandedRef.current = false;
    height.set(half);
    slide.set(half);
    slide.set(withSpring(0, SPRING));
  }, [height, slide, half]);

  const expand = useCallback(() => {
    expandedRef.current = true;
    height.set(withTiming(full, { duration: 180 }));
  }, [height, full]);

  const toggle = useCallback(() => {
    const nextExpanded = height.get() <= (half + full) / 2;
    expandedRef.current = nextExpanded;
    height.set(withSpring(nextExpanded ? full : half, SPRING));
  }, [height, half, full]);

  const pan = usePanGesture({
    activeOffsetY: [-6, 6],
    onBegin: () => {
      'worklet';
      start.set(Math.min(height.get(), maxHeightSV.get()) - slide.get());
    },
    onUpdate: (e) => {
      'worklet';
      const ceiling = maxHeightSV.get();
      const next = start.get() - e.translationY;
      if (next >= half) {
        height.set(Math.min(ceiling, next));
        slide.set(0);
      } else {
        height.set(Math.min(half, ceiling));
        slide.set(Math.min(half, ceiling) - Math.max(0, next));
      }
    },
    onDeactivate: (e) => {
      'worklet';
      const ceiling = maxHeightSV.get();
      if (slide.get() > 0) {
        if (slide.get() > 90 || e.velocityY > 900) {
          slide.set(
            withTiming(height.get(), { duration: 180 }, (done) => {
              if (done) scheduleOnRN(onClosed);
            }),
          );
        } else slide.set(withSpring(0, SPRING));
        return;
      }
      const up = e.velocityY < -600 || (e.velocityY < 600 && height.get() > (half + ceiling) / 2);
      height.set(withSpring(up ? ceiling : Math.min(half, ceiling), SPRING));
    },
  });

  const panel = useAnimatedStyle(() => ({
    height: Math.min(height.get(), maxHeightSV.get()),
    transform: [{ translateY: slide.get() }],
  }));
  const scrim = useAnimatedStyle(() => ({
    opacity: 1 - Math.min(1, slide.get() / Math.max(1, height.get())),
  }));
  return { pan, panel, scrim, open, close, expand, toggle };
}

/** The turns, kept apart from the input: they re-render only when a turn or handoff changes. */
const Conversation = memo(function Conversation({
  greeting,
  messages,
  handoffs,
  pending,
  loading,
  online,
  suggestions,
  onPick,
  onNavigateRead,
  onOpenHandoff,
  onRetry,
  onEditFailed,
  onResetConversation,
  onDismiss,
}: {
  greeting: string;
  messages: AgentMessage[];
  handoffs: HandoffTurn[];
  pending: Pending | null;
  loading: boolean;
  online: boolean;
  suggestions: Suggestion[];
  onPick: (s: Suggestion) => void;
  onNavigateRead: (dest: ReadDestination) => void;
  onOpenHandoff: (handoff: FieldHandoff) => void;
  onRetry: () => void;
  onEditFailed: (p: Pending) => void;
  onResetConversation: () => void;
  onDismiss: () => void;
}) {
  const { t, i18n } = useLingui();
  const { u } = useDesign();
  const scroll = useRef<ComponentRef<typeof ScrollView>>(null);
  const shown = useRef(false);
  const turns = messages.length + handoffs.length + (pending ? 1 : 0);
  const failed = !!pending?.error;

  useEffect(() => {
    const animated = shown.current;
    shown.current = true;
    const id = setTimeout(() => {
      if (turns === 0) scroll.current?.scrollTo({ y: 0, animated: false });
      else scroll.current?.scrollToEnd({ animated });
    }, 60);
    return () => clearTimeout(id);
  }, [turns, failed]);

  const failureCopy = (
    kind: Exclude<AgentFailure['kind'], 'usage_limit_exceeded'>,
  ): { label: string; text: string } => {
    switch (kind) {
      case 'not_found_resource':
        return {
          label: t`Không tìm thấy dữ liệu`,
          text: t`Không tìm thấy mã bò hoặc dữ liệu bạn hỏi trong trang trại hiện tại. Kiểm tra lại mã bò rồi sửa câu hỏi.`,
        };
      case 'not_found_conversation':
        return {
          label: t`Không tìm thấy hội thoại`,
          text: t`Hội thoại này không còn tồn tại. Mở hội thoại mới để tiếp tục.`,
        };
      case 'ambiguous_cattle':
        return {
          label: t`Mã bò bị trùng`,
          text: t`Mã bò khớp nhiều bản ghi khác nhau. Nhập chính xác mã bò rồi sửa câu hỏi.`,
        };
      case 'forbidden':
        return {
          label: t`Không có quyền`,
          text: t`Bạn không có quyền xem dữ liệu hoặc thực hiện yêu cầu này.`,
        };
      case 'unauthorized':
        return {
          label: t`Hết phiên đăng nhập`,
          text: t`Phiên đăng nhập đã hết hạn. Đăng nhập lại để tiếp tục.`,
        };
      case 'feature_not_included':
        return {
          label: t`Chưa mở tính năng`,
          text: t`Gói hiện tại của trại chưa có Trợ lý AI.`,
        };
      case 'request_too_large':
        return {
          label: t`Câu hỏi quá dài`,
          text: t`Nội dung quá dài. Rút gọn lại rồi gửi lại.`,
        };
      case 'invalid_input':
        return {
          label: t`Câu hỏi chưa hợp lệ`,
          text: t`Hãy kiểm tra lại nội dung rồi sửa câu trước khi gửi lại.`,
        };
      case 'sensitive_input':
        return {
          label: t`Có thông tin nhạy cảm`,
          text: t`Hãy bỏ thông tin đăng nhập hoặc thanh toán khỏi câu trước khi gửi lại.`,
        };
      case 'conflict':
        return {
          label: t`Yêu cầu bị xung đột`,
          text: t`Hãy xem lại hội thoại và kiểm tra yêu cầu trước khi gửi lại.`,
        };
      case 'conversation_full':
        return {
          label: t`Hội thoại đã đầy`,
          text: t`Hội thoại này đã đạt giới hạn. Mở hội thoại mới để tiếp tục.`,
        };
      case 'request_in_progress':
        return {
          label: t`Đang xử lý câu trước`,
          text: t`Trợ lý đang trả lời câu trước, chờ một chút.`,
        };
      case 'request_expired':
        return {
          label: t`Yêu cầu đã hết hạn`,
          text: t`Yêu cầu trước đã hết hạn. Gửi lại bằng lượt mới.`,
        };
      case 'rate_limited':
        return {
          label: t`Gửi hơi nhanh`,
          text: t`Bạn hỏi nhanh quá, đợi một chút rồi gửi lại.`,
        };
      case 'provider_unavailable':
        return {
          label: t`Trợ lý đang tạm nghỉ`,
          text: t`Hãy thử lại sau ít phút.`,
        };
      case 'server_error':
        return {
          label: t`Máy chủ gặp lỗi`,
          text: t`Máy chủ gặp lỗi khi xử lý yêu cầu. Thử lại sau ít phút.`,
        };
      case 'network':
        return {
          label: t`Mất kết nối`,
          text: t`Cần có mạng để hỏi trợ lý.`,
        };
    }
  };

  return (
    <ScrollView
      ref={scroll}
      style={{ flex: 1, borderTopWidth: 1, borderTopColor: colors.line }}
      contentContainerStyle={{ padding: u(16), gap: u(14) }}
      keyboardShouldPersistTaps="handled"
      keyboardDismissMode="interactive"
      showsVerticalScrollIndicator={false}
    >
      <AssistantTurn>
        <AssistantText text={greeting} />
      </AssistantTurn>

      {messages.length === 0 && handoffs.length === 0 && !pending && !loading && (
        <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: u(8), paddingLeft: u(36) }}>
          {suggestions.map((s) => (
            <Pressable
              key={s.text}
              accessibilityRole="button"
              accessibilityState={{ disabled: !online }}
              disabled={!online}
              onPress={() => onPick(s)}
              style={{
                flexDirection: 'row',
                alignItems: 'center',
                gap: u(6),
                minHeight: Math.max(48, u(48)),
                minWidth: u(160),
                maxWidth: '100%',
                paddingHorizontal: u(12),
                paddingVertical: u(8),
                borderRadius: u(10),
                borderWidth: 1,
                borderColor: colors.line,
                backgroundColor: colors.surface,
                opacity: online ? 1 : 0.5,
              }}
            >
              <s.icon size={u(16)} color={s.tone} />
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[
                  iosText(u, 'subheadline', '600'),
                  { color: colors.ink, minWidth: 0, flexGrow: 1, flexShrink: 1 },
                ]}
              >
                {s.text}
              </Text>
            </Pressable>
          ))}
        </View>
      )}

      {loading && <ActivityIndicator color={colors.brand} />}

      {mergeConversationTimeline(messages, handoffs).map((entry) => {
        if (entry.kind === 'message') {
          const m = entry.item;
          if (m.role === 'USER') return <UserBubble key={m.id} text={m.content} />;
          return <AssistantMessage key={m.id} message={m} onNavigate={onNavigateRead} />;
        }
        const h = entry.item;
        return (
          <View key={h.id} style={{ gap: u(12) }}>
            <UserBubble text={h.userText} />
            <AssistantTurn label={t`Tiếp theo`}>
              <HandoffCard handoff={h.handoff} onOpen={onOpenHandoff} />
            </AssistantTurn>
          </View>
        );
      })}

      {pending && (
        <>
          <UserBubble text={pending.content} faded={!pending.error} />
          {pending.error ? (
            (() => {
              const failure = classifyAgentFailure(pending.error);
              if (failure.kind === 'usage_limit_exceeded') {
                return (
                  <AssistantTurn>
                    <AiQuotaNotice meter="AGENT" onDismiss={() => onEditFailed(pending)} />
                  </AssistantTurn>
                );
              }
              const copy = failureCopy(failure.kind);
              const primaryEdit = !failure.retryable && !failure.suggestNewConversation;
              return (
                <AssistantTurn label={copy.label}>
                  <AssistantText text={copy.text} />
                  {pending.error instanceof ApiError && pending.error.agentReference && (
                    <Text selectable style={[iosText(u, 'footnote'), { color: colors.inkMuted }]}>
                      {t`Mã hỗ trợ`}: {pending.error.agentReference}
                    </Text>
                  )}
                  <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: u(8) }}>
                    {failure.retryable && (
                      <Pressable
                        accessibilityRole="button"
                        disabled={!online}
                        onPress={onRetry}
                        style={{
                          minHeight: Math.max(40, u(40)),
                          paddingHorizontal: u(14),
                          borderRadius: u(10),
                          backgroundColor: colors.brand,
                          justifyContent: 'center',
                          opacity: online ? 1 : 0.5,
                        }}
                      >
                        <Text
                          maxFontSizeMultiplier={MAX_SCALE}
                          style={[iosText(u, 'subheadline', '600'), { color: '#ffffff' }]}
                        >
                          {t`Gửi lại`}
                        </Text>
                      </Pressable>
                    )}
                    {failure.suggestNewConversation && (
                      <Pressable
                        accessibilityRole="button"
                        onPress={onResetConversation}
                        style={{
                          minHeight: Math.max(40, u(40)),
                          paddingHorizontal: u(14),
                          borderRadius: u(10),
                          backgroundColor: colors.brand,
                          justifyContent: 'center',
                        }}
                      >
                        <Text
                          maxFontSizeMultiplier={MAX_SCALE}
                          style={[iosText(u, 'subheadline', '600'), { color: '#ffffff' }]}
                        >
                          {t`Hội thoại mới`}
                        </Text>
                      </Pressable>
                    )}
                    <Pressable
                      accessibilityRole="button"
                      onPress={() => onEditFailed(pending)}
                      style={
                        primaryEdit
                          ? {
                              minHeight: Math.max(40, u(40)),
                              paddingHorizontal: u(14),
                              borderRadius: u(10),
                              backgroundColor: colors.brand,
                              justifyContent: 'center',
                            }
                          : {
                              minHeight: Math.max(40, u(40)),
                              paddingHorizontal: u(12),
                              justifyContent: 'center',
                            }
                      }
                    >
                      <Text
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={[
                          iosText(u, 'subheadline', '600'),
                          { color: primaryEdit ? '#ffffff' : colors.ink },
                        ]}
                      >
                        {t`Sửa câu`}
                      </Text>
                    </Pressable>
                    <Pressable
                      accessibilityRole="button"
                      onPress={onDismiss}
                      style={{
                        minHeight: Math.max(40, u(40)),
                        paddingHorizontal: u(12),
                        justifyContent: 'center',
                      }}
                    >
                      <Text
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={[iosText(u, 'subheadline', '600'), { color: colors.inkMuted }]}
                      >
                        {t`Bỏ`}
                      </Text>
                    </Pressable>
                  </View>
                </AssistantTurn>
              );
            })()
          ) : (
            <AssistantTurn>
              <View
                accessibilityLabel={t`Trợ lý đang trả lời`}
                style={{
                  flexDirection: 'row',
                  alignItems: 'center',
                  gap: u(8),
                  paddingVertical: u(6),
                }}
              >
                <ActivityIndicator size="small" color={colors.brand} />
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[iosText(u, 'footnote'), { color: colors.inkMuted }]}
                >
                  {i18n.locale === 'en' ? 'Checking farm records…' : 'Đang tra dữ liệu trại…'}
                </Text>
              </View>
            </AssistantTurn>
          )}
        </>
      )}
    </ScrollView>
  );
});

/** Handle and head: the drag area; a tap on the handle switches half ↔ full. */
function SheetHead({
  online,
  hasTurns,
  context,
  onNewConversation,
  onClearContext,
  onToggle,
  onClose,
}: {
  online: boolean;
  hasTurns: boolean;
  context: AssistantScreenContext | null;
  onNewConversation: () => void;
  onClearContext: () => void;
  onToggle: () => void;
  onClose: () => void;
}) {
  const { t, i18n } = useLingui();
  const { u } = useDesign();
  const contextLabel = context?.cattleCode
    ? `${i18n.locale === 'en' ? 'Cattle' : 'Bò'} ${context.cattleCode}${context.barnName ? ` · ${context.barnName}` : ''}`
    : context?.barnName
      ? context.barnName
      : (context?.taskTitle ?? null);

  return (
    <View
      style={{ paddingTop: u(8), paddingBottom: u(10), backgroundColor: colors.ground, gap: u(8) }}
    >
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t`Mở rộng trợ lý`}
        onPress={onToggle}
        hitSlop={{ top: 8, bottom: 8, left: 40, right: 40 }}
        style={{ alignSelf: 'center', paddingVertical: u(2) }}
      >
        <View
          style={{
            width: u(40),
            height: u(5),
            borderRadius: 99,
            backgroundColor: colors.lineStrong,
          }}
        />
      </Pressable>
      <View
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          gap: u(10),
          paddingHorizontal: u(16),
        }}
      >
        <View>
          <Mascot size={u(36)} />
          <View
            style={{
              position: 'absolute',
              right: 0,
              bottom: 0,
              width: u(10),
              height: u(10),
              borderRadius: u(5),
              borderWidth: 1.5,
              borderColor: '#ffffff',
              backgroundColor: online ? colors.brand : colors.faint,
            }}
          />
        </View>
        <Text
          accessibilityRole="header"
          maxFontSizeMultiplier={MAX_SCALE}
          style={[iosText(u, 'headline'), { color: colors.ink, flex: 1 }]}
        >
          {t`Trợ lý AI`}
        </Text>
        {hasTurns && (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t`Hội thoại mới`}
            hitSlop={8}
            onPress={onNewConversation}
            style={{
              width: Math.max(36, u(36)),
              height: Math.max(36, u(36)),
              borderRadius: Math.max(18, u(18)),
              backgroundColor: colors.fill,
              alignItems: 'center',
              justifyContent: 'center',
            }}
          >
            <SquarePen size={u(16)} color={colors.inkMuted} />
          </Pressable>
        )}
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={t`Đóng trợ lý`}
          hitSlop={10}
          onPress={onClose}
          style={{
            width: Math.max(36, u(36)),
            height: Math.max(36, u(36)),
            borderRadius: Math.max(18, u(18)),
            backgroundColor: colors.fill,
            alignItems: 'center',
            justifyContent: 'center',
          }}
        >
          <X size={u(16)} color={colors.inkMuted} />
        </Pressable>
      </View>

      {contextLabel && (
        <View style={{ paddingHorizontal: u(16) }}>
          <View
            style={{
              alignSelf: 'flex-start',
              flexDirection: 'row',
              alignItems: 'center',
              gap: u(6),
              paddingLeft: u(10),
              paddingRight: u(6),
              paddingVertical: u(5),
              borderRadius: u(99),
              backgroundColor: colors.brandSoft,
            }}
          >
            <Tag size={u(13)} color={colors.brandInk} />
            <Text
              numberOfLines={1}
              maxFontSizeMultiplier={MAX_SCALE}
              style={[iosText(u, 'caption1', '600'), { color: colors.brandInk, maxWidth: u(240) }]}
            >
              {`${i18n.locale === 'en' ? 'Context' : 'Đang gắn'}: ${contextLabel}`}
            </Text>
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={i18n.locale === 'en' ? 'Remove context' : 'Gỡ ngữ cảnh đang gắn'}
              hitSlop={8}
              onPress={onClearContext}
              style={{
                width: u(22),
                height: u(22),
                borderRadius: u(11),
                alignItems: 'center',
                justifyContent: 'center',
              }}
            >
              <X size={u(13)} color={colors.brandInk} />
            </Pressable>
          </View>
        </View>
      )}
    </View>
  );
}

function Sheet({
  greeting,
  screenContext,
  openTasks,
  onOpenScanner,
  overrideContext,
  onClearContext,
  onClosed,
  composerRef,
  initialDraft,
}: {
  greeting: string;
  screenContext?: AssistantScreenContext | null;
  openTasks?: readonly TodayTaskHint[];
  onOpenScanner: () => void;
  overrideContext: AssistantScreenContext | null | undefined;
  onClearContext: () => void;
  onClosed: () => void;
  composerRef: RefObject<ComposerHandle | null>;
  initialDraft: string;
}) {
  const { t, i18n } = useLingui();
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const { height: screen } = useWindowDimensions();
  const online = useOnline();
  const a = useAssistant(true);
  const composer = composerRef;

  const activeContext = overrideContext === undefined ? (screenContext ?? null) : overrideContext;

  const {
    containerRef,
    onLayout: onKeyboardLayout,
    overlap: measuredOverlap,
    keyboardOpen,
  } = useKeyboardOverlap();
  const [containerHeight, setContainerHeight] = useState(0);
  const handleContainerLayout = useCallback(
    (e: LayoutChangeEvent) => {
      onKeyboardLayout(e);
      const h = Math.round(e.nativeEvent.layout.height);
      if (h > 0) setContainerHeight((prev) => (prev === h ? prev : h));
    },
    [onKeyboardLayout],
  );

  const safeTop = Math.max(insets.top, Platform.OS === 'android' ? 28 : 20);
  const overlap =
    keyboardOpen && Platform.OS === 'android'
      ? modalKeyboardOverlap(measuredOverlap, containerHeight, Keyboard.metrics()?.screenY)
      : measuredOverlap;
  const { half, full } = computeSheetBounds({
    screenHeight: screen,
    containerHeight,
    keyboardOverlap: overlap,
    safeTop,
    topGap: u(8),
  });
  const motion = useSheetMotion(half, full, onClosed);
  const { open, close, expand } = motion;

  useAndroidBack(() => {
    close();
    return true;
  }, true);

  const didOpenRef = useRef(false);
  useEffect(() => {
    if (didOpenRef.current) return;
    didOpenRef.current = true;
    open();
  }, [open]);

  // Leave the full notice visible even with large text or the keyboard still open.
  const failedRequest = a.pending?.error;
  useEffect(() => {
    if (failedRequest && classifyAgentFailure(failedRequest).kind === 'usage_limit_exceeded') {
      Keyboard.dismiss();
      expand();
    }
  }, [failedRequest, expand]);

  const suggestions = useMemo<Suggestion[]>(() => {
    const en = i18n.locale === 'en';
    if (activeContext?.cattleCode) {
      const code = activeContext.cattleCode;
      return [
        {
          icon: Syringe,
          text: en ? `When was ${code} last vaccinated?` : `Mũi tiêm gần nhất của ${code}?`,
          tone: '#7c3aed',
        },
        {
          icon: Scale,
          text: en ? fieldShortcuts.readings : 'Cập nhật cân nặng / nhiệt độ',
          tone: colors.brand,
        },
        { icon: Send, text: en ? fieldShortcuts.isolation : 'Xin cách ly', tone: colors.amber },
        { icon: Send, text: en ? fieldShortcuts.transfer : 'Xin chuyển chuồng', tone: '#1d4ed8' },
        {
          icon: Camera,
          text: en ? fieldShortcuts.scan : 'Mở chụp kiểm tra da nổi cục',
          tone: colors.amber,
        },
      ];
    }
    return [
      { icon: Syringe, text: t`Lịch tiêm tuần này`, tone: '#7c3aed' },
      {
        icon: ListChecks,
        text: en ? 'What tasks do I have today?' : 'Hôm nay tôi có việc gì?',
        tone: '#c2410c',
      },
      {
        icon: Package,
        text: en ? 'How much feed and medicine is in stock?' : 'Tồn kho cám và thuốc hiện tại?',
        tone: colors.amber,
      },
      {
        icon: PackageOpen,
        text: en ? fieldShortcuts.supplies : 'Xin thêm vật tư',
        tone: colors.brand,
      },
      {
        icon: Scale,
        text: en ? fieldShortcuts.readings : 'Cập nhật cân nặng / nhiệt độ',
        tone: colors.brand,
      },
      { icon: Send, text: en ? fieldShortcuts.transfer : 'Xin chuyển chuồng', tone: '#1d4ed8' },
      {
        icon: Camera,
        text: en ? fieldShortcuts.scan : 'Mở chụp kiểm tra da nổi cục',
        tone: colors.brand,
      },
    ];
  }, [activeContext?.cattleCode, i18n.locale, t]);

  const { ask, dismiss } = a;
  const handleSend = useCallback(
    (text: string) => ask(text, activeContext, openTasks),
    [ask, activeContext, openTasks],
  );
  const onPick = useCallback((s: Suggestion) => handleSend(s.text), [handleSend]);
  const onEditFailed = useCallback(
    (failed: Pending) => {
      composer.current?.prefill(failed.content);
      dismiss();
    },
    [composer, dismiss],
  );
  const handleNavigate = useCallback(
    (dest: { pathname: string; params?: Record<string, string> }) => {
      close();
      router.push(dest as never);
    },
    [close],
  );

  return (
    <View
      ref={containerRef}
      onLayout={handleContainerLayout}
      style={{
        flex: 1,
        justifyContent: 'flex-end',
        paddingTop: safeTop + u(8),
        paddingBottom: overlap,
      }}
    >
      <Animated.View
        style={[
          {
            position: 'absolute',
            top: 0,
            left: 0,
            right: 0,
            bottom: 0,
            backgroundColor: colors.scrim,
          },
          motion.scrim,
        ]}
      >
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={t`Đóng`}
          onPress={close}
          style={{ flex: 1 }}
        />
      </Animated.View>
      <Animated.View
        accessibilityViewIsModal
        style={[
          {
            maxHeight: full,
            borderTopLeftRadius: u(24),
            borderTopRightRadius: u(24),
            backgroundColor: colors.ground,
            overflow: 'hidden',
          },
          motion.panel,
        ]}
      >
        <GestureDetector gesture={motion.pan}>
          <View>
            <SheetHead
              online={online}
              hasTurns={a.messages.length > 0 || a.handoffs.length > 0}
              context={activeContext}
              onNewConversation={a.resetConversation}
              onClearContext={onClearContext}
              onToggle={motion.toggle}
              onClose={close}
            />
          </View>
        </GestureDetector>
        <Conversation
          greeting={greeting}
          messages={a.messages}
          handoffs={a.handoffs}
          pending={a.pending}
          loading={a.loading}
          online={online}
          suggestions={suggestions}
          onPick={onPick}
          onNavigateRead={handleNavigate}
          onOpenHandoff={handleNavigate}
          onRetry={a.retry}
          onEditFailed={onEditFailed}
          onResetConversation={a.resetConversation}
          onDismiss={a.dismiss}
        />
        <Composer
          ref={composer}
          initialDraft={initialDraft}
          online={online}
          sending={a.sending}
          bottom={keyboardOpen ? u(8) : Math.max(insets.bottom, 12) + u(4)}
          onSend={handleSend}
          onScanTag={onOpenScanner}
          onFocusInput={expand}
        />
      </Animated.View>
    </View>
  );
}

/**
 * The worker's assistant: read-only farm lookup & grounded advice with BOLA-verified screen context, plus
 * audited handoff cards that open the real review-gated mobile workflows without direct AI DB writes.
 * TagScanner is mounted as a sibling Modal (never nested inside AssistantSheet's Modal) so iOS UIKit never freezes.
 */
export const AssistantSheet = memo(function AssistantSheet({
  open,
  onClose,
  greeting,
  screenContext,
  openTasks,
}: {
  open: boolean;
  onClose: () => void;
  greeting: string;
  screenContext?: AssistantScreenContext | null;
  openTasks?: readonly TodayTaskHint[];
}) {
  const { i18n } = useLingui();
  const { farmId } = useProfile();
  const online = useOnline();
  const composerRef = useRef<ComposerHandle>(null);
  const [scannerOpen, setScannerOpen] = useState(false);
  const [scanDraft, setScanDraft] = useState<{ farmId: typeof farmId; text: string }>();
  const [overrideContext, setOverrideContext] = useState<AssistantScreenContext | null | undefined>(
    undefined,
  );

  const cattleQuery = useQuery({
    queryKey: ['assistant-active-cattle', farmId],
    queryFn: () => listActiveCattle(farmId),
    enabled: Boolean(farmId) && online && (open || scannerOpen),
    staleTime: 60_000,
  });
  const barnsQuery = useQuery({
    queryKey: ['cattle-barns', farmId],
    queryFn: () => listBarns(farmId),
    enabled: Boolean(farmId) && online && (open || scannerOpen),
    staleTime: 60_000,
  });

  const barnNameById = useMemo(() => {
    const map = new Map<string, string>();
    for (const barn of barnsQuery.data ?? []) {
      map.set(barn.id, barn.name);
    }
    return map;
  }, [barnsQuery.data]);

  const { farmCodes, cattleMetaByCode, cattleByCode } = useMemo(() => {
    const rows = cattleQuery.data;
    if (!rows) {
      return {
        farmCodes: undefined as string[] | undefined,
        cattleMetaByCode: undefined as Record<string, string> | undefined,
        cattleByCode: new Map<string, Cow>(),
      };
    }
    const codes: string[] = [];
    const meta: Record<string, string> = {};
    const byCode = new Map<string, Cow>();
    for (const cow of rows) {
      codes.push(cow.code);
      byCode.set(cow.code.toLowerCase(), cow);
      const parts = [cow.barnId ? barnNameById.get(cow.barnId) : null, cow.breed].filter(
        (v): v is string => Boolean(v && v.trim()),
      );
      if (parts.length > 0) meta[cow.code] = parts.join(' · ');
    }
    return { farmCodes: codes, cattleMetaByCode: meta, cattleByCode: byCode };
  }, [cattleQuery.data, barnNameById]);

  const handleTagFound = useCallback(
    (code: string) => {
      setScannerOpen(false);
      const prefillTagIfEmpty = () => {
        const composer = composerRef.current;
        if (composer && !composer.getDraft().trim()) composer.prefill(`${code} `);
      };
      const cached = cattleByCode.get(code.trim().toLowerCase());
      if (cached) {
        setOverrideContext({
          cattleId: cached.id,
          cattleCode: cached.code,
          barnId: cached.barnId,
          barnName: cached.barnId ? (barnNameById.get(cached.barnId) ?? null) : null,
        });
        return;
      }
      if (!farmId || !online) {
        setTimeout(prefillTagIfEmpty, 120);
        return;
      }
      void listCattle(farmId, code)
        .then((cows) => {
          const hit =
            cows.find((c) => c.code.toLowerCase() === code.trim().toLowerCase()) ?? cows[0];
          if (hit) {
            setOverrideContext({
              cattleId: hit.id,
              cattleCode: hit.code,
              barnId: hit.barnId,
              barnName: hit.barnId ? (barnNameById.get(hit.barnId) ?? null) : null,
            });
          } else {
            prefillTagIfEmpty();
          }
        })
        .catch(prefillTagIfEmpty);
    },
    [farmId, online, cattleByCode, barnNameById],
  );

  const closeAssistant = useCallback(() => {
    setScanDraft(undefined);
    onClose();
  }, [onClose]);

  return (
    <>
      <Modal
        visible={open && !scannerOpen}
        transparent
        animationType="none"
        onRequestClose={() => {
          // Android's native Modal can receive Back before the IME consumes it.
          if (Platform.OS === 'android' && Keyboard.isVisible()) {
            Keyboard.dismiss();
            return;
          }
          closeAssistant();
        }}
        statusBarTranslucent
        navigationBarTranslucent
      >
        <GestureHandlerRootView style={{ flex: 1 }}>
          {open && !scannerOpen && (
            <Sheet
              greeting={greeting}
              screenContext={screenContext}
              openTasks={openTasks}
              overrideContext={overrideContext}
              onClearContext={() => setOverrideContext(null)}
              onOpenScanner={() => {
                // The native scanner replaces the composer modal; carry only its unsent text over.
                setScanDraft({ farmId, text: composerRef.current?.getDraft() ?? '' });
                Keyboard.dismiss();
                setScannerOpen(true);
              }}
              onClosed={closeAssistant}
              initialDraft={scanDraft?.farmId === farmId ? (scanDraft?.text ?? '') : ''}
              composerRef={composerRef}
            />
          )}
        </GestureHandlerRootView>
      </Modal>
      <TagScanner
        open={scannerOpen}
        codes={farmCodes}
        fuzzy
        loadingCodes={cattleQuery.isLoading}
        metaByCode={cattleMetaByCode}
        missLabel={(code) =>
          i18n.locale === 'en'
            ? `Tag ${code} was not found on this farm`
            : `Thẻ ${code} không có trong trang trại`
        }
        onFound={handleTagFound}
        onClose={() => setScannerOpen(false)}
      />
    </>
  );
});
