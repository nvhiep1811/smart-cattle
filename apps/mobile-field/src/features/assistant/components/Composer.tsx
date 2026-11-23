import { useLingui } from '@lingui/react/macro';
import { ArrowUp, MessageCircleQuestion, PenLine } from 'lucide-react-native';
import { memo, useImperativeHandle, useRef, useState, type Ref } from 'react';
import { Pressable, Text, TextInput, View, type TextInputInstance } from 'react-native';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { pickMode, type SendMode } from '../utils/agentView';

export type ComposerHandle = {
  /** A suggestion starts the sentence; the worker finishes it. */
  prefill: (text: string, mode: SendMode) => void;
};

/**
 * What to do (ask / write a record), the text, send. It keeps its own text, so typing re-renders this bar only, never
 * the conversation above it.
 */
export const Composer = memo(function Composer({
  ref,
  online,
  sending,
  bottom,
  onSend,
}: {
  ref?: Ref<ComposerHandle>;
  online: boolean;
  sending: boolean;
  bottom: number;
  onSend: (text: string, mode: SendMode) => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const [text, setText] = useState('');
  const [mode, setMode] = useState<SendMode>('ask');
  const input = useRef<TextInputInstance>(null);

  useImperativeHandle(ref, () => ({
    prefill: (next, how) => {
      setMode(how);
      setText(next);
      input.current?.focus();
    },
  }));

  const canSend = online && !!text.trim() && !sending;
  const submit = () => {
    const how = pickMode(text, mode);
    if (how !== mode) setMode(how);
    onSend(text, how);
    setText('');
  };

  return (
    <View
      style={{
        flexDirection: 'row',
        alignItems: 'flex-end',
        gap: u(8),
        paddingHorizontal: u(12),
        paddingTop: u(8),
        paddingBottom: bottom,
        borderTopWidth: 1,
        borderTopColor: colors.line,
        backgroundColor: colors.surface,
      }}
    >
      <Pressable
        accessibilityRole="switch"
        accessibilityState={{ checked: mode === 'act' }}
        accessibilityLabel={
          mode === 'ask' ? t`Đang hỏi, chạm để ghi việc` : t`Đang ghi việc, chạm để hỏi`
        }
        onPress={() => setMode(mode === 'ask' ? 'act' : 'ask')}
        style={{
          height: u(40),
          paddingHorizontal: u(10),
          borderRadius: u(10),
          flexDirection: 'row',
          alignItems: 'center',
          gap: u(4),
          backgroundColor: mode === 'act' ? colors.brandSoft : colors.fill,
        }}
      >
        {mode === 'ask' ? (
          <MessageCircleQuestion size={u(18)} color={colors.ink} />
        ) : (
          <PenLine size={u(18)} color={colors.brandInk} />
        )}
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[
            iosText(u, 'footnote', '600'),
            { color: mode === 'act' ? colors.brandInk : colors.ink },
          ]}
        >
          {mode === 'ask' ? t`Hỏi` : t`Ghi`}
        </Text>
      </Pressable>
      <TextInput
        ref={input}
        value={text}
        onChangeText={setText}
        editable={online}
        multiline
        maxLength={2000}
        placeholder={
          !online
            ? t`Cần có mạng để dùng trợ lý`
            : mode === 'ask'
              ? t`Hỏi về bò, chuồng, lịch…`
              : t`VD: Ghi cân bò SC-27001 nặng 352 kg`
        }
        placeholderTextColor={colors.faint}
        maxFontSizeMultiplier={MAX_SCALE}
        style={[
          iosText(u, 'callout'),
          {
            flex: 1,
            minHeight: u(40),
            maxHeight: u(120),
            paddingHorizontal: u(12),
            paddingTop: u(9),
            paddingBottom: u(9),
            borderRadius: u(10),
            backgroundColor: colors.fill,
            color: colors.ink,
          },
        ]}
      />
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={mode === 'ask' ? t`Gửi câu hỏi` : t`Soạn bản ghi`}
        disabled={!canSend}
        onPress={submit}
        style={{
          width: u(40),
          height: u(40),
          borderRadius: u(20),
          backgroundColor: canSend ? colors.brand : colors.lineStrong,
          alignItems: 'center',
          justifyContent: 'center',
        }}
      >
        <ArrowUp size={u(20)} color="#ffffff" strokeWidth={2.6} />
      </Pressable>
    </View>
  );
});
