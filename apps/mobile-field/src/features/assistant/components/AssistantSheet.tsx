import { useLingui } from '@lingui/react/macro';
import { Scale, Syringe, Warehouse, Wheat, X, type LucideIcon } from 'lucide-react-native';
import { memo, useCallback, useEffect, useRef, type ComponentRef } from 'react';
import {
  ActivityIndicator,
  KeyboardAvoidingView,
  Modal,
  Platform,
  Pressable,
  ScrollView,
  Text,
  View,
  useWindowDimensions,
} from 'react-native';
import { GestureDetector, GestureHandlerRootView, usePanGesture } from 'react-native-gesture-handler';
import Animated, {
  useAnimatedStyle,
  useSharedValue,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { scheduleOnRN } from 'react-native-worklets';
import type { AgentMessage, Proposal } from '@/api/agent.api';
import { ApiError } from '@/api/client';
import { useOnline } from '@/sync';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { useAssistant, type Pending } from '../hooks/useAssistant';
import type { SendMode } from '../utils/agentView';
import { Composer, type ComposerHandle } from './Composer';
import { KIND_LABEL } from './labels';
import { ProposalCard } from './ProposalCard';
import { AssistantMessage, AssistantText, AssistantTurn, Mascot, UserBubble } from './Turns';

type Suggestion = { icon: LucideIcon; text: string; mode: SendMode; tone: string };

/** Firm, no bounce: the sheet lands where the finger left it heading. */
const SPRING = { damping: 26, stiffness: 260, mass: 0.9 } as const;

/**
 * Half the screen to start; dragged up it grows to the full screen, dragged down past half it slides away. Runs on the
 * UI thread (gesture handler + Reanimated): the finger moves the sheet with no JS in between. Growing changes the
 * height; going down only slides, so the conversation is not laid out again on every frame.
 */
function useSheetMotion(half: number, full: number, onClosed: () => void) {
  const height = useSharedValue(half);
  const slide = useSharedValue(half);
  const start = useSharedValue(half);

  const close = useCallback(() => {
    slide.set(
      withTiming(height.get(), { duration: 200 }, (done) => {
        if (done) scheduleOnRN(onClosed);
      }),
    );
  }, [height, slide, onClosed]);

  const open = useCallback(() => {
    height.set(half);
    slide.set(half);
    slide.set(withSpring(0, SPRING));
  }, [height, slide, half]);

  const toggle = useCallback(() => {
    height.set(withSpring(height.get() > (half + full) / 2 ? half : full, SPRING));
  }, [height, half, full]);

  const pan = usePanGesture({
    activeOffsetY: [-6, 6],
    onBegin: () => {
      'worklet';
      start.set(height.get() - slide.get());
    },
    onUpdate: (e) => {
      'worklet';
      const next = start.get() - e.translationY;
      if (next >= half) {
        height.set(Math.min(full, next));
        slide.set(0);
      } else {
        height.set(half);
        slide.set(half - Math.max(0, next));
      }
    },
    onDeactivate: (e) => {
      'worklet';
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
      const up = e.velocityY < -600 || (e.velocityY < 600 && height.get() > (half + full) / 2);
      height.set(withSpring(up ? full : half, SPRING));
    },
  });

  const panel = useAnimatedStyle(() => ({
    height: height.get(),
    transform: [{ translateY: slide.get() }],
  }));
  const scrim = useAnimatedStyle(() => ({
    opacity: 1 - Math.min(1, slide.get() / Math.max(1, height.get())),
  }));
  return { pan, panel, scrim, open, close, toggle };
}

/** The turns, kept apart from the input: they re-render only when a turn, a proposal or a decision changes. */
const Conversation = memo(function Conversation({
  greeting,
  messages,
  paired,
  pending,
  loading,
  online,
  suggestions,
  decidingId,
  decideError,
  onDecide,
  onPick,
  onRetry,
  onDismiss,
}: {
  greeting: string;
  messages: AgentMessage[];
  paired: Map<string, Proposal>;
  pending: Pending | null;
  loading: boolean;
  online: boolean;
  suggestions: Suggestion[];
  decidingId: string | null;
  decideError: { id: string | null; error: unknown } | null;
  onDecide: (proposalId: string, accept: boolean, confirmed: boolean) => void;
  onPick: (s: Suggestion) => void;
  onRetry: () => void;
  onDismiss: () => void;
}) {
  const { t, i18n } = useLingui();
  const { u } = useDesign();
  const scroll = useRef<ComponentRef<typeof ScrollView>>(null);
  const shown = useRef(false);
  const turns = messages.length + (pending ? 1 : 0);
  const failed = !!pending?.error;

  // Follows the newest turn only when one is added (or fails): the first time at once, then with a glide.
  useEffect(() => {
    const animated = shown.current;
    shown.current = true;
    const id = setTimeout(() => scroll.current?.scrollToEnd({ animated }), 60);
    return () => clearTimeout(id);
  }, [turns, failed]);

  const failText = (e: unknown) => {
    if (e instanceof ApiError) {
      if (e.status === 0) return t`Cần có mạng để hỏi trợ lý.`;
      if (e.code === 'AI_USAGE_LIMIT_EXCEEDED') return t`Trại đã dùng hết lượt trợ lý tháng này.`;
      if (e.code === 'AI_REQUEST_IN_PROGRESS') return t`Trợ lý đang trả lời câu trước, chờ một chút.`;
      if (e.status === 429) return t`Bạn hỏi nhanh quá, đợi một chút rồi gửi lại.`;
      if (e.status === 503) return t`Trợ lý đang tạm nghỉ. Thử lại sau ít phút.`;
    }
    return t`Chưa gửi được. Thử lại sau.`;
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

      {messages.length === 0 && !pending && !loading && (
        <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: u(8), paddingLeft: u(36) }}>
          {suggestions.map((s) => (
            <Pressable
              key={s.text}
              accessibilityRole="button"
              disabled={!online}
              onPress={() => onPick(s)}
              style={{
                flexDirection: 'row',
                alignItems: 'center',
                gap: u(6),
                height: u(36),
                paddingHorizontal: u(12),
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
                style={[iosText(u, 'subheadline', '600'), { color: colors.ink }]}
              >
                {s.text}
              </Text>
            </Pressable>
          ))}
        </View>
      )}

      {loading && <ActivityIndicator color={colors.brand} />}

      {messages.map((m) => {
        if (m.role === 'USER') return <UserBubble key={m.id} text={m.content} />;
        const proposal = paired.get(m.id);
        if (proposal)
          return (
            <AssistantTurn key={m.id} label={i18n._(KIND_LABEL.DRAFT)}>
              <ProposalCard
                proposal={proposal}
                busy={decidingId === proposal.proposalId}
                error={decideError?.id === proposal.proposalId ? decideError.error : null}
                onDecide={(accept, confirmed) => onDecide(proposal.proposalId, accept, confirmed)}
              />
            </AssistantTurn>
          );
        return <AssistantMessage key={m.id} message={m} />;
      })}

      {pending && (
        <>
          <UserBubble text={pending.content} faded />
          {pending.error ? (
            <AssistantTurn label={i18n._(KIND_LABEL.FAILURE)}>
              <AssistantText text={failText(pending.error)} />
              <View style={{ flexDirection: 'row', gap: u(8) }}>
                <Pressable
                  accessibilityRole="button"
                  disabled={!online}
                  onPress={onRetry}
                  style={{
                    height: u(36),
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
                <Pressable
                  accessibilityRole="button"
                  onPress={onDismiss}
                  style={{ height: u(36), paddingHorizontal: u(12), justifyContent: 'center' }}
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
          ) : (
            <AssistantTurn>
              <View accessibilityLabel={t`Trợ lý đang trả lời`} style={{ paddingVertical: u(6) }}>
                <ActivityIndicator size="small" color={colors.brand} />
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
  onToggle,
  onClose,
}: {
  online: boolean;
  onToggle: () => void;
  onClose: () => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  return (
    <View style={{ paddingTop: u(8), paddingBottom: u(10), backgroundColor: colors.ground }}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t`Mở rộng trợ lý`}
        onPress={onToggle}
        hitSlop={{ top: 8, bottom: 8, left: 40, right: 40 }}
        style={{ alignSelf: 'center', paddingVertical: u(2) }}
      >
        <View
          style={{ width: u(40), height: u(5), borderRadius: 99, backgroundColor: colors.lineStrong }}
        />
      </Pressable>
      <View
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          gap: u(10),
          paddingHorizontal: u(16),
          paddingTop: u(10),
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
          {t`Trợ lý`}
        </Text>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={t`Đóng trợ lý`}
          hitSlop={8}
          onPress={onClose}
          style={{
            width: u(32),
            height: u(32),
            borderRadius: u(16),
            backgroundColor: colors.fill,
            alignItems: 'center',
            justifyContent: 'center',
          }}
        >
          <X size={u(16)} color={colors.inkMuted} />
        </Pressable>
      </View>
    </View>
  );
}

function Sheet({ greeting, onClosed }: { greeting: string; onClosed: () => void }) {
  const { t } = useLingui();
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const { height: screen } = useWindowDimensions();
  const online = useOnline();
  const a = useAssistant(true);
  const composer = useRef<ComposerHandle>(null);

  const half = Math.round(screen * 0.62);
  const full = screen - Math.max(insets.top, 20) - 8;
  const motion = useSheetMotion(half, full, onClosed);
  const { open, close } = motion;

  useEffect(() => {
    open();
  }, [open]);

  const suggestions: Suggestion[] = [
    { icon: Syringe, text: t`Lịch tiêm tuần này`, mode: 'ask', tone: '#7c3aed' },
    { icon: Warehouse, text: t`Các chuồng đang nuôi bao nhiêu con?`, mode: 'ask', tone: '#c2410c' },
    { icon: Scale, text: t`Ghi cân bò`, mode: 'act', tone: colors.brand },
    { icon: Wheat, text: t`Ghi cho ăn`, mode: 'act', tone: colors.amber },
    { icon: Syringe, text: t`Ghi tiêm bò`, mode: 'act', tone: colors.waiting },
  ];
  const { ask } = a;
  const onPick = useCallback(
    (s: Suggestion) => {
      // A question goes at once; a record needs the cow, the amount and when, so the worker finishes the sentence.
      if (s.mode === 'ask') ask(s.text, 'ask');
      else composer.current?.prefill(`${s.text} `, 'act');
    },
    [ask],
  );

  return (
    <KeyboardAvoidingView
      behavior={Platform.OS === 'ios' ? 'padding' : undefined}
      style={{ flex: 1, justifyContent: 'flex-end' }}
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
            <SheetHead online={online} onToggle={motion.toggle} onClose={close} />
          </View>
        </GestureDetector>
        <Conversation
          greeting={greeting}
          messages={a.messages}
          paired={a.paired}
          pending={a.pending}
          loading={a.loading}
          online={online}
          suggestions={suggestions}
          decidingId={a.decidingId}
          decideError={a.decideError}
          onDecide={a.onDecide}
          onPick={onPick}
          onRetry={a.retry}
          onDismiss={a.dismiss}
        />
        <Composer
          ref={composer}
          online={online}
          sending={a.sending}
          bottom={Math.max(insets.bottom, 12) + u(4)}
          onSend={ask}
        />
      </Animated.View>
    </KeyboardAvoidingView>
  );
}

/**
 * The worker's assistant, from the cow on Việc hôm nay: a sheet over the day. Ask about the farm, or say what was done
 * and check the record it drafts before it is written. It needs the server: with no signal the input is locked and
 * nothing is queued (a record waits for the worker).
 */
export const AssistantSheet = memo(function AssistantSheet({
  open,
  onClose,
  greeting,
}: {
  open: boolean;
  onClose: () => void;
  greeting: string;
}) {
  return (
    <Modal
      visible={open}
      transparent
      animationType="none"
      onRequestClose={onClose}
      statusBarTranslucent
    >
      <GestureHandlerRootView style={{ flex: 1 }}>
        {open && <Sheet greeting={greeting} onClosed={onClose} />}
      </GestureHandlerRootView>
    </Modal>
  );
});
