// Standalone Metro entry, never imported by the router. No API or account access.
import '../global.css';
import { I18nProvider } from '@lingui/react';
import { useLingui } from '@lingui/react/macro';
import { activateLocale, createI18n } from '@smartcattle/i18n';
import { registerRootComponent } from 'expo';
import { ReducedMotionConfig, ReduceMotion } from 'react-native-reanimated';
import { Stars } from '@/components/ui/Stars';
import { CountBadge } from '@/components/ui/CountBadge';
import { TaskHeader } from '@/features/tasks/components/TaskHeader';
import { TabBar, type TabBarProps } from '@/components/ui/TabBar';
import {
  Bell,
  ClipboardPlus,
  FileSignature,
  FileText,
  Receipt,
  ShieldCheck,
} from 'lucide-react-native';
import { useEffect, useState } from 'react';
import { Pressable, Text, View, useWindowDimensions } from 'react-native';
import { SafeAreaProvider, SafeAreaView } from 'react-native-safe-area-context';
import { messages as en } from '@/i18n/locales/en';
import { messages as vi } from '@/i18n/locales/vi';
import { FooterBar } from '@/components/ui/FooterBar';
import { PrimaryButton } from '@/components/ui/PrimaryButton';
import { SecondaryButton } from '@/components/ui/SecondaryButton';
import { InlineRetryButton } from '@/components/ui/InlineRetryButton';
import { IconCircleButton } from '@/components/ui/IconCircleButton';
import { Segmented } from '@/components/ui/Segmented';
import { ChoiceTile } from '@/components/ui/ChoiceTile';
import { WorkPair, OtherButton } from '@/features/cattle/components/WorkButtons';
import { ResultCard, ErrorCard } from '@/features/scan/components/ResultCard';
import { ApiError } from '@/api/errors';
import { scanError } from '@/features/scan/utils/labels';
import { useDesign } from '@/theme/responsive';

const i18n = createI18n();
const noop = () => {};
const keys = ['vi', 'en', 'vi-scan', 'en-scan', 'vi-help', 'en-help'] as const;
const markers = ['#aa00ff', '#0055ff', '#ff0088', '#ff5500', '#ee1100', '#11aa33'];

function SupportScene() {
  const { t, i18n } = useLingui();
  const { u } = useDesign();
  // This is a read-only preview. Do not attach a router or navigate.
  const tabProps = {
    insets: { bottom: 0, top: 0, left: 0, right: 0 },
    state: { routes: [{ name: 'support' }], index: 0 },
    supportBadgeCount: 12,
  } as TabBarProps;
  return (
    <View pointerEvents="none">
      <View style={{ padding: u(16), gap: u(12) }}>
        <TaskHeader
          displayName="An"
          initials="AN"
          languageCode={i18n.locale}
          unread={33}
          pending={109}
          onPending={noop}
          onBell={noop}
        />
        <View style={{ flexDirection: 'row', justifyContent: 'space-between' }}>
          {[0, 1, 8, 9, 10, 11, 99, 100].map((count) => (
            <CountBadge key={count} count={count} />
          ))}
        </View>
        <Segmented
          label={t`Lọc yêu cầu`}
          countLabel={(count) => t`${count} phiếu`}
          value="confirm"
          onChange={noop}
          options={[
            { key: 'all', label: t`Tất cả`, count: 240 },
            { key: 'working', label: t`Đang xử lý`, count: 120 },
            { key: 'confirm', label: t`Cần xác nhận`, count: 120 },
          ]}
        />
        <Stars value={4} onChange={noop} size={34} />
        <PrimaryButton label={t`Gửi đánh giá và đóng yêu cầu`} onPress={noop} />
        <SecondaryButton label={t`Đóng mà không đánh giá`} variant="ghost" onPress={noop} />
        <PrimaryButton label={t`Gửi và mở lại yêu cầu`} onPress={noop} />
        <PrimaryButton label={t`Lưu mật khẩu mới`} onPress={noop} />
      </View>
      <TabBar {...tabProps} />
    </View>
  );
}

function Scene({ scan }: { scan: boolean }) {
  const { t } = useLingui();
  const { u } = useDesign();
  const row = { flexDirection: 'row', gap: u(10) } as const;
  if (scan)
    return (
      <View style={{ gap: u(12) }}>
        <ResultCard
          cowCode="B-061"
          onRetake={noop}
          onNext={noop}
          preview={{
            id: 'qa',
            cattleId: 'qa',
            canSave: true,
            expiresAt: '',
            result: {
              predictedLabel: 'LSD',
              confidence: 86,
              modelVersion: 'test',
              diseaseName: '',
              description: '',
              isHealthy: false,
              processingTimeMs: 120,
              disclaimer: '',
            },
          }}
        />
        <ErrorCard
          message={scanError(new Error('offline'))}
          onRetake={noop}
          onRetry={noop}
        />
        <ErrorCard
          message={scanError(new ApiError(422, 'IMAGE_SCOPE_UNCERTAIN'))}
          onRetake={noop}
        />
      </View>
    );
  return (
    <>
      <FooterBar
        label={t`Thông số`}
        icon={ClipboardPlus}
        leading={<OtherButton onPress={noop} />}
        onPress={noop}
      />
      <View style={{ paddingHorizontal: u(20), gap: u(10) }}>
        <WorkPair onOther={noop} onReadings={noop} />
        <Segmented
          label={t`Lọc danh sách điểm`}
          value="plus"
          onChange={noop}
          options={[
            { key: 'all', label: t`Tất cả`, count: 123 },
            { key: 'minus', label: t`Bị trừ`, count: 23 },
            { key: 'plus', label: t`Được cộng`, count: 100 },
          ]}
        />
        <Segmented
          label={t`Lọc thông báo`}
          value="unread"
          onChange={noop}
          options={[
            { key: 'unread', label: t`Chưa đọc`, count: 123 },
            { key: 'all', label: t`Tất cả` },
            { key: 'requests', label: t`Yêu cầu` },
          ]}
        />
        <View style={row}>
          <SecondaryButton grow label={t`Bỏ`} onPress={noop} />
          <SecondaryButton grow variant="primary" label={t`Gửi lại`} onPress={noop} />
        </View>
        <View style={{ ...row, flexWrap: 'wrap', gap: u(8) }}>
          <ChoiceTile paired icon={Receipt} selected={false} label={t`Hoá đơn`} onPress={noop} />
          <ChoiceTile
            paired
            icon={FileSignature}
            selected={false}
            label={t`Hợp đồng`}
            onPress={noop}
          />
          <ChoiceTile paired icon={ShieldCheck} selected label={t`Kiểm dịch`} onPress={noop} />
          <ChoiceTile paired icon={FileText} selected={false} label={t`Khác`} onPress={noop} />
        </View>
        <PrimaryButton label={t`Gửi ngay`} disabled onPress={noop} />
        <View style={row}>
          <IconCircleButton icon={Bell} label={t`Lọc thông báo`} badge={33} onPress={noop} />
          <InlineRetryButton onPress={noop} />
        </View>
      </View>
      <FooterBar
        leading={<OtherButton onPress={noop} />}
        label={t({ message: 'Cập nhật thông số', context: 'Vision result action' })}
        icon={ClipboardPlus}
        onPress={noop}
      />
    </>
  );
}

function Fixture() {
  const [page, setPage] = useState(0);
  const [status, setStatus] = useState<'loading' | 'ready' | 'failed'>('loading');
  const [attempt, setAttempt] = useState(0);
  const { width, fontScale } = useWindowDimensions();
  useEffect(() => {
    let live = true;
    const locale = page % 2 ? 'en' : 'vi';
    void activateLocale(
      i18n,
      locale,
      () => (locale === 'vi' ? vi : en),
      () => live,
    ).then(
      () => {
        if (live) setStatus('ready');
      },
      () => {
        if (live) setStatus('failed');
      },
    );
    return () => {
      live = false;
    };
  }, [page, attempt]);
  return (
    <SafeAreaProvider>
      <ReducedMotionConfig mode={ReduceMotion.Always} />
      <SafeAreaView style={{ flex: 1, backgroundColor: '#fff' }}>
        <View style={{ flexDirection: 'row' }}>
          {keys.map((key, i) => (
            <Pressable
              key={key}
              accessibilityLabel={key}
              accessibilityRole="button"
              style={{ height: 44, flex: 1, justifyContent: 'center' }}
              onPress={() => {
                if (page === i && status !== 'failed') return;
                setStatus('loading');
                setPage(i);
                if (page === i) setAttempt((value) => value + 1);
              }}
            >
              <Text allowFontScaling={false} style={{ textAlign: 'center', fontSize: 11 }}>
                {key}
              </Text>
            </Pressable>
          ))}
        </View>
        {status === 'failed' && (
          <Text accessibilityRole="alert" style={{ color: '#111412' }}>
            {page % 2
              ? 'Could not load the language. Tap the tab again to retry.'
              : 'Không tải được ngôn ngữ. Nhấn lại thẻ để thử lại.'}
          </Text>
        )}
        {status === 'ready' && (
          <I18nProvider i18n={i18n}>
            <View style={{ height: 4, backgroundColor: markers[page] }}>
              <View
                style={{
                  height: 4,
                  width: 10,
                  alignSelf: 'flex-end',
                  backgroundColor: `rgb(23, ${Math.min(255, Math.round(fontScale * 100))}, 211)`,
                }}
              />
            </View>
            {page >= 4 ? <SupportScene /> : <Scene scan={page >= 2} />}
            <View style={{ height: 4, backgroundColor: '#00ccff' }} />
            <Text>
              {Math.round(width)} dp / {fontScale}
            </Text>
          </I18nProvider>
        )}
      </SafeAreaView>
    </SafeAreaProvider>
  );
}
registerRootComponent(Fixture);
