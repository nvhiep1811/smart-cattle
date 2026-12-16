import { t as ui } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import {
  MEMBER_STATUS_TEXT,
  quotaLeft,
  supportErrorText,
  TICKET_CATEGORY,
  TICKET_CATEGORY_HINT,
  TICKET_IMPACT,
  ticketCode,
  type TicketCategory,
  type TicketPriority,
} from '@smartcattle/support-core';
import { TicketPicker } from '../components/TicketPicker';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { ArrowRight, MessageCircle } from 'lucide-react-native';
import { useMemo, useState } from 'react';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { Platform, Text, View } from 'react-native';
import { appVersion } from '@/lib/device';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import {
  Card,
  ChoiceTile,
  KeyboardAwareScrollView,
  KeyboardAwareView,
  PrimaryButton,
  ScreenHeader,
  StepSlider,
  TextField,
} from '@/components/ui';
import { errorFeedback, successFeedback } from '@/utils/motion';
import { useTicketFiles } from '../utils/attachments';
import { useCreateTicket, useQuota, useTickets } from '../hooks';
import { CATEGORY_ICON, FIELD_CATEGORIES } from '../utils/visual';

const IMPACTS: TicketPriority[] = ['LOW', 'NORMAL', 'HIGH'];

/** Appended so support sees the phone and app version without asking. */
const deviceLine = () =>
  '\n\n' +
  ui`— Gửi từ app hiện trường · ${Platform.OS === 'ios' ? 'iOS' : 'Android'} ${String(Platform.Version)} · bản ${appVersion}`;

function Label({ children }: { children: string }) {
  const { u } = useDesign();
  return (
    <Text
      maxFontSizeMultiplier={MAX_SCALE}
      style={[
        type(u, 12, 16, 0.06),
        { fontWeight: '500', color: colors.inkMuted, textTransform: 'uppercase' },
      ]}
    >
      {children}
    </Text>
  );
}

/** "Bạn cần hỗ trợ gì?": category, impact, title, description, optional photos, then send. */
export function SupportNewScreen() {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const { bottom } = useSafeAreaInsets();
  const uploads = useTicketFiles();
  const tickets = useTickets();
  const quota = useQuota();
  const create = useCreateTicket();

  const [category, setCategory] = useState<TicketCategory>('TECHNICAL');
  const [impact, setImpact] = useState<TicketPriority>('NORMAL');
  const [title, setTitle] = useState('');
  const [content, setContent] = useState('');

  const openTicket = useMemo(
    () => (tickets.data ?? []).find((t) => t.status !== 'CLOSED'),
    [tickets.data],
  );
  const limit = quota.data ? quotaLeft(quota.data) : null;
  const uploading = uploads.busy;
  const valid = title.trim().length > 0 && content.trim().length > 0;
  const canSend = valid && !uploading && (limit?.canCreate ?? true) && !create.isPending;

  const submit = async () => {
    if (!canSend) return;
    const attach = await uploads.prepare();
    if (!attach) return;
    create.mutate(
      {
        title: title.trim(),
        content: content.trim() + deviceLine(),
        category,
        priority: impact,
        ...attach,
      },
      {
        onSuccess: (ticket) => {
          successFeedback();
          router.replace({ pathname: '/support/[id]', params: { id: ticket.id } });
        },
        onError: () => errorFeedback(),
      },
    );
  };

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <ScreenHeader compact title={tr`Bạn cần hỗ trợ gì?`} back />
      <KeyboardAwareView style={{ flex: 1 }}>
        <KeyboardAwareScrollView
          contentContainerStyle={{
            padding: u(16),
            gap: u(16),
            paddingBottom: Math.max(bottom, u(24)),
          }}
        >
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 15, 20), { color: colors.inkMuted }]}
          >
            {tr`Đội SmartCattle trả lời ngay trong app.`}
          </Text>

          {openTicket ? (
            <Card
              onPress={() =>
                router.push({ pathname: '/support/[id]', params: { id: openTicket.id } })
              }
              accessibilityLabel={tr`Yêu cầu đang mở: ${openTicket.title}`}
              style={{ flexDirection: 'row', alignItems: 'center', gap: u(12) }}
            >
              <View
                style={{
                  width: u(40),
                  height: u(40),
                  borderRadius: u(12),
                  alignItems: 'center',
                  justifyContent: 'center',
                  backgroundColor: colors.brandSoft,
                }}
              >
                <MessageCircle size={u(19)} color={colors.brandDeep} />
              </View>
              <View style={{ flex: 1, minWidth: 0 }}>
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[type(u, 11, 15, 0.04), { fontWeight: '500', color: colors.inkMuted }]}
                >
                  {tr`YÊU CẦU ĐANG MỞ ·`} {ticketCode(openTicket.id)}
                </Text>
                <Text
                  numberOfLines={1}
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[type(u, 15, 21), { fontWeight: '400', color: colors.ink }]}
                >
                  {openTicket.title}
                </Text>
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[type(u, 13, 18), { color: colors.brandInk, fontWeight: '400' }]}
                >
                  {MEMBER_STATUS_TEXT[openTicket.status]}
                </Text>
              </View>
              <View
                style={{
                  width: u(32),
                  height: u(32),
                  borderRadius: 99,
                  alignItems: 'center',
                  justifyContent: 'center',
                  backgroundColor: colors.brandDeep,
                }}
              >
                <ArrowRight size={u(16)} color="#fff" />
              </View>
            </Card>
          ) : null}

          <View style={{ gap: u(10) }}>
            <Label>{tr`Vấn đề về`}</Label>
            <View accessibilityRole="radiogroup" style={{ flexDirection: 'row', gap: u(10) }}>
              {FIELD_CATEGORIES.map((c) => (
                <ChoiceTile
                  key={c}
                  icon={CATEGORY_ICON[c]}
                  label={TICKET_CATEGORY[c]}
                  selected={c === category}
                  onPress={() => setCategory(c)}
                />
              ))}
            </View>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[type(u, 13, 18), { color: colors.inkMuted }]}
            >
              {TICKET_CATEGORY_HINT[category]}
            </Text>
          </View>

          <View style={{ gap: u(10) }}>
            <Label>{tr`Mức ảnh hưởng`}</Label>
            <Card padding={14}>
              <StepSlider
                label={tr`Mức ảnh hưởng`}
                value={impact}
                onChange={setImpact}
                stops={IMPACTS.map((p) => ({
                  key: p,
                  label: TICKET_IMPACT[p].label,
                  hint: TICKET_IMPACT[p].hint,
                }))}
              />
            </Card>
          </View>

          <Card padding={0} style={{ overflow: 'hidden' }}>
            <TextField
              bare
              label={tr`Tiêu đề`}
              maxLength={200}
              value={title}
              onChangeText={setTitle}
              placeholder={tr`Nhập tiêu đề`}
            />
            <View style={{ height: 1, marginHorizontal: u(16), backgroundColor: colors.line }} />
            <TextField
              bare
              multiline
              label={tr`Mô tả`}
              maxLength={9800}
              value={content}
              onChangeText={setContent}
              placeholder={tr`Nhập mô tả`}
            />
            <View style={{ paddingHorizontal: u(16), paddingBottom: u(12) }}>
              <TicketPicker uploads={uploads} disabled={create.isPending} />
            </View>
          </Card>

          {create.error ? (
            <Text
              accessibilityRole="alert"
              maxFontSizeMultiplier={MAX_SCALE}
              style={[type(u, 13, 19), { color: colors.danger }]}
            >
              {supportErrorText(create.error)}
            </Text>
          ) : null}

          <PrimaryButton
            label={tr`Gửi yêu cầu`}
            disabled={!canSend}
            loading={create.isPending}
            onPress={() => void submit()}
          />
          {limit ? (
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[
                type(u, 12, 17),
                { textAlign: 'center', color: limit.canCreate ? colors.inkMuted : colors.danger },
              ]}
            >
              {limit.canCreate
                ? tr`Hôm nay còn ${limit.left}/${quota.data?.dailyLimit} lượt · tự gửi kèm thông tin máy`
                : limit.blockedBy === 'active'
                  ? tr`Bạn đang có đủ 3 yêu cầu mở. Nhắn thêm vào yêu cầu cũ nhé.`
                  : tr`Hôm nay đã hết lượt gửi, mai bạn gửi tiếp nhé.`}
            </Text>
          ) : null}
        </KeyboardAwareScrollView>
      </KeyboardAwareView>
    </View>
  );
}
