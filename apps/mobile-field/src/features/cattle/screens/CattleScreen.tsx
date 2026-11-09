import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { ChevronDown, Plus, Search, Tag } from 'lucide-react-native';
import { useMemo, useState } from 'react';
import {
  ActivityIndicator,
  FlatList,
  Pressable,
  RefreshControl,
  Text,
  TextInput,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { IconCircleButton, PickerSheet, Segmented } from '@/components/ui';
import { stateLabel, useCowStates } from '@/features/health';
import { useUnreadCount } from '@/features/notifications';
import { TaskHeader } from '@/features/tasks';
import { useProfile } from '@/hooks/useAuth';
import { useI18n } from '@/i18n';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { BarnCard } from '../components/BarnCard';
import { CowRow } from '../components/CowRow';
import { useBarnHerd } from '../hooks/useBarnHerd';
import { herdOrder, tempTone } from '../utils/cowView';

const initials = (name: string) => {
  const parts = name.trim().split(/\s+/);
  return (parts.length >= 2 ? parts[0][0] + parts[parts.length - 1][0] : name.slice(0, 2) || 'NV').toUpperCase();
};

const today = () => {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
};

/**
 * Tab Bò (canvas Main): the worker stands in one barn at a time. The barn's name opens the barn list, + starts work
 * there, the card shows how full it is and its average weight, and its cows follow, those needing a look first.
 */
export function CattleScreen() {
  const insets = useSafeAreaInsets();
  const { u } = useDesign();
  const profile = useProfile();
  const { locale, toggleLocale } = useI18n();
  const unread = useUnreadCount();
  const herd = useBarnHerd();
  const states = useCowStates();
  const [search, setSearch] = useState('');
  const [filter, setFilter] = useState<'all' | 'look'>('all');
  const [picking, setPicking] = useState(false);
  const day = today();
  const name = profile.displayName || profile.username || 'Nhân viên';

  const rows = useMemo(() => {
    const cows = (herd.barn?.cattle ?? []).map((c) => {
      const state = stateLabel(states.data?.get(c.id), day);
      const temp = c.latestHealth?.temperature ?? null;
      const flagged = state != null || tempTone(temp) === 'fever' || tempTone(temp) === 'high';
      return { ...c, state, temp, flagged };
    });
    return herdOrder(cows, (c) => c.flagged);
  }, [herd.barn, states.data, day]);
  const look = rows.filter((c) => c.flagged).length;
  const q = search.trim().toLowerCase();
  const shown = rows.filter(
    (c) => (filter === 'all' || c.flagged) && (!q || c.code.toLowerCase().includes(q)),
  );
  const barnName = herd.barn?.name ?? herd.barns.find((b) => b.id === herd.barnId)?.name ?? 'Chuồng';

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
      <View
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          gap: u(8),
          height: Math.max(44, u(44)),
          paddingHorizontal: u(12),
          borderRadius: u(12),
          backgroundColor: colors.fill,
        }}
      >
        <Search size={u(17)} strokeWidth={2} color={colors.inkMuted} />
        <TextInput
          value={search}
          onChangeText={setSearch}
          placeholder="Tìm theo mã thẻ tai"
          placeholderTextColor={colors.faint}
          accessibilityLabel="Tìm theo mã thẻ tai"
          autoCapitalize="characters"
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ flex: 1, fontSize: u(16), color: colors.ink, padding: 0 }}
        />
      </View>
      {look > 0 && (
        <Segmented
          label="Lọc bò"
          value={filter}
          onChange={setFilter}
          options={[
            { key: 'all', label: 'Tất cả', count: rows.length },
            { key: 'look', label: 'Cần để ý', count: look },
          ]}
        />
      )}
    </View>
  );

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <View style={{ paddingTop: insets.top + u(8), paddingHorizontal: u(16), gap: u(12), paddingBottom: u(12) }}>
        <TaskHeader
          displayName={name}
          initials={initials(name)}
          languageCode={locale.toUpperCase()}
          onPressProfile={() => router.push('/me')}
          onSwitchLanguage={toggleLocale}
          unread={unread}
          onBell={() => router.push('/bell')}
        />
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(12) }}>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={`${barnName}, đổi chuồng`}
            onPress={() => setPicking(true)}
            style={{ flex: 1, flexDirection: 'row', alignItems: 'center', gap: u(6) }}
          >
            <Text
              numberOfLines={1}
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(26), fontWeight: '800', letterSpacing: -0.4, color: colors.ink, flexShrink: 1 }}
            >
              {barnName}
            </Text>
            <ChevronDown size={u(22)} strokeWidth={2} color={colors.ink} />
          </Pressable>
          {herd.barnId && (
            <IconCircleButton
              icon={Plus}
              variant="primary"
              label={`Làm việc ở ${barnName}`}
              onPress={() =>
                router.push({ pathname: '/act', params: { barnId: herd.barnId!, barnName } })
              }
            />
          )}
        </View>
      </View>

      {herd.isLoading ? (
        <ActivityIndicator size="large" color={colors.brand} style={{ marginTop: u(48) }} />
      ) : (
        <FlatList
          data={shown}
          keyExtractor={(c) => c.id}
          ListHeaderComponent={header}
          contentContainerStyle={{ paddingHorizontal: u(16), paddingBottom: insets.bottom + u(90) }}
          keyboardShouldPersistTaps="handled"
          refreshControl={
            <RefreshControl refreshing={herd.isRefetching} onRefresh={() => void herd.refetch()} />
          }
          ListEmptyComponent={
            <View style={{ alignItems: 'center', marginTop: u(40), gap: u(8) }}>
              <Tag size={u(36)} strokeWidth={1.8} color={colors.faint} />
              <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(15), fontWeight: '600', color: colors.inkMuted }}>
                {herd.isError
                  ? 'Chưa tải được. Kéo xuống để thử lại.'
                  : q
                    ? 'Không có con nào khớp'
                    : 'Chuồng này chưa có bò'}
              </Text>
            </View>
          }
          renderItem={({ item }) => (
            <CowRow
              code={item.code}
              weightKg={item.latestWeightKg}
              temp={item.temp}
              score={item.healthIndex?.score ?? null}
              state={item.state}
              onPress={() => router.push({ pathname: '/cow/[id]', params: { id: item.id } })}
            />
          )}
        />
      )}

      <PickerSheet
        open={picking}
        title="Chọn chuồng"
        selected={herd.barnId}
        onPick={(id) => {
          herd.pickBarn(id);
          setFilter('all');
        }}
        onClose={() => setPicking(false)}
        options={herd.barns.map((b) => ({
          key: b.id,
          title: b.name,
          sub: `${b.occupancy}/${b.capacity} con${b.layout?.purpose === 'ISOLATION' ? ' · cách ly' : ''}`,
        }))}
      />
    </View>
  );
}
