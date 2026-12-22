import { useI18n } from '@/i18n';
import { readingNumber as num } from '@/i18n/fieldNumber';
import { useLingui } from '@lingui/react/macro';
import { Image } from 'expo-image';
import { LinearGradient } from 'expo-linear-gradient';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { Camera, ClipboardPlus, ImageOff, ShieldPlus, Syringe } from 'lucide-react-native';
import { useContext, useEffect, useMemo } from 'react';
import Animated from 'react-native-reanimated';
import { ActivityIndicator, ScrollView, StyleSheet, Text, View } from 'react-native';
import { AssistantEntryButton } from '@/components/ui/AssistantEntryButton';
import type { CowPending } from '@/api/cattle.api';
import {
  FooterBar,
  Group,
  GroupRow,
  GroupTitle,
  PhotoStack,
  Pulse,
  ScreenHeader,
  useWash,
} from '@/components/ui';
import { stateLabel, useCowStates } from '@/features/health';
import { intakeScanImageUrl } from '@/api/intake.api';
import { scanImageUrl } from '@/api/cattle.api';
import { useProtectedImage } from '@/hooks';
import { setActiveCowContext } from '@/lib/assistantContext';
import { AssistantLauncher } from '@/lib/assistantLauncher';
import { shortDate } from '@/i18n/fieldDate';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { OtherButton } from '../components/WorkButtons';
import { useCowIntake, useCowTwin } from '../hooks/useBarnHerd';
import {
  cowLog,
  cowTimeline,
  scoreTone,
  stamp,
  tempTone,
  type TimelineDay,
} from '../utils/cowView';

/**
 * Chạm một con: the cow at a glance, in its five readings. The latest skin photo with what the AI saw, then temperature,
 * weight and health as three equal tiles; colour only where something is wrong. Its record follows as one timeline,
 * and the footer holds the two things a worker does for it on their own, side by side.
 */
export function CowScreen({ id }: { id: string }) {
  const { u } = useDesign();
  const { locale } = useI18n();
  const { t: translate } = useLingui();
  const openAssistant = useContext(AssistantLauncher);
  const back = () => (router.canGoBack() ? router.back() : router.replace('/herd'));
  const twin = useCowTwin(id);
  const intake = useCowIntake(id);
  const states = useCowStates();
  const now = new Date();
  const day = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`;
  const cow = twin.data;
  const state = stateLabel(states.data?.get(id), day);
  const days = useMemo(
    () => (cow ? cowTimeline(cowLog(cow).slice(0, 40), new Date(), locale) : []),
    [cow, locale],
  );

  useEffect(() => {
    if (!cow) return;
    setActiveCowContext({
      cattleId: cow.id,
      cattleCode: cow.code,
      barnId: cow.barn?.id ?? null,
      barnName: cow.barn?.name ?? null,
    });
  }, [cow]);

  if (!cow)
    return (
      <View style={{ flex: 1, backgroundColor: colors.ground }}>
        <ScreenHeader compact title={translate`Bò`} back={back} />
        <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center' }}>
          {twin.isError ? (
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(15), color: colors.inkMuted }}
            >
              {translate`Chưa tải được con này.`}
            </Text>
          ) : (
            <ActivityIndicator color={colors.brand} />
          )}
        </View>
      </View>
    );

  const score = cow.healthIndex?.score ?? null;
  const last = cow.weights[cow.weights.length - 1];
  const before = cow.weights.length > 1 ? cow.weights[cow.weights.length - 2] : null;
  const gain = last && before ? last.weightKg - before.weightKg : null;
  const temp = cow.temperatures[0];
  const t = tempTone(temp?.celsius);
  const s = scoreTone(score);
  // Readings saying the cow is not well, not decided yet: what they saw is its state, and blinks, until the owner
  // decides.
  const waits = (r: CowPending) => (cow.pending ?? []).includes(r);
  const w = cow.waiting ?? null;
  const shownTemp =
    waits('TEMPERATURE') && w?.temperature != null ? w.temperature : (temp?.celsius ?? null);
  const shownKg = waits('WEIGHT') && w?.weightKg != null ? w.weightKg : (last?.weightKg ?? null);
  // The skin photo waiting goes on top of the pile until it is decided (then it is one of the cow's scans).
  const waitingScan =
    waits('SKIN') && w?.scanId && w.scanLabel && !cow.scans.some((sc) => sc.id === w.scanId)
      ? {
          id: w.scanId,
          label: w.scanLabel,
          confidence: w.scanConfidence ?? 0,
          analyzedAt: w.measuredAt,
        }
      : null;
  // The skin photos as one pile, newest on top: the scans of its checks, then the photos of its intake.
  const fromIntake: PileScan[] = (intake.data?.scans ?? [])
    .map((s) => ({
      id: s.id,
      label: s.label,
      confidence: s.confidence,
      analyzedAt: s.takenAt,
      intake: true,
    }))
    .reverse();
  const scans: PileScan[] = [
    ...(waitingScan ? [waitingScan] : []),
    ...cow.scans.map((s) => ({
      id: s.id,
      label: s.label,
      confidence: s.confidence,
      analyzedAt: s.analyzedAt,
    })),
    ...fromIntake,
  ].slice(0, 8);
  const due = cow.vaccinations.due[0];
  const stateColor = state?.tone === 'red' ? colors.danger : state ? colors.warning : undefined;

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <ScreenHeader
        compact
        title={cow.code}
        subtitle={[
          cow.breed,
          cow.sex === 'FEMALE' ? translate`Cái` : cow.sex === 'MALE' ? translate`Đực` : null,
          cow.ageMonths != null ? translate`${cow.ageMonths} tháng` : null,
        ]
          .filter(Boolean)
          .join(' · ')}
        back={back}
        actions={
          openAssistant ? (
            <AssistantEntryButton label={translate`Hỏi AI`} onPress={openAssistant} />
          ) : undefined
        }
      />
      <ScrollView contentContainerStyle={{ padding: u(20), paddingTop: u(4), gap: u(12) }}>
        {/* Kept apart: the cow's state, wherever it stands. */}
        {cow.isolation ? (
          <View
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              alignSelf: 'flex-start',
              gap: u(6),
              height: u(28),
              paddingHorizontal: u(10),
              borderRadius: u(8),
              backgroundColor: colors.dangerSoft,
            }}
          >
            <ShieldPlus size={u(15)} strokeWidth={2.2} color={colors.danger} />
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[iosText(u, 'footnote', '600'), { color: colors.danger }]}
            >
              {cow.isolation === 'IN_PLACE' ? translate`Cách ly tại chỗ` : translate`Đang cách ly`}
            </Text>
          </View>
        ) : null}

        {/* The skin photos as a pile, newest on top, each carrying what the AI saw on it and how sure it was. */}
        {scans.length > 0 ? (
          <PhotoStack
            items={scans}
            keyOf={(sc) => sc.id}
            height={u(250)}
            radius={u(18)}
            peek={u(9)}
            dots
            accessibilityLabel={translate`${scans.length} ảnh da, chạm để xem ảnh sau`}
            renderCard={(sc) => (
              <ScanCard scan={sc} code={cow.code} blink={waits('SKIN') && sc.id === scans[0].id} />
            )}
          />
        ) : (
          <View
            style={{
              height: u(112),
              borderRadius: u(18),
              backgroundColor: colors.fill,
              alignItems: 'center',
              justifyContent: 'center',
              gap: u(6),
            }}
          >
            <Camera size={u(24)} strokeWidth={1.8} color={colors.faint} />
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(15), fontWeight: '400', color: colors.faint }}
            >
              {translate`Chưa quét da`}
            </Text>
          </View>
        )}

        <View style={{ flexDirection: 'row', gap: u(10) }}>
          <Tile
            value={shownTemp != null ? num(shownTemp) : '—'}
            unit={shownTemp != null ? '°' : undefined}
            label={translate`Nhiệt`}
            color={
              waits('TEMPERATURE')
                ? colors.danger
                : t === 'high'
                  ? colors.danger
                  : t === 'fever'
                    ? colors.warning
                    : undefined
            }
            blink={waits('TEMPERATURE')}
          />
          <Tile
            value={shownKg != null ? num(shownKg) : '—'}
            unit={shownKg != null ? ' kg' : undefined}
            label={
              waits('WEIGHT')
                ? translate`Chờ duyệt`
                : gain != null && gain !== 0
                  ? translate`Cân ${gain > 0 ? '↑' : '↓'}${num(Math.abs(gain))}`
                  : translate`Cân`
            }
            labelColor={waits('WEIGHT') || (gain != null && gain < 0) ? colors.danger : undefined}
            color={waits('WEIGHT') ? colors.danger : undefined}
            blink={waits('WEIGHT')}
          />
          <Tile
            value={score != null ? String(score) : '—'}
            label={waits('SIGNS') && w?.signs ? w.signs : (state?.text ?? translate`Sức khoẻ`)}
            color={
              waits('SIGNS') || s === 'bad'
                ? colors.danger
                : s === 'watch'
                  ? colors.warning
                  : undefined
            }
            labelColor={waits('SIGNS') ? colors.danger : stateColor}
            blink={waits('SIGNS')}
          />
        </View>

        {cow.status === 'ACTIVE' && (
          <Group>
            <GroupRow
              icon={ShieldPlus}
              title={translate`Báo bất thường`}
              onPress={() =>
                router.push({ pathname: '/report/[id]', params: { id: cow.id, code: cow.code } })
              }
            />
          </Group>
        )}

        {due && (
          <Group>
            <GroupRow
              icon={Syringe}
              title={translate`Tiêm ${due.vaccineName}`}
              chevron={false}
              right={
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{ fontSize: u(15), fontWeight: '600', color: colors.ink }}
                >
                  {shortDate(due.scheduledDate.slice(8, 10), due.scheduledDate.slice(5, 7), locale)}
                </Text>
              }
            />
          </Group>
        )}

        <View style={{ marginTop: u(10) }}>
          <GroupTitle>{translate`LỊCH SỬ`}</GroupTitle>
          {days.length === 0 ? (
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(15), color: colors.inkMuted }}
            >
              {translate`Chưa có ghi chép`}
            </Text>
          ) : (
            <Timeline days={days} />
          )}
        </View>
      </ScrollView>

      {/* What a worker does for this cow on their own, as two equal buttons: anything shown by a photo, or its readings. */}
      <FooterBar
        label={translate`Thông số`}
        icon={ClipboardPlus}
        tone="brand"
        onPress={() =>
          router.push({
            pathname: '/readings/[id]',
            params: { id: cow.id, code: cow.code, barn: cow.barn?.name ?? '' },
          })
        }
        leading={
          <OtherButton
            onPress={() =>
              router.push({
                pathname: '/self',
                params: {
                  taskType: 'other',
                  title: translate`Việc khác`,
                  cattleId: cow.id,
                  code: cow.code,
                  barnName: cow.barn?.name ?? '',
                },
              })
            }
          />
        }
      />
    </View>
  );
}

/** One reading as a number over its name, three to a row at the same size; a colour only when it is not right. */
function Tile({
  value,
  unit,
  label,
  color,
  labelColor,
  blink = false,
}: {
  value: string;
  unit?: string;
  label: string;
  color?: string;
  labelColor?: string;
  /** Sent at once and not decided yet: only the number blinks. */
  blink?: boolean;
}) {
  const { u } = useDesign();
  // Waiting for the owner, the whole tile lights up in red, not only its number.
  const wash = useWash(blink, colors.fill);
  return (
    <Animated.View
      style={[
        {
          flex: 1,
          backgroundColor: colors.fill,
          borderRadius: u(16),
          paddingVertical: u(14),
          paddingHorizontal: u(12),
          gap: u(4),
        },
        wash,
      ]}
    >
      <Pulse on={blink}>
        <Text
          numberOfLines={1}
          adjustsFontSizeToFit
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            // A third of the width holds four figures at 28 ("40,3°", "450"); longer ones ("419,7") step down to
            // 22, as a browser does not shrink text to fit.
            fontSize: u(value.length > 4 ? 22 : 28),
            fontWeight: '700',
            letterSpacing: -0.6,
            color: color ?? colors.ink,
            fontVariant: ['tabular-nums'],
          }}
        >
          {value}
          {unit ? (
            <Text style={{ fontSize: u(15), fontWeight: '600', color: colors.inkMuted }}>
              {unit}
            </Text>
          ) : null}
        </Text>
      </Pulse>
      <Text
        numberOfLines={1}
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ fontSize: u(13), fontWeight: '400', color: labelColor ?? colors.inkMuted }}
      >
        {label}
      </Text>
    </Animated.View>
  );
}

/**
 * The record as one line through time: a day's name, then its moments, each a dot on the line (red when something went
 * wrong) with its time, what was done, who did it, and the readings sent together.
 */
function Timeline({ days }: { days: TimelineDay[] }) {
  const { u } = useDesign();
  const total = days.reduce((n, d) => n + d.moments.length, 0);
  const dotTop = u(4);
  const dot = u(13);
  const mid = dotTop + dot / 2;
  let seen = 0;
  const line = {
    position: 'absolute' as const,
    width: 2,
    left: u(11) - 1,
    backgroundColor: colors.line,
  };
  return (
    <View style={{ paddingTop: u(4) }}>
      {days.map((d, di) => (
        <View key={d.key}>
          <View style={{ flexDirection: 'row' }}>
            <View style={{ width: u(22) }}>
              {di > 0 && <View style={{ ...line, top: 0, bottom: 0 }} />}
            </View>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                paddingLeft: u(10),
                paddingTop: di > 0 ? u(6) : 0,
                paddingBottom: u(10),
                fontSize: u(13),
                fontWeight: '600',
                color: colors.inkMuted,
              }}
            >
              {d.label}
            </Text>
          </View>
          {d.moments.map((m, mi) => {
            const index = seen++;
            return (
              <View key={mi} style={{ flexDirection: 'row' }}>
                <View style={{ width: u(22), alignItems: 'center' }}>
                  {index > 0 && <View style={{ ...line, top: 0, height: mid }} />}
                  {index < total - 1 && <View style={{ ...line, top: mid, bottom: 0 }} />}
                  <View
                    style={{
                      marginTop: dotTop,
                      width: dot,
                      height: dot,
                      borderRadius: dot / 2,
                      backgroundColor: m.bad ? colors.danger : colors.faint,
                      borderWidth: 3,
                      borderColor: colors.ground,
                    }}
                  />
                </View>
                <View style={{ flex: 1, paddingLeft: u(10), paddingBottom: u(18), gap: u(3) }}>
                  <View style={{ flexDirection: 'row', alignItems: 'baseline', gap: u(10) }}>
                    {m.time && (
                      <Text
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={{
                          fontSize: u(15),
                          fontWeight: '600',
                          color: colors.ink,
                          fontVariant: ['tabular-nums'],
                        }}
                      >
                        {m.time}
                      </Text>
                    )}
                    <Text
                      numberOfLines={2}
                      maxFontSizeMultiplier={MAX_SCALE}
                      style={{ flex: 1, fontSize: u(15), fontWeight: '600', color: colors.ink }}
                    >
                      {m.title}
                    </Text>
                    {m.by && (
                      <Text
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={{ fontSize: u(13), fontWeight: '400', color: colors.faint }}
                      >
                        {m.by.split(' ').slice(-1)[0]}
                      </Text>
                    )}
                  </View>
                  {m.detail && (
                    <Text
                      maxFontSizeMultiplier={MAX_SCALE}
                      style={{ fontSize: u(15), color: colors.inkMuted, lineHeight: u(20) }}
                    >
                      {m.detail}
                    </Text>
                  )}
                </View>
              </View>
            );
          })}
        </View>
      ))}
    </View>
  );
}

/**
 * One photo of the pile. Until its photo is read (two at a time, the top first, kept once read) the card is a deep
 * tint of what the AI said, so the verdict reads at once; the photo fades in over it.
 */
/** A skin photo of the pile: a scan of a check (diagnosis) or a photo of the intake (AI scan, or plain: no label). */
type PileScan = {
  id: string;
  label: 'LSD' | 'HEALTHY' | null;
  confidence: number | null;
  analyzedAt: string;
  intake?: boolean;
};

function ScanCard({
  scan,
  code,
  blink = false,
}: {
  scan: PileScan;
  code: string;
  /** The AI's word on this photo was sent at once and waits for the owner: its dot blinks. */
  blink?: boolean;
}) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  // The 480 thumbnail at once, the whole photo as soon as it is read.
  const url = (edge?: 480) =>
    scan.intake ? intakeScanImageUrl(scan.id, edge) : scanImageUrl(scan.id, edge);
  const quick = useProtectedImage(url(480));
  const whole = useProtectedImage(url());
  const photo = whole.uri ? whole : quick;
  const bad = scan.label === 'LSD';
  return (
    <View style={[StyleSheet.absoluteFill, { backgroundColor: bad ? '#3b1f25' : colors.forest }]}>
      {/* Loading: the card's own colour, no spinner (the thumbnail comes in a moment); a mark when it cannot be read. */}
      {photo.state === 'failed' && (
        <View
          style={[
            StyleSheet.absoluteFill,
            { alignItems: 'center', justifyContent: 'center', paddingBottom: u(40) },
          ]}
        >
          <ImageOff size={u(26)} strokeWidth={1.6} color="rgba(255,255,255,0.45)" />
        </View>
      )}
      {photo.uri && (
        <Image
          source={{ uri: photo.uri }}
          recyclingKey={scan.id}
          transition={180}
          contentFit="cover"
          style={StyleSheet.absoluteFill}
          accessibilityLabel={tr`Ảnh da ${code}`}
        />
      )}
      <LinearGradient
        colors={['transparent', 'rgba(0,0,0,0.6)']}
        style={{
          position: 'absolute',
          left: 0,
          right: 0,
          bottom: 0,
          paddingHorizontal: u(16),
          paddingTop: u(40),
          paddingBottom: u(14),
          flexDirection: 'row',
          alignItems: 'flex-end',
          gap: u(12),
        }}
      >
        <View style={{ flex: 1, gap: u(2) }}>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(13), fontWeight: '400', color: 'rgba(255,255,255,0.8)' }}
          >
            {scan.intake ? tr`${stamp(scan.analyzedAt)} · lúc nhập` : stamp(scan.analyzedAt)}
          </Text>
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(7) }}>
            {bad && (
              <Pulse on={blink} halo={u(9)}>
                <View
                  style={{
                    width: u(9),
                    height: u(9),
                    borderRadius: u(5),
                    backgroundColor: '#ff4d6d',
                  }}
                />
              </Pulse>
            )}
            <Text
              numberOfLines={1}
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ flexShrink: 1, fontSize: u(20), fontWeight: '700', color: '#fff' }}
            >
              {scan.label == null
                ? tr`Ảnh thường`
                : bad
                  ? tr`Nghi viêm da nổi cục`
                  : tr`Không thấy nốt`}
            </Text>
          </View>
        </View>
        {scan.confidence != null && (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            accessibilityLabel={tr`AI chắc ${Math.round(scan.confidence)} phần trăm`}
            style={{
              fontSize: u(28),
              fontWeight: '700',
              letterSpacing: -0.6,
              color: '#fff',
              fontVariant: ['tabular-nums'],
            }}
          >
            {Math.round(scan.confidence)}
            <Text style={{ fontSize: u(17), fontWeight: '600' }}>%</Text>
          </Text>
        )}
      </LinearGradient>
    </View>
  );
}
