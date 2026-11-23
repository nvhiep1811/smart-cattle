import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { ArrowRight, Check, Play, SkipForward } from 'lucide-react-native';
import { useMemo, useState } from 'react';
import {
  ActivityIndicator,
  FlatList,
  KeyboardAvoidingView,
  Platform,
  Pressable,
  Text,
  TextInput,
  View,
} from 'react-native';
import { ApiError } from '@/api/errors';
import type { TaskTarget } from '@/api/acceptance.api';
import { FooterBar, PickerSheet, ScreenHeader, Segmented } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { useTaskRun } from '../hooks';
import { useRecordTarget, useTargets } from '../hooks/useTargets';
import { readValue, runState, runStep, valueOf, type RunTab } from '../utils/cowRun';

const SKIP = [
  { key: 'NOT_FOUND', title: 'Không thấy con này' },
  { key: 'SICK', title: 'Đang ốm, không làm được' },
  { key: 'OTHER', title: 'Lý do khác' },
] as const;

const num = (n: number) => `${Math.round(n * 10) / 10}`.replace('.', ',');

/**
 * Làm từng con (canvas RunCows): the current cow on top with one big input, one list below switched by a segmented
 * control, and the one action pinned in the footer ("Lưu →", "Nộp" after the last cow). Each cow is saved as it is
 * taken: a weight goes to its growth record.
 */
export function CowRunScreen({ id }: { id: string }) {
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
        ? 'Con này đã ghi, hoặc việc chưa bắt đầu. Kéo lại danh sách.'
        : 'Chưa lưu được. Kiểm tra mạng rồi thử lại.',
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
      setError('Chưa nộp được. Kiểm tra mạng rồi thử lại.');
    } finally {
      setBusy(false);
    }
  };

  const last = (t: TaskTarget) =>
    t.lastWeightKg != null ? `cân lần trước ${num(t.lastWeightKg)} kg` : '';
  // The cow on the card is not repeated below it: the list starts with the next one.
  const shownList =
    tab === 'left' ? s.left.slice(s.current ? 1 : 0) : tab === 'done' ? s.done : s.flag;
  const flagLabel = 'Bỏ qua';

  return (
    <KeyboardAvoidingView
      style={{ flex: 1, backgroundColor: colors.ground }}
      behavior={Platform.OS === 'ios' ? 'padding' : undefined}
    >
      <StatusBar style="dark" />
      <ScreenHeader
        title={task?.title ?? 'Làm từng con'}
        subtitle={`${s.done.length}/${s.total} con`}
        back
      />
      <View style={{ paddingHorizontal: u(20), paddingTop: u(12) }}>
        <View
          style={{
            height: u(8),
            borderRadius: u(4),
            backgroundColor: colors.line,
            overflow: 'hidden',
          }}
        >
          <View
            style={{
              width: `${s.total ? (s.done.length / s.total) * 100 : 0}%`,
              height: '100%',
              backgroundColor: colors.brand,
            }}
          />
        </View>
      </View>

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
          <View>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(12),
                fontWeight: '600',
                letterSpacing: 0.4,
                color: colors.brand,
              }}
            >
              {`ĐANG ${step.kind === 'kg' ? 'CÂN' : 'ĐẾM'} · CON THỨ ${s.done.length + 1}`}
            </Text>
            <Text
              numberOfLines={1}
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(28),
                fontWeight: '700',
                letterSpacing: -0.4,
                color: colors.ink,
                fontVariant: ['tabular-nums'],
              }}
            >
              {s.current.code}
            </Text>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(13), color: colors.inkMuted }}
            >
              {last(s.current)}
            </Text>
          </View>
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
              autoFocus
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
      ) : (
        <View
          style={{
            margin: u(12),
            padding: u(20),
            borderRadius: u(20),
            backgroundColor: colors.brandSoft,
            alignItems: 'center',
            gap: u(6),
          }}
        >
          <Check size={u(28)} strokeWidth={2.6} color={colors.brandInk} />
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(17), fontWeight: '600', color: colors.brandInk }}
          >
            {s.total ? `Xong ${s.done.length}/${s.total} con` : 'Việc này chưa có danh sách bò'}
          </Text>
        </View>
      )}

      <View style={{ flex: 1, paddingHorizontal: u(20) }}>
        <Segmented
          label="Danh sách bò"
          value={tab}
          onChange={setTab}
          options={[
            { key: 'left', label: 'Còn', count: s.left.length },
            { key: 'done', label: 'Xong', count: s.done.length },
            {
              key: 'flag',
              label: 'Bỏ qua',
              count: s.flag.length,
            },
          ]}
        />
        <FlatList
          data={shownList}
          keyExtractor={(t) => t.cattleId}
          contentContainerStyle={{ paddingBottom: u(16) }}
          renderItem={({ item }) => {
            const v = step ? valueOf(item, step.index) : null;
            return (
              <View
                style={{
                  flexDirection: 'row',
                  alignItems: 'center',
                  gap: u(12),
                  minHeight: u(50),
                  borderBottomWidth: 1,
                  borderBottomColor: colors.line,
                }}
              >
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{
                    width: u(96),
                    fontSize: u(17),
                    fontWeight: '600',
                    color: colors.ink,
                    fontVariant: ['tabular-nums'],
                  }}
                >
                  {item.code}
                </Text>
                <Text
                  numberOfLines={1}
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{
                    flex: 1,
                    fontSize: u(15),
                    fontWeight: v != null ? '700' : '500',
                    color: item.skipped ? colors.warning : v != null ? colors.ink : colors.inkMuted,
                  }}
                >
                  {item.skipped
                    ? SKIP.find((k) => k.key === item.skipped)?.title
                    : v != null
                      ? `${num(v)} ${step?.unit ?? ''}`
                      : last(item)}
                </Text>
                {item.cattleId === s.next?.cattleId && (
                  <View
                    style={{
                      height: u(26),
                      paddingHorizontal: u(10),
                      borderRadius: u(13),
                      backgroundColor: colors.ink,
                      justifyContent: 'center',
                    }}
                  >
                    <Text
                      maxFontSizeMultiplier={MAX_SCALE}
                      style={{ fontSize: u(12), fontWeight: '600', color: '#fff' }}
                    >
                      Tiếp
                    </Text>
                  </View>
                )}
              </View>
            );
          }}
        />
      </View>

      {!started && open ? (
        <FooterBar
          safeBottom={false}
          label="Bắt đầu"
          icon={Play}
          onPress={() => task && void start(task)}
          disabled={!task}
          note={error}
        />
      ) : s.current && open ? (
        <FooterBar
          safeBottom={false}
          label="Lưu"
          icon={ArrowRight}
          tone="brand"
          onPress={() => void save()}
          disabled={value == null || value === undefined}
          loading={record.isPending}
          note={error ?? (value === undefined ? `Ngoài khoảng đo được (${step?.unit})` : null)}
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
          label={open ? 'Nộp' : 'Xem việc'}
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
        title={`Bỏ qua ${s.current?.code ?? ''}`}
        options={SKIP.map((k) => ({ key: k.key, title: k.title }))}
        selected={null}
        onPick={(k) => void skip(k)}
        onClose={() => setSkipping(false)}
      />
    </KeyboardAvoidingView>
  );
}
