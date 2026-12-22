import { t as ui } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import {
  Camera,
  Check,
  CircleAlert,
  Eye,
  Home,
  NotebookPen,
  Plus,
  Scale,
  ShieldAlert,
  Thermometer,
  Warehouse,
  X,
  Zap,
} from 'lucide-react-native';
import { useMemo, useRef, useState } from 'react';
import * as Crypto from 'expo-crypto';
import { Image } from 'expo-image';
import {
  ActivityIndicator,
  Alert,
  Platform,
  Pressable,
  ScrollView,
  Text,
  TextInput,
  View,
} from 'react-native';
import { ApiError } from '@/api/errors';
import type { Separation } from '@/api/health.api';
import {
  FooterBar,
  Group,
  GroupRow,
  GroupTitle,
  KEYBOARD_DONE_ID,
  KeyboardAwareScrollView,
  KeyboardAwareView,
  ScreenHeader,
  TextField,
  type TileTone,
} from '@/components/ui';
import { EvidenceCamera } from '@/features/evidence';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { SignPicker } from '../components/SignPicker';
import { LateReportReceipt } from '../components/LateReportReceipt';
import { useHealthSigns, useIsolationBarns, useReportHealth, useWeighIn } from '../hooks';
import { plan, readKg, readTemp } from '../utils/report';
import { isCheck, triage } from '../utils/triage';

const pad = (n: number) => String(n).padStart(2, '0');
const localNow = () => {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:00`;
};

const LEVEL = {
  PULL: {
    get title() {
      return ui`Kéo ra ngay`;
    },
    get sub() {
      return ui`Chủ trại được báo đỏ, quyết trong 30 phút`;
    },
    tone: 'danger',
    icon: ShieldAlert,
  },
  WATCH: {
    get title() {
      return ui`Theo dõi`;
    },
    get sub() {
      return ui`Chủ trại quyết trong 2 giờ`;
    },
    tone: 'warning',
    icon: Eye,
  },
  NOTE: {
    get title() {
      return ui`Ghi nhận`;
    },
    get sub() {
      return ui`Chủ trại xem trong ngày`;
    },
    tone: 'brand',
    icon: NotebookPen,
  },
  // Only a normal temperature: kept as a reading, it opens no case (a recovered cow is not a relapse).
  CHECK: {
    get title() {
      return ui`Bình thường`;
    },
    get sub() {
      return ui`Chỉ lưu số đo, không mở ca`;
    },
    tone: 'brand',
    icon: Thermometer,
  },
} as const;

type SeparationChoice = { key: string; separation: Separation | null; label: string; sub?: string };

/**
 * Báo bất thường (canvas ReportNow), done at once: a cow that looks sick does not wait for review. Signs are a short
 * chosen list with "+ Thêm dấu hiệu" opening the picker; temperature and weight sit in one panel; a cow to pull out
 * now can be separated at once. Sends a health record when there is something to report and a weigh-in when weighed.
 * Readings of a cow that is well go to the owner first (Cập nhật thông số, ReadingsScreen).
 */
export function ReportScreen({
  cattleId,
  code,
  barn,
}: {
  cattleId: string;
  code: string;
  barn?: string;
}) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const signs = useHealthSigns();
  const barns = useIsolationBarns();
  const report = useReportHealth();
  const weigh = useWeighIn();
  const [picked, setPicked] = useState<string[]>([]);
  const [extra, setExtra] = useState<string[]>([]);
  const [picking, setPicking] = useState(false);
  const [tempText, setTempText] = useState('');
  const [kgText, setKgText] = useState('');
  const [note, setNote] = useState('');
  const [choice, setChoice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const weighAttempt = useRef<{ key: string; kg: number; at: string; cattleId: string } | null>(
    null,
  );
  const submitting = useRef(false);
  const [shots, setShots] = useState<{ uri: string; width: number; height: number }[]>([]);
  const [shooting, setShooting] = useState(false);
  const [lateId, setLateId] = useState<string | null>(null);
  const list = signs.data ?? [];
  const temp = readTemp(tempText);
  const kg = readKg(kgText);
  const temperature = temp === undefined ? null : temp;
  const result = triage(list, picked, temperature);
  const said = picked.length > 0 || extra.length > 0 || note.trim() !== '';
  const checking = !said && isCheck(list, picked, note, temperature);
  const look = LEVEL[checking ? 'CHECK' : result.level];

  const choices = useMemo<SeparationChoice[]>(() => {
    const roomy = (barns.data ?? []).filter((b) => b.occupancy < b.capacity);
    return [
      ...roomy.map((b) => ({
        key: b.id,
        separation: { mode: 'MOVED' as const, toBarnId: b.id },
        label: `Sang ${b.name}`,
        sub: tr`còn ${b.capacity - b.occupancy} chỗ`,
      })),
      {
        key: 'IN_PLACE',
        separation: { mode: 'IN_PLACE' },
        label: tr`Tách tại chỗ`,
        sub: tr`quây góc, buộc riêng`,
      },
      { key: 'NONE', separation: null, label: tr`Chưa tách được` },
    ];
  }, [barns.data, tr]);
  const chosen =
    result.level === 'PULL' ? (choices.find((c) => c.key === choice) ?? choices[0]) : null;

  const bad =
    temp === undefined
      ? tr`Nhiệt từ 35 đến 42 °C`
      : kg === undefined
        ? tr`Cân phải lớn hơn 0`
        : null;
  const sent = report.isPending;
  const photoStrip = (
    <View>
      <GroupTitle>{shots.length ? tr`ẢNH · ${shots.length}` : tr`ẢNH`}</GroupTitle>
      <ScrollView
        horizontal
        showsHorizontalScrollIndicator={false}
        contentContainerStyle={{ gap: u(8) }}
      >
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={tr`Chụp ảnh`}
          disabled={!!sent}
          onPress={() => setShooting(true)}
          style={{
            width: u(72),
            height: u(72),
            borderRadius: u(12),
            backgroundColor: sent ? colors.lineStrong : colors.ink,
            alignItems: 'center',
            justifyContent: 'center',
            gap: u(4),
          }}
        >
          <Camera size={u(22)} strokeWidth={2} color="#fff" />
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(12), fontWeight: '600', color: '#fff' }}
          >
            {tr`Chụp`}
          </Text>
        </Pressable>
        {shots.map((s, i) => (
          <View key={s.uri}>
            <Image
              source={{ uri: s.uri }}
              style={{
                width: u(72),
                height: u(72),
                borderRadius: u(12),
                backgroundColor: colors.fill,
              }}
              contentFit="cover"
              accessibilityLabel={tr`Ảnh ${i + 1}`}
            />
            {!sent && (
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={tr`Bỏ ảnh ${i + 1}`}
                hitSlop={8}
                onPress={() => setShots((now) => now.filter((x) => x.uri !== s.uri))}
                style={{
                  position: 'absolute',
                  top: u(4),
                  right: u(4),
                  width: u(22),
                  height: u(22),
                  borderRadius: u(11),
                  backgroundColor: 'rgba(17,20,18,.7)',
                  alignItems: 'center',
                  justifyContent: 'center',
                }}
              >
                <X size={u(13)} strokeWidth={2.6} color="#fff" />
              </Pressable>
            )}
          </View>
        ))}
      </ScrollView>
    </View>
  );
  const empty = !said && temperature == null && kg == null;
  const busy = report.isPending || weigh.isPending;
  // Photos go with a report: a weigh-in alone has none to hang on.
  const orphan = shots.length > 0 && !said && temperature == null;
  // Only numbers, nothing to report: saved quietly. Anything else goes to the owner now.
  const save = checking || (!said && temperature == null);

  const send = async () => {
    if (bad || empty || busy || submitting.current) return;
    setError(null);
    const labels = list.filter((s) => picked.includes(s.code)).map((s) => s.label);
    const at = weighAttempt.current?.at ?? localNow();
    if (
      weighAttempt.current &&
      (weighAttempt.current.cattleId !== cattleId ||
        weighAttempt.current.kg !== kg ||
        said ||
        temperature != null)
    ) {
      setError(tr`Chưa rõ kết quả lần gửi trước. Kiểm tra hồ sơ bò trước khi gửi nội dung khác.`);
      return;
    }
    const p = plan({
      cattleId,
      at,
      signs: picked,
      labels,
      extra,
      note,
      temp: temperature,
      kg: kg ?? null,
      separation: chosen?.separation ?? null,
    });
    submitting.current = true;
    try {
      if (p.health) {
        const result = await report.mutateAsync({
          body: p.health,
          key: Crypto.randomUUID(),
          label: code,
          shots,
          weightKg: p.weigh?.weightKg ?? null,
        });
        if (result.state) {
          Alert.alert(
            result.state === 'failed' ? tr`Cần kiểm tra trong Chờ gửi` : tr`Đã lưu trên máy`,
            result.receipt
              ? tr`Đã nhận phiếu. Một phần dữ liệu vẫn đang chờ gửi.`
              : tr`Máy chủ chưa xác nhận. Xem trong Chờ gửi.`,
          );
        } else if (result.receipt?.kind === 'late') {
          setLateId(result.receipt.id);
          return;
        }
      } else if (p.weigh) {
        const attempt = (weighAttempt.current ??= {
          cattleId,
          kg: p.weigh.weightKg,
          at,
          key: Crypto.randomUUID(),
        });
        await weigh.mutateAsync({ cattleId, body: p.weigh, key: attempt.key });
      }
      router.back();
    } catch (error) {
      if (
        error instanceof ApiError &&
        error.status >= 400 &&
        error.status < 500 &&
        error.status !== 408
      )
        weighAttempt.current = null;
      setError(
        p.health
          ? tr`Chưa lưu được báo cáo trên máy. Kiểm tra bộ nhớ rồi thử lại.`
          : error instanceof ApiError
            ? error.message
            : tr`Chưa rõ kết quả ghi cân. Kiểm tra hồ sơ bò.`,
      );
    } finally {
      submitting.current = false;
    }
  };

  if (lateId) {
    return <LateReportReceipt id={lateId} code={code} photos={shots.length} />;
  }

  const tempTone: TileTone =
    temperature == null
      ? 'plain'
      : temperature >= 40
        ? 'danger'
        : temperature >= 39.5
          ? 'warning'
          : 'brand';
  const tempSub =
    temperature == null
      ? null
      : temperature >= 40
        ? tr`Sốt cao`
        : temperature >= 39.5
          ? tr`Sốt`
          : tr`Bình thường`;

  const number = (
    value: string,
    onChange: (v: string) => void,
    unit: string,
    label: string,
    color: string,
  ) => (
    <View style={{ flexDirection: 'row', alignItems: 'baseline', gap: u(3) }}>
      <TextInput
        value={value}
        onChangeText={onChange}
        keyboardType="decimal-pad"
        returnKeyType="done"
        inputAccessoryViewID={Platform.OS === 'ios' ? KEYBOARD_DONE_ID : undefined}
        maxLength={6}
        placeholder="—"
        placeholderTextColor={colors.faint}
        accessibilityLabel={label}
        maxFontSizeMultiplier={MAX_SCALE}
        style={{
          width: u(84),
          textAlign: 'right',
          fontVariant: ['tabular-nums'],
          fontSize: u(28),
          fontWeight: '700',
          color,
          padding: 0,
        }}
      />
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ fontSize: u(15), fontWeight: '600', color: colors.inkMuted }}
      >
        {unit}
      </Text>
    </View>
  );

  const symptoms = (
    <View>
      <GroupTitle>{tr`DẤU HIỆU`}</GroupTitle>
      {signs.isLoading ? (
        <ActivityIndicator color={colors.brand} />
      ) : (
        <Group>
          {[
            ...list
              .filter((s) => picked.includes(s.code))
              .map((s) => ({
                key: s.code,
                label: s.label,
                sub: s.contagious ? tr`lây` : s.urgent ? tr`khẩn` : null,
                own: false,
              })),
            ...extra.map((e) => ({ key: `x:${e}`, label: e, sub: tr`tự thêm`, own: true })),
          ].map((s) => (
            <GroupRow
              key={s.key}
              title={s.label}
              sub={s.sub}
              subColor={s.own ? colors.inkMuted : colors.danger}
              chevron={false}
              right={
                <Pressable
                  accessibilityRole="button"
                  accessibilityLabel={tr`Bỏ ${s.label}`}
                  hitSlop={10}
                  onPress={() =>
                    s.own
                      ? setExtra((now) => now.filter((x) => `x:${x}` !== s.key))
                      : setPicked((now) => now.filter((c) => c !== s.key))
                  }
                >
                  <X size={u(18)} strokeWidth={2} color={colors.inkMuted} />
                </Pressable>
              }
            />
          ))}
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={tr`Thêm dấu hiệu`}
            onPress={() => setPicking(true)}
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              gap: u(10),
              height: u(50),
              paddingHorizontal: u(14),
            }}
          >
            <Plus size={u(18)} strokeWidth={2.6} color={colors.brandInk} />
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(17), fontWeight: '600', color: colors.brandInk }}
            >
              {tr`Thêm dấu hiệu`}
            </Text>
          </Pressable>
        </Group>
      )}
    </View>
  );

  const measures = (
    <View>
      <GroupTitle>{tr`SỐ ĐO`}</GroupTitle>
      <Group>
        <GroupRow
          icon={Thermometer}
          tone={tempTone}
          title={tr`Nhiệt`}
          sub={tempSub}
          subColor={
            tempTone === 'danger'
              ? colors.danger
              : tempTone === 'warning'
                ? colors.warning
                : colors.brandInk
          }
          right={number(
            tempText,
            setTempText,
            '°C',
            tr`Nhiệt độ`,
            tempTone === 'danger'
              ? colors.danger
              : tempTone === 'warning'
                ? colors.warning
                : colors.ink,
          )}
        />
        <GroupRow
          icon={Scale}
          title={tr`Cân`}
          right={number(kgText, setKgText, 'kg', tr`Cân nặng`, colors.ink)}
        />
        <GroupRow
          icon={Camera}
          tone="brand"
          title={tr`Quét da AI`}
          sub={tr`Chụp vùng da nghi bệnh`}
          onPress={() => router.push({ pathname: '/scan', params: { cattleId, code } })}
        />
      </Group>
    </View>
  );

  return (
    <KeyboardAwareView style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <ScreenHeader
        compact
        title={tr`Báo bất thường`}
        subtitle={barn ? `${code} · ${barn}` : code}
        back
      />
      <KeyboardAwareScrollView contentContainerStyle={{ padding: u(20), gap: u(22) }}>
        {symptoms}
        {photoStrip}
        {measures}

        <TextField
          label={tr`Ghi chú`}
          value={note}
          onChangeText={setNote}
          maxLength={500}
          multiline
          placeholder={tr`Nhập ghi chú`}
        />

        {!empty && !bad && (
          <Group>
            <GroupRow
              icon={look.icon}
              tone={look.tone}
              title={!checking && result.contagious ? tr`${look.title} · dấu hiệu lây` : look.title}
              sub={look.sub}
            />
          </Group>
        )}

        {chosen && (
          <View>
            <GroupTitle>{tr`TÁCH KHỎI ĐÀN NGAY`}</GroupTitle>
            <Group>
              {choices.map((c) => (
                <GroupRow
                  key={c.key}
                  icon={c.key === 'IN_PLACE' ? Home : c.key === 'NONE' ? CircleAlert : Warehouse}
                  title={c.label}
                  sub={c.sub}
                  chevron={false}
                  onPress={() => setChoice(c.key)}
                  right={
                    chosen.key === c.key ? (
                      <Check size={u(20)} strokeWidth={2.6} color={colors.brand} />
                    ) : undefined
                  }
                />
              ))}
            </Group>
          </View>
        )}
      </KeyboardAwareScrollView>

      <FooterBar
        safeBottom
        label={save ? tr`Lưu` : tr`Gửi ngay`}
        icon={save ? Check : Zap}
        tone={save ? 'brand' : result.level === 'NOTE' ? 'ink' : 'danger'}
        onPress={() => void send()}
        disabled={empty || !!bad || orphan}
        loading={busy}
        note={
          error ??
          bad ??
          (orphan ? tr`Ảnh đi kèm phiếu báo: thêm dấu hiệu, nhiệt hoặc ghi chú` : null)
        }
      />

      <EvidenceCamera
        open={shooting}
        title={tr`Ảnh ${code}`}
        place={barn ?? ''}
        onShot={(shot) => {
          setShots((now) => [...now, shot].slice(0, 10));
          setShooting(false);
        }}
        onClose={() => setShooting(false)}
      />
      <SignPicker
        open={picking}
        signs={list}
        picked={picked}
        extra={extra}
        onToggle={(c) =>
          setPicked((now) => (now.includes(c) ? now.filter((x) => x !== c) : [...now, c]))
        }
        onAdd={(label) => setExtra((now) => [...now, label])}
        onClose={() => setPicking(false)}
      />
    </KeyboardAwareView>
  );
}
