import { useLingui } from '@lingui/react/macro';
import { reportTitle } from '../utils/actions';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { Camera, Clock, Hash, Send } from 'lucide-react-native';
import { useMemo, useRef, useState } from 'react';
import { Keyboard, Platform, Switch, Text, TextInput, View } from 'react-native';
import { ApiError } from '@/api/errors';
import type { EvidenceValue } from '@/api/acceptance.api';
import {
  FooterBar,
  Group,
  GroupRow,
  GroupTitle,
  KEYBOARD_DONE_ID,
  KeyboardAwareScrollView,
  KeyboardAwareView,
  ScreenHeader,
  Segmented,
  TextField,
} from '@/components/ui';
import { EvidenceCamera, MAX_PHOTOS, PhotoSheet, StackedPhotos } from '@/features/tasks';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import {
  useSelfReport,
  useSubmitOtherWork,
  useTaskCatalog,
  type OtherWorkCheckpoint,
  type OtherWorkDraftPhoto,
} from '../hooks/useSelfReport';
import {
  buildOtherWorkTitle,
  OTHER_WORK_MAX_NOTE,
  otherWorkStageLabel,
  validateOtherWork,
  type OtherWorkStage,
} from '../utils/otherWork';

const pad = (n: number) => String(n).padStart(2, '0');
const localAgo = (minutes: number) => {
  const d = new Date(Date.now() - minutes * 60_000);
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:00`;
};

/** "Đã thay nước máng" → "Thay nước máng": the task is named by the work, not by having done it. */
const plainTitle = (t: string) => {
  const bare = t.replace(/^Đã /, '');
  return bare.charAt(0).toUpperCase() + bare.slice(1);
};

type Props = {
  taskType: string;
  title: string;
  cattleId?: string;
  code?: string;
  barnName?: string;
};

/**
 * Gửi duyệt (canvas SelfDone): work the worker did on their own.
 * - "Việc khác" (`other`): dedicated 1-screen capture + note -> submit immediately for owner approval (+1 pt, cap 3/day).
 * - Other catalog types (`clean`, `water`, `bath`, `hoof`, `sanit`…): time, typed proof, then straight to `/run/[id]` if photos are needed.
 */
export function SelfDoneScreen(props: Props) {
  if (props.taskType === 'other') {
    return <OtherWorkScreen {...props} />;
  }
  return <CatalogSelfDoneScreen {...props} />;
}

function OtherWorkScreen({ title, cattleId, code, barnName }: Props) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const submitOther = useSubmitOtherWork();
  const [photos, setPhotos] = useState<OtherWorkDraftPhoto[]>([]);
  const [note, setNote] = useState('');
  const [shooting, setShooting] = useState(false);
  const [viewing, setViewing] = useState<OtherWorkDraftPhoto | null>(null);
  const [stage, setStage] = useState<OtherWorkStage>({ kind: 'idle' });
  const [error, setError] = useState<string | null>(null);
  const checkpointRef = useRef<OtherWorkCheckpoint>({
    taskId: null,
    uploadedByUri: new Map(),
  });

  const validation = validateOtherWork({ photoCount: photos.length, note });
  const place = code ? `${code}${barnName ? ` · ${barnName}` : ''}` : barnName || tr`Tại trại`;

  const handleSubmit = () => {
    if (!validation.valid || submitOther.isPending) return;
    setError(null);
    submitOther.mutate(
      {
        title: buildOtherWorkTitle({ code, barnName }),
        note,
        photos,
        cattleIds: cattleId ? [cattleId] : undefined,
        checkpoint: checkpointRef.current,
        onStage: setStage,
      },
      {
        onSuccess: (spec) => {
          setStage({ kind: 'idle' });
          router.replace({ pathname: '/task/[id]', params: { id: spec.workTaskId } });
        },
        onError: (e) => {
          setStage({ kind: 'idle' });
          if (e instanceof ApiError && e.status === 422) {
            setError(tr`Ảnh minh chứng chưa hợp lệ. Vui lòng chụp lại rồi gửi.`);
          } else if (e instanceof ApiError && e.status === 400) {
            setError(tr`Thông tin chưa hợp lệ. Kiểm tra lại ghi chú và thử lại.`);
          } else {
            setError(tr`Chưa gửi được. Kiểm tra mạng rồi bấm Gửi duyệt lại.`);
          }
        },
      },
    );
  };

  const removePhoto = (uri: string) => {
    setPhotos((prev) => prev.filter((p) => p.uri !== uri));
    checkpointRef.current.uploadedByUri.delete(uri);
  };

  const openCamera = () => {
    // A native Modal can hide the IME without blurring the underlying note.
    // Release its focus before handing the window over to the camera.
    Keyboard.dismiss();
    setShooting(true);
  };

  return (
    <KeyboardAwareView style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <ScreenHeader
        compact
        title={title || tr`Việc khác`}
        subtitle={code ? `${code}${barnName ? ` · ${barnName}` : ''}` : barnName}
        back
      />
      <KeyboardAwareScrollView contentContainerStyle={{ padding: u(20), gap: u(20) }}>
        <View style={{ gap: u(8) }}>
          <GroupTitle
            right={
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[
                  iosText(u, 'footnote', '600'),
                  { color: colors.inkMuted, fontVariant: ['tabular-nums'] },
                ]}
              >
                {photos.length}/{MAX_PHOTOS}
              </Text>
            }
          >
            {tr`Ảnh minh chứng`.toUpperCase()}
          </GroupTitle>
          <StackedPhotos
            photos={photos.map((p) => ({ uri: p.uri }))}
            height={210}
            max={MAX_PHOTOS}
            empty={tr`Chụp ảnh minh chứng`}
            hideEmptyLabel
            stamp={
              photos.length
                ? `${place} · ${new Date(photos.at(-1)!.takenAt).toTimeString().slice(0, 5)}`
                : undefined
            }
            onShoot={openCamera}
            onOpen={({ photo }) => {
              const found = photo && photos.find((p) => p.uri === photo.uri);
              if (found) {
                Keyboard.dismiss();
                setViewing(found);
              }
            }}
          />
        </View>

        <TextField
          label={tr`Ghi chú`}
          value={note}
          onChangeText={(text) => {
            setNote(text);
            if (error) setError(null);
          }}
          maxLength={OTHER_WORK_MAX_NOTE}
          multiline
          placeholder={tr`VD: Thay van nước máng Chuồng A, quét vôi cửa chuồng...`}
        />
      </KeyboardAwareScrollView>

      <FooterBar
        safeBottom
        label={submitOther.isPending ? otherWorkStageLabel(stage) : tr`Gửi duyệt`}
        icon={Send}
        tone="brand"
        onPress={handleSubmit}
        disabled={!validation.valid}
        loading={submitOther.isPending}
        note={error}
      />

      <EvidenceCamera
        open={shooting}
        title={tr`Chụp ảnh minh chứng`}
        place={place}
        onShot={(shot) => {
          setPhotos((prev) => [
            ...prev.slice(0, MAX_PHOTOS - 1),
            { ...shot, takenAt: new Date().toISOString() },
          ]);
          if (error) setError(null);
        }}
        onClose={() => setShooting(false)}
      />

      <PhotoSheet
        uri={viewing?.uri ?? null}
        title={tr`Ảnh minh chứng`}
        onClose={() => setViewing(null)}
        onDelete={viewing ? () => removePhoto(viewing.uri) : undefined}
        onRetake={
          viewing
            ? () => {
                removePhoto(viewing.uri);
                setTimeout(openCamera, 350);
              }
            : undefined
        }
      />
    </KeyboardAwareView>
  );
}

function CatalogSelfDoneScreen({ taskType, title, cattleId, code, barnName }: Props) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const catalog = useTaskCatalog();
  const send = useSelfReport();
  const finishedOptions = [
    { key: '0' as const, label: tr`Vừa xong` },
    { key: '30' as const, label: tr`30 phút` },
    { key: '60' as const, label: tr`1 giờ` },
    { key: '120' as const, label: tr`2 giờ` },
  ];
  const durationOptions = [
    { key: '15' as const, label: tr`15 phút` },
    { key: '30' as const, label: tr`30 phút` },
    { key: '60' as const, label: tr`1 giờ` },
  ];
  const [ago, setAgo] = useState<(typeof finishedOptions)[number]['key']>('0');
  const [long, setLong] = useState<(typeof durationOptions)[number]['key']>('30');
  const [values, setValues] = useState<Record<number, EvidenceValue>>({});
  const [texts, setTexts] = useState<Record<number, string>>({});
  const [note, setNote] = useState('');
  const [error, setError] = useState<string | null>(null);

  const type = catalog.data?.types.find((t) => t.key === taskType);
  const evidence = useMemo(() => type?.evidence ?? [], [type]);
  // Work about a cow names it, so it lands in the cow's record (Việc khác from its profile too).
  const cattleIds = (type?.target === 'Con' || taskType === 'other') && cattleId ? [cattleId] : [];
  const photos = evidence.some((e) => e.kind === 'cam' && !e.optional);
  // Typed steps the server checks on hand-in: a yes, a count, a note.
  const typed = evidence
    .map((e, index) => ({ ...e, index }))
    .filter((e) => e.kind === 'ok' || e.kind === 'doc' || e.kind === 'num');
  const missing = typed.some((e) => !e.optional && values[e.index] == null);

  const submit = () => {
    setError(null);
    const items = Object.entries(values).map(([index, value]) => ({ index: Number(index), value }));
    send.mutate(
      {
        body: {
          taskType,
          title: [reportTitle(taskType) ?? plainTitle(title), code ?? barnName]
            .filter(Boolean)
            .join(' · '),
          note: note.trim() || null,
          doneAt: localAgo(Number(ago)),
          durationMinutes: Number(long),
          items,
          cattleIds: cattleIds.length ? cattleIds : undefined,
        },
        handIn: !photos && !missing,
      },
      {
        onSuccess: (spec) =>
          router.replace({
            pathname: !photos && !missing ? '/task/[id]' : '/run/[id]',
            params: { id: spec.workTaskId },
          }),
        onError: (e) =>
          setError(
            e instanceof ApiError && e.status === 400
              ? tr`Thông tin chưa hợp lệ. Giờ làm phải trong 24 giờ qua.`
              : tr`Chưa gửi được. Kiểm tra mạng rồi thử lại.`,
          ),
      },
    );
  };

  return (
    <KeyboardAwareView style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <ScreenHeader
        compact
        title={title}
        subtitle={code ? `${code} · ${barnName ?? ''}` : barnName}
        back
      />
      <KeyboardAwareScrollView contentContainerStyle={{ padding: u(20), gap: u(22) }}>
        <View style={{ gap: u(10) }}>
          <GroupTitle right={<Clock size={u(15)} strokeWidth={2} color={colors.inkMuted} />}>
            {tr`Xong lúc`.toUpperCase()}
          </GroupTitle>
          <Segmented label={tr`Xong lúc`} value={ago} onChange={setAgo} options={finishedOptions} />
        </View>
        <View style={{ gap: u(10) }}>
          <GroupTitle>{tr`Mất khoảng`.toUpperCase()}</GroupTitle>
          <Segmented
            label={tr`Mất khoảng`}
            value={long}
            onChange={setLong}
            options={durationOptions}
          />
        </View>

        {(typed.length > 0 || photos) && (
          <View>
            <GroupTitle>{tr`Minh chứng`.toUpperCase()}</GroupTitle>
            <Group>
              {typed.map((e) =>
                e.kind === 'ok' ? (
                  <GroupRow
                    key={e.index}
                    title={e.label}
                    chevron={false}
                    right={
                      <Switch
                        value={values[e.index] === true}
                        onValueChange={(on) =>
                          setValues((now) => {
                            const next = { ...now };
                            if (on) next[e.index] = true;
                            else delete next[e.index];
                            return next;
                          })
                        }
                        trackColor={{ true: colors.brand, false: colors.lineStrong }}
                        accessibilityLabel={e.label}
                      />
                    }
                  />
                ) : (
                  <GroupRow
                    key={e.index}
                    icon={e.kind === 'num' ? Hash : undefined}
                    title={e.label}
                    chevron={false}
                    right={
                      <TextInput
                        value={texts[e.index] ?? ''}
                        onChangeText={(t) => {
                          setTexts((now) => ({ ...now, [e.index]: t }));
                          setValues((now) => {
                            const next = { ...now };
                            const v = e.kind === 'num' ? Number(t.replace(',', '.')) : t.trim();
                            if (
                              t.trim() === '' ||
                              (e.kind === 'num' && !Number.isFinite(v as number))
                            )
                              delete next[e.index];
                            else next[e.index] = v;
                            return next;
                          });
                        }}
                        keyboardType={e.kind === 'num' ? 'number-pad' : 'default'}
                        inputAccessoryViewID={
                          Platform.OS === 'ios' && e.kind === 'num' ? KEYBOARD_DONE_ID : undefined
                        }
                        placeholder="—"
                        placeholderTextColor={colors.inkMuted}
                        accessibilityLabel={e.label}
                        maxLength={e.kind === 'num' ? 6 : 200}
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={{
                          width: e.kind === 'num' ? u(80) : u(160),
                          textAlign: 'right',
                          fontSize: u(e.kind === 'num' ? 22 : 15),
                          fontWeight: e.kind === 'num' ? '800' : '600',
                          color: colors.ink,
                          padding: 0,
                        }}
                      />
                    }
                  />
                ),
              )}
              {photos && (
                <GroupRow
                  icon={Camera}
                  title={evidence
                    .filter((e) => e.kind === 'cam' && !e.optional)
                    .map((e) => e.label)
                    .join(', ')}
                  sub={tr`Chụp ở bước sau, rồi nộp`}
                />
              )}
            </Group>
          </View>
        )}

        <TextField
          label={tr`Ghi chú`}
          value={note}
          onChangeText={setNote}
          maxLength={500}
          multiline
          placeholder={tr`Nhập ghi chú`}
        />
      </KeyboardAwareScrollView>
      <FooterBar
        safeBottom
        label={tr`Gửi duyệt`}
        icon={Send}
        tone="brand"
        onPress={submit}
        disabled={!type}
        loading={send.isPending}
        note={error}
      />
    </KeyboardAwareView>
  );
}
