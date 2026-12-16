import { useLingui } from '@lingui/react/macro';
import * as Crypto from 'expo-crypto';
import { Image } from 'expo-image';
import {
  FileSignature,
  FileText,
  Plus,
  Receipt,
  RotateCcw,
  ShieldCheck,
  X,
} from 'lucide-react-native';
import { useRef, useState } from 'react';
import { ActivityIndicator, Alert, Modal, Pressable, ScrollView, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import type { PaperKind } from '@/api/intake.api';
import { cancelUpload } from '@/api/support.api';
import { ChoiceTile, FooterBar, GroupTitle, TextField } from '@/components/ui';
import { useProfile } from '@/features/auth';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { useKeepPaper } from '../hooks/useIntake';
import { confirmAction } from '../utils/confirm';
import { uploadPaperPage } from '../utils/stepPhotoUpload';
import { PageCamera, type PagePhoto } from './PageCamera';

export const PAPER_ICON = {
  INVOICE: Receipt,
  CONTRACT: FileSignature,
  QUARANTINE: ShieldCheck,
  OTHER: FileText,
};
const KINDS: PaperKind[] = ['INVOICE', 'CONTRACT', 'QUARANTINE', 'OTHER'];
/** Pages a paper holds (the server's rule, LotDocumentService). */
const MAX_PAGES = 20;

/** A paper's kind, in words. */
export function usePaperKinds() {
  const { t } = useLingui();
  return (kind: PaperKind) =>
    kind === 'INVOICE'
      ? t`Hoá đơn`
      : kind === 'CONTRACT'
        ? t`Hợp đồng`
        : kind === 'QUARANTINE'
          ? t`Kiểm dịch`
          : t`Khác`;
}

type Page = { key: string; photo: PagePhoto; state: 'wait' | 'done' | 'error'; id: string | null };

/**
 * A new purchase paper of the intake: what kind it is, its name (the kind's, until typed), its pages photographed one
 * by one in an A4 frame, each going up and scanned at once. Kept whole with Lưu tài liệu; a page taken off before is
 * called off on the server, and leaving without keeping calls them all off, so nothing is left behind.
 */
export function PaperSheet({
  open,
  taskId,
  onClose,
}: {
  open: boolean;
  taskId: string;
  onClose: () => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const { farmId } = useProfile();
  const kindLabel = usePaperKinds();
  const keep = useKeepPaper(taskId);
  const [kind, setKind] = useState<PaperKind>('INVOICE');
  const [name, setName] = useState<string | null>(null);
  const [pages, setPages] = useState<Page[]>([]);
  const [camera, setCamera] = useState(false);
  // The pages still on the paper: one going up after it was taken off (or the paper left) is called off when it lands.
  const live = useRef(new Set<string>());
  // One key for this paper, so keeping it again after a lost answer keeps it once.
  const [key, setKey] = useState(() => Crypto.randomUUID());
  const shown = name ?? kindLabel(kind);
  const pageCount = pages.length;
  const nextPage = pageCount + 1;
  const ready = pages.length > 0 && pages.every((p) => p.state === 'done') && shown.trim() !== '';

  const send = async (pageKey: string, photo: PagePhoto) => {
    setPages((all) => all.map((p) => (p.key === pageKey ? { ...p, state: 'wait' } : p)));
    try {
      const id = await uploadPaperPage(farmId, taskId, photo);
      if (!live.current.has(pageKey)) return void cancelUpload(farmId, id).catch(() => undefined);
      setPages((all) => all.map((p) => (p.key === pageKey ? { ...p, state: 'done', id } : p)));
    } catch {
      setPages((all) => all.map((p) => (p.key === pageKey ? { ...p, state: 'error' } : p)));
    }
  };

  const add = (photo: PagePhoto) => {
    if (pages.length >= MAX_PAGES) return;
    const pageKey = Crypto.randomUUID();
    live.current.add(pageKey);
    setPages((all) => [...all, { key: pageKey, photo, state: 'wait', id: null }]);
    void send(pageKey, photo);
  };

  const drop = (page: Page) => {
    live.current.delete(page.key);
    if (page.id) void cancelUpload(farmId, page.id).catch(() => undefined);
    setPages((all) => all.filter((p) => p.key !== page.key));
  };

  const reset = () => {
    live.current.clear();
    setKind('INVOICE');
    setName(null);
    setPages([]);
    setKey(Crypto.randomUUID());
  };

  const leave = () => {
    if (pages.length === 0) return onClose();
    confirmAction(
      t`Bỏ tài liệu đang chụp?`,
      t`Các trang đã chụp sẽ bị bỏ.`,
      { keep: t`Chụp tiếp`, go: t`Bỏ` },
      () => {
        pages.forEach((p) => p.id && void cancelUpload(farmId, p.id).catch(() => undefined));
        reset();
        onClose();
      },
    );
  };

  const save = async () => {
    try {
      await keep.mutateAsync({
        name: shown.trim(),
        kind,
        attachmentIds: pages.map((p) => p.id!),
        key,
      });
      reset();
      onClose();
    } catch {
      Alert.alert(t`Chưa lưu được tài liệu`, t`Kiểm tra mạng rồi lưu lại.`);
    }
  };

  const tile = u(96);
  return (
    <Modal
      visible={open}
      animationType="slide"
      onRequestClose={leave}
      presentationStyle="fullScreen"
      statusBarTranslucent
      navigationBarTranslucent
    >
      <View style={{ flex: 1, backgroundColor: colors.ground }}>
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
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ flex: 1, fontSize: u(28), fontWeight: '700', color: colors.ink }}
          >
            {t`Chứng từ mới`}
          </Text>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t`Đóng`}
            onPress={leave}
            hitSlop={10}
            style={{
              width: u(36),
              height: u(36),
              borderRadius: u(18),
              alignItems: 'center',
              justifyContent: 'center',
              backgroundColor: colors.fill,
            }}
          >
            <X size={u(20)} color={colors.ink} />
          </Pressable>
        </View>
        <ScrollView
          contentContainerStyle={{ paddingHorizontal: u(16), paddingBottom: u(24), gap: u(18) }}
        >
          <View style={{ gap: u(8) }}>
            <GroupTitle>{t`LOẠI`}</GroupTitle>
            <View
              accessibilityRole="radiogroup"
              style={{ flexDirection: 'row', flexWrap: 'wrap', gap: u(8) }}
            >
              {KINDS.map((k) => (
                <ChoiceTile
                  paired
                  key={k}
                  icon={PAPER_ICON[k]}
                  label={kindLabel(k)}
                  selected={kind === k}
                  onPress={() => setKind(k)}
                />
              ))}
            </View>
          </View>
          <TextField label={t`Tên tài liệu`} maxLength={120} value={shown} onChangeText={setName} />
          <View style={{ gap: u(8) }}>
            <GroupTitle
              right={
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{ fontSize: u(13), color: colors.inkMuted }}
                >
                  {`${pages.length}/${MAX_PAGES}`}
                </Text>
              }
            >
              {t`CÁC TRANG`}
            </GroupTitle>
            <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: u(10) }}>
              {pages.map((p, i) => {
                const pageNumber = i + 1;
                return (
                  <Pressable
                    key={p.key}
                    accessibilityRole="button"
                    accessibilityLabel={t`Trang ${pageNumber}`}
                    onPress={() =>
                      p.state === 'error'
                        ? void send(p.key, p.photo)
                        : confirmAction(
                            t`Bỏ trang ${pageNumber}?`,
                            t`Trang này sẽ không vào tài liệu.`,
                            { keep: t`Giữ`, go: t`Bỏ trang` },
                            () => drop(p),
                          )
                    }
                    style={{
                      width: tile,
                      height: tile * Math.SQRT2,
                      borderRadius: u(10),
                      overflow: 'hidden',
                      backgroundColor: colors.fill,
                    }}
                  >
                    <Image source={{ uri: p.photo.uri }} style={{ flex: 1 }} contentFit="cover" />
                    <View
                      style={{
                        position: 'absolute',
                        left: u(6),
                        top: u(6),
                        minWidth: u(22),
                        height: u(22),
                        borderRadius: u(11),
                        alignItems: 'center',
                        justifyContent: 'center',
                        backgroundColor: 'rgba(17,20,18,0.62)',
                      }}
                    >
                      <Text style={{ color: '#fff', fontSize: u(12), fontWeight: '700' }}>
                        {pageNumber}
                      </Text>
                    </View>
                    {p.state !== 'done' && (
                      <View
                        style={{
                          position: 'absolute',
                          inset: 0,
                          alignItems: 'center',
                          justifyContent: 'center',
                          backgroundColor: 'rgba(17,20,18,0.35)',
                        }}
                      >
                        {p.state === 'wait' ? (
                          <ActivityIndicator color="#fff" />
                        ) : (
                          <RotateCcw size={u(22)} color="#fff" strokeWidth={2.4} />
                        )}
                      </View>
                    )}
                  </Pressable>
                );
              })}
              {pages.length < MAX_PAGES && (
                <Pressable
                  accessibilityRole="button"
                  accessibilityLabel={t`Chụp trang`}
                  onPress={() => setCamera(true)}
                  style={{
                    width: tile,
                    height: tile * Math.SQRT2,
                    borderRadius: u(10),
                    alignItems: 'center',
                    justifyContent: 'center',
                    gap: u(6),
                    borderWidth: 1.5,
                    borderStyle: 'dashed',
                    borderColor: colors.line,
                    backgroundColor: colors.surface,
                  }}
                >
                  <Plus size={u(24)} color={colors.brand} strokeWidth={2.2} />
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{ fontSize: u(13), color: colors.inkMuted }}
                  >
                    {t`Chụp trang`}
                  </Text>
                </Pressable>
              )}
            </View>
          </View>
        </ScrollView>
        <FooterBar
          safeBottom
          label={pageCount ? t`Lưu tài liệu · ${pageCount} trang` : t`Lưu tài liệu`}
          disabled={!ready}
          loading={keep.isPending}
          onPress={() => void save()}
        />
      </View>
      <PageCamera
        open={camera}
        title={`${shown} · ${t`trang ${nextPage}`}`}
        onPage={add}
        onClose={() => setCamera(false)}
      />
    </Modal>
  );
}
