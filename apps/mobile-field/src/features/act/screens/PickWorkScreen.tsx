import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import {
  ArrowRightLeft,
  Brush,
  Camera,
  ClipboardCheck,
  Droplets,
  Hash,
  Scale,
  Send,
  Sparkles,
  SprayCan,
  Stethoscope,
  CircleAlert,
  Lock,
  PackagePlus,
  Search,
  ShieldAlert,
  Thermometer,
  Wrench,
  Zap,
  type LucideIcon,
} from 'lucide-react-native';
import { useMemo, useState } from 'react';
import { ScrollView, Text, TextInput, View } from 'react-native';
import { Group, GroupRow, GroupTitle, ScreenHeader, Segmented, type TileTone } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { actionsFor, findActions, type Action, type ActionKey, type Target } from '../utils/actions';

// Icons from the shared taxonomy (web TYPE_ICON, mobile tab bar): AI is the green camera.
const LOOK: Record<ActionKey, { icon: LucideIcon; tone: TileTone }> = {
  report: { icon: CircleAlert, tone: 'danger' },
  measure: { icon: Thermometer, tone: 'plain' },
  skin: { icon: Camera, tone: 'brand' },
  exam: { icon: Stethoscope, tone: 'plain' },
  groom: { icon: Sparkles, tone: 'plain' },
  tempAll: { icon: Thermometer, tone: 'plain' },
  weighAll: { icon: Scale, tone: 'plain' },
  clean: { icon: Brush, tone: 'plain' },
  water: { icon: Droplets, tone: 'plain' },
  sanit: { icon: SprayCan, tone: 'plain' },
  repair: { icon: Wrench, tone: 'plain' },
  headcount: { icon: Hash, tone: 'plain' },
  other: { icon: ClipboardCheck, tone: 'plain' },
  move: { icon: ArrowRightLeft, tone: 'plain' },
  isolate: { icon: ShieldAlert, tone: 'danger' },
  supply: { icon: PackagePlus, tone: 'plain' },
  broken: { icon: Wrench, tone: 'plain' },
};

type Props = {
  cattleId?: string;
  code?: string;
  barnId?: string;
  barnName?: string;
  isolated?: boolean;
};

/**
 * Nút + (canvas PickWork): one entry for everything a worker starts on their own, for the cow they stand at or its
 * barn. "Làm ngay" records at once; "Xin trước" asks the owner, who approves on the web.
 */
export function PickWorkScreen({ cattleId, code, barnId, barnName, isolated = false }: Props) {
  const { u } = useDesign();
  const [target, setTarget] = useState<Target>(cattleId ? 'cow' : 'barn');
  const [query, setQuery] = useState('');
  const list = useMemo(
    () => findActions(actionsFor(target, { isolated }), query),
    [target, isolated, query],
  );

  const go = (a: Action) => {
    const cow = { id: cattleId ?? '', code: code ?? '', barn: barnName ?? '' };
    if (a.tier === 'review' && a.taskType) {
      router.replace({
        pathname: '/self',
        params: {
          taskType: a.taskType,
          title: a.title,
          herd: a.herd ? '1' : '0',
          cattleId: target === 'cow' ? cow.id : '',
          code: target === 'cow' ? cow.code : '',
          barnId: barnId ?? '',
          barnName: cow.barn,
        },
      });
      return;
    }
    switch (a.key) {
      case 'report':
      case 'measure':
        router.replace({ pathname: '/report/[id]', params: { ...cow, mode: a.key } });
        return;
      case 'skin':
        router.replace('/scan');
        return;
      case 'move':
      case 'isolate':
        router.replace({
          pathname: '/ask',
          params: {
            type: a.key === 'move' ? 'CATTLE_MOVE' : 'ISOLATION',
            cattleId: cow.id,
            code: cow.code,
            fromBarnId: barnId ?? '',
            fromBarnName: cow.barn,
          },
        });
        return;
      case 'supply':
        router.replace({ pathname: '/ask', params: { type: 'SUPPLY', fromBarnName: cow.barn } });
        return;
      case 'broken':
        router.replace('/support/new');
    }
  };

  const section = (tier: Action['tier'], title: string, icon: LucideIcon) => {
    const rows = list.filter((a) => a.tier === tier);
    if (!rows.length) return null;
    const Icon = icon;
    return (
      <View>
        <GroupTitle right={<Icon size={u(15)} strokeWidth={2} color={colors.inkMuted} />}>{title}</GroupTitle>
        <Group>
          {rows.map((a) => (
            <GroupRow
              key={a.key}
              icon={LOOK[a.key].icon}
              tone={LOOK[a.key].tone}
              title={a.title}
              sub={a.sub}
              onPress={() => go(a)}
            />
          ))}
        </Group>
      </View>
    );
  };

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <ScreenHeader title="Làm việc" back />
      <ScrollView contentContainerStyle={{ padding: u(20), gap: u(20) }} keyboardShouldPersistTaps="handled">
        {cattleId ? (
          <Segmented
            label="Làm với"
            value={target}
            onChange={setTarget}
            options={[
              { key: 'cow', label: code ?? 'Con này' },
              { key: 'barn', label: barnName || 'Chuồng' },
            ]}
          />
        ) : (
          <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(22), fontWeight: '800', color: colors.ink }}>
            {barnName || 'Chuồng'}
          </Text>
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
            value={query}
            onChangeText={setQuery}
            placeholder="Tìm việc"
            placeholderTextColor={colors.faint}
            accessibilityLabel="Tìm việc"
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ flex: 1, fontSize: u(16), color: colors.ink, padding: 0 }}
          />
        </View>
        {section('now', 'LÀM NGAY', Zap)}
        {section('review', 'LÀM RỒI GỬI DUYỆT', Send)}
        {section('ask', 'XIN TRƯỚC', Lock)}
        {list.length === 0 && (
          <Text maxFontSizeMultiplier={MAX_SCALE} style={{ textAlign: 'center', fontSize: u(15), color: colors.inkMuted }}>
            Không có việc khớp “{query}”
          </Text>
        )}
      </ScrollView>
    </View>
  );
}
