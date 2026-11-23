import { useLingui } from '@lingui/react/macro';
import { Image } from 'expo-image';
import type { ReactNode } from 'react';
import { Text, View } from 'react-native';
import type { AgentMessage } from '@/api/agent.api';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { adviceFacts, readView, whenText, type Fact } from '../utils/agentView';
import { ENUM_LABEL, FACT_LABEL, KIND_LABEL } from './labels';

const DATE = /^\d{4}-\d{2}-\d{2}(T\d{2}:\d{2}(:\d{2}(\.\d+)?)?Z?)?$/;

/** The cow mascot, as the assistant's round face. */
export function Mascot({ size }: { size: number }) {
  return (
    <View
      style={{
        width: size,
        height: size,
        borderRadius: size / 2,
        backgroundColor: colors.forest,
        alignItems: 'center',
        justifyContent: 'center',
        overflow: 'hidden',
      }}
    >
      <Image
        source={require('@/assets/images/onboarding/cow-sketch.png')}
        contentFit="cover"
        style={{ width: size, height: size }}
      />
    </View>
  );
}

/** What the worker said, right-aligned on soft green. */
export function UserBubble({ text, faded }: { text: string; faded?: boolean }) {
  const { u } = useDesign();
  return (
    <View style={{ alignItems: 'flex-end', paddingLeft: u(48), opacity: faded ? 0.6 : 1 }}>
      <View
        style={{
          backgroundColor: colors.brandSoft,
          borderRadius: u(18),
          borderBottomRightRadius: u(6),
          paddingHorizontal: u(14),
          paddingVertical: u(9),
        }}
      >
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[iosText(u, 'callout'), { color: colors.ink }]}
        >
          {text}
        </Text>
      </View>
    </View>
  );
}

/** An assistant turn: the mascot, a small line saying what it did, then the answer. */
export function AssistantTurn({ label, children }: { label?: string; children: ReactNode }) {
  const { u } = useDesign();
  return (
    <View style={{ flexDirection: 'row', gap: u(8), paddingRight: u(24) }}>
      <Mascot size={u(28)} />
      <View style={{ flex: 1, minWidth: 0, gap: u(6) }}>
        {label ? (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'caption1', '600'), { color: colors.inkMuted }]}
          >
            {label}
          </Text>
        ) : null}
        {children}
      </View>
    </View>
  );
}

/** Plain assistant text on white with a hairline. */
export function AssistantText({ text }: { text: string }) {
  const { u } = useDesign();
  return (
    <View
      style={{
        alignSelf: 'flex-start',
        backgroundColor: colors.surface,
        borderRadius: u(18),
        borderTopLeftRadius: u(6),
        borderWidth: 1,
        borderColor: colors.line,
        paddingHorizontal: u(14),
        paddingVertical: u(10),
      }}
    >
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={[iosText(u, 'callout'), { color: colors.ink }]}
      >
        {text}
      </Text>
    </View>
  );
}

function useFact() {
  const { t, i18n } = useLingui();
  const label = (key: string) => {
    const known = FACT_LABEL[key];
    if (known) return i18n._(known);
    const words = key.replace(/([A-Z])/g, ' $1').toLowerCase();
    return words.charAt(0).toUpperCase() + words.slice(1);
  };
  const value = (f: Fact) => {
    if (typeof f.value === 'boolean') return f.value ? t`Có` : t`Không`;
    if (typeof f.value === 'number')
      return /Kg$/.test(f.key)
        ? `${f.value} kg`
        : /Percent$/.test(f.key)
          ? `${f.value}%`
          : String(f.value);
    const word = ENUM_LABEL[f.value];
    if (word) return i18n._(word);
    if (DATE.test(f.value))
      return f.value.endsWith('Z') ? whenText(f.value.slice(0, 10)) : whenText(f.value);
    return f.value;
  };
  return { label, value };
}

/** Records the assistant looked up: a short list, or one record's facts. */
function ReadAnswer({ message }: { message: AgentMessage }) {
  const { t, i18n } = useLingui();
  const { u } = useDesign();
  const fact = useFact();
  const view = readView(message);
  const label =
    view.total != null
      ? `${i18n._(KIND_LABEL.READ)} · ${t`${view.total} kết quả`}`
      : i18n._(KIND_LABEL.READ);
  if (view.items.length === 0 && view.facts.length === 0)
    return (
      <AssistantTurn label={label}>
        <AssistantText text={t`Không có dữ liệu nào khớp.`} />
      </AssistantTurn>
    );
  const rows =
    view.items.length > 0
      ? view.items.map((item, i) => ({
          key: item.key,
          title: item.title ?? (item.facts[0] ? fact.value(item.facts[0]) : t`Mục ${i + 1}`),
          sub: (item.title ? item.facts : item.facts.slice(1)).map(fact.value).join(' · '),
        }))
      : view.facts.map((f) => ({ key: f.key, title: fact.label(f.key), sub: fact.value(f) }));
  const list = view.items.length > 0;
  return (
    <AssistantTurn label={label}>
      {/* The answer in the worker's words; its values come from the data below. */}
      {message.answered && message.content ? <AssistantText text={message.content} /> : null}
      <View
        style={{
          borderRadius: u(14),
          borderWidth: 1,
          borderColor: colors.line,
          backgroundColor: colors.surface,
          overflow: 'hidden',
        }}
      >
        {rows.map((r, i) => (
          <View
            key={r.key}
            style={{
              flexDirection: list ? 'column' : 'row',
              gap: list ? u(2) : u(12),
              paddingHorizontal: u(14),
              paddingVertical: u(9),
              borderTopWidth: i === 0 ? 0 : 1,
              borderTopColor: colors.line,
            }}
          >
            <Text
              numberOfLines={1}
              maxFontSizeMultiplier={MAX_SCALE}
              style={[
                list ? iosText(u, 'subheadline', '600') : iosText(u, 'subheadline'),
                { color: list ? colors.ink : colors.inkMuted, width: list ? undefined : u(110) },
              ]}
            >
              {r.title}
            </Text>
            {!!r.sub && (
              <Text
                numberOfLines={list ? 1 : 3}
                maxFontSizeMultiplier={MAX_SCALE}
                style={[
                  list ? iosText(u, 'footnote') : iosText(u, 'subheadline', '600'),
                  { color: list ? colors.inkMuted : colors.ink, flex: list ? undefined : 1 },
                ]}
              >
                {r.sub}
              </Text>
            )}
          </View>
        ))}
      </View>
    </AssistantTurn>
  );
}

/** One stored assistant turn that is not a proposal. */
export function AssistantMessage({ message }: { message: AgentMessage }) {
  const { i18n } = useLingui();
  const { u } = useDesign();
  if (message.kind === 'READ') return <ReadAnswer message={message} />;
  const facts = message.kind === 'ADVICE' ? adviceFacts(message) : [];
  return (
    <AssistantTurn label={i18n._(KIND_LABEL[message.kind ?? 'CLARIFICATION'])}>
      <AssistantText text={message.content} />
      {facts.length > 0 && (
        <View style={{ gap: u(2), paddingHorizontal: u(4) }}>
          {facts.map((f) => (
            <Text
              key={f.label}
              maxFontSizeMultiplier={MAX_SCALE}
              style={[iosText(u, 'footnote'), { color: colors.inkMuted }]}
            >
              {f.label}: <Text style={{ color: colors.ink, fontWeight: '600' }}>{f.value}</Text>
            </Text>
          ))}
        </View>
      )}
    </AssistantTurn>
  );
}
