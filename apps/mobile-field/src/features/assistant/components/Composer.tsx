import { useLingui } from '@lingui/react/macro';
import { ArrowUp, ScanBarcode } from 'lucide-react-native';
import { memo, useImperativeHandle, useRef, useState, type Ref } from 'react';
import { Pressable, TextInput, View, type TextInputInstance } from 'react-native';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';

export type ComposerHandle = {
  /** Prefills the input and focuses it so the worker can finish or edit their sentence. */
  prefill: (text: string) => void;
  getDraft: () => string;
};

/**
 * Single natural input bar for the field worker's assistant: ear-tag scanner shortcut, text input (supports OS
 * keyboard dictation natively), and send button. Keeps its own text state so typing never re-renders the turns above.
 */
export const Composer = memo(function Composer({
  ref,
  online,
  sending,
  bottom,
  onSend,
  onScanTag,
  onFocusInput,
  initialDraft,
}: {
  ref?: Ref<ComposerHandle>;
  online: boolean;
  sending: boolean;
  bottom: number;
  onSend: (text: string) => void;
  onScanTag: () => void;
  onFocusInput?: () => void;
  initialDraft: string;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const [text, setText] = useState(initialDraft);
  const input = useRef<TextInputInstance>(null);

  useImperativeHandle(ref, () => ({
    getDraft: () => text,
    prefill: (next) => {
      setText(next);
      input.current?.focus();
    },
  }));

  const canSend = !!text.trim() && !sending;
  const submit = () => {
    if (!canSend) return;
    onSend(text);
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
        accessibilityRole="button"
        accessibilityLabel={t`Quét thẻ tai bò để gắn ngữ cảnh`}
        onPress={onScanTag}
        style={{
          width: Math.max(44, u(42)),
          height: Math.max(44, u(42)),
          borderRadius: u(11),
          backgroundColor: colors.fill,
          alignItems: 'center',
          justifyContent: 'center',
        }}
      >
        <ScanBarcode size={u(20)} color={colors.ink} />
      </Pressable>
      <TextInput
        ref={input}
        value={text}
        onChangeText={setText}
        onFocus={onFocusInput}
        editable={online}
        multiline
        maxLength={2000}
        placeholder={!online ? t`Cần có mạng để dùng trợ lý` : t`Nhập câu hỏi`}
        placeholderTextColor={colors.faint}
        maxFontSizeMultiplier={MAX_SCALE}
        style={[
          iosText(u, 'callout'),
          {
            flex: 1,
            minHeight: Math.max(44, u(42)),
            maxHeight: u(120),
            paddingHorizontal: u(12),
            paddingTop: u(10),
            paddingBottom: u(10),
            borderRadius: u(11),
            backgroundColor: colors.fill,
            color: colors.ink,
          },
        ]}
      />
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t`Gửi câu hỏi`}
        disabled={!canSend || !online}
        onPress={submit}
        style={{
          width: Math.max(44, u(42)),
          height: Math.max(44, u(42)),
          borderRadius: Math.max(22, u(21)),
          backgroundColor: canSend && online ? colors.brand : colors.lineStrong,
          alignItems: 'center',
          justifyContent: 'center',
        }}
      >
        <ArrowUp size={u(20)} color="#ffffff" strokeWidth={2.6} />
      </Pressable>
    </View>
  );
});
