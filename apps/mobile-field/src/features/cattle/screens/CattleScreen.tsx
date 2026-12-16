import { useLingui } from '@lingui/react/macro';
import { router } from 'expo-router';
import { ChevronDown, Plus, Search, ShieldPlus, Tag, X } from 'lucide-react-native';
import { useEffect, useMemo, useRef, useState } from 'react';
import { FlatList, Platform, Pressable, RefreshControl, Text, TextInput, View } from 'react-native';
import {
  GuideTarget,
  PickerSheet,
  Segmented,
  SkeletonListCard,
  useGuideRef,
} from '@/components/ui';
import { InlineRetryButton } from '@/components/ui/InlineRetryButton';
import { stateLabel, useCowStates } from '@/features/health';
import { useSafeRefresh } from '@/hooks/useSafeRefresh';
import { setActiveBarnContext } from '@/lib/assistantContext';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { subscribeTabScrollToTop } from '@/utils/tabScrollToTop';
import { BarnCard } from '../components/BarnCard';
import { CowRow } from '../components/CowRow';
import { StartSheet } from '../components/StartSheet';
import { useBarnHerd } from '../hooks/useBarnHerd';
import { herdOrder, tempTone } from '../utils/cowView';

const today = () => {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
};

/**
 * Tab Bò (canvas Main): the worker stands in one barn at a time. The barn's name opens the barn list, + starts work
 * there, the card shows how full it is and its average weight, and its cows follow, those needing a look first.
 */
export function CattleScreen() {
  const { t: tr } = useLingui();
  const { u, contentMaxWidth } = useDesign();
  const guideRef = useGuideRef();
  const herd = useBarnHerd();
  const states = useCowStates();
  const listRef = useRef<FlatList<(typeof rows)[number]>>(null);
  const { refreshing, refresh } = useSafeRefresh(() => herd.refetch(), { label: 'Herd refresh' });
  const [search, setSearch] = useState('');
  const [filter, setFilter] = useState<'all' | 'look'>('all');
  const [picking, setPicking] = useState(false);
  const [starting, setStarting] = useState(false);
  const day = today();

  useEffect(
    () =>
      subscribeTabScrollToTop('herd', () => {
        listRef.current?.scrollToOffset({ offset: 0, animated: true });
      }),
    [],
  );

  const rows = useMemo(() => {
    const cows = (herd.barn?.cattle ?? []).map((c) => {
      // Walked in by work the owner has not accepted yet: here for the worker, still the old barn on the record.
      const state = herd.arriving.has(c.id)
        ? { text: tr`Mới chuyển vào · chờ chủ trại duyệt`, tone: 'blue' as const }
        : stateLabel(states.data?.get(c.id), day);
      // Readings waiting for the owner are the cow's state until decided.
      const temp =
        c.pending?.includes('TEMPERATURE') && c.waiting?.temperature != null
          ? c.waiting.temperature
          : (c.latestHealth?.temperature ?? null);
      // Waiting for the owner or kept apart: worth a look too.
      const flagged =
        state != null ||
        tempTone(temp) === 'fever' ||
        tempTone(temp) === 'high' ||
        (c.pending?.length ?? 0) > 0 ||
        !!c.isolation;
      return { ...c, state, temp, flagged };
    });
    return herdOrder(cows, (c) => c.flagged);
  }, [herd.barn, herd.arriving, states.data, day, tr]);
  const look = rows.filter((c) => c.flagged).length;
  const q = search.trim().toLowerCase();
  const shown = rows.filter(
    (c) => (filter === 'all' || c.flagged) && (!q || c.code.toLowerCase().includes(q)),
  );
  const barnName =
    herd.barn?.name ?? herd.barns.find((b) => b.id === herd.barnId)?.name ?? tr`Chuồng`;

  useEffect(() => {
    setActiveBarnContext(herd.barnId ? { barnId: herd.barnId, barnName } : null);
  }, [herd.barnId, barnName]);

  const header = (
    <View style={{ gap: u(14), paddingBottom: u(8) }}>
      {herd.barn && (
        <BarnCard
          occupancy={herd.barn.occupancy}
          capacity={herd.barn.capacity}
          cattle={herd.barn.cattle}
          look={look}
        />
      )}
      {look > 0 && (
        <Segmented
          label={tr`Lọc bò`}
          value={filter}
          onChange={setFilter}
          options={[
            { key: 'all', label: tr`Tất cả`, count: rows.length },
            { key: 'look', label: tr`Cần để ý`, count: look },
          ]}
        />
      )}
    </View>
  );

  return (
    <View
      style={{
        flex: 1,
        backgroundColor: colors.ground,
        maxWidth: contentMaxWidth,
        width: '100%',
        alignSelf: 'center',
      }}
    >
      {/* The barn is the page's large title; the app's top bar is above it. */}
      <View style={{ paddingTop: u(14), paddingHorizontal: u(16), paddingBottom: u(12) }}>
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(12) }}>
          <Pressable
            ref={guideRef('herd.barn')}
            accessibilityRole="button"
            accessibilityLabel={tr`${barnName}, đổi chuồng`}
            onPress={() => setPicking(true)}
            style={{
              flex: 1,
              minWidth: 0,
              minHeight: 48,
              flexDirection: 'row',
              alignItems: 'center',
              gap: u(6),
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(28),
                lineHeight: u(31),
                fontWeight: '700',
                letterSpacing: -0.5,
                color: colors.ink,
                flexShrink: 1,
              }}
            >
              {barnName}
            </Text>
            <ChevronDown size={u(22)} strokeWidth={2} color={colors.ink} />
          </Pressable>
          {herd.barnId && (
            <Pressable
              ref={guideRef('herd.log')}
              accessibilityRole="button"
              accessibilityLabel={tr`Ghi việc ở ${barnName}`}
              onPress={() => setStarting(true)}
              style={{
                flexDirection: 'row',
                alignItems: 'center',
                gap: u(6),
                minHeight: 44,
                paddingHorizontal: u(14),
                borderRadius: 999,
                backgroundColor: colors.brandDeep,
              }}
            >
              <Plus size={u(17)} strokeWidth={2.4} color="#ffffff" />
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(14), fontWeight: '600', color: '#ffffff' }}
              >
                {tr`Ghi việc`}
              </Text>
            </Pressable>
          )}
        </View>
        {/* A barn not for isolation holding a cow kept apart says so, until the cow leaves or its case closes. */}
        {herd.barn && herd.barn.layout?.purpose !== 'ISOLATION' && (herd.barn.isolated ?? 0) > 0 ? (
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(6), marginTop: u(6) }}>
            <ShieldPlus size={u(15)} strokeWidth={2.2} color={colors.danger} />
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[iosText(u, 'footnote', '600'), { color: colors.danger }]}
            >
              {tr`Đang cách ly · ${herd.barn.isolated} con`}
            </Text>
          </View>
        ) : null}
      </View>

      {/* Sticky search bar kept outside FlatList so typing never drops keyboard focus on Android. */}
      <View
        ref={guideRef('herd.search')}
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          gap: u(8),
          height: Math.max(46, u(44)),
          marginHorizontal: u(16),
          marginBottom: u(10),
          paddingHorizontal: u(12),
          borderRadius: u(12),
          backgroundColor: colors.fill,
        }}
      >
        <Search size={u(17)} strokeWidth={2} color={colors.inkMuted} />
        <TextInput
          value={search}
          onChangeText={setSearch}
          placeholder={tr`Tìm mã tai`}
          placeholderTextColor="#71717a"
          accessibilityLabel={tr`Tìm theo mã thẻ tai`}
          autoCapitalize="characters"
          returnKeyType="search"
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            flex: 1,
            fontSize: u(17),
            color: colors.ink,
            padding: 0,
            includeFontPadding: false,
          }}
        />
        {search.length > 0 ? (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={tr`Xoá tìm kiếm`}
            hitSlop={8}
            onPress={() => setSearch('')}
            style={{ width: 32, height: 32, alignItems: 'center', justifyContent: 'center' }}
          >
            <X size={u(16)} strokeWidth={2} color={colors.inkMuted} />
          </Pressable>
        ) : null}
      </View>

      {herd.isLoading ? (
        <View style={{ paddingHorizontal: u(16), paddingTop: u(4) }}>
          <SkeletonListCard rows={5} />
        </View>
      ) : (
        <GuideTarget name="herd.list" style={{ flex: 1 }}>
          <FlatList
            ref={listRef}
            data={shown}
            keyExtractor={(c) => c.id}
            ListHeaderComponent={header}
            contentContainerStyle={{ paddingHorizontal: u(16), paddingBottom: u(24) }}
            keyboardShouldPersistTaps="handled"
            keyboardDismissMode="on-drag"
            directionalLockEnabled
            windowSize={5}
            maxToRenderPerBatch={10}
            initialNumToRender={12}
            removeClippedSubviews={Platform.OS === 'android'}
            refreshControl={
              <RefreshControl
                refreshing={refreshing}
                onRefresh={() => void refresh()}
                tintColor={colors.brand}
              />
            }
            ListEmptyComponent={
              <View style={{ alignItems: 'center', marginTop: u(40), gap: u(12) }}>
                <Tag size={u(36)} strokeWidth={1.8} color={colors.faint} />
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{ fontSize: u(15), fontWeight: '400', color: colors.inkMuted }}
                >
                  {herd.isError
                    ? tr`Chưa tải được danh sách bò.`
                    : q
                      ? tr`Không có con nào khớp`
                      : tr`Chuồng này chưa có bò`}
                </Text>
                {herd.isError ? (
                  <InlineRetryButton loading={refreshing} onPress={() => void refresh()} />
                ) : q || filter !== 'all' ? (
                  <Pressable
                    accessibilityRole="button"
                    onPress={() => {
                      setSearch('');
                      setFilter('all');
                    }}
                    style={{
                      minHeight: 44,
                      paddingHorizontal: u(16),
                      alignItems: 'center',
                      justifyContent: 'center',
                    }}
                  >
                    <Text style={{ fontSize: u(14), fontWeight: '600', color: colors.brandDeep }}>
                      {tr`Xoá bộ lọc`}
                    </Text>
                  </Pressable>
                ) : null}
              </View>
            }
            renderItem={({ item }) => (
              <CowRow
                code={item.code}
                weightKg={item.latestWeightKg}
                temp={item.temp}
                score={item.healthIndex?.score ?? null}
                state={item.state}
                pending={item.pending}
                isolated={!!item.isolation}
                onPress={() => router.push({ pathname: '/cow/[id]', params: { id: item.id } })}
              />
            )}
          />
        </GuideTarget>
      )}

      <PickerSheet
        open={picking}
        title={tr`Chọn chuồng`}
        selected={herd.barnId}
        onPick={(id) => {
          herd.pickBarn(id);
          setFilter('all');
        }}
        onClose={() => setPicking(false)}
        options={herd.barns.map((b) => ({
          key: b.id,
          title: b.name,
          sub:
            b.layout?.purpose === 'ISOLATION'
              ? tr`${b.occupancy}/${b.capacity} con · cách ly`
              : tr`${b.occupancy}/${b.capacity} con`,
        }))}
      />
      {herd.barnId && (
        <StartSheet
          open={starting}
          barnId={herd.barnId}
          barnName={barnName}
          onClose={() => setStarting(false)}
        />
      )}
    </View>
  );
}
