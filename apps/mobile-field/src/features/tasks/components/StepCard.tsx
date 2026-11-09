import { Image } from 'expo-image';
import { Camera, Check, Lock, Minus, Plus, RotateCw, Video, X } from 'lucide-react-native';
import { useState } from 'react';
import { ActivityIndicator, Pressable, Text, TextInput, View } from 'react-native';
import type { EvidenceValue } from '@/api/acceptance.api';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import type { PhotoState, StepPhoto } from '../utils/evidencePhotos';
import type { StepView } from '../utils/taskSteps';
import { EVIDENCE_LABELS, parseEvidence } from '../utils/taxonomy';

const pad = (n: number) => String(n).padStart(2, '0');
const clock = (iso: string) => {
  const d = new Date(iso);
  return `${pad(d.getHours())}:${pad(d.getMinutes())}`;
};
const comma = (n: number) => String(n).replace('.', ',');

/** Where the photos of a step stand, in one line: none yet, being sent, some not sent, or all with the server. */
const photoLine = (states: PhotoState[], onServer: number) => {
  const failed = states.filter((s) => s === 'failed').length;
  if (failed) return `${failed} ảnh chưa gửi được · chạm ảnh để gửi lại`;
  const sending = states.filter((s) => s === 'sending').length;
  if (sending) return `Đang gửi ${sending} ảnh`;
  const sent = Math.max(onServer, states.length);
  return sent ? `${sent} ảnh đã gửi` : 'Chụp tại chỗ';
};

/** A value the server has, as the worker reads it. */
const shown = (step: StepView, value: EvidenceValue) => {
  if (step.input === 'bags') return `${comma(Number(value))} bao`;
  if (step.input === 'check') return 'Đã xác nhận';
  if (Array.isArray(value)) return value.join(', ');
  return step.kind === 'kg'
    ? `${comma(Number(value))} kg`
    : step.kind === 'temp'
      ? `${comma(Number(value))} °C`
      : String(value);
};

/**
 * One step of the task: its number (a tick once done, a lock while an earlier step is open), what to do, and, while
 * it is the step being done, its input — bags by half, a number, a note, ear tags, a yes, or photos taken here.
 */
export function StepCard({
  step,
  last,
  open,
  photos,
  saving,
  onSave,
  onShoot,
  onDropPhoto,
  onRetryPhoto,
}: {
  step: StepView;
  last: boolean;
  /** The task is still being done (not handed in). */
  open: boolean;
  photos: StepPhoto[];
  saving: boolean;
  onSave: (value: EvidenceValue) => void;
  onShoot: () => void;
  onDropPhoto: (uri: string) => void;
  onRetryPhoto: (uri: string) => void;
}) {
  const { u } = useDesign();
  const [editing, setEditing] = useState(false);
  const [text, setText] = useState(
    step.sent != null && step.input !== 'bags' ? String(step.sent) : '',
  );
  const [bags, setBags] = useState(step.sent != null ? Number(step.sent) : (step.ration ?? 1));
  const active = step.state === 'active' || (open && editing) || (open && step.state === 'todo');
  const showInput = open && active && (step.state !== 'done' || editing);
  const parsed = step.input === 'bags' ? bags : parseEvidence(step.kind, text);
  const bad =
    step.input !== 'bags' && step.input !== 'check' && text.trim() !== '' && parsed == null;

  // The server's list for a photo step is the ids of the photos bound to it.
  const onServer = Array.isArray(step.sent) ? step.sent.map(String) : [];
  const stateOf = (p: StepPhoto): PhotoState =>
    p.attachmentId && onServer.includes(p.attachmentId) ? 'sent' : p.state;

  const save = (value: EvidenceValue) => {
    onSave(value);
    setEditing(false);
  };

  const sub =
    step.state === 'locked'
      ? 'Làm xong bước trước'
      : step.input === 'photo'
        ? photoLine(photos.map(stateOf), onServer.length)
        : step.input === 'video'
          ? 'Quay video · sắp có'
          : step.sent != null
            ? shown(step, step.sent) +
              (step.ration != null ? ` · định mức ${comma(step.ration)} bao` : '')
            : step.blind
              ? 'Đếm thực tế, không xem số trên hệ thống'
              : step.input === 'bags'
                ? step.ration != null
                  ? `Định mức ${comma(step.ration)} bao · bấm theo nửa bao`
                  : 'Bấm theo nửa bao'
                : EVIDENCE_LABELS[step.kind];

  const mark =
    step.state === 'done' ? (
      <View style={[circle(u), { backgroundColor: colors.brand }]}>
        <Check size={u(16)} color="#fff" strokeWidth={3} />
      </View>
    ) : step.state === 'locked' ? (
      <View style={[circle(u), { backgroundColor: colors.fill }]}>
        <Lock size={u(13)} color={colors.faint} />
      </View>
    ) : (
      <View
        style={[
          circle(u),
          {
            borderWidth: 2,
            borderColor: step.state === 'active' ? colors.brand : colors.lineStrong,
          },
        ]}
      >
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            fontSize: u(14),
            fontWeight: '800',
            color: step.state === 'active' ? colors.brandInk : colors.inkMuted,
          }}
        >
          {step.index + 1}
        </Text>
      </View>
    );

  return (
    <View style={{ flexDirection: 'row', gap: u(12) }}>
      <View style={{ alignItems: 'center', width: u(30) }}>
        {mark}
        {!last && (
          <View
            style={{
              flex: 1,
              width: 2,
              marginVertical: u(4),
              backgroundColor: step.state === 'done' ? colors.brand : colors.line,
            }}
          />
        )}
      </View>
      <View style={{ flex: 1, paddingBottom: u(18), gap: u(10) }}>
        <View style={{ flexDirection: 'row', alignItems: 'flex-start', gap: u(8) }}>
          <View style={{ flex: 1, gap: u(2) }}>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(16),
                fontWeight: '700',
                color: step.state === 'locked' ? colors.faint : colors.ink,
              }}
            >
              {step.label}
              {step.optional ? (
                <Text style={{ fontWeight: '500', color: colors.inkMuted }}> · tuỳ chọn</Text>
              ) : null}
            </Text>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(13.5),
                color: bad
                  ? colors.danger
                  : step.state === 'done'
                    ? colors.brandInk
                    : colors.inkMuted,
              }}
            >
              {bad ? 'Giá trị chưa đúng' : sub}
            </Text>
          </View>
          {open &&
          step.state === 'done' &&
          step.input !== 'photo' &&
          step.input !== 'check' &&
          !editing ? (
            <Pressable accessibilityRole="button" onPress={() => setEditing(true)} hitSlop={10}>
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(14), fontWeight: '700', color: colors.brandInk }}
              >
                Sửa
              </Text>
            </Pressable>
          ) : null}
        </View>

        {step.input === 'photo' &&
        step.state !== 'locked' &&
        (photos.length > 0 || (open && active)) ? (
          <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: u(8) }}>
            {photos.map((p) => {
              const state = stateOf(p);
              return (
                <Pressable
                  key={p.uri}
                  accessibilityRole={state === 'failed' ? 'button' : 'image'}
                  accessibilityLabel={
                    state === 'failed' ? 'Gửi lại ảnh' : `Ảnh lúc ${clock(p.takenAt)}`
                  }
                  disabled={state !== 'failed' || !open}
                  onPress={() => onRetryPhoto(p.uri)}
                  style={{
                    width: u(84),
                    height: u(64),
                    borderRadius: u(10),
                    overflow: 'hidden',
                    backgroundColor: colors.fill,
                  }}
                >
                  <Image
                    source={{ uri: p.uri }}
                    style={{ width: '100%', height: '100%' }}
                    contentFit="cover"
                  />
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    style={{
                      position: 'absolute',
                      left: u(4),
                      bottom: u(3),
                      fontSize: u(11),
                      fontWeight: '700',
                      color: '#fff',
                      textShadowColor: 'rgba(0,0,0,0.6)',
                      textShadowRadius: 3,
                    }}
                  >
                    {clock(p.takenAt)}
                  </Text>
                  {state === 'failed' ? (
                    <View
                      pointerEvents="none"
                      style={{
                        position: 'absolute',
                        inset: 0,
                        alignItems: 'center',
                        justifyContent: 'center',
                        backgroundColor: 'rgba(0,0,0,0.4)',
                      }}
                    >
                      <RotateCw size={u(20)} color="#fff" />
                    </View>
                  ) : null}
                  {state === 'failed' && open ? (
                    <Pressable
                      accessibilityRole="button"
                      accessibilityLabel="Bỏ ảnh"
                      onPress={() => onDropPhoto(p.uri)}
                      hitSlop={8}
                      style={badge(u, 'rgba(0,0,0,0.55)')}
                    >
                      <X size={u(12)} color="#fff" />
                    </Pressable>
                  ) : state === 'sending' ? (
                    <View style={badge(u, 'rgba(0,0,0,0.55)')}>
                      <ActivityIndicator
                        size="small"
                        color="#fff"
                        style={{ transform: [{ scale: 0.6 }] }}
                      />
                    </View>
                  ) : state === 'sent' ? (
                    <View style={badge(u, colors.brand)}>
                      <Check size={u(12)} color="#fff" strokeWidth={3} />
                    </View>
                  ) : null}
                </Pressable>
              );
            })}
            {open && active ? (
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={`Chụp ${step.label}`}
                onPress={onShoot}
                style={{
                  width: u(84),
                  height: u(64),
                  borderRadius: u(10),
                  borderWidth: 1.5,
                  borderStyle: 'dashed',
                  borderColor: colors.lineStrong,
                  alignItems: 'center',
                  justifyContent: 'center',
                  gap: u(2),
                }}
              >
                <Camera size={u(20)} color={colors.inkMuted} />
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{ fontSize: u(11.5), fontWeight: '700', color: colors.inkMuted }}
                >
                  Chụp
                </Text>
              </Pressable>
            ) : null}
          </View>
        ) : null}

        {step.input === 'video' && step.state !== 'locked' ? (
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(6), opacity: 0.6 }}>
            <Video size={u(16)} color={colors.inkMuted} />
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(13), color: colors.inkMuted }}
            >
              Chưa quay được trong app, không chặn việc nộp
            </Text>
          </View>
        ) : null}

        {showInput && step.input === 'check' ? (
          <Pressable
            accessibilityRole="checkbox"
            accessibilityState={{ checked: false }}
            onPress={() => save(true)}
            style={inputBox(u, { flexDirection: 'row', alignItems: 'center', gap: u(10) })}
          >
            <View
              style={{
                width: u(24),
                height: u(24),
                borderRadius: u(12),
                borderWidth: 2,
                borderColor: colors.brand,
              }}
            />
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ flex: 1, fontSize: u(15), fontWeight: '600', color: colors.ink }}
            >
              Tôi xác nhận: {step.label.toLowerCase()}
            </Text>
            {saving ? <ActivityIndicator color={colors.brand} /> : null}
          </Pressable>
        ) : null}

        {showInput && step.input === 'bags' ? (
          <View style={{ gap: u(10) }}>
            <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(10) }}>
              <Stepper
                u={u}
                icon="minus"
                label="Bớt nửa bao"
                disabled={bags <= 0}
                onPress={() => setBags((b) => Math.max(0, b - 0.5))}
              />
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{
                  flex: 1,
                  textAlign: 'center',
                  fontSize: u(30),
                  fontWeight: '800',
                  color: colors.ink,
                  fontVariant: ['tabular-nums'],
                }}
              >
                {comma(bags)} bao
              </Text>
              <Stepper
                u={u}
                icon="plus"
                label="Thêm nửa bao"
                onPress={() => setBags((b) => b + 0.5)}
              />
            </View>
            <SaveButton u={u} saving={saving} disabled={bags <= 0} onPress={() => save(bags)} />
          </View>
        ) : null}

        {showInput &&
        (step.input === 'number' || step.input === 'text' || step.input === 'tags') ? (
          <View style={{ gap: u(10) }}>
            <TextInput
              value={text}
              onChangeText={setText}
              multiline={step.input === 'text'}
              keyboardType={step.input === 'number' ? 'decimal-pad' : 'default'}
              placeholder={
                step.input === 'tags'
                  ? 'A-01, A-02…'
                  : step.input === 'text'
                    ? 'Ghi lại'
                    : step.kind === 'temp'
                      ? '38,5'
                      : 'Số'
              }
              placeholderTextColor={colors.faint}
              accessibilityLabel={step.label}
              maxFontSizeMultiplier={MAX_SCALE}
              style={inputBox(u, {
                minHeight: u(step.input === 'text' ? 76 : 48),
                fontSize: u(step.input === 'number' ? 22 : 16),
                fontWeight: step.input === 'number' ? '700' : '500',
                color: colors.ink,
                textAlignVertical: 'top',
              })}
            />
            <SaveButton
              u={u}
              saving={saving}
              disabled={parsed == null}
              onPress={() => parsed != null && save(parsed)}
            />
          </View>
        ) : null}
      </View>
    </View>
  );
}

const circle = (u: (n: number) => number) => ({
  width: u(30),
  height: u(30),
  borderRadius: u(15),
  alignItems: 'center' as const,
  justifyContent: 'center' as const,
});

/** The small mark on a photo's corner: being sent, with the server, or drop it. */
const badge = (u: (n: number) => number, backgroundColor: string) => ({
  position: 'absolute' as const,
  top: u(3),
  right: u(3),
  width: u(20),
  height: u(20),
  borderRadius: u(10),
  alignItems: 'center' as const,
  justifyContent: 'center' as const,
  backgroundColor,
});

const inputBox = (u: (n: number) => number, extra: object) => ({
  paddingHorizontal: u(14),
  paddingVertical: u(12),
  borderRadius: u(14),
  backgroundColor: colors.fill,
  ...extra,
});

function Stepper({
  u,
  icon,
  label,
  disabled,
  onPress,
}: {
  u: (n: number) => number;
  icon: 'minus' | 'plus';
  label: string;
  disabled?: boolean;
  onPress: () => void;
}) {
  const Icon = icon === 'minus' ? Minus : Plus;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      disabled={disabled}
      onPress={onPress}
      style={{
        width: u(52),
        height: u(52),
        borderRadius: u(14),
        borderWidth: 1,
        borderColor: colors.lineStrong,
        alignItems: 'center',
        justifyContent: 'center',
        opacity: disabled ? 0.4 : 1,
      }}
    >
      <Icon size={u(22)} color={colors.ink} />
    </Pressable>
  );
}

function SaveButton({
  u,
  saving,
  disabled,
  onPress,
}: {
  u: (n: number) => number;
  saving: boolean;
  disabled: boolean;
  onPress: () => void;
}) {
  return (
    <Pressable
      accessibilityRole="button"
      disabled={disabled || saving}
      onPress={onPress}
      style={{
        height: u(44),
        borderRadius: u(12),
        alignItems: 'center',
        justifyContent: 'center',
        backgroundColor: disabled ? colors.fill : colors.brandSoft,
      }}
    >
      {saving ? (
        <ActivityIndicator color={colors.brand} />
      ) : (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            fontSize: u(15),
            fontWeight: '700',
            color: disabled ? colors.faint : colors.brandInk,
          }}
        >
          Xong bước này
        </Text>
      )}
    </Pressable>
  );
}
