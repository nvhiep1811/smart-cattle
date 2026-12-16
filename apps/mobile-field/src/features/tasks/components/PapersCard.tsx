import { useLingui } from '@lingui/react/macro';
import { Image } from 'expo-image';
import { ChevronRight, FilePlus, X } from 'lucide-react-native';
import { useState } from 'react';
import { ActivityIndicator, Alert, Modal, Pressable, ScrollView, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { paperPageUrl, type IntakePaper } from '@/api/intake.api';
import { useProtectedImage } from '@/hooks';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { usePapers, useSetAsidePaper } from '../hooks/useIntake';
import { confirmAction } from '../utils/confirm';
import { PAPER_ICON, PaperSheet, usePaperKinds } from './PaperSheet';

/**
 * CHỨNG TỪ MUA of an intake: the purchase papers kept so far (each its kind, name and pages), a paper opening whole on
 * a tap, and Thêm for a new one while the work is open. Once the owner accepts the intake they are the lot's papers.
 */
export function PapersCard({ taskId, editable }: { taskId: string; editable: boolean }) {
  const { t } = useLingui();
  const { u } = useDesign();
  const kindLabel = usePaperKinds();
  const papers = usePapers(taskId);
  const [adding, setAdding] = useState(false);
  const [seen, setSeen] = useState<IntakePaper | null>(null);
  const list = papers.data ?? [];
  const documentCount = list.length;

  return (
    <View style={{ borderRadius: u(14), backgroundColor: colors.fill, overflow: 'hidden' }}>
      <View
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          gap: u(12),
          minHeight: u(56),
          paddingHorizontal: u(14),
        }}
      >
        <View style={{ flex: 1, gap: u(2) }}>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(15), fontWeight: '600', color: colors.ink }}
          >
            {t`Chứng từ mua`}
          </Text>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(13), color: documentCount ? colors.brandInk : colors.inkMuted }}
          >
            {documentCount
              ? t`${documentCount} tài liệu · vào hồ sơ lô`
              : t`Tuỳ chọn · hoá đơn, hợp đồng, kiểm dịch`}
          </Text>
        </View>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={t`Thêm chứng từ`}
          disabled={!editable}
          onPress={() => setAdding(true)}
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(6),
            height: u(36),
            paddingHorizontal: u(12),
            borderRadius: u(10),
            backgroundColor: colors.surface,
            opacity: editable ? 1 : 0.5,
          }}
        >
          <FilePlus size={u(16)} color={colors.ink} />
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(15), fontWeight: '600', color: colors.ink }}
          >
            {t`Thêm`}
          </Text>
        </Pressable>
      </View>
      {list.map((p) => {
        const Icon = PAPER_ICON[p.kind];
        const count = p.pages.length;
        return (
          <Pressable
            key={p.id}
            accessibilityRole="button"
            accessibilityLabel={p.name}
            onPress={() => setSeen(p)}
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              gap: u(12),
              minHeight: u(52),
              paddingHorizontal: u(14),
              borderTopWidth: 1,
              borderTopColor: colors.line,
            }}
          >
            <Icon size={u(18)} color={colors.inkMuted} strokeWidth={2} />
            <View style={{ flex: 1 }}>
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                numberOfLines={1}
                style={{ fontSize: u(15), color: colors.ink }}
              >
                {p.name}
              </Text>
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(12), color: colors.inkMuted }}
              >
                {`${kindLabel(p.kind)} · ${t`${count} trang`}`}
              </Text>
            </View>
            <ChevronRight size={u(16)} color={colors.faint} />
          </Pressable>
        );
      })}
      <PaperSheet open={adding} taskId={taskId} onClose={() => setAdding(false)} />
      <PaperView paper={seen} taskId={taskId} editable={editable} onClose={() => setSeen(null)} />
    </View>
  );
}

/** A paper kept, page under page; set aside while the work is open (kept for the record, out of the list). */
function PaperView({
  paper,
  taskId,
  editable,
  onClose,
}: {
  paper: IntakePaper | null;
  taskId: string;
  editable: boolean;
  onClose: () => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const kindLabel = usePaperKinds();
  const setAside = useSetAsidePaper(taskId);
  const remove = () =>
    paper &&
    confirmAction(
      t`Bỏ tài liệu này?`,
      t`Tài liệu vẫn được lưu lại để đối chiếu nhưng không vào hồ sơ lô.`,
      { keep: t`Giữ`, go: t`Bỏ tài liệu` },
      () =>
        void setAside
          .mutateAsync(paper.id)
          .then(onClose)
          .catch(() => Alert.alert(t`Chưa bỏ được`, t`Kiểm tra mạng rồi thử lại.`)),
    );
  return (
    <Modal
      visible={paper != null}
      animationType="slide"
      onRequestClose={onClose}
      presentationStyle="fullScreen"
      statusBarTranslucent
      navigationBarTranslucent
    >
      <View style={{ flex: 1, backgroundColor: '#000' }}>
        <View
          style={{
            paddingTop: insets.top + u(8),
            paddingHorizontal: u(16),
            paddingBottom: u(10),
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(12),
          }}
        >
          <View style={{ flex: 1 }}>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              numberOfLines={1}
              style={{ color: '#fff', fontSize: u(20), fontWeight: '700' }}
            >
              {paper?.name ?? ''}
            </Text>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ color: 'rgba(255,255,255,0.8)', fontSize: u(13) }}
            >
              {paper ? `${kindLabel(paper.kind)} · ${paper.createdBy}` : ''}
            </Text>
          </View>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t`Đóng`}
            onPress={onClose}
            hitSlop={10}
            style={{
              width: u(40),
              height: u(40),
              borderRadius: u(20),
              alignItems: 'center',
              justifyContent: 'center',
              backgroundColor: 'rgba(255,255,255,0.14)',
            }}
          >
            <X size={u(22)} color="#fff" />
          </Pressable>
        </View>
        <ScrollView
          contentContainerStyle={{ paddingHorizontal: u(16), gap: u(12), paddingBottom: u(16) }}
        >
          {(paper?.pages ?? []).map((p) => (
            <PageImage key={p.attachmentId} path={p.downloadPath} />
          ))}
        </ScrollView>
        {editable && (
          <View
            style={{
              paddingHorizontal: u(16),
              paddingTop: u(10),
              paddingBottom: insets.bottom + u(16),
            }}
          >
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={t`Bỏ tài liệu`}
              disabled={setAside.isPending}
              onPress={remove}
              style={{
                minHeight: u(50),
                borderRadius: u(12),
                alignItems: 'center',
                justifyContent: 'center',
                backgroundColor: 'rgba(255,255,255,0.13)',
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ color: '#ff6b6b', fontSize: u(15), fontWeight: '600' }}
              >
                {t`Bỏ tài liệu`}
              </Text>
            </Pressable>
          </View>
        )}
      </View>
    </Modal>
  );
}

/** One page, read with the person's token, A4 upright. */
function PageImage({ path }: { path: string }) {
  const image = useProtectedImage(paperPageUrl(path));
  return (
    <View
      style={{
        aspectRatio: 1 / Math.SQRT2,
        borderRadius: 8,
        overflow: 'hidden',
        backgroundColor: '#1a1d1b',
      }}
    >
      {image.uri ? (
        <Image source={{ uri: image.uri }} style={{ flex: 1 }} contentFit="contain" />
      ) : (
        <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center' }}>
          <ActivityIndicator color="#fff" />
        </View>
      )}
    </View>
  );
}
