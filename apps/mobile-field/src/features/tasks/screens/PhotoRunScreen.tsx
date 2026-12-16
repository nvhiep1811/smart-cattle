import { useLingui } from '@lingui/react/macro';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { FooterBar, RunHeader } from '@/components/ui';
import { colors } from '@/theme/colors';
import { formatClock } from '@/utils/formatClock';
import { useTaskRun } from '../hooks';
import { MAX_PHOTOS } from '../components/StackedPhotos';
import { useCowPhotoRun } from '../hooks/useCowPhotoRun';
import { barnName } from '../utils/month';

/**
 * Tắm, Cắt móng: up to three photos of each cow, taken now, in the one kind of Tiêm phòng's cows (useCowPhotoRun) — the cow on
 * one card, the herd under it, scan / bỏ qua / Lưu in the footer, a cow done opened again to see, take off or take its
 * photo again. The work's one step; every cow in, Nộp.
 */
export function PhotoRunScreen({ id, kind }: { id: string; kind: 'bath' | 'hoof' }) {
  const { t } = useLingui();
  const { task, spec, start, handIn } = useTaskRun(id);
  const started = task?.status === 'IN_PROGRESS';
  const state = spec?.review?.state ?? 'OPEN';
  const open = state === 'OPEN' || state === 'RETURNED';
  const place = barnName(task?.description) ?? barnName(task?.title) ?? null;
  const cows = useCowPhotoRun({
    id,
    canEdit: open && started,
    max: MAX_PHOTOS,
    place,
    safeBottom: false,
    skipTitle: t`Bỏ qua`,
    reasons: [
      { key: 'NOT_FOUND', title: t`Không thấy con này` },
      { key: 'SICK', title: t`Đang ốm, không làm được` },
      { key: 'OTHER', title: t`Lý do khác` },
    ],
  });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  if (!task || !spec || cows.isLoading)
    return (
      <View
        style={{
          flex: 1,
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: colors.ground,
        }}
      >
        <ActivityIndicator color={colors.brand} />
      </View>
    );

  const kindName = kind === 'bath' ? t`Tắm bò` : t`Cắt móng`;
  const finish = async () => {
    setBusy(true);
    setError(null);
    try {
      await handIn(null);
      router.replace({ pathname: '/task/[id]', params: { id } });
    } catch {
      setError(t`Chưa nộp được. Kiểm tra mạng rồi thử lại.`);
    } finally {
      setBusy(false);
    }
  };

  const cowCount = cows.total;
  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <RunHeader
        caption={[kindName, formatClock(task.scheduledAt), place, t`${cowCount} con`]
          .filter(Boolean)
          .join(' · ')}
        title={kindName}
        at={1}
        total={1}
        onBack={() => (router.canGoBack() ? router.back() : router.replace('/home'))}
      />
      {cows.body}
      {open && !started ? (
        <FooterBar
          safeBottom={false}
          label={t`Bắt đầu làm`}
          onPress={() => void start(task)}
          note={error}
        />
      ) : cows.footer ? (
        cows.footer
      ) : (
        <FooterBar
          safeBottom={false}
          label={open && cows.anySending ? t`Đang gửi ảnh…` : open ? t`Nộp` : t`Xem việc`}
          onPress={() =>
            open ? void finish() : router.replace({ pathname: '/task/[id]', params: { id } })
          }
          loading={busy}
          disabled={open && (cows.total === 0 || cows.anySending)}
          note={error ?? cows.error}
        />
      )}
      {cows.overlays}
    </View>
  );
}
