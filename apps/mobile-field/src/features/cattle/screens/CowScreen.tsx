import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import {
  CircleAlert,
  Plus,
  Scale,
  Stethoscope,
  Syringe,
  Thermometer,
  Truck,
  X,
  type LucideIcon,
} from 'lucide-react-native';
import { useMemo } from 'react';
import { ActivityIndicator, Pressable, ScrollView, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { FooterBar, Group, GroupRow, GroupTitle, type TileTone } from '@/components/ui';
import { stateLabel, useCowStates } from '@/features/health';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { useCowTwin } from '../hooks/useBarnHerd';
import { cowLog, scoreTone, shortWhen, tempTone, type LogKind } from '../utils/cowView';

const LOG: Record<LogKind, { icon: LucideIcon; tone: TileTone }> = {
  case: { icon: CircleAlert, tone: 'danger' },
  temp: { icon: Thermometer, tone: 'plain' },
  weight: { icon: Scale, tone: 'plain' },
  intake: { icon: Truck, tone: 'plain' },
  vaccine: { icon: Syringe, tone: 'brand' },
};

const SCORE = { none: colors.faint, good: colors.brandInk, watch: colors.warning, bad: colors.danger } as const;
const STATE = { red: colors.danger, amber: colors.warning, blue: '#0b5cad' } as const;
const num = (n: number) => `${Math.round(n * 10) / 10}`.replace('.', ',');

/**
 * Chạm một con (canvas CowSheet): who it is, its health score, the latest numbers, its record as one log, and one
 * button to start work with it.
 */
export function CowScreen({ id }: { id: string }) {
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const twin = useCowTwin(id);
  const states = useCowStates();
  const now = new Date();
  const day = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`;
  const cow = twin.data;
  const state = stateLabel(states.data?.get(id), day);
  const log = useMemo(() => (cow ? cowLog(cow).slice(0, 30) : []), [cow]);

  if (!cow)
    return (
      <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.ground }}>
        {twin.isError ? (
          <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(15), color: colors.inkMuted }}>
            Chưa tải được con này.
          </Text>
        ) : (
          <ActivityIndicator color={colors.brand} />
        )}
      </View>
    );

  const score = cow.healthIndex?.score ?? null;
  const last = cow.weights[cow.weights.length - 1];
  const before = cow.weights.length > 1 ? cow.weights[cow.weights.length - 2] : null;
  const temp = cow.temperatures[0];
  const t = tempTone(temp?.celsius);
  const due = cow.vaccinations.due[0];
  const isolated = states.data?.get(id)?.isolated ?? cow.barn?.purpose === 'ISOLATION';

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <ScrollView contentContainerStyle={{ padding: u(20), paddingTop: insets.top + u(12), gap: u(20) }}>
        <View style={{ flexDirection: 'row', alignItems: 'flex-start', gap: u(12) }}>
          <View style={{ flex: 1 }}>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(30), fontWeight: '800', letterSpacing: -0.4, color: colors.ink, fontVariant: ['tabular-nums'] }}
            >
              {cow.code}
            </Text>
            <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(14), color: colors.inkMuted, marginTop: u(2) }}>
              {[cow.breed, cow.sex === 'FEMALE' ? 'Cái' : cow.sex === 'MALE' ? 'Đực' : null, cow.ageMonths != null ? `${cow.ageMonths} tháng` : null, cow.barn?.name]
                .filter(Boolean)
                .join(' · ')}
            </Text>
          </View>
          {score != null && (
            <View
              accessibilityLabel={`Điểm sức khoẻ ${score}`}
              style={{
                width: u(56),
                height: u(56),
                borderRadius: u(28),
                borderWidth: u(4),
                borderColor: SCORE[scoreTone(score)],
                alignItems: 'center',
                justifyContent: 'center',
              }}
            >
              <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(19), fontWeight: '800', color: colors.ink }}>
                {score}
              </Text>
            </View>
          )}
          <Pressable
            accessibilityRole="button"
            accessibilityLabel="Đóng"
            hitSlop={8}
            onPress={() => router.back()}
            style={{ width: u(36), height: u(36), borderRadius: u(18), backgroundColor: colors.fill, alignItems: 'center', justifyContent: 'center' }}
          >
            <X size={u(18)} strokeWidth={2} color={colors.ink} />
          </Pressable>
        </View>

        {state && (
          <Group>
            <GroupRow
              icon={Stethoscope}
              tone={state.tone === 'red' ? 'danger' : state.tone === 'amber' ? 'warning' : 'plain'}
              title={state.text}
            />
          </Group>
        )}

        <Group>
          <GroupRow
            icon={Scale}
            title="Cân"
            sub={
              last && before
                ? `${last.weightKg - before.weightKg >= 0 ? '+' : '−'}${num(Math.abs(last.weightKg - before.weightKg))} kg so với lần trước`
                : null
            }
            subColor={last && before && last.weightKg < before.weightKg ? colors.danger : colors.brandInk}
            right={
              <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(18), fontWeight: '800', color: colors.ink }}>
                {last ? `${num(last.weightKg)} kg` : '—'}
              </Text>
            }
          />
          <GroupRow
            icon={Thermometer}
            tone={t === 'high' ? 'danger' : t === 'fever' ? 'warning' : 'plain'}
            title="Nhiệt"
            sub={temp ? shortWhen(temp.observedAt, now) : 'Chưa đo'}
            right={
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{
                  fontSize: u(18),
                  fontWeight: '800',
                  color: t === 'high' ? colors.danger : t === 'fever' ? colors.warning : colors.ink,
                }}
              >
                {temp ? `${num(temp.celsius)} °C` : '—'}
              </Text>
            }
          />
          {due && (
            <GroupRow
              icon={Syringe}
              tone="brand"
              title={`Tiêm ${due.vaccineName}`}
              sub={`hẹn ${due.scheduledDate.slice(8, 10)}/${due.scheduledDate.slice(5, 7)}`}
            />
          )}
        </Group>

        <View>
          <GroupTitle>LỊCH SỬ</GroupTitle>
          {log.length === 0 ? (
            <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(15), color: colors.inkMuted }}>
              Chưa có ghi chép
            </Text>
          ) : (
            <Group>
              {log.map((e, i) => (
                <GroupRow
                  key={`${e.kind}-${e.at}-${i}`}
                  icon={LOG[e.kind].icon}
                  tone={
                    e.kind === 'temp'
                      ? tempTone(e.celsius) === 'high'
                        ? 'danger'
                        : tempTone(e.celsius) === 'fever'
                          ? 'warning'
                          : 'plain'
                      : e.kind === 'case' && e.severity === 'MILD'
                        ? 'warning'
                        : LOG[e.kind].tone
                  }
                  title={e.text}
                  sub={[shortWhen(e.at, now), e.by].filter(Boolean).join(' · ')}
                />
              ))}
            </Group>
          )}
        </View>
        {state && (
          <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(13), color: STATE[state.tone], textAlign: 'center' }}>
            Chủ trại quyết điều trị trên sổ sức khoẻ
          </Text>
        )}
      </ScrollView>
      <FooterBar
        label="Làm việc"
        icon={Plus}
        tone="brand"
        onPress={() =>
          router.push({
            pathname: '/act',
            params: {
              cattleId: cow.id,
              code: cow.code,
              barnId: cow.barn?.id ?? '',
              barnName: cow.barn?.name ?? '',
              isolated: isolated ? '1' : '0',
            },
          })
        }
      />
    </View>
  );
}
