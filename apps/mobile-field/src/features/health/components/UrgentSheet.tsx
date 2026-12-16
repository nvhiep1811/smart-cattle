import { useLingui } from '@lingui/react/macro';
import { Send, ShieldAlert } from 'lucide-react-native';
import { useState } from 'react';
import { ActivityIndicator, Pressable, Text, View } from 'react-native';
import type { Photo } from '@/api/scan.api';
import { Sheet, TextField } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { useCowLast, useSeparationBarns } from '../hooks';
import { placeOf, separationPlaces, type Separation } from '../utils/separation';
import { PlaceList, ProofRow, takeProof } from './Separate';

type Tone = 'danger' | 'brand' | 'plain';

/**
 * Urgent readings (design: khẩn cấp và điểm nhân viên, mục 2 và 4): the worker chooses. Gửi once the cow is taken apart
 * (where to, and a photo of it there), the owner reviewing after; Không gửi says why the cow is fine, for the owner to
 * judge. Opened on "hold", it only asks why. Remount it (key) to start again.
 */
export function UrgentSheet({
  open,
  words,
  cattleId,
  start = 'choose',
  busy,
  onSend,
  onHold,
  onClose,
}: {
  open: boolean;
  /** What the server saw, in words ("Sốt 40,1 °C · Ủ rũ"). */
  words: string;
  /** The cow, to take apart before sending; without it the sheet only holds. */
  cattleId?: string;
  start?: 'choose' | 'hold';
  busy: boolean;
  onSend?: (separation: Separation, proof: Photo) => void;
  onHold: (reason: string) => void;
  onClose: () => void;
}) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const [step, setStep] = useState<'choose' | 'send' | 'hold'>(start);
  const [reason, setReason] = useState('');

  const button = (
    label: string,
    icon: typeof Send,
    tone: Tone,
    onPress: () => void,
    disabled = false,
  ) => (
    <SheetButton
      label={label}
      icon={icon}
      tone={tone}
      busy={busy}
      disabled={disabled}
      onPress={onPress}
    />
  );

  return (
    <Sheet
      open={open}
      onClose={onClose}
      title={step === 'hold' ? tr`Không gửi` : tr`Khẩn`}
      description={words}
    >
      {step === 'choose' ? (
        <View style={{ gap: u(10) }}>
          {cattleId && onSend && button(tr`Gửi`, ShieldAlert, 'danger', () => setStep('send'))}
          {button(tr`Không gửi`, Send, 'plain', () => setStep('hold'))}
        </View>
      ) : step === 'send' && cattleId && onSend ? (
        <SendStep cattleId={cattleId} busy={busy} onSend={onSend} />
      ) : (
        <View style={{ gap: u(12) }}>
          <TextField
            label={tr`Vì sao không gửi?`}
            value={reason}
            onChangeText={setReason}
            maxLength={500}
            multiline
            placeholder={tr`Nhập lý do`}
          />
          {button(
            tr`Gửi lý do cho chủ trại`,
            Send,
            'brand',
            () => onHold(reason.trim()),
            !reason.trim(),
          )}
        </View>
      )}
    </Sheet>
  );
}

/** Gửi: where the cow was taken (the best place ticked), its photo there, then send. */
function SendStep({
  cattleId,
  busy,
  onSend,
}: {
  cattleId: string;
  busy: boolean;
  onSend: (separation: Separation, proof: Photo) => void;
}) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const barns = useSeparationBarns();
  const cow = useCowLast(cattleId);
  const [picked, setPicked] = useState<string | null>(null);
  const [proof, setProof] = useState<Photo | null>(null);
  const places = separationPlaces(barns.data ?? [], cow.data?.barn ?? null);
  const place = placeOf(places, picked);
  return (
    <View style={{ gap: u(12) }}>
      <PlaceList places={places} chosen={place.key} onPick={setPicked} />
      <View style={{ borderRadius: u(14), overflow: 'hidden' }}>
        <ProofRow proof={proof} onTake={() => void takeProof().then((p) => p && setProof(p))} />
      </View>
      <SheetButton
        label={tr`Gửi`}
        icon={ShieldAlert}
        tone="danger"
        busy={busy}
        disabled={!proof || !barns.data || !cow.data}
        onPress={() => proof && onSend(place.separation, proof)}
      />
    </View>
  );
}

function SheetButton({
  label,
  icon: Icon,
  tone,
  busy,
  disabled = false,
  onPress,
}: {
  label: string;
  icon: typeof Send;
  tone: Tone;
  busy: boolean;
  disabled?: boolean;
  onPress: () => void;
}) {
  const { u } = useDesign();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      disabled={disabled || busy}
      onPress={onPress}
      cssInterop={false}
      style={({ pressed }) => ({
        height: Math.max(52, u(52)),
        borderRadius: u(14),
        flexDirection: 'row',
        alignItems: 'center',
        justifyContent: 'center',
        gap: u(8),
        backgroundColor:
          tone === 'danger' ? colors.danger : tone === 'brand' ? '#0d5c3f' : colors.fill,
        opacity: disabled || busy ? 0.5 : pressed ? 0.85 : 1,
      })}
    >
      {busy && tone !== 'plain' ? (
        <ActivityIndicator color="#fff" />
      ) : (
        <>
          <Icon size={u(19)} strokeWidth={2.2} color={tone === 'plain' ? colors.ink : '#fff'} />
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              fontSize: u(17),
              fontWeight: '600',
              color: tone === 'plain' ? colors.ink : '#fff',
            }}
          >
            {label}
          </Text>
        </>
      )}
    </Pressable>
  );
}
