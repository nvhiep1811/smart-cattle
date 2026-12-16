import { useLingui } from '@lingui/react/macro';
import { StatusBar } from 'expo-status-bar';
import { Check, ChevronLeft, MapPin } from 'lucide-react-native';
import { useState } from 'react';
import { ActivityIndicator, Platform, Pressable, Text, TextInput, View } from 'react-native';
import {
  FooterBar,
  KEYBOARD_DONE_ID,
  KeyboardAwareScrollView,
  KeyboardAwareView,
  RunHeader,
  SwipeSteps,
} from '@/components/ui';
import { useAndroidBack } from '@/hooks/useAndroidBack';
import { colors } from '@/theme/colors';
import { formatClock } from '@/utils/formatClock';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { EvidenceCamera } from '../components/EvidenceCamera';
import { CardHead } from '../components/CowCardHead';
import { MAX_PHOTOS, StackedPhotos } from '../components/StackedPhotos';
import { PhotoSheet } from '../components/PhotoSheet';
import { ReturnedLine } from '../components/SummaryRows';
import { useTaskRun } from '../hooks';
import { useStepFiles, type StepFile } from '../hooks/useStepFiles';
import { useStepRun } from '../hooks/useStepRun';
import { useStepPhotos, type StepPhoto } from '../utils/evidencePhotos';
import { mergeValues, validDraftValue } from '../utils/stepDraft';
import { taskFacts } from '../utils/taskFacts';
import { runPages, taskSteps } from '../utils/taskSteps';

/**
 * Work done in steps, one screen a step (design: App hiện trường · Nộp việc — "Mọi việc · cùng một khuôn"): Dọn chuồng,
 * Máng nước, Tiêm, Kiểm kho… The head is the same as a feeding's; a photo step is the same grid as Ảnh bao (sent as
 * taken), a number or a note one field, a yes one tile. The last step's button is Nộp, and the task screen takes it
 * from there — no review screen: ‹ goes back a step before handing in, and work handed in opens here to leaf through.
 */
export function StepRunScreen({ id }: { id: string }) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const { task, spec, look, submit, handIn, sendPhoto, unsendPhoto } = useTaskRun(id);
  const { photos, add, retry, remove } = useStepPhotos(id, sendPhoto, unsendPhoto);
  const state = spec?.review?.state;
  // Handed in or decided: the steps only show, to leaf through.
  const readOnly = state === 'SUBMITTED' || state === 'ACCEPTED' || task?.status === 'COMPLETED';
  const files = useStepFiles(id, !!spec);
  const [shooting, setShooting] = useState<number | null>(null);
  const [viewing, setViewing] = useState<{ step: number; photo: StepPhoto } | null>(null);
  // A photo already on the server, seen large (to take off or take again).
  const [held, setHeld] = useState<{ step: number; file: StepFile } | null>(null);

  // Videos cannot be recorded here yet and never hold the work back: they are not steps of this screen.
  // A "còn hay hết" right after a photo is answered on that photo's screen (Máng nước: photo, then left or empty).
  const { pages: steps, choiceOf } = runPages(
    spec ? taskSteps(spec).steps.filter((s) => s.input !== 'video') : [],
  );
  const lastAt = Math.max(steps.length - 1, 0);
  const firstOpen = steps.findIndex(
    (s) => s.state !== 'done' || (choiceOf.get(s.index)?.state ?? 'done') !== 'done',
  );
  const defaultAt = readOnly ? 0 : firstOpen < 0 ? lastAt : firstOpen;

  const { draft, at, busy, error, setValue, setAt, back, goTo, leaveOrBack, submitAndHandIn } =
    useStepRun({
      id,
      spec,
      taskStatus: task?.status,
      readOnly,
      lastAt,
      defaultAt,
      stepOfEvidence: (evIdx) =>
        steps.findIndex((s) => s.index === evIdx || choiceOf.get(s.index)?.index === evIdx),
      stepLabel: (stepIdx) => steps[stepIdx]?.label ?? tr`Bước`,
      submit,
      handIn,
    });

  useAndroidBack(
    () => {
      leaveOrBack();
      return true;
    },
    Boolean(task && spec) && at > 0,
  );

  if (!task || !spec) {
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
  }

  const merged = mergeValues(draft, spec.submitted);
  const current = steps[at];
  const last = at === lastAt;
  const { place, facts } = taskFacts(task.description, task.title, spec.taskType);
  const heads = facts.find((f) => f.label === tr`Số con`)?.value;
  const name = (task.title || look?.typeName || tr`Công việc`).split(' · ')[0];
  const shots = (index: number) => photos[index] ?? [];
  const sentCount = (index: number) => {
    const sent = steps.find((s) => s.index === index)?.sent;
    return Array.isArray(sent) ? sent.length : 0;
  };
  const sending = steps.some((s) => shots(s.index).some((p) => p.state === 'sending'));
  const returned = state === 'RETURNED';

  const isStepDone = (idx: number, requireReadyPhotos = false): boolean => {
    const s = steps[idx];
    if (!s || s.optional) return true;
    if (s.input === 'photo') {
      const choice = choiceOf.get(s.index);
      if (choice && validDraftValue(choice.kind, merged[choice.index]) === null) return false;
      return (
        sentCount(s.index) > 0 ||
        shots(s.index).some((p) =>
          requireReadyPhotos ? p.state === 'sent' || p.state === 'queued' : p.state !== 'failed',
        )
      );
    }
    return validDraftValue(s.kind, merged[s.index]) !== null;
  };

  const stepReady = isStepDone(at, false);
  // Nộp asks every required step done, and no photo still on its way.
  const allDone = steps.every((_, idx) => isStepDone(idx, true));

  const canPick = (target: number): boolean => {
    if (target < 0 || target > lastAt) return false;
    if (readOnly || target <= at) return true;
    for (let k = 0; k < target; k += 1) {
      if (!isStepDone(k, false)) return false;
    }
    return true;
  };

  const next = async () => {
    if (readOnly) return last ? back() : goTo(at + 1);
    if (!last) {
      goTo(at + 1);
      return;
    }
    await submitAndHandIn({ note: null });
  };

  const retake = async (index: number, photo: StepPhoto) => {
    await remove(index, photo.uri);
    setTimeout(() => setShooting(index), 350);
  };

  const textValueOf = (index: number, sentVal: unknown): string => {
    const raw = draft?.values[index];
    if (raw !== undefined) {
      if (Array.isArray(raw)) return raw.join(', ');
      return String(raw);
    }
    if (sentVal === null || sentVal === undefined) return '';
    return Array.isArray(sentVal) ? sentVal.join(', ') : String(sentVal);
  };

  const checked = current ? merged[current.index] === true : false;

  return (
    <KeyboardAwareView style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <RunHeader
        caption={[name, formatClock(task.scheduledAt), place, heads].filter(Boolean).join(' · ')}
        title={current?.label ?? name}
        at={at + 1}
        total={Math.max(steps.length, 1)}
        backLabel={at > 0 ? tr`Bước trước` : tr`Quay lại`}
        onBack={leaveOrBack}
        onPick={(i) => {
          if (i !== at && canPick(i)) goTo(i);
        }}
      />

      <SwipeSteps
        stepKey={at}
        canPrev={at > 0 && !busy}
        canNext={readOnly ? at < lastAt : !busy && at < lastAt && stepReady}
        onPrev={() => goTo(at - 1)}
        onNext={() => goTo(at + 1)}
      >
        <KeyboardAwareScrollView
          style={{ flex: 1 }}
          contentContainerStyle={{ gap: u(16), paddingHorizontal: u(16), paddingBottom: u(16) }}
        >
          {/* Sent back: the owner's words lead the redo, where the worker starts again. */}
          {returned && !readOnly && at === 0 ? (
            <ReturnedLine note={spec.review?.decisionNote} />
          ) : null}
          {!current ? null : current.input === 'photo' ? (
            // The step's photos in one card, as a cow's are on Tiêm / Tắm / Cắt móng: the place, "ảnh n/3", the pile.
            <View
              style={{
                flexShrink: 0,
                borderRadius: u(20),
                backgroundColor: colors.fill,
                padding: u(12),
                gap: u(10),
              }}
            >
              <CardHead
                icon={MapPin}
                title={place ?? name}
                side={tr`ảnh ${shots(current.index).length || (files.data?.get(current.index)?.length ?? 0)}/${MAX_PHOTOS}`}
              />
              <StackedPhotos
                photos={shots(current.index)}
                server={files.data?.get(current.index)}
                readOnly={readOnly}
                height={200}
                stamp={
                  shots(current.index).length
                    ? `${current.label} · ${new Date(shots(current.index).at(-1)!.takenAt).toTimeString().slice(0, 5)}`
                    : undefined
                }
                empty={tr`Chụp ${current.label.toLowerCase()}`}
                onOpen={({ photo, file }) => {
                  const shot = photo && shots(current.index).find((p) => p.uri === photo.uri);
                  if (shot) setViewing({ step: current.index, photo: shot });
                  else if (file) setHeld({ step: current.index, file });
                }}
                onRetry={(uri) => void retry(current.index, uri)}
                onShoot={() => setShooting(current.index)}
              />
              {choiceOf.has(current.index) ? (
                <Choice
                  taskType={spec.taskType}
                  value={merged[choiceOf.get(current.index)!.index]}
                  readOnly={readOnly}
                  onPick={(v) => setValue(choiceOf.get(current.index)!.index, v, at)}
                />
              ) : null}
            </View>
          ) : current.input === 'trough' ? (
            <Choice
              taskType={spec.taskType}
              value={merged[current.index]}
              readOnly={readOnly}
              onPick={(v) => setValue(current.index, v, at)}
            />
          ) : current.input === 'check' ? (
            // One-way check: once ticked (or already true on server), never unticks or writes false into the draft.
            <Pressable
              accessibilityRole="checkbox"
              accessibilityState={{ checked, disabled: readOnly || checked }}
              disabled={readOnly || checked}
              onPress={() => {
                if (!checked) setValue(current.index, true, at);
              }}
              style={{
                height: u(64),
                borderRadius: u(16),
                alignItems: 'center',
                justifyContent: 'center',
                flexDirection: 'row',
                gap: u(10),
                backgroundColor: checked ? colors.ink : colors.fill,
              }}
            >
              <Check size={u(22)} strokeWidth={2.6} color={checked ? '#fff' : colors.ink} />
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[iosText(u, 'title3', '700'), { color: checked ? '#fff' : colors.ink }]}
              >
                {tr`Đã làm`}
              </Text>
            </Pressable>
          ) : (
            <TextInput
              value={textValueOf(current.index, current.sent)}
              onChangeText={(text) => setValue(current.index, text, at)}
              editable={!readOnly}
              multiline={current.input === 'text'}
              keyboardType={
                current.input === 'number' || current.input === 'bags' ? 'decimal-pad' : 'default'
              }
              returnKeyType={current.input === 'text' ? 'default' : 'done'}
              inputAccessoryViewID={
                Platform.OS === 'ios' && (current.input === 'number' || current.input === 'bags')
                  ? KEYBOARD_DONE_ID
                  : undefined
              }
              placeholder={
                current.input === 'tags'
                  ? tr`Nhập thẻ tai, cách nhau dấu phẩy`
                  : current.input === 'text'
                    ? tr`Nhập ${current.label.toLowerCase()}`
                    : '0'
              }
              placeholderTextColor={colors.faint}
              accessibilityLabel={current.label}
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                minHeight: u(current.input === 'text' ? 96 : 56),
                paddingHorizontal: u(14),
                paddingVertical: u(12),
                borderRadius: u(14),
                backgroundColor: colors.fill,
                fontSize: u(current.input === 'number' || current.input === 'bags' ? 22 : 16),
                fontWeight: current.input === 'number' || current.input === 'bags' ? '700' : '500',
                color: colors.ink,
                textAlignVertical: 'top',
              }}
            />
          )}
        </KeyboardAwareScrollView>
      </SwipeSteps>

      <FooterBar
        leading={
          at > 0 ? (
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={tr`Bước trước`}
              onPress={() => goTo(at - 1)}
              style={{
                height: Math.max(52, u(52)),
                paddingHorizontal: u(14),
                borderRadius: u(14),
                flexDirection: 'row',
                alignItems: 'center',
                justifyContent: 'center',
                gap: u(4),
                backgroundColor: colors.fill,
              }}
            >
              <ChevronLeft size={u(18)} strokeWidth={2.2} color={colors.ink} />
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[iosText(u, 'subheadline', '600'), { color: colors.ink }]}
              >
                {tr`Trước`}
              </Text>
            </Pressable>
          ) : undefined
        }
        label={
          readOnly
            ? last
              ? tr`Đóng`
              : tr`Tiếp`
            : !last
              ? tr`Tiếp`
              : sending
                ? tr`Đang gửi ảnh…`
                : tr`Nộp`
        }
        onPress={() => void next()}
        disabled={!readOnly && (!stepReady || (last && (sending || !allDone)))}
        loading={busy}
        note={error}
      />

      <PhotoSheet
        uri={viewing?.photo.uri ?? null}
        title={steps.find((s) => s.index === viewing?.step)?.label ?? tr`Ảnh`}
        onClose={() => setViewing(null)}
        onRetry={
          !readOnly && viewing?.photo.state === 'failed'
            ? () => retry(viewing.step, viewing.photo.uri)
            : undefined
        }
        onDelete={
          !readOnly && viewing && viewing.photo.state !== 'sending'
            ? () => remove(viewing.step, viewing.photo.uri)
            : undefined
        }
        onRetake={
          !readOnly && viewing && viewing.photo.state !== 'sending'
            ? () => retake(viewing.step, viewing.photo)
            : undefined
        }
      />
      <PhotoSheet
        uri={null}
        path={held?.file.downloadPath ?? null}
        title={steps.find((s) => s.index === held?.step)?.label ?? tr`Ảnh`}
        onClose={() => setHeld(null)}
        onDelete={!readOnly && held ? () => unsendPhoto(held.file.id) : undefined}
        onRetake={
          !readOnly && held
            ? async () => {
                await unsendPhoto(held.file.id);
                setTimeout(() => setShooting(held.step), 350);
              }
            : undefined
        }
      />
      <EvidenceCamera
        open={shooting != null}
        title={steps.find((s) => s.index === shooting)?.label ?? tr`Chụp ảnh`}
        place={place}
        onShot={(shot) => {
          if (shooting != null) {
            if (!readOnly && !draft) setAt(at);
            add(shooting, shot);
          }
        }}
        onClose={() => setShooting(null)}
      />
    </KeyboardAwareView>
  );
}

/**
 * "Còn hay hết" (the trough as found: Cho ăn, Máng nước) as two tiles; the one picked is filled.
 */
function Choice({
  taskType,
  value,
  readOnly,
  onPick,
}: {
  taskType: string;
  value: unknown;
  readOnly: boolean;
  onPick: (value: 'LEFT' | 'EMPTY') => void;
}) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  return (
    <View
      accessibilityRole="radiogroup"
      accessibilityLabel={tr`Máng`}
      style={{ flexDirection: 'row', gap: u(10) }}
    >
      {(['LEFT', 'EMPTY'] as const).map((v) => {
        const on = value === v;
        return (
          <Pressable
            key={v}
            accessibilityRole="radio"
            accessibilityState={{ selected: on, checked: on, disabled: readOnly }}
            disabled={readOnly}
            onPress={() => onPick(v)}
            style={{
              flex: 1,
              height: u(56),
              borderRadius: u(14),
              alignItems: 'center',
              justifyContent: 'center',
              backgroundColor: on ? colors.ink : colors.surface,
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[iosText(u, 'headline'), { color: on ? '#fff' : colors.ink }]}
            >
              {taskType === 'water'
                ? v === 'LEFT'
                  ? tr`Còn nước`
                  : tr`Hết nước`
                : taskType === 'feed'
                  ? v === 'LEFT'
                    ? tr`Còn thức ăn`
                    : tr`Hết thức ăn`
                  : v === 'LEFT'
                    ? tr`Còn`
                    : tr`Hết`}
            </Text>
          </Pressable>
        );
      })}
    </View>
  );
}
