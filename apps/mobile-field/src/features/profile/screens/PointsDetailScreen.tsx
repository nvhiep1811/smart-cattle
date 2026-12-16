import { useLingui } from '@lingui/react/macro';
import { router } from 'expo-router';
import { ChevronDown, ChevronLeft, ChevronRight, ChevronUp } from 'lucide-react-native';
import { Fragment, useMemo, useState } from 'react';
import { Pressable, RefreshControl, ScrollView, Text, View } from 'react-native';
import { ScreenHeader, Segmented, SkeletonListCard } from '@/components/ui';
import { useProfile } from '@/features/auth';
import { useMyPoints } from '@/features/health';
import { useSafeRefresh } from '@/hooks/useSafeRefresh';
import { useI18n } from '@/i18n';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { PointsLoadNotice } from '../components/PointsLoadNotice';
import {
  describePointLine,
  filterPointLines,
  formatMonthLabel,
  monthPointsView,
  shiftMonth,
  summarizePoints,
  type DescribedPointLine,
  type PointFilter,
} from '../utils/pointsView';

const signed = (n: number) => (n > 0 ? `+${n}` : String(n));

function currentMonthKey(now = new Date()): string {
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`;
}

/**
 * Clean SmartCattle monthly points breakdown: restrained grouped white cards, plain typography
 * (no colored status pills or heavy icon boxes), clear per-task explanations, and tap-through to `/task/[id]`.
 */
export function PointsDetailScreen() {
  const { t } = useLingui();
  const { locale } = useI18n();
  const pointsLocale = locale === 'en' ? 'en' : 'vi';
  const { u, contentMaxWidth } = useDesign();
  const { membershipId } = useProfile();
  const thisMonth = currentMonthKey();
  const [month, setMonth] = useState(thisMonth);
  const [filter, setFilter] = useState<PointFilter>('all');
  const [showRules, setShowRules] = useState(false);

  const query = useMyPoints(month, membershipId);
  const { refreshing, refresh } = useSafeRefresh(() => query.refetch(), {
    label: 'Points refresh',
  });
  const rawLines = useMemo(() => query.data?.lines ?? [], [query.data?.lines]);
  const summary = useMemo(() => summarizePoints(rawLines), [rawLines]);
  const { overdueCount } = summary;
  const described = useMemo(
    () => rawLines.map((line) => describePointLine(line, summary.reversedIds, pointsLocale)),
    [rawLines, summary.reversedIds, pointsLocale],
  );
  const visible = useMemo(() => filterPointLines(described, filter), [described, filter]);
  const minusCount = useMemo(() => described.filter((l) => l.points < 0).length, [described]);
  const plusCount = useMemo(() => described.filter((l) => l.points > 0).length, [described]);
  const { status, total } = monthPointsView(query.data, query.isError, query.fetchStatus);
  const canNextMonth = month < thisMonth;

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <ScreenHeader
        compact
        title={t`Chi tiết điểm`}
        back={() => (router.canGoBack() ? router.back() : router.replace('/me'))}
      />

      <ScrollView
        contentContainerStyle={{
          paddingHorizontal: u(16),
          paddingTop: u(4),
          paddingBottom: u(28),
          gap: u(14),
          maxWidth: contentMaxWidth,
          width: '100%',
          alignSelf: 'center',
        }}
        showsVerticalScrollIndicator={false}
        refreshControl={
          <RefreshControl
            refreshing={refreshing}
            onRefresh={() => void refresh()}
            tintColor={colors.brand}
          />
        }
      >
        {/* Month switcher */}
        <View
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            justifyContent: 'space-between',
            backgroundColor: '#ffffff',
            borderRadius: u(16),
            borderWidth: 1,
            borderColor: '#eef0ee',
            paddingHorizontal: u(6),
            paddingVertical: u(4),
          }}
        >
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t`Tháng trước`}
            onPress={() => setMonth((m) => shiftMonth(m, -1))}
            cssInterop={false}
            style={({ pressed }) => ({
              width: 44,
              height: 44,
              alignItems: 'center',
              justifyContent: 'center',
              borderRadius: u(12),
              opacity: pressed ? 0.5 : 1,
            })}
          >
            <ChevronLeft size={u(20)} strokeWidth={2.2} color={colors.ink} />
          </Pressable>

          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(15), fontWeight: '600', color: colors.ink }}
          >
            {formatMonthLabel(month, pointsLocale)}
          </Text>

          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t`Tháng sau`}
            disabled={!canNextMonth}
            onPress={() => setMonth((m) => shiftMonth(m, 1))}
            cssInterop={false}
            style={({ pressed }) => ({
              width: 44,
              height: 44,
              alignItems: 'center',
              justifyContent: 'center',
              borderRadius: u(12),
              opacity: !canNextMonth ? 0.25 : pressed ? 0.5 : 1,
            })}
          >
            <ChevronRight size={u(20)} strokeWidth={2.2} color={colors.ink} />
          </Pressable>
        </View>

        {status === 'loading' ? (
          <SkeletonListCard rows={4} />
        ) : status !== 'ready' ? (
          <PointsLoadNotice status={status} retry={() => void refresh()} />
        ) : null}
        {/* Clean summary card */}
        {total !== null ? (
          <View
            style={{
              backgroundColor: '#ffffff',
              borderRadius: u(18),
              borderWidth: 1,
              borderColor: '#eef0ee',
              overflow: 'hidden',
            }}
          >
            <View
              style={{
                flexDirection: 'row',
                alignItems: 'baseline',
                justifyContent: 'space-between',
                paddingHorizontal: u(16),
                paddingVertical: u(14),
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(14), fontWeight: '500', color: colors.inkMuted }}
              >
                {t`Tổng điểm`}
              </Text>
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{
                  fontSize: u(32),
                  fontWeight: '700',
                  letterSpacing: -0.8,
                  color: total < 0 ? colors.danger : total > 0 ? colors.brand : colors.ink,
                  fontVariant: ['tabular-nums'],
                }}
              >
                {signed(total)}
              </Text>
            </View>

            <View
              style={{
                flexDirection: 'row',
                borderTopWidth: 1,
                borderTopColor: '#f1f3f1',
              }}
            >
              <StatColumn
                label={t`Được cộng`}
                value={summary.earned > 0 ? `+${summary.earned}` : '0'}
                color={summary.earned > 0 ? colors.brand : colors.ink}
              />
              <View style={{ width: 1, backgroundColor: '#f1f3f1' }} />
              <StatColumn
                label={t`Bị trừ`}
                value={summary.deducted < 0 ? String(summary.deducted) : '0'}
                color={summary.deducted < 0 ? colors.danger : colors.ink}
              />
              <View style={{ width: 1, backgroundColor: '#f1f3f1' }} />
              <StatColumn
                label={t`Quá hạn`}
                value={t`${overdueCount} việc`}
                color={overdueCount > 0 ? colors.danger : colors.ink}
              />
            </View>
          </View>
        ) : null}

        {/* Quick filter */}
        {total !== null ? (
          <Segmented<PointFilter>
            label={t`Lọc danh sách điểm`}
            value={filter}
            onChange={setFilter}
            options={[
              { key: 'all', label: t`Tất cả`, count: described.length },
              { key: 'minus', label: t`Bị trừ`, count: minusCount },
              { key: 'plus', label: t`Được cộng`, count: plusCount },
            ]}
          />
        ) : null}

        {/* Grouped entries list */}
        {total === null ? null : visible.length === 0 ? (
          <View
            style={{
              backgroundColor: '#ffffff',
              borderRadius: u(16),
              borderWidth: 1,
              borderColor: '#eef0ee',
              padding: u(22),
              alignItems: 'center',
              gap: u(4),
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(15), fontWeight: '600', color: colors.ink }}
            >
              {filter === 'minus'
                ? t`Không có việc bị trừ điểm`
                : filter === 'plus'
                  ? t`Chưa có điểm cộng`
                  : t`Chưa có ghi nhận điểm trong tháng này`}
            </Text>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(13), color: colors.inkMuted, textAlign: 'center' }}
            >
              {filter === 'minus'
                ? t`Các việc quá hạn hoặc không đạt duyệt sẽ hiện rõ ở đây.`
                : t`Mọi điểm cộng, điểm trừ và hoàn điểm sẽ hiển thị đầy đủ tại đây.`}
            </Text>
          </View>
        ) : (
          <View
            style={{
              backgroundColor: '#ffffff',
              borderRadius: u(16),
              borderWidth: 1,
              borderColor: '#eef0ee',
              overflow: 'hidden',
            }}
          >
            {visible.map((item, idx) => (
              <Fragment key={item.id}>
                {idx > 0 ? (
                  <View style={{ height: 1, marginLeft: u(16), backgroundColor: '#f1f3f1' }} />
                ) : null}
                <PointEntryRow item={item} />
              </Fragment>
            ))}
          </View>
        )}

        {/* Collapsible scoring guide */}
        <View
          style={{
            backgroundColor: '#ffffff',
            borderRadius: u(16),
            borderWidth: 1,
            borderColor: '#eef0ee',
            overflow: 'hidden',
          }}
        >
          <Pressable
            accessibilityRole="button"
            onPress={() => setShowRules((v) => !v)}
            cssInterop={false}
            style={({ pressed }) => ({
              flexDirection: 'row',
              alignItems: 'center',
              justifyContent: 'space-between',
              paddingHorizontal: u(16),
              paddingVertical: u(13),
              backgroundColor: pressed ? '#f6f8f6' : '#ffffff',
            })}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(14), fontWeight: '500', color: colors.inkSoft }}
            >
              {t`Cách tính điểm`}
            </Text>
            {showRules ? (
              <ChevronUp size={u(18)} color={colors.inkMuted} />
            ) : (
              <ChevronDown size={u(18)} color={colors.inkMuted} />
            )}
          </Pressable>
          {showRules ? (
            <View
              style={{
                paddingHorizontal: u(16),
                paddingBottom: u(14),
                paddingTop: u(10),
                borderTopWidth: 1,
                borderTopColor: '#f1f3f1',
                gap: u(8),
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(13), color: colors.inkSoft, lineHeight: u(19) }}
              >
                {t`• Trừ điểm: việc thường quá hạn (-1), việc khẩn hoặc kiểm tra lại quá hạn (-2), không gửi báo khẩn khi bò bất thường (-2).`}
              </Text>
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(13), color: colors.inkSoft, lineHeight: u(19) }}
              >
                {t`• Cộng điểm: cập nhật thông số được chủ trại duyệt (+1), báo khẩn hoặc kiểm tra lại chính xác (+2).`}
              </Text>
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(13), color: colors.inkSoft, lineHeight: u(19) }}
              >
                {t`• Hoàn điểm: nếu chủ trại miễn tính trễ hoặc bạn làm đúng hạn lúc mất sóng rồi đồng bộ sau, hệ thống sẽ tự cộng lại đúng số điểm đã trừ.`}
              </Text>
            </View>
          ) : null}
        </View>
      </ScrollView>
    </View>
  );
}

function StatColumn({ label, value, color }: { label: string; value: string; color: string }) {
  const { u } = useDesign();
  return (
    <View style={{ flex: 1, alignItems: 'center', paddingVertical: u(11), gap: u(2) }}>
      <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(12), color: colors.inkMuted }}>
        {label}
      </Text>
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{
          fontSize: u(15),
          fontWeight: '600',
          color,
          fontVariant: ['tabular-nums'],
        }}
      >
        {value}
      </Text>
    </View>
  );
}

function PointEntryRow({ item }: { item: DescribedPointLine }) {
  const { t } = useLingui();
  const { u } = useDesign();
  const isNegative = item.points < 0;

  return (
    <Pressable
      accessibilityRole="button"
      onPress={() => router.push({ pathname: '/task/[id]', params: { id: item.workTaskId } })}
      cssInterop={false}
      style={({ pressed }) => ({
        flexDirection: 'row',
        alignItems: 'flex-start',
        gap: u(12),
        paddingHorizontal: u(16),
        paddingVertical: u(13),
        backgroundColor: pressed ? '#f6f8f6' : '#ffffff',
      })}
    >
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{
          width: u(40),
          paddingTop: u(2),
          fontSize: u(13),
          color: colors.inkMuted,
          fontVariant: ['tabular-nums'],
        }}
      >
        {item.dayLabel}
      </Text>

      <View style={{ flex: 1, minWidth: 0, gap: u(3) }}>
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            fontSize: u(15),
            fontWeight: '600',
            color: item.reversed ? colors.inkMuted : colors.ink,
          }}
        >
          {item.title}
          {item.context ? (
            <Text style={{ fontWeight: '400', color: colors.inkMuted }}> · {item.context}</Text>
          ) : null}
        </Text>

        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            fontSize: u(13),
            color: colors.inkSoft,
            lineHeight: u(18),
          }}
        >
          {item.explanation}
        </Text>

        {item.reversed ? (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(12), fontWeight: '500', color: colors.brandInk }}
          >
            {t`Đã hoàn điểm`}
          </Text>
        ) : null}
      </View>

      <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(4), paddingTop: u(1) }}>
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            fontSize: u(16),
            fontWeight: '700',
            color: item.reversed ? colors.inkMuted : isNegative ? colors.danger : colors.brand,
            textDecorationLine: item.reversed ? 'line-through' : 'none',
            fontVariant: ['tabular-nums'],
          }}
        >
          {signed(item.points)}
        </Text>
        <ChevronRight size={u(16)} color="#9ca3af" />
      </View>
    </Pressable>
  );
}
