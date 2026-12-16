import { readingNumber as num } from '@/i18n/fieldNumber';
import { t as ui } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { ArrowRight, Check, SkipForward } from 'lucide-react-native';
import { useMemo, useState } from 'react';
import {
  ActivityIndicator,
  FlatList,
  Platform,
  Pressable,
  Text,
  TextInput,
  View,
} from 'react-native';
import { ApiError } from '@/api/errors';
import type { TaskTarget } from '@/api/acceptance.api';
import {
  FooterBar,
  KEYBOARD_DONE_ID,
  KeyboardAwareView,
  PickerSheet,
  Rows,
  RunHeader,
  Segmented,
  ValueRow,
} from '@/components/ui';
import { colors } from '@/theme/colors';
import { formatClock } from '@/utils/formatClock';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { CowCardHead } from '../components/CowCardHead';
import { useTaskRun } from '../hooks';
import { useRecordTarget, useTargets } from '../hooks/useTargets';
import { planDose, readValue, runState, runStep, valueOf, type RunTab } from '../utils/cowRun';
import { taskFacts } from '../utils/taskFacts';

const SKIP = [
  {
    key: 'NOT_FOUND',
    get title() {
      return ui`Không thấy con này`;
    },
  },
  {
    key: 'SICK',
    get title() {
      return ui`Đang ốm, không làm được`;
    },
  },
  {
    key: 'OTHER',
    get title() {
      return ui`Lý do khác`;
    },
  },
] as const;

/**
 * Làm từng con (canvas RunCows): the current cow on top with one big input, one list below switched by a segmented
 * control, and the one action pinned in the footer ("Lưu →", "Nộp" after the last cow). Each cow is saved as it is
 * taken: a weight goes to its growth record.
 */
export function CowRunScreen({ id }: { id: string }) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const { task, spec, start, handIn } = useTaskRun(id);
  const targets = useTargets(id);
  const record = useRecordTarget(id);
  // What is typed belongs to the cow it was typed for: moving on to the next cow starts empty.
  const [draft, setDraft] = useState<{ cow: string | null; text: string }>({ cow: null, text: '' });
  const [tab, setTab] = useState<RunTab>('left');
  const [skipping, setSkipping] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const step = useMemo(() => (spec ? runStep(spec.evidence) : null), [spec]);
  const list = useMemo(() => targets.data ?? [], [targets.data]);
  const s = useMemo(() => runState(list), [list]);
  const text = draft.cow === s.current?.cattleId ? draft.text : '';
  const setText = (t: string) => setDraft({ cow: s.current?.cattleId ?? null, text: t });
  const value = step ? readValue(step.kind, text) : null;
  const started = task?.status === 'IN_PROGRESS';
  const state = spec?.review?.state ?? 'OPEN';
  const open = state === 'OPEN' || state === 'RETURNED';

  if (targets.isLoading || !spec)
    return (
      <View style={{ flex: 1, backgroundColor: colors.ground }}>
        <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center' }}>
          <ActivityIndicator color={colors.brand} />
        </View>
      </View>
    );

  const fail = (e: unknown) =>
    setError(
      e instanceof ApiError && e.status === 409
        ? tr`Con này đã ghi, hoặc việc chưa bắt đầu. Kéo lại danh sách.`
        : tr`Chưa lưu được. Kiểm tra mạng rồi thử lại.`,
    );

  const save = async () => {
    if (!s.current || !step || value == null) return;
    setError(null);
    try {
      await record.mutateAsync({
        cattleId: s.current.cattleId,
        body: { items: [{ index: step.index, value }] },
      });
    } catch (e) {
      fail(e);
    }
  };
  const skip = async (reason: string) => {
    if (!s.current) return;
    setError(null);
    try {
      await record.mutateAsync({
        cattleId: s.current.cattleId,
        body: { skipped: reason as 'NOT_FOUND' | 'SICK' | 'OTHER' },
      });
    } catch (e) {
      fail(e);
    }
  };
  const finish = async () => {
    setBusy(true);
    setError(null);
    try {
      // Photo steps (if any) are added on the task screen; with none left the work is handed in here.
      const photosLeft = spec.evidence.some(
        (e, i) => e.kind === 'cam' && !e.optional && !spec.submitted.some((x) => x.index === i),
      );
      if (!photosLeft) await handIn(null);
      router.replace({ pathname: '/task/[id]', params: { id } });
    } catch {
      setError(tr`Chưa nộp được. Kiểm tra mạng rồi thử lại.`);
    } finally {
      setBusy(false);
    }
  };

  const last = (t: TaskTarget) => (t.lastWeightKg != null ? `${num(t.lastWeightKg)} kg` : '');
  // The cow on the card is not repeated below it: the list starts with the next one.
  const shownList =
    tab === 'left' ? s.left.slice(s.current ? 1 : 0) : tab === 'done' ? s.done : s.flag;
  const flagLabel = tr`Bỏ qua`;

  return (
    <KeyboardAwareView style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <RunHeader
        caption={[
          (task?.title ?? tr`Làm từng con`).split(' · ')[0],
          formatClock(task?.scheduledAt),
          taskFacts(task?.description, task?.title, spec?.taskType).place,
        ]
          .filter(Boolean)
          .join(' · ')}
        title={(task?.title ?? tr`Làm từng con`).split(' · ')[0]}
        at={1}
        total={1}
        onBack={() => (router.canGoBack() ? router.back() : router.replace('/home'))}
      />

      {s.current && step ? (
        <View
          style={{
            margin: u(12),
            padding: u(16),
            borderRadius: u(20),
            backgroundColor: colors.fill,
            gap: u(12),
          }}
        >
          <CowCardHead
            code={s.current.code}
            nth={(targets.data ?? []).findIndex((c) => c.cattleId === s.current!.cattleId) + 1}
            total={s.total}
          />
          <Rows tone="white">
            {step.kind === 'kg' ? (
              <ValueRow label={tr`Lần trước`} value={last(s.current) || '—'} tone="muted" />
            ) : (
              <ValueRow label={tr`Theo phác đồ`} value={planDose(task?.description) ?? '—'} />
            )}
          </Rows>
          <View
            style={{
              height: u(76),
              borderRadius: u(14),
              backgroundColor: colors.surface,
              borderWidth: 2,
              borderColor: value === undefined ? colors.danger : colors.ink,
              flexDirection: 'row',
              alignItems: 'center',
              justifyContent: 'center',
              gap: u(6),
            }}
          >
            <TextInput
              value={text}
              onChangeText={setText}
              keyboardType="decimal-pad"
              inputAccessoryViewID={Platform.OS === 'ios' ? KEYBOARD_DONE_ID : undefined}
              editable={started && open}
              maxLength={6}
              placeholder="—"
              placeholderTextColor={colors.faint}
              accessibilityLabel={`${step.label}, ${s.current.code}`}
              maxFontSizeMultiplier={MAX_SCALE}
              onSubmitEditing={() => void save()}
              style={{
                width: u(130),
                textAlign: 'right',
                fontSize: u(42),
                fontWeight: '700',
                color: colors.ink,
                fontVariant: ['tabular-nums'],
                padding: 0,
              }}
            />
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(22), fontWeight: '600', color: colors.inkMuted }}
            >
              {step.unit}
            </Text>
          </View>
        </View>
      ) : s.total === 0 ? (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ margin: u(16), fontSize: u(15), color: colors.inkMuted, textAlign: 'center' }}
        >
          {tr`Việc này chưa có danh sách bò`}
        </Text>
      ) : null}

      <View style={{ flex: 1, paddingHorizontal: u(16), paddingTop: u(10), gap: u(10) }}>
        {s.current ? (
          <Segmented
            label={tr`Danh sách bò`}
            value={tab}
            onChange={setTab}
            options={[
              { key: 'left', label: tr`Còn`, count: s.left.length },
              { key: 'done', label: tr`Xong`, count: s.done.length },
              {
                key: 'flag',
                label: tr`Bỏ qua`,
                count: s.flag.length,
              },
            ]}
          />
        ) : null}
        <FlatList
          // Every cow in: each with its value or why it was skipped, over Nộp.
          data={s.current ? shownList : [...s.done, ...s.flag]}
          keyExtractor={(t) => t.cattleId}
          style={{ borderRadius: u(16), backgroundColor: colors.fill, flexGrow: 0 }}
          ItemSeparatorComponent={() => (
            <View style={{ height: 1, backgroundColor: colors.line }} />
          )}
          renderItem={({ item }) => {
            const v = step ? valueOf(item, step.index) : null;
            return (
              <ValueRow
                label={item.code}
                strong
                value={
                  item.skipped
                    ? SKIP.find((k) => k.key === item.skipped)?.title
                    : v != null
                      ? `${num(v)} ${step?.unit ?? ''}`
                      : item.cattleId === s.next?.cattleId
                        ? tr`Tiếp`
                        : last(item)
                }
                tone={
                  item.skipped
                    ? 'warning'
                    : v != null || item.cattleId === s.next?.cattleId
                      ? 'ink'
                      : 'muted'
                }
              />
            );
          }}
        />
      </View>

      {!started && open ? (
        <FooterBar
          safeBottom={false}
          label={tr`Bắt đầu làm`}
          onPress={() => task && void start(task)}
          disabled={!task}
          note={error}
        />
      ) : s.current && open ? (
        <FooterBar
          safeBottom={false}
          label={tr`Lưu`}
          icon={ArrowRight}
          tone="brand"
          onPress={() => void save()}
          disabled={value == null || value === undefined}
          loading={record.isPending}
          note={error ?? (value === undefined ? tr`Ngoài khoảng đo được (${step?.unit})` : null)}
          leading={
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={flagLabel}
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
              <SkipForward size={u(22)} strokeWidth={2} color={colors.ink} />
            </Pressable>
          }
        />
      ) : (
        <FooterBar
          safeBottom={false}
          label={open ? tr`Nộp` : tr`Xem việc`}
          icon={Check}
          onPress={() =>
            open ? void finish() : router.replace({ pathname: '/task/[id]', params: { id } })
          }
          loading={busy}
          note={error}
        />
      )}

      <PickerSheet
        open={skipping}
        title={tr`Bỏ qua ${s.current?.code ?? ''}`}
        options={SKIP.map((k) => ({ key: k.key, title: k.title }))}
        selected={null}
        onPick={(k) => void skip(k)}
        onClose={() => setSkipping(false)}
      />
    </KeyboardAwareView>
  );
}
