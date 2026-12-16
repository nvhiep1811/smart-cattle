import { useLingui } from '@lingui/react/macro';
import { shortDate } from '@/i18n/fieldDate';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import {
  ArrowRight,
  Check,
  ScanBarcode,
  SearchX,
  SkipForward,
  TriangleAlert,
  Truck,
  type LucideIcon,
} from 'lucide-react-native';
import { useMemo, useState } from 'react';
import { ActivityIndicator, FlatList, Pressable, Text, View } from 'react-native';
import { ApiError } from '@/api/errors';
import type { TaskTarget } from '@/api/acceptance.api';
import { FooterBar, Rows, RunHeader, Segmented, ValueRow, type ValueTone } from '@/components/ui';
import { colors } from '@/theme/colors';
import { formatClock } from '@/utils/formatClock';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { CowCardHead } from '../components/CowCardHead';
import { LastSkinStrip } from '../components/LastSkinStrip';
import { SkipSheet, type SkipReason } from '../components/SkipSheet';
import { TagScanner } from '../components/TagScanner';
import { useTaskRun } from '../hooks';
import { useLastCheck, useRecordTarget, useTargets } from '../hooks/useTargets';
import {
  byTag,
  checkState,
  clock,
  measured,
  outcomeOf,
  saleSplit,
  type CheckKind,
  type CheckTab,
} from '../utils/checkRun';
import { barnName } from '../utils/month';

const GAP = 8;

/** "11/11" of a local business time. */
const day = (at: string) => shortDate(at.slice(8, 10), at.slice(5, 7));
/** Whole days from then to now. */
const daysAgo = (at: string) =>
  Math.max(0, Math.floor((Date.now() - new Date(at).getTime()) / 86_400_000));

/**
 * Kiểm tra đàn, or Cập nhật thông số given for some cows or a lot (design: Kiểm tra đàn, hướng A): the cow on the card
 * with its last numbers and skin set, one list under it, the one action pinned at the bottom. Cows go in their order,
 * but the one standing in front of the worker can be taken first (tapped in the list, or its tag scanned). A cow
 * looked over is Ổn with one tap; one showing signs gets its Cập nhật thông số (the same form, its readings this
 * cow's of the work); one not found is skipped with a note for the owner. Every cow in, the work is handed in.
 * Cân & giao bò goes the same way: each cow's full readings, then Lên xe (a cow whose readings show nothing goes on the
 * truck at that time; one showing signs is held back), or Không thấy / Giữ lại with why. No money is shown here.
 */
export function CheckRunScreen({
  id,
  kind,
}: {
  id: string;
  /** Tắm and Cắt móng go on PhotoRunScreen. */
  kind: Exclude<CheckKind, 'bath' | 'hoof'>;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const { task, spec, start, handIn } = useTaskRun(id);
  const targets = useTargets(id);
  const record = useRecordTarget(id);
  const [pick, setPick] = useState<string | null>(null);
  const [tab, setTab] = useState<CheckTab>('left');
  const [skipping, setSkipping] = useState(false);
  const [scanning, setScanning] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const list = useMemo(() => targets.data ?? [], [targets.data]);
  const s = useMemo(() => checkState(list, pick), [list, pick]);
  const last = useLastCheck(s.current?.cattleId ?? null);
  const herd = kind === 'herdcheck';
  const sale = kind === 'sell';
  const started = task?.status === 'IN_PROGRESS';
  const state = spec?.review?.state ?? 'OPEN';
  const open = state === 'OPEN' || state === 'RETURNED';
  const place = barnName(task?.description) ?? barnName(task?.title) ?? null;

  if (targets.isLoading || !spec || !task)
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

  const reasons: SkipReason[] = sale
    ? [
        { key: 'NOT_FOUND', title: t`Không thấy con này` },
        { key: 'OTHER', title: t`Giữ lại` },
        { key: 'OTHER', title: t`Lý do khác` },
      ]
    : herd
      ? [
          { key: 'NOT_FOUND', title: t`Không có ở chuồng` },
          { key: 'NOT_FOUND', title: t`Lạc sang chuồng khác` },
          { key: 'NOT_FOUND', title: t`Lý do khác` },
        ]
      : [
          { key: 'NOT_FOUND', title: t`Không thấy con này` },
          { key: 'SICK', title: t`Đang ốm, không làm được` },
          { key: 'OTHER', title: t`Lý do khác` },
        ];

  const fail = (e: unknown) =>
    setError(
      e instanceof ApiError && e.status === 409
        ? t`Con này đã ghi, hoặc việc chưa bắt đầu. Kéo lại danh sách.`
        : t`Chưa lưu được. Kiểm tra mạng rồi thử lại.`,
    );

  const fine = async () => {
    if (!s.current) return;
    setError(null);
    try {
      await record.mutateAsync({ cattleId: s.current.cattleId, body: { ok: true } });
      setPick(null);
    } catch (e) {
      fail(e);
    }
  };
  const skip = async (skipped: SkipReason['key'], note: string) => {
    if (!s.current) return;
    setError(null);
    try {
      await record.mutateAsync({ cattleId: s.current.cattleId, body: { skipped, note } });
      setSkipping(false);
      setPick(null);
    } catch (e) {
      fail(e);
    }
  };
  // The cow's readings in the one Cập nhật thông số form; sent, the cow is done and the list comes back with it.
  const readings = () => {
    if (!s.current) return;
    setPick(null);
    router.push({
      pathname: '/readings/[id]',
      params: {
        id: s.current.cattleId,
        code: s.current.code,
        forTaskId: id,
        ...(sale ? { sale: '1' } : {}),
        ...(place ? { barn: place } : {}),
      },
    });
  };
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
  const found = (code: string) => {
    setScanning(false);
    const hit = byTag(list, code);
    if (!hit) setError(t`Thẻ ${code} không có trong việc này.`);
    else if (!hit.left) setError(t`${code} đã ghi rồi.`);
    else {
      setError(null);
      setPick(hit.cow.cattleId);
    }
  };

  const total = s.total;
  const kindName = sale ? t`Cân & giao bò` : herd ? t`Kiểm tra đàn` : t`Cập nhật thông số`;
  // Every cow in: the list says what became of each, over Nộp (no screen of its own).
  const reviewing = !s.current && total > 0;
  const looked = list.filter((c) => c.doneAt);
  // Cân & giao bò: the cows on the truck, and those held back (signs, kept back, not found).
  const split = saleSplit(s.done);
  const shownList =
    tab === 'left'
      ? s.rest
      : tab === 'done'
        ? sale
          ? split.boarded
          : s.done
        : sale
          ? split.held
          : s.skipped;
  const check = last.data ?? null;
  const ago = check ? daysAgo(check.at) : 0;
  const lastWords = check
    ? (() => {
        const numbers = measured(check.temperature, check.weightKg);

        return numbers ? t`Lần trước ${numbers} · ${ago} ngày` : t`Lần trước · ${ago} ngày`;
      })()
    : last.isLoading
      ? ''
      : t`Chưa có lần kiểm tra nào trong hồ sơ`;
  const setDay = check ? day(check.at) : '';
  const lsd = check?.shots.some((x) => x.label === 'LSD') ?? false;
  const hasAi = check?.shots.some((x) => x.kind === 'AI') ?? false;

  // Not done (not found, kept back, skipped): a square in the footer beside scan, never a row under the card.
  const notDone = (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={herd || sale ? t`Không thấy` : t`Bỏ qua`}
      onPress={() => setSkipping(true)}
      style={{
        width: Math.max(52, u(52)),
        height: Math.max(52, u(52)),
        borderRadius: u(14),
        backgroundColor: colors.fill,
        alignItems: 'center',
        justifyContent: 'center',
      }}
    >
      {herd || sale ? (
        <SearchX size={u(22)} strokeWidth={2} color={colors.ink} />
      ) : (
        <SkipForward size={u(22)} strokeWidth={2} color={colors.ink} />
      )}
    </Pressable>
  );
  const scan = (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t`Quét thẻ tai`}
      onPress={() => setScanning(true)}
      style={{
        width: Math.max(52, u(52)),
        height: Math.max(52, u(52)),
        borderRadius: u(14),
        backgroundColor: colors.fill,
        alignItems: 'center',
        justifyContent: 'center',
      }}
    >
      <ScanBarcode size={u(22)} strokeWidth={2} color={colors.ink} />
    </Pressable>
  );

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <RunHeader
        caption={[kindName, formatClock(task.scheduledAt), place].filter(Boolean).join(' · ')}
        title={kindName}
        at={1}
        total={1}
        onBack={() => (router.canGoBack() ? router.back() : router.replace('/home'))}
      />

      {s.current ? (
        <View
          style={{
            flexShrink: 0,
            marginHorizontal: u(16),
            marginTop: u(4),
            padding: u(12),
            borderRadius: u(20),
            backgroundColor: colors.fill,
            gap: u(10),
          }}
        >
          {/* The cow being done: everything about it in this one card (the bar above counts the work's one step). */}
          <CowCardHead
            code={s.current.code}
            nth={list.findIndex((c) => c.cattleId === s.current!.cattleId) + 1}
            total={total}
          />
          <Rows tone="white">
            <ValueRow
              label={t`Nhiệt`}
              value={check?.temperature != null ? measured(check.temperature, null) : '—'}
              tone="muted"
            />
            <ValueRow
              label={t`Cân`}
              value={check?.weightKg != null ? measured(null, check.weightKg) : '—'}
              tone="muted"
            />
            <ValueRow
              label={t`Lần trước`}
              value={check ? t`${ago} ngày` : lastWords ? '—' : ''}
              tone="muted"
            />
          </Rows>
          {check && check.shots.length > 0 ? (
            <View style={{ gap: u(6) }}>
              <View style={{ flexDirection: 'row', alignItems: 'center' }}>
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{ flex: 1, fontSize: u(13), color: colors.inkMuted }}
                >
                  {t`Bộ ảnh da · ${setDay}`}
                </Text>
                {hasAi ? (
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{
                      fontSize: u(13),
                      fontWeight: '600',
                      color: lsd ? colors.danger : colors.brandInk,
                    }}
                  >
                    {lsd ? t`AI nghi nốt` : t`AI không thấy nốt`}
                  </Text>
                ) : null}
              </View>
              <LastSkinStrip shots={check.shots} code={s.current.code} gap={u(GAP)} />
            </View>
          ) : null}
          {open && started ? (
            <View style={{ flexDirection: 'row', gap: u(GAP) }}>
              {herd || sale ? (
                <Tile
                  icon={TriangleAlert}
                  tint={colors.warning}
                  label={t`Có dấu hiệu`}
                  onPress={readings}
                />
              ) : null}
            </View>
          ) : null}
        </View>
      ) : total === 0 ? (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ margin: u(16), fontSize: u(15), color: colors.inkMuted, textAlign: 'center' }}
        >
          {t`Việc này chưa có danh sách bò`}
        </Text>
      ) : null}

      <View style={{ flex: 1, paddingHorizontal: u(16), paddingTop: u(10), gap: u(10) }}>
        {reviewing ? (
          <FlatList
            data={looked}
            keyExtractor={(x) => x.cattleId}
            style={{ borderRadius: u(16), backgroundColor: colors.fill, flexGrow: 0 }}
            ItemSeparatorComponent={Hairline}
            showsVerticalScrollIndicator={false}
            renderItem={({ item }) => <Row item={item} herd={herd} sale={sale} next={false} />}
          />
        ) : null}
        {reviewing ? null : (
          <>
            <Segmented
              label={t`Danh sách bò`}
              value={tab}
              onChange={setTab}
              options={[
                { key: 'left', label: t`Còn`, count: s.left.length },
                {
                  key: 'done',
                  label: t`Xong`,
                  count: sale ? split.boarded.length : s.done.length,
                },
                {
                  key: 'skipped',
                  label: t`Bỏ qua`,
                  count: sale ? split.held.length : s.skipped.length,
                },
              ]}
            />
            <FlatList
              data={shownList}
              keyExtractor={(x) => x.cattleId}
              style={{ borderRadius: u(16), backgroundColor: colors.fill, flexGrow: 0 }}
              ItemSeparatorComponent={Hairline}
              showsVerticalScrollIndicator={false}
              renderItem={({ item }) => (
                <Row
                  item={item}
                  herd={herd}
                  sale={sale}
                  next={item.cattleId === s.next?.cattleId}
                  onPick={
                    !item.doneAt && open && started ? () => setPick(item.cattleId) : undefined
                  }
                />
              )}
            />
          </>
        )}
      </View>

      {open && !started ? (
        <FooterBar
          safeBottom={false}
          label={t`Bắt đầu làm`}
          onPress={() => void start(task)}
          note={error}
        />
      ) : open && s.current ? (
        <FooterBar
          safeBottom={false}
          label={herd ? t`Ổn` : sale ? t`Lên xe` : t`Làm`}
          icon={herd ? Check : sale ? Truck : ArrowRight}
          onPress={() => (herd ? void fine() : readings())}
          loading={record.isPending}
          note={error}
          leading={
            <>
              {scan}
              {notDone}
            </>
          }
        />
      ) : (
        <FooterBar
          safeBottom={false}
          label={open ? t`Nộp` : t`Xem việc`}
          icon={Check}
          onPress={() =>
            open ? void finish() : router.replace({ pathname: '/task/[id]', params: { id } })
          }
          loading={busy}
          disabled={open && total === 0}
          note={error}
        />
      )}

      <SkipSheet
        key={s.current?.cattleId ?? 'none'}
        open={skipping}
        title={herd ? t`Không thấy` : sale ? t`Không lên xe` : t`Bỏ qua`}
        code={s.current?.code ?? ''}
        reasons={reasons}
        saving={record.isPending}
        error={skipping ? error : null}
        onSave={(skipped, note) => void skip(skipped, note)}
        onClose={() => setSkipping(false)}
      />
      <TagScanner
        open={scanning}
        codes={list.map((x) => x.code)}
        onFound={found}
        onClose={() => setScanning(false)}
      />
    </View>
  );
}

/** The hairline between two rows of a list panel, edge to edge. */
function Hairline() {
  return <View style={{ height: 1, backgroundColor: colors.line }} />;
}

/** One of the card's two choices besides the footer's: a white square with its icon over its word. */
function Tile({
  icon: Icon,
  tint,
  label,
  onPress,
}: {
  icon: LucideIcon;
  tint: string;
  label: string;
  onPress: () => void;
}) {
  const { u } = useDesign();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      onPress={onPress}
      // NativeWind wraps every Pressable on native and drops a function style; opt out.
      cssInterop={false}
      style={({ pressed }) => ({
        flex: 1,
        height: u(64),
        borderRadius: u(14),
        backgroundColor: pressed ? colors.line : colors.surface,
        alignItems: 'center',
        justifyContent: 'center',
        gap: u(4),
      })}
    >
      <Icon size={u(22)} strokeWidth={2} color={tint} />
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ fontSize: u(15), fontWeight: '600', color: colors.ink }}
      >
        {label}
      </Text>
    </Pressable>
  );
}

/** A cow of the list: left ones open on the card when tapped; done ones say what became of them. */
function Row({
  item,
  herd,
  sale,
  next,
  onPick,
}: {
  item: TaskTarget;
  herd: boolean;
  /** Cân & giao bò: a cow done is on the truck or held back. */
  sale?: boolean;
  next: boolean;
  onPick?: () => void;
}) {
  const { t } = useLingui();
  const outcome = outcomeOf(item);
  const numbers = measured(item.lastTemperature, item.lastWeightKg);
  const boardedAt = item.boardedAt ? clock(item.boardedAt) : '';
  const sub =
    outcome === 'boarded'
      ? boardedAt
      : outcome === 'skipped'
        ? (item.note ?? '')
        : outcome === 'sent'
          ? sale
            ? t`Có dấu hiệu · chờ duyệt`
            : t`Cập nhật thông số đã gửi`
          : numbers
            ? numbers
            : '';
  const word =
    outcome === 'boarded'
      ? { text: t`Lên xe`, color: colors.brandInk }
      : outcome === 'ok'
        ? { text: t`Ổn`, color: colors.brandInk }
        : outcome === 'sent'
          ? sale
            ? { text: t`Giữ lại`, color: colors.warning }
            : { text: t`Chờ duyệt`, color: colors.waiting }
          : outcome === 'skipped'
            ? {
                text:
                  herd || (sale && item.skipped === 'NOT_FOUND')
                    ? t`Không thấy`
                    : sale
                      ? t`Giữ lại`
                      : t`Bỏ qua`,
                color: colors.warning,
              }
            : null;
  const tone: ValueTone = !word
    ? 'muted'
    : word.color === colors.brandInk
      ? 'brand'
      : word.color === colors.warning
        ? 'warning'
        : 'muted';
  const code = item.code;
  return (
    <ValueRow
      label={code}
      strong
      value={word?.text ?? (next ? t`Tiếp` : sub || '')}
      tone={word || next ? tone : 'muted'}
      onPress={onPick}
      slot
      accessibilityLabel={item.doneAt ? t`Xem ảnh ${code}` : t`Xem ${code} trước`}
    />
  );
}
