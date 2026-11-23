import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { Camera, Clock, Hash, Send } from 'lucide-react-native';
import { useMemo, useState } from 'react';
import { KeyboardAvoidingView, Platform, ScrollView, Switch, TextInput, View } from 'react-native';
import { ApiError } from '@/api/errors';
import type { EvidenceValue } from '@/api/acceptance.api';
import {
  FooterBar,
  Group,
  GroupRow,
  GroupTitle,
  ScreenHeader,
  Segmented,
  TextField,
} from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { useSelfReport, useTaskCatalog } from '../hooks/useSelfReport';

const AGO = [
  { key: '0', label: 'Vừa xong' },
  { key: '30', label: '30 phút' },
  { key: '60', label: '1 giờ' },
  { key: '120', label: '2 giờ' },
] as const;
const LONG = [
  { key: '15', label: '15 phút' },
  { key: '30', label: '30 phút' },
  { key: '60', label: '1 giờ' },
] as const;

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
 * Gửi duyệt (canvas SelfDone): work the worker did on their own. When, how long, the typed proof and a note; photos
 * are added on the next screen. The owner accepts or returns it like work they gave.
 */
export function SelfDoneScreen({ taskType, title, cattleId, code, barnName }: Props) {
  const { u } = useDesign();
  const catalog = useTaskCatalog();
  const send = useSelfReport();
  const [ago, setAgo] = useState<(typeof AGO)[number]['key']>('0');
  const [long, setLong] = useState<(typeof LONG)[number]['key']>('30');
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
          title: [plainTitle(title), code ?? barnName].filter(Boolean).join(' · '),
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
          router.replace({ pathname: '/task/[id]', params: { id: spec.workTaskId } }),
        onError: (e) =>
          setError(
            e instanceof ApiError && e.status === 400
              ? 'Thông tin chưa hợp lệ. Giờ làm phải trong 24 giờ qua.'
              : 'Chưa gửi được. Kiểm tra mạng rồi thử lại.',
          ),
      },
    );
  };

  return (
    <KeyboardAvoidingView
      style={{ flex: 1, backgroundColor: colors.ground }}
      behavior={Platform.OS === 'ios' ? 'padding' : undefined}
    >
      <StatusBar style="dark" />
      <ScreenHeader title={title} subtitle={code ? `${code} · ${barnName ?? ''}` : barnName} back />
      <ScrollView
        contentContainerStyle={{ padding: u(20), gap: u(22) }}
        keyboardShouldPersistTaps="handled"
      >
        <View style={{ gap: u(10) }}>
          <GroupTitle right={<Clock size={u(15)} strokeWidth={2} color={colors.inkMuted} />}>
            XONG LÚC
          </GroupTitle>
          <Segmented label="Xong lúc" value={ago} onChange={setAgo} options={[...AGO]} />
        </View>
        <View style={{ gap: u(10) }}>
          <GroupTitle>MẤT KHOẢNG</GroupTitle>
          <Segmented label="Mất khoảng" value={long} onChange={setLong} options={[...LONG]} />
        </View>

        {(typed.length > 0 || photos) && (
          <View>
            <GroupTitle>MINH CHỨNG</GroupTitle>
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
                        placeholder="—"
                        placeholderTextColor={colors.faint}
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
                  sub="Chụp ở bước sau, rồi nộp"
                />
              )}
            </Group>
          </View>
        )}

        <TextField
          label="Ghi chú"
          value={note}
          onChangeText={setNote}
          maxLength={500}
          multiline
          placeholder={
            code ? 'Ví dụ: rửa vết xước ở chân sau' : 'Ví dụ: máng bẩn, đã cọ rồi thay nước'
          }
        />
      </ScrollView>
      <FooterBar
        label="Gửi duyệt"
        icon={Send}
        tone="brand"
        onPress={submit}
        disabled={!type}
        loading={send.isPending}
        note={error}
      />
    </KeyboardAvoidingView>
  );
}
