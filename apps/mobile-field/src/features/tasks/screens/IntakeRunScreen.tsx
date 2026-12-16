import { useI18n } from '@/i18n';
import { intlLocale } from '@smartcattle/i18n';
import { t } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import {
  ArrowRight,
  Check,
  ChevronRight,
  ChevronsUpDown,
  House,
  Play,
  ScanBarcode,
  ShieldAlert,
  Tag,
} from 'lucide-react-native';
import { useMemo, useRef, useState, type ComponentRef } from 'react';
import { Platform, Pressable, ScrollView, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { ApiError } from '@/api/errors';
import { formatClock } from '@/utils/formatClock';
import { intakeScanImageUrl, type IntakeLine } from '@/api/intake.api';
import {
  FooterBar,
  Group,
  GroupRow,
  GroupTitle,
  KeyboardAwareView,
  RunHeader,
  ScreenHeader,
} from '@/components/ui';
import {
  ConditionGroup,
  emptySet,
  MeasureGroup,
  SkinSetCapture,
  skinMissing,
  skinReady,
  useHealthSigns,
  type SkinSetDraft,
  type SkinSetPort,
} from '@/features/health';
import { useProtectedImage } from '@/hooks';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { PapersCard } from '../components/PapersCard';
import { TagScanner } from '../components/TagScanner';
import { WorkDataNotice } from '../components/WorkDataNotice';
import { BarnMenu, CowRow, Panel, type LocalPhotos } from '../components/IntakeParts';
import { useTaskRun } from '../hooks';
import {
  useFreeTags,
  useIntake,
  useIntakeTriage,
  usePhotographCow,
  usePlaceCloseUp,
  useRecordLine,
  useRemoveScan,
  useScanCow,
  useSetTag,
} from '../hooks/useIntake';
import { TagPanel } from '../components/TagPanel';
import {
  inRange,
  intakeHealthy,
  intakeMissing,
  intakeSet,
  setWhole,
  needsLook,
  nextOpen,
  progress,
  readNumber,
  writeNumber,
} from '../utils/intakeRun';

type Draft = {
  position: number;
  kg: string;
  temp: string;
  /** Khoẻ ticked; sent only with no sign of illness the server sees (intakeHealthy). */
  well: boolean;
  signs: string[];
  others: string[];
  barnId: string | null;
};
type Sheet = 'entered' | 'tags' | 'barn' | 'tag' | null;

/** The parts of a cow still missing, as the footer names them. */
const MISSING: Record<'temp' | 'kg' | 'condition', () => string> = {
  temp: () => t`Nhiệt`,
  kg: () => t`Cân`,
  condition: () => t`Tình trạng`,
};

const draftOf = (l: IntakeLine): Draft => ({
  position: l.position,
  kg: writeNumber(l.weightKg),
  temp: writeNumber(l.temperature),
  well: l.healthy === true,
  signs: l.signs,
  others: l.otherSigns,
  barnId: l.barnId,
});

/**
 * Nhập bò, cow by cow, in the form of Cập nhật thông số: THẺ TAI, SỐ ĐO, DA, TÌNH TRẠNG (Khoẻ locked by the signs of
 * illness the server sees) and CHUỒNG, the lists opening as sheets over it. Saving a cow without an AI scan opens the
 * camera; when every cow is in, the list and "Nộp cho chủ trại".
 */
export function IntakeRunScreen({ id }: { id: string }) {
  const { t } = useLingui();
  const { locale } = useI18n();
  const { u } = useDesign();
  const { task, spec, start, handIn, isLoading, isReadPaused, refetchRunData } = useTaskRun(id);
  const intake = useIntake(id);
  const signs = useHealthSigns();
  const record = useRecordLine(id);
  const scanCow = useScanCow(id);
  const photograph = usePhotographCow(id);
  const removeScan = useRemoveScan(id);
  const placeCloseUp = usePlaceCloseUp(id);
  const setTag = useSetTag(id);
  const [local, setLocal] = useState<LocalPhotos>({});
  const [chosen, setChosen] = useState<number | null>(null);
  const [draft, setDraft] = useState<Draft | null>(null);
  const [sheet, setSheet] = useState<Sheet>(null);
  // Each cow's skin set as it is taken here (sides, then close-ups pinned on them); a cow not touched yet reads the
  // server's photos.
  const [sets, setSets] = useState<Record<number, SkinSetDraft>>({});
  const [scanning, setScanning] = useState(false);
  // Reading the number off a tag a cow arrived with (not opening one of the intake's cows).
  const [readingTag, setReadingTag] = useState(false);
  const [tagError, setTagError] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [barnTop, setBarnTop] = useState(0);
  const body = useRef<ComponentRef<typeof View>>(null);

  const order = intake.data;
  const lines = useMemo(() => order?.lines ?? [], [order]);
  const p = progress(lines);
  const { done, total } = p;
  const remaining = total - done;
  const state = spec?.review?.state ?? 'OPEN';
  const open = state === 'OPEN' || state === 'RETURNED';
  const started = task?.status === 'IN_PROGRESS';
  const editable = open && started;
  const position = chosen ?? nextOpen(lines);
  const line = position == null ? null : (lines.find((l) => l.position === position) ?? null);
  const number = line ? line.position + 1 : null;
  const cowLabel = line?.earTagCode ?? t`con ${number}`;
  const d = line ? (draft?.position === line.position ? draft : draftOf(line)) : null;
  const freeTags = useFreeTags(sheet === 'tag');
  const kg = d ? readNumber(d.kg) : null;
  const temp = d ? readNumber(d.temp) : null;
  // What the server sees in the cow as it is typed (its AI scans with it): signs of illness lock Khoẻ.
  const triage = useIntakeTriage(
    id,
    line && d ? line.position : null,
    d
      ? { temperature: inRange('temp', temp) ? temp : null, signs: d.signs, otherSigns: d.others }
      : null,
  );
  const flagged = triage.data ? triage.data.signals.length > 0 : (line?.signals.length ?? 0) > 0;
  const labelOf = useMemo(() => new Map((signs.data ?? []).map((s) => [s.code, s])), [signs.data]);
  const orderBarn = order?.barns.find((b) => !b.isolation) ?? null;
  const barnOf = (bid: string | null) =>
    order?.barns.find((b) => b.id === (bid ?? orderBarn?.id)) ?? null;
  // BỘ ẢNH DA of the cow: as taken here, else as the server keeps it; its pictures taken here, else the server's.
  const serverPictures = useSetPictures(line?.scans ?? [], local);
  const picture = (sid: string | null) => (sid ? (local[sid] ?? serverPictures(sid)) : null);
  const set = line
    ? (sets[line.position] ?? intakeSet(line.scans, (sid) => local[sid] ?? ''))
    : emptySet();

  if (!task || !spec || !order)
    return (
      <View style={{ flex: 1, backgroundColor: colors.ground }}>
        <ScreenHeader
          compact
          title={t`Nhập bò`}
          back={() => (router.canGoBack() ? router.back() : router.replace('/home'))}
        />
        <ScrollView contentContainerStyle={{ flexGrow: 1, justifyContent: 'center' }}>
          <WorkDataNotice
            status={
              isReadPaused || intake.fetchStatus === 'paused'
                ? 'offline'
                : isLoading || intake.isFetching
                  ? 'loading'
                  : 'error'
            }
            onRetry={() => void Promise.all([refetchRunData(), intake.refetch()])}
          />
        </ScrollView>
      </View>
    );

  const change = (patch: Partial<Draft>) => d && setDraft({ ...d, ...patch });
  // Khoẻ ticked before the server saw a sign of illness comes off once it does.
  if (d && flagged && d.well) setDraft({ ...d, well: false });
  const go = (pos: number | null) => {
    setChosen(pos);
    setDraft(null);
    setSheet(null);
    setError(null);
  };
  const fail = (e: unknown) =>
    setError(
      e instanceof ApiError && e.status === 409
        ? t`Việc đã nộp hoặc chưa bắt đầu. Kéo lại rồi thử.`
        : e instanceof ApiError && e.status === 400
          ? t`Số liệu chưa hợp lệ, kiểm tra lại.`
          : t`Chưa lưu được. Kiểm tra mạng rồi thử lại.`,
    );

  const typed = d
    ? { temp: d.temp, kg: d.kg, well: d.well, signs: d.signs, others: d.others, flagged }
    : null;
  const missing = typed ? intakeMissing(typed) : [];
  const ready = !!typed && missing.length === 0 && !triage.pending;
  // The numbers and condition first (they are saved), then what the skin set still lacks.
  const lacking = [...missing.map((m) => MISSING[m]()), ...(line ? skinMissing(set) : [])].join(
    ' · ',
  );
  const fever = temp != null && temp >= 39.5;

  const changeSet = (f: (d: SkinSetDraft) => SkinSetDraft) => {
    if (!line) return;
    const at = line.position;
    const from = intakeSet(line.scans, (sid) => local[sid] ?? '');
    setSets((all) => ({ ...all, [at]: f(all[at] ?? from) }));
  };
  // How the intake keeps a cow's set: each side once (taken again, the one before goes first), each close-up read as it
  // goes up; one the AI suspects is placed on the server (again, while the work is open).
  const port: SkinSetPort = {
    side: async (side, photo) => {
      const kept = await photograph.mutateAsync({
        position: line!.position,
        uri: photo.uri,
        angle: side,
      });
      setLocal((all) => ({ ...all, [kept.id]: photo.uri }));
      return { id: kept.id };
    },
    dropSide: async (shot) => {
      if (shot.id) await removeScan.mutateAsync({ position: line!.position, scanId: shot.id });
    },
    closeUp: async (photo) => {
      const scan = await scanCow.mutateAsync({ position: line!.position, uri: photo.uri });
      setLocal((all) => ({ ...all, [scan.id]: photo.uri }));
      return { id: scan.id, label: scan.label, confidence: scan.confidence };
    },
    place: async (shot, side, pin) => {
      await placeCloseUp.mutateAsync({ position: line!.position, scanId: shot.id!, side, pin });
    },
    dropCloseUp: async (shot) => {
      if (shot.id) await removeScan.mutateAsync({ position: line!.position, scanId: shot.id });
    },
  };
  const size = (photo: { width: number; height: number }) =>
    photo.width && photo.height ? { width: photo.width, height: photo.height } : {};

  const save = async () => {
    if (!line || !d || !ready) return;
    setBusy(true);
    setError(null);
    try {
      await record.mutateAsync({
        position: line.position,
        body: {
          weightKg: kg!,
          temperature: temp!,
          healthy: intakeHealthy(typed!)!,
          signs: d.signs,
          otherSigns: d.others,
          barnId: d.barnId ?? orderBarn?.id ?? null,
        },
      });
      // Saved with its skin set whole, the run moves on; else the set is finished first.
      if (skinReady(set))
        go(
          nextOpen(
            lines.map((l) => (l.position === line.position ? { ...l, recordedAt: 'now' } : l)),
            line.position,
          ),
        );
    } catch (e) {
      fail(e);
    } finally {
      setBusy(false);
    }
  };

  const finish = async () => {
    setBusy(true);
    setError(null);
    try {
      await handIn(null);
      router.replace({ pathname: '/task/[id]', params: { id } });
    } catch {
      setError(
        t`Chưa nộp được. Mỗi con cần số thẻ, đủ số liệu và đủ bộ ảnh da (4 mặt, 2 ảnh cận).`,
      );
    } finally {
      setBusy(false);
    }
  };

  // The barn menu opens under the pressed row, measured from the body it is drawn over.
  const openBarn = (pageY: number) => {
    body.current?.measureInWindow((_, by) => {
      setBarnTop(pageY - by + u(22));
      setSheet('barn');
    });
  };

  const barn = barnOf(d?.barnId ?? null);
  const saveTag = async (source: 'ON_COW' | 'STOCK', code: string) => {
    if (!line) return;
    setTagError(null);
    try {
      await setTag.mutateAsync({ position: line.position, source, code });
      setSheet(null);
    } catch (e) {
      setTagError(
        e instanceof ApiError && e.status === 409
          ? source === 'STOCK'
            ? t`Thẻ kho này vừa được dùng. Thử lại.`
            : t`Trại đã có số thẻ này, hoặc một con khác đang mang số này.`
          : e instanceof ApiError && e.status === 400
            ? t`Số thẻ chưa hợp lệ.`
            : t`Chưa lưu được. Kiểm tra mạng rồi thử lại.`,
      );
    }
  };
  const ordered = [...lines]
    .filter((l) => l.recordedAt != null)
    .sort((a, b) => Number(needsLook(b)) - Number(needsLook(a)));

  const sub = [order.barnName, order.source].filter(Boolean).join(' · ');
  const progressRow = (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t`Xem ${done} con đã nhập`}
      onPress={() => setSheet('entered')}
      style={{
        flexDirection: 'row',
        alignItems: 'center',
        gap: u(12),
        marginHorizontal: u(8),
        paddingHorizontal: u(8),
        paddingVertical: u(6),
      }}
    >
      <View style={{ flex: 1 }} />
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ fontSize: u(15), fontWeight: '600', color: p.full ? colors.brandInk : colors.ink }}
      >
        {done}
        <Text style={{ color: colors.faint }}>{`/${total}`}</Text>
      </Text>
      {p.full ? (
        <View
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(4),
            height: u(26),
            paddingHorizontal: u(8),
            borderRadius: u(7),
            backgroundColor: state === 'RETURNED' ? colors.dangerSoft : colors.brandSoft,
          }}
        >
          <Tag size={u(13)} color={state === 'RETURNED' ? colors.danger : colors.brandInk} />
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              fontSize: u(12),
              fontWeight: '600',
              color: state === 'RETURNED' ? colors.danger : colors.brandInk,
            }}
          >
            {state === 'RETURNED' ? t`Không đạt` : t`Hết thẻ`}
          </Text>
        </View>
      ) : (
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(2) }}>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(13), fontWeight: '600', color: colors.brandInk }}
          >
            {t`Đã nhập`}
          </Text>
          <ChevronRight size={u(14)} color={colors.brandInk} strokeWidth={2.4} />
        </View>
      )}
    </Pressable>
  );

  const pill = (text: string, color: string) => (
    <Pressable
      accessibilityRole="button"
      disabled={!editable}
      onPress={(e) => openBarn(e.nativeEvent.pageY)}
      style={{
        flexDirection: 'row',
        alignItems: 'center',
        gap: u(6),
        height: u(32),
        maxWidth: u(170),
        paddingLeft: u(12),
        paddingRight: u(8),
        borderRadius: u(8),
        backgroundColor: colors.fill,
      }}
    >
      <Text
        numberOfLines={1}
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ flexShrink: 1, fontSize: u(15), fontWeight: '600', color }}
      >
        {text}
      </Text>
      <ChevronsUpDown size={u(14)} color={colors.inkMuted} />
    </Pressable>
  );

  const panelTop = u(40);
  // Quét thẻ: the camera reads the tag's printed code and opens that cow.
  const scanButton = (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t`Quét thẻ tai`}
      disabled={!editable}
      onPress={() => setScanning(true)}
      style={{
        width: u(52),
        height: u(52),
        borderRadius: u(14),
        backgroundColor: colors.fill,
        alignItems: 'center',
        justifyContent: 'center',
      }}
    >
      <ScanBarcode size={u(22)} color={colors.ink} />
    </Pressable>
  );
  const onTag = (code: string) => {
    const found = lines.find((l) => l.earTagCode === code);
    if (found) go(found.position);
  };
  const footer = !open ? (
    <FooterBar
      safeBottom={false}
      label={t`Đã nộp`}
      icon={Check}
      onPress={() => router.replace({ pathname: '/task/[id]', params: { id } })}
    />
  ) : !started ? (
    <FooterBar
      safeBottom={false}
      label={t`Bắt đầu`}
      icon={Play}
      onPress={() => task && void start(task)}
      disabled={!task}
      note={error}
    />
  ) : line ? (
    <FooterBar
      safeBottom={false}
      label={t`Lưu`}
      icon={ArrowRight}
      tone={fever ? 'danger' : 'brand'}
      leading={scanButton}
      onPress={() => void save()}
      disabled={!ready || busy}
      loading={busy}
      note={error ?? (lacking ? t`Còn thiếu: ${lacking}` : null)}
    />
  ) : (
    <FooterBar
      safeBottom={false}
      label={state === 'RETURNED' ? t`Nộp lại cho chủ trại` : t`Nộp cho chủ trại`}
      icon={ArrowRight}
      onPress={() => void finish()}
      disabled={!p.full || busy}
      loading={busy}
      note={error}
    />
  );

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <View ref={body} style={{ flex: 1 }}>
        <SafeAreaView edges={['top', 'left', 'right']}>
          <RunHeader
            caption={[t`Nhập bò`, formatClock(task?.scheduledAt), sub].filter(Boolean).join(' · ')}
            title={task?.title ?? t`Nhập bò`}
            at={1}
            total={1}
            onBack={() => (router.canGoBack() ? router.back() : router.replace('/home'))}
          />
        </SafeAreaView>
        {progressRow}

        {line && d ? (
          <KeyboardAwareView style={{ flex: 1 }}>
            <ScrollView
              keyboardShouldPersistTaps="handled"
              keyboardDismissMode={Platform.OS === 'ios' ? 'interactive' : 'on-drag'}
              contentContainerStyle={{ paddingHorizontal: u(16), paddingBottom: u(24), gap: u(18) }}
            >
              <View>
                <GroupTitle>{t`THẺ TAI`}</GroupTitle>
                <Group>
                  <GroupRow
                    icon={Tag}
                    tone="brand"
                    title={line.earTagCode ?? t`Chưa có số`}
                    sub={t`con ${number}`}
                    chevron={false}
                    right={
                      <Pressable
                        accessibilityRole="button"
                        onPress={() => setSheet('tags')}
                        hitSlop={8}
                        style={{
                          height: u(32),
                          paddingHorizontal: u(12),
                          borderRadius: u(8),
                          justifyContent: 'center',
                          backgroundColor: colors.fill,
                        }}
                      >
                        <Text
                          maxFontSizeMultiplier={MAX_SCALE}
                          style={{ fontSize: u(15), fontWeight: '600', color: colors.ink }}
                        >
                          {t`Đổi thẻ`}
                        </Text>
                      </Pressable>
                    }
                  />
                  {/* A cow left to arrive with its own tag: its number is set here (read off it, or a stock tag). */}
                  {line.tagOpen && editable ? (
                    <GroupRow
                      icon={ScanBarcode}
                      title={line.earTagCode ? t`Đổi số thẻ` : t`Gắn số thẻ`}
                      onPress={() => {
                        setTagError(null);
                        setSheet('tag');
                      }}
                    />
                  ) : null}
                </Group>
              </View>

              <MeasureGroup
                tempText={d.temp}
                onTemp={(v) => change({ temp: v })}
                kgText={d.kg}
                onKg={(v) => change({ kg: v })}
                disabled={!editable}
              />

              <SkinSetCapture
                set={set}
                onChange={changeSet}
                port={port}
                disabled={!editable || busy}
                pictureOf={(shot) =>
                  picture(shot.id) ? { uri: picture(shot.id)!, ...size(shot.photo) } : null
                }
                uriOf={(shot) => picture(shot.id)}
              />

              <ConditionGroup
                signs={signs.data ?? []}
                value={{ well: d.well, signs: d.signs, extra: d.others }}
                onChange={(c) => {
                  // A sign that spreads takes the cow to isolation at once, when there is room.
                  const spreads = c.signs.some((x) => labelOf.get(x)?.contagious);
                  const iso = order.barns.find((b) => b.isolation && b.free > 0);
                  const toIso = spreads && iso && !barnOf(d.barnId)?.isolation ? iso.id : d.barnId;
                  change({ well: c.well, signs: c.signs, others: c.extra, barnId: toIso });
                }}
                maxExtra={5}
                flagged={flagged}
                disabled={!editable}
              />

              <View>
                <GroupTitle>{t`CHUỒNG`}</GroupTitle>
                <Group>
                  <GroupRow
                    icon={barn?.isolation ? ShieldAlert : House}
                    tone={barn?.isolation ? 'danger' : 'plain'}
                    title={barn?.isolation ? t`Cách ly` : (barn?.name ?? '—')}
                    chevron={false}
                    right={pill(t`Đổi`, barn?.isolation ? colors.danger : colors.ink)}
                  />
                </Group>
              </View>
            </ScrollView>
          </KeyboardAwareView>
        ) : (
          <ScrollView
            contentContainerStyle={{ paddingHorizontal: u(16), paddingBottom: u(16), gap: u(12) }}
          >
            {spec.review?.decisionNote && state === 'RETURNED' ? (
              <View
                style={{
                  flexDirection: 'row',
                  gap: u(10),
                  paddingVertical: u(10),
                  borderTopWidth: 1,
                  borderBottomWidth: 1,
                  borderColor: colors.line,
                }}
              >
                <View
                  style={{
                    width: u(32),
                    height: u(32),
                    borderRadius: u(16),
                    backgroundColor: colors.ink,
                    alignItems: 'center',
                    justifyContent: 'center',
                  }}
                >
                  <ShieldAlert size={u(15)} color="#fff" />
                </View>
                <View style={{ flex: 1, gap: u(2) }}>
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{ fontSize: u(12), color: colors.inkMuted }}
                  >
                    {t`Chủ trại · không đạt`}
                  </Text>
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{ fontSize: u(15), lineHeight: u(20), color: colors.ink }}
                  >
                    {spec.review.decisionNote}
                  </Text>
                </View>
              </View>
            ) : (
              <View
                style={{
                  flexDirection: 'row',
                  paddingVertical: u(8),
                  borderTopWidth: 1,
                  borderBottomWidth: 1,
                  borderColor: colors.line,
                }}
              >
                {[
                  [
                    new Intl.NumberFormat(intlLocale(locale)).format(
                      Math.round(lines.reduce((a, l) => a + (l.weightKg ?? 0), 0)),
                    ),
                    t`kg tổng`,
                  ],
                  [
                    lines.length
                      ? `${Math.round(lines.reduce((a, l) => a + (l.weightKg ?? 0), 0) / lines.length)}`
                      : '—',
                    t`kg mỗi con`,
                  ],
                  [`${p.look}`, t`cần để ý`],
                ].map(([value, label], i) => (
                  <View
                    key={label}
                    style={{
                      flex: 1,
                      paddingLeft: i ? u(14) : u(2),
                      borderLeftWidth: i ? 1 : 0,
                      borderLeftColor: colors.line,
                    }}
                  >
                    <Text
                      maxFontSizeMultiplier={MAX_SCALE}
                      style={{
                        fontSize: u(17),
                        fontWeight: '600',
                        color: i === 2 && p.look > 0 ? colors.danger : colors.ink,
                      }}
                    >
                      {value}
                    </Text>
                    <Text
                      maxFontSizeMultiplier={MAX_SCALE}
                      style={{ fontSize: u(12), color: colors.inkMuted }}
                    >
                      {label}
                    </Text>
                  </View>
                ))}
              </View>
            )}
            <PapersCard taskId={id} editable={editable} />
            <View style={{ borderRadius: u(14), backgroundColor: colors.fill, overflow: 'hidden' }}>
              {ordered.map((l, i) => (
                <CowRow
                  key={l.position}
                  line={l}
                  local={local}
                  first={i === 0}
                  onPress={() => open && go(l.position)}
                />
              ))}
            </View>
          </ScrollView>
        )}

        {sheet === 'entered' ? (
          <Panel
            top={panelTop}
            title={t`Đã nhập ${done}/${total}`}
            onClose={() => setSheet(null)}
            footer={
              line ? (
                <Pressable
                  accessibilityRole="button"
                  onPress={() => setSheet(null)}
                  style={{
                    minHeight: Math.max(48, u(50)),
                    paddingVertical: u(8),
                    paddingHorizontal: u(12),
                    borderRadius: u(14),
                    backgroundColor: colors.forest,
                    flexDirection: 'row',
                    alignItems: 'center',
                    justifyContent: 'center',
                    gap: u(8),
                  }}
                >
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{
                      flexShrink: 1,
                      textAlign: 'center',
                      color: '#fff',
                      fontSize: u(17),
                      fontWeight: '600',
                    }}
                  >
                    {t`Tiếp tục · ${cowLabel}`}
                  </Text>
                  <ArrowRight size={u(18)} color="#fff" />
                </Pressable>
              ) : null
            }
          >
            <ScrollView
              contentContainerStyle={{ paddingHorizontal: u(16), paddingBottom: u(16), gap: u(14) }}
            >
              <View
                style={{ borderRadius: u(14), backgroundColor: colors.fill, overflow: 'hidden' }}
              >
                {ordered.map((l, i) => (
                  <CowRow
                    key={l.position}
                    line={l}
                    local={local}
                    first={i === 0}
                    onPress={() => open && go(l.position)}
                  />
                ))}
              </View>
              {remaining > 0 ? (
                <View style={{ gap: u(8) }}>
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{
                      paddingHorizontal: u(4),
                      fontSize: u(13),
                      fontWeight: '400',
                      color: colors.inkMuted,
                    }}
                  >
                    {t`Còn ${remaining} thẻ`}
                  </Text>
                  <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: u(6) }}>
                    {lines
                      .filter((l) => !(l.recordedAt && setWhole(l.scans)))
                      .map((l) => (
                        <Pressable
                          key={l.position}
                          accessibilityRole="button"
                          onPress={() => open && go(l.position)}
                          style={{
                            height: u(30),
                            paddingHorizontal: u(10),
                            borderRadius: u(8),
                            justifyContent: 'center',
                            backgroundColor:
                              l.position === position ? colors.brandSoft : colors.fill,
                          }}
                        >
                          <Text
                            maxFontSizeMultiplier={MAX_SCALE}
                            style={{
                              fontSize: u(13),
                              fontWeight: '600',
                              color: l.position === position ? colors.brandInk : colors.inkMuted,
                            }}
                          >
                            {l.earTagCode ?? t`Chưa có số`}
                          </Text>
                        </Pressable>
                      ))}
                  </View>
                </View>
              ) : null}
            </ScrollView>
          </Panel>
        ) : null}

        {sheet === 'tags' ? (
          <Panel
            top={panelTop}
            title={t`Thẻ tai của phiếu`}
            aside={
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(15), color: colors.inkMuted }}
              >{t`còn ${remaining} / ${total}`}</Text>
            }
            footer={
              <Pressable
                accessibilityRole="button"
                onPress={() => {
                  setSheet(null);
                  setScanning(true);
                }}
                style={{
                  height: u(50),
                  borderRadius: u(14),
                  backgroundColor: colors.fill,
                  flexDirection: 'row',
                  alignItems: 'center',
                  justifyContent: 'center',
                  gap: u(8),
                }}
              >
                <ScanBarcode size={u(20)} color={colors.ink} />
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{ fontSize: u(15), fontWeight: '600', color: colors.ink }}
                >
                  {t`Quét thẻ trên tai`}
                </Text>
              </Pressable>
            }
            onClose={() => setSheet(null)}
          >
            <ScrollView
              contentContainerStyle={{
                paddingHorizontal: u(16),
                paddingBottom: u(16),
                flexDirection: 'row',
                flexWrap: 'wrap',
                gap: u(8),
              }}
            >
              {lines.map((l) => {
                const done = !!l.recordedAt && setWhole(l.scans);
                const on = l.position === position;
                return (
                  <Pressable
                    key={l.position}
                    accessibilityRole="button"
                    accessibilityState={{ selected: on }}
                    onPress={() => go(l.position)}
                    style={{
                      width: '31.5%',
                      height: u(56),
                      borderRadius: u(14),
                      alignItems: 'center',
                      justifyContent: 'center',
                      gap: u(2),
                      backgroundColor: on ? colors.brand : colors.fill,
                    }}
                  >
                    <Text
                      maxFontSizeMultiplier={MAX_SCALE}
                      style={{
                        fontSize: u(15),
                        fontWeight: '600',
                        color: on ? '#fff' : done ? colors.faint : colors.ink,
                      }}
                    >
                      {l.earTagCode ?? t`Chưa có số`}
                    </Text>
                    <Text
                      maxFontSizeMultiplier={MAX_SCALE}
                      style={{
                        fontSize: u(11),
                        fontWeight: '400',
                        color: on ? '#fff' : colors.inkMuted,
                      }}
                    >
                      {on
                        ? t`đang nhập`
                        : done
                          ? t`✓ đã nhập`
                          : l.recordedAt
                            ? t`thiếu ảnh da`
                            : t`trống`}
                    </Text>
                  </Pressable>
                );
              })}
            </ScrollView>
          </Panel>
        ) : null}

        {sheet === 'barn' && d ? (
          <BarnMenu
            top={barnTop}
            barns={order.barns}
            lotName={order.lotName ?? order.newLotName}
            selected={barn?.id ?? null}
            onPick={(bid) => {
              change({ barnId: bid });
              setSheet(null);
            }}
            onClose={() => setSheet(null)}
          />
        ) : null}

        {sheet === 'tag' && line ? (
          <TagPanel
            top={panelTop}
            current={line.earTagCode}
            freeCode={freeTags.data?.[0] ?? null}
            busy={setTag.isPending || !editable}
            error={tagError}
            onSave={(source, code) => void saveTag(source, code)}
            onScan={() => setReadingTag(true)}
            onClose={() => setSheet(null)}
          />
        ) : null}
      </View>
      {footer}
      <TagScanner
        open={scanning}
        codes={lines.flatMap((l) => (l.earTagCode ? [l.earTagCode] : []))}
        onFound={onTag}
        onClose={() => setScanning(false)}
      />
      <TagScanner
        open={readingTag}
        onFound={(code) => void saveTag('ON_COW', code)}
        onClose={() => setReadingTag(false)}
      />
    </View>
  );
}

/** The server's pictures of a cow's set (six at most, one hook each), for photos not taken on this phone. */
function useSetPictures(
  scans: { id: string; angle?: string | null; side?: string | null }[],
  local: LocalPhotos,
) {
  const ids = scans.filter((s) => s.angle || s.side).map((s) => s.id);
  const url = (i: number) => (ids[i] && !local[ids[i]] ? intakeScanImageUrl(ids[i], 480) : null);
  const got = [
    useProtectedImage(url(0)),
    useProtectedImage(url(1)),
    useProtectedImage(url(2)),
    useProtectedImage(url(3)),
    useProtectedImage(url(4)),
    useProtectedImage(url(5)),
  ];
  return (sid: string) => got[ids.indexOf(sid)]?.uri ?? null;
}
