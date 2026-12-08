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
import { Image } from 'expo-image';
import * as ImagePicker from 'expo-image-picker';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { ArrowRight, Camera, ImagePlus, MessageCircle, X } from 'lucide-react-native';
import { useMemo, useRef, useState } from 'react';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import {
  ActivityIndicator,
  Keyboard,
  Linking,
  Platform,
  Pressable,
  Text,
  View,
} from 'react-native';
import { useProfile } from '@/features/auth';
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
import {
  attachmentsUnavailable,
  MAX_PHOTOS,
  TicketPhotoUploader,
  type PendingPhoto,
} from '../utils/attachments';
import { useCreateTicket, useQuota, useTickets } from '../hooks';
import { CATEGORY_ICON, FIELD_CATEGORIES } from '../utils/visual';

const IMPACTS: TicketPriority[] = ['LOW', 'NORMAL', 'HIGH'];

/** Appended so support sees the phone and app version without asking. */
const deviceLine = () =>
  `\n\n— Gửi từ app hiện trường · ${Platform.OS === 'ios' ? 'iOS' : 'Android'} ${String(Platform.Version)} · bản ${appVersion}`;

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
  const { u } = useDesign();
  const { bottom } = useSafeAreaInsets();
  const { farmId } = useProfile();
  const tickets = useTickets();
  const quota = useQuota();
  const create = useCreateTicket();
  const uploader = useRef(new TicketPhotoUploader(farmId));

  const [category, setCategory] = useState<TicketCategory>('TECHNICAL');
  const [impact, setImpact] = useState<TicketPriority>('NORMAL');
  const [title, setTitle] = useState('');
  const [content, setContent] = useState('');
  const [photos, setPhotos] = useState<PendingPhoto[]>([]);
  const [photosOff, setPhotosOff] = useState(false);

  const openTicket = useMemo(
    () => (tickets.data ?? []).find((t) => t.status !== 'CLOSED'),
    [tickets.data],
  );
  const limit = quota.data ? quotaLeft(quota.data) : null;
  const uploading = photos.some((p) => p.state === 'uploading');
  const valid = title.trim().length > 0 && content.trim().length > 0;
  const canSend = valid && !uploading && (limit?.canCreate ?? true) && !create.isPending;

  const addPhoto = async (source: 'camera' | 'library') => {
    // Neither the picker nor its permission dialog should inherit the form's focused field.
    Keyboard.dismiss();
    const options: ImagePicker.ImagePickerOptions = { mediaTypes: ['images'], quality: 0.8 };
    const permission =
      source === 'camera'
        ? await ImagePicker.requestCameraPermissionsAsync()
        : await ImagePicker.requestMediaLibraryPermissionsAsync();
    if (!permission.granted) {
      if (permission.canAskAgain === false) void Linking.openSettings();
      return;
    }
    const picked =
      source === 'camera'
        ? await ImagePicker.launchCameraAsync(options)
        : await ImagePicker.launchImageLibraryAsync(options);
    if (picked.canceled || !picked.assets?.[0]) return;
    const asset = picked.assets[0];
    const localId = `${Date.now()}`;
    setPhotos((list) => [...list, { localId, uri: asset.uri, state: 'uploading' }]);
    try {
      const id = await uploader.current.upload({
        uri: asset.uri,
        width: asset.width,
        height: asset.height,
      });
      setPhotos((list) =>
        list.map((p) => (p.localId === localId ? { ...p, state: 'ready', attachmentId: id } : p)),
      );
    } catch (err) {
      if (attachmentsUnavailable(err)) {
        // The server has photos switched off: drop them and keep the form text-only.
        setPhotosOff(true);
        setPhotos([]);
        return;
      }
      setPhotos((list) => list.map((p) => (p.localId === localId ? { ...p, state: 'failed' } : p)));
    }
  };

  /** Photos ride on the form's draft; a text-only ticket sends no draft at all. */
  const submit = async () => {
    const ready = photos
      .filter((p) => p.state === 'ready' && p.attachmentId)
      .map((p) => p.attachmentId as string);
    const attach = ready.length
      ? { attachmentDraftId: await uploader.current.draftId(), attachmentIds: ready }
      : {};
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
      <ScreenHeader compact title="Bạn cần hỗ trợ gì?" back />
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
            Đội SmartCattle trả lời ngay trong app.
          </Text>

          {openTicket ? (
            <Card
              onPress={() =>
                router.push({ pathname: '/support/[id]', params: { id: openTicket.id } })
              }
              accessibilityLabel={`Yêu cầu đang mở: ${openTicket.title}`}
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
                  YÊU CẦU ĐANG MỞ · {ticketCode(openTicket.id)}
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
            <Label>Vấn đề về</Label>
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
            <Label>Mức ảnh hưởng</Label>
            <Card padding={14}>
              <StepSlider
                label="Mức ảnh hưởng"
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
              label="Tiêu đề"
              maxLength={200}
              value={title}
              onChangeText={setTitle}
              placeholder="Nhập tiêu đề"
            />
            <View style={{ height: 1, marginHorizontal: u(16), backgroundColor: colors.line }} />
            <TextField
              bare
              multiline
              label="Mô tả"
              maxLength={9800}
              value={content}
              onChangeText={setContent}
              placeholder="Nhập mô tả"
            />
            {!photosOff ? (
              <View
                style={{
                  flexDirection: 'row',
                  alignItems: 'center',
                  gap: u(10),
                  paddingHorizontal: u(16),
                  paddingBottom: u(16),
                }}
              >
                {photos.map((p) => (
                  <View key={p.localId} style={{ width: u(64), height: u(64) }}>
                    <Image
                      source={{ uri: p.uri }}
                      style={{ width: '100%', height: '100%', borderRadius: u(12) }}
                      contentFit="cover"
                    />
                    {p.state === 'uploading' ? (
                      <View
                        style={{
                          position: 'absolute',
                          inset: 0,
                          borderRadius: u(12),
                          alignItems: 'center',
                          justifyContent: 'center',
                          backgroundColor: colors.scrim,
                        }}
                      >
                        <ActivityIndicator color="#fff" />
                      </View>
                    ) : null}
                    {p.state === 'failed' ? (
                      <View
                        style={{
                          position: 'absolute',
                          inset: 0,
                          borderRadius: u(12),
                          alignItems: 'center',
                          justifyContent: 'center',
                          backgroundColor: colors.dangerSoft,
                        }}
                      >
                        <Text
                          style={[type(u, 11, 14), { color: colors.danger, fontWeight: '500' }]}
                        >
                          Lỗi
                        </Text>
                      </View>
                    ) : null}
                    <Pressable
                      accessibilityRole="button"
                      accessibilityLabel="Bỏ ảnh"
                      onPress={() =>
                        setPhotos((list) => list.filter((x) => x.localId !== p.localId))
                      }
                      hitSlop={10}
                      style={{
                        position: 'absolute',
                        top: -u(6),
                        right: -u(6),
                        width: u(22),
                        height: u(22),
                        borderRadius: 99,
                        alignItems: 'center',
                        justifyContent: 'center',
                        backgroundColor: colors.ink,
                      }}
                    >
                      <X size={u(12)} color="#fff" strokeWidth={3} />
                    </Pressable>
                  </View>
                ))}
                {photos.length < MAX_PHOTOS ? (
                  <>
                    <Pressable
                      accessibilityRole="button"
                      accessibilityLabel="Thêm ảnh màn hình lỗi"
                      onPress={() => void addPhoto('library')}
                      style={{
                        width: u(64),
                        height: u(64),
                        borderRadius: u(12),
                        borderWidth: 1.5,
                        borderStyle: 'dashed',
                        borderColor: colors.lineStrong,
                        alignItems: 'center',
                        justifyContent: 'center',
                      }}
                    >
                      <ImagePlus size={u(20)} color={colors.brandDeep} />
                    </Pressable>
                    <Pressable
                      accessibilityRole="button"
                      accessibilityLabel="Chụp ảnh"
                      onPress={() => void addPhoto('camera')}
                      style={{
                        width: u(64),
                        height: u(64),
                        borderRadius: u(12),
                        borderWidth: 1.5,
                        borderStyle: 'dashed',
                        borderColor: colors.lineStrong,
                        alignItems: 'center',
                        justifyContent: 'center',
                      }}
                    >
                      <Camera size={u(20)} color={colors.brandDeep} />
                    </Pressable>
                  </>
                ) : null}
                {photos.length === 0 ? (
                  <Text style={[type(u, 12, 17), { flex: 1, color: colors.inkMuted }]}>
                    Thêm tối đa {MAX_PHOTOS} ảnh màn hình lỗi
                  </Text>
                ) : null}
              </View>
            ) : (
              <Text
                style={[
                  type(u, 12, 17),
                  { paddingHorizontal: u(16), paddingBottom: u(14), color: colors.inkMuted },
                ]}
              >
                Gửi ảnh tạm chưa dùng được, bạn mô tả bằng chữ nhé.
              </Text>
            )}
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
            label={uploading ? 'Đang gửi ảnh…' : 'Gửi yêu cầu'}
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
                ? `Hôm nay còn ${limit.left}/${quota.data?.dailyLimit} lượt · tự gửi kèm thông tin máy`
                : limit.blockedBy === 'active'
                  ? 'Bạn đang có đủ 3 yêu cầu mở. Nhắn thêm vào yêu cầu cũ nhé.'
                  : 'Hôm nay đã hết lượt gửi, mai bạn gửi tiếp nhé.'}
            </Text>
          ) : null}
        </KeyboardAwareScrollView>
      </KeyboardAwareView>
    </View>
  );
}
