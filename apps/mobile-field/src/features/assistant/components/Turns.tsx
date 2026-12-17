import { useLingui } from '@lingui/react/macro';
import { agentFieldLabel, agentValueLabel, detectLocale, formatters } from '@smartcattle/i18n';
import { Image } from 'expo-image';
import { ChevronRight, ShieldAlert } from 'lucide-react-native';
import type { ReactNode } from 'react';
import { Pressable, Text, View } from 'react-native';
import type { AgentMessage } from '@/api/agent.api';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { adviceFacts, isCancelledDraft, readView, whenText, type Fact } from '../utils/agentView';
import {
  formatAnswerTimestamps,
  readItemLink,
  readListDestination,
  type ReadDestination,
} from '../utils/fieldHandoff';
import { ENUM_LABEL, FACT_LABEL, FCR_REASON_LABEL, KIND_LABEL } from './labels';

const DATE = /^\d{4}-\d{2}-\d{2}(T\d{2}:\d{2}(:\d{2}(\.\d+)?)?Z?)?$/;

/** The cow mascot, as the assistant's round face. */
export function Mascot({ size }: { size: number }) {
  const insetSize = Math.round(size * 0.82);
  return (
    <View
      style={{
        width: size,
        height: size,
        borderRadius: size / 2,
        backgroundColor: colors.surface,
        borderWidth: 1.5,
        borderColor: colors.brand,
        alignItems: 'center',
        justifyContent: 'center',
        overflow: 'hidden',
      }}
    >
      <Image
        source={require('@/assets/images/onboarding/cow-head.png')}
        contentFit="contain"
        style={{ width: insetSize, height: insetSize }}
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
    <View style={{ flexDirection: 'row', gap: u(8), paddingRight: u(20) }}>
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
        {formatAnswerTimestamps(text)}
      </Text>
    </View>
  );
}

function useFact() {
  const { t, i18n } = useLingui();
  const label = (key: string) => {
    const known = FACT_LABEL[key];
    if (known) return i18n._(known);
    return agentFieldLabel(key, i18n.locale);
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
    return /status|priority|^type$|^state$|severity|frequency|Kind$|Type$|Scope$|^predictedLabel$/i.test(
      f.key,
    )
      ? agentValueLabel(f.value, i18n.locale)
      : f.value;
  };
  return { label, value };
}

/** Records the assistant looked up: a short clickable list, or one record's facts with a direct screen link. */
function ReadAnswer({
  message,
  onNavigate,
}: {
  message: AgentMessage;
  onNavigate?: (dest: ReadDestination) => void;
}) {
  const { t, i18n } = useLingui();
  const { u } = useDesign();
  const fact = useFact();
  const view = readView(message);
  const isHerdReport = message.toolName === 'herd.report';
  const isFcrReport = message.toolName === 'fcr.summary';
  const format = formatters(detectLocale(i18n.locale));
  const raw = (message.data ?? null) as Record<string, unknown> | null;
  const rawItems = Array.isArray(raw?.items) ? (raw.items as Record<string, unknown>[]) : [];
  const singleDest = !rawItems.length ? readItemLink(message.toolName, raw) : null;

  const label =
    view.total != null
      ? `${i18n._(KIND_LABEL.READ)} · ${t`${view.total} kết quả`}`
      : isFcrReport
        ? t`Xem hiệu quả thức ăn`
        : i18n._(KIND_LABEL.READ);
  const answer = message.answered ? message.content.trim() : '';
  if (view.items.length === 0 && view.facts.length === 0 && !view.fcrUnavailable)
    return (
      <AssistantTurn label={label}>
        <AssistantText
          text={
            answer || (view.total === 0 && message.content.trim()) || t`Không có dữ liệu nào khớp.`
          }
        />
      </AssistantTurn>
    );
  const rows =
    view.items.length > 0
      ? view.items.map((item, i) => ({
          key: item.key,
          title: item.title ?? (item.facts[0] ? fact.value(item.facts[0]) : t`Mục ${i + 1}`),
          sub: (item.title ? item.facts : item.facts.slice(1)).map(fact.value).join(' · '),
          dest: readItemLink(message.toolName, rawItems[i]),
        }))
      : [
          ...(view.fcrUnavailable
            ? [{ key: 'fcr', title: fact.label('fcr'), sub: t`Chưa tính được`, dest: null }]
            : []),
          ...view.facts.map((f) => ({
            key: f.key,
            title: fact.label(f.key),
            sub:
              isHerdReport && typeof f.value === 'number'
                ? t`${format.number(f.value)} con`
                : isFcrReport && typeof f.value === 'number'
                  ? `${format.number(f.value, { maximumFractionDigits: 6 })}${f.key === 'fcr' ? '' : ' kg'}`
                  : fact.value(f),
            dest: null,
          })),
        ];
  const list = view.items.length > 0;
  const hiddenCount = list && view.total != null ? Math.max(0, view.total - view.items.length) : 0;
  const listDest = hiddenCount > 0 ? readListDestination(message.toolName) : null;
  return (
    <AssistantTurn label={label}>
      {/* The answer in the worker's words; its values come from the data below. */}
      {answer ? <AssistantText text={answer} /> : null}
      <View
        style={{
          borderRadius: u(14),
          borderWidth: 1,
          borderColor: colors.line,
          backgroundColor: colors.surface,
          overflow: 'hidden',
        }}
      >
        {rows.map((r, i) => {
          const clickable = list && !!r.dest && !!onNavigate;
          const inner = (
            <>
              <View
                style={{
                  flex: 1,
                  minWidth: 0,
                  gap: list ? u(2) : u(12),
                  flexDirection: list ? 'column' : 'row',
                }}
              >
                <Text
                  numberOfLines={isFcrReport ? undefined : isHerdReport ? 2 : 1}
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[
                    list ? iosText(u, 'subheadline', '600') : iosText(u, 'subheadline'),
                    {
                      color: list ? colors.ink : colors.inkMuted,
                      width: list ? undefined : u(110),
                    },
                  ]}
                >
                  {r.title}
                </Text>
                {!!r.sub && (
                  <Text
                    numberOfLines={list ? 2 : 3}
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
              {clickable && <ChevronRight size={u(16)} color={colors.inkMuted} />}
            </>
          );
          const rowStyle = {
            flexDirection: 'row' as const,
            alignItems: 'center' as const,
            gap: u(8),
            minHeight: clickable ? Math.max(44, u(44)) : undefined,
            paddingHorizontal: u(14),
            paddingVertical: u(9),
            borderTopWidth: i === 0 ? 0 : 1,
            borderTopColor: colors.line,
          };
          if (clickable && r.dest) {
            return (
              <Pressable
                key={r.key}
                accessibilityRole="button"
                accessibilityLabel={i18n.locale === 'en' ? `Open ${r.title}` : `Mở ${r.title}`}
                onPress={() => onNavigate(r.dest!)}
                style={rowStyle}
              >
                {inner}
              </Pressable>
            );
          }
          return (
            <View key={r.key} style={rowStyle}>
              {inner}
            </View>
          );
        })}

        {view.truncated && (
          <Text
            style={[
              iosText(u, 'footnote'),
              { color: colors.inkMuted, paddingHorizontal: u(14), paddingVertical: u(9) },
            ]}
          >
            {t`Chi tiết theo chuồng hoặc lô chưa đầy đủ.`}
          </Text>
        )}
        {!!view.fcrReasons?.length && (
          <View style={{ gap: u(4), paddingHorizontal: u(14), paddingVertical: u(9) }}>
            {view.fcrReasons.map((reason) => (
              <Text key={reason} style={[iosText(u, 'footnote'), { color: colors.inkMuted }]}>
                {i18n._(FCR_REASON_LABEL[reason])}
              </Text>
            ))}
          </View>
        )}
        {hiddenCount > 0 &&
          (listDest && onNavigate ? (
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={
                i18n.locale === 'en'
                  ? `Show ${hiddenCount} more results`
                  : `Còn ${hiddenCount} kết quả khác, mở danh sách`
              }
              onPress={() => onNavigate(listDest)}
              style={{
                flexDirection: 'row',
                alignItems: 'center',
                justifyContent: 'space-between',
                minHeight: Math.max(44, u(44)),
                paddingHorizontal: u(14),
                borderTopWidth: 1,
                borderTopColor: colors.line,
                backgroundColor: colors.ground,
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[iosText(u, 'footnote', '600'), { color: colors.brandInk }]}
              >
                {i18n.locale === 'en'
                  ? `Show ${hiddenCount} more results`
                  : `Còn ${hiddenCount} kết quả khác · Mở danh sách`}
              </Text>
              <ChevronRight size={u(16)} color={colors.brandInk} />
            </Pressable>
          ) : (
            <View
              style={{
                paddingHorizontal: u(14),
                paddingVertical: u(9),
                borderTopWidth: 1,
                borderTopColor: colors.line,
                backgroundColor: colors.ground,
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[iosText(u, 'footnote'), { color: colors.inkMuted }]}
              >
                {i18n.locale === 'en'
                  ? `${hiddenCount} more results`
                  : `Còn ${hiddenCount} kết quả khác`}
              </Text>
            </View>
          ))}

        {singleDest && onNavigate && (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={i18n.locale === 'en' ? 'View details' : 'Mở chi tiết'}
            onPress={() => onNavigate(singleDest)}
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              justifyContent: 'space-between',
              minHeight: Math.max(44, u(44)),
              paddingHorizontal: u(14),
              borderTopWidth: 1,
              borderTopColor: colors.line,
              backgroundColor: colors.ground,
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[iosText(u, 'footnote', '600'), { color: colors.brandInk }]}
            >
              {i18n.locale === 'en' ? 'View details' : 'Mở chi tiết'}
            </Text>
            <ChevronRight size={u(16)} color={colors.brandInk} />
          </Pressable>
        )}
      </View>
    </AssistantTurn>
  );
}

/** One stored assistant turn that is not a proposal. */
export function AssistantMessage({
  message,
  onNavigate,
}: {
  message: AgentMessage;
  onNavigate?: (dest: ReadDestination) => void;
}) {
  const { i18n, t } = useLingui();
  const { u } = useDesign();
  if (message.kind === 'READ') return <ReadAnswer message={message} onNavigate={onNavigate} />;
  const facts = message.kind === 'ADVICE' ? adviceFacts(message) : [];
  return (
    <AssistantTurn
      label={
        isCancelledDraft(message)
          ? t`Bản nháp đã dừng`
          : i18n._(KIND_LABEL[message.kind ?? 'CLARIFICATION'])
      }
    >
      <AssistantText text={message.content} />
      {facts.length > 0 && (
        <View style={{ gap: u(2), paddingHorizontal: u(4) }}>
          {facts.map((f, index) => (
            <Text
              key={f.label + index}
              maxFontSizeMultiplier={MAX_SCALE}
              style={[iosText(u, 'footnote'), { color: colors.inkMuted }]}
            >
              {agentFieldLabel(f.label, i18n.locale)}:{' '}
              <Text style={{ color: colors.ink, fontWeight: '600' }}>
                {agentValueLabel(f.value, i18n.locale)}
              </Text>
            </Text>
          ))}
        </View>
      )}
      {message.kind === 'ADVICE' && (
        <View
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(6),
            paddingHorizontal: u(10),
            paddingVertical: u(6),
            borderRadius: u(8),
            backgroundColor: '#fef3c7',
            alignSelf: 'flex-start',
          }}
        >
          <ShieldAlert size={u(14)} color="#92400e" />
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'caption2', '600'), { color: '#92400e' }]}
          >
            {i18n.locale === 'en'
              ? 'For guidance only. Not a veterinary diagnosis.'
              : 'Tham khảo kỹ thuật · Không thay thế chẩn đoán thú y'}
          </Text>
        </View>
      )}
    </AssistantTurn>
  );
}
