import { useLingui } from '@lingui/react/macro';
import { Image } from 'expo-image';
import { useState } from 'react';
import { Pressable, Text, View } from 'react-native';
import type { LastCheck } from '@/api/acceptance.api';
import { API_URL } from '@/config';
import { ShotView } from '@/features/health';
import { useProtectedImage } from '@/hooks/useProtectedImage';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';

type Shot = LastCheck['shots'][number];

/** A small square of a shot and the shot whole (the server shrinks a side photo or a scan to a long edge). */
const urlOf = (shot: Shot, edge?: 160) => `${API_URL}${shot.imagePath}${edge ? `?w=${edge}` : ''}`;

/**
 * The cow's last skin set on its card (design: Kiểm tra đàn, hướng A): six equal squares on the grid of the two
 * buttons under it, the four sides then the two AI close-ups ringed in green; a tap opens the photo whole.
 */
export function LastSkinStrip({ shots, code, gap }: { shots: Shot[]; code: string; gap: number }) {
  const { t } = useLingui();
  const [open, setOpen] = useState<number | null>(null);
  const side: Record<NonNullable<Shot['angle']>, string> = {
    LEFT: t`Trái`,
    FRONT: t`Trước`,
    RIGHT: t`Phải`,
    REAR: t`Sau`,
  };
  // The sides by their name, the close-ups numbered in turn.
  const names = shots.map((shot, i) => {
    if (shot.angle) return side[shot.angle];
    const k = shots.slice(0, i + 1).filter((x) => x.kind === 'AI').length;
    return t`AI ${k}`;
  });
  return (
    <View style={{ flexDirection: 'row', gap }}>
      {shots.map((shot, i) => (
        <Tile key={shot.imagePath} shot={shot} name={names[i]} onPress={() => setOpen(i)} />
      ))}
      {open != null && shots[open] ? (
        <Whole shot={shots[open]} name={names[open]} code={code} onClose={() => setOpen(null)} />
      ) : null}
    </View>
  );
}

function Tile({ shot, name, onPress }: { shot: Shot; name: string; onPress: () => void }) {
  const { t } = useLingui();
  const { u } = useDesign();
  const image = useProtectedImage(urlOf(shot, 160));
  const ai = shot.kind === 'AI';
  return (
    <Pressable
      accessibilityRole="imagebutton"
      accessibilityLabel={t`Xem ảnh ${name}`}
      onPress={onPress}
      // NativeWind wraps every Pressable on native and drops a function style; opt out.
      cssInterop={false}
      style={({ pressed }) => ({
        flex: 1,
        aspectRatio: 1,
        borderRadius: u(8),
        overflow: 'hidden',
        backgroundColor: colors.line,
        opacity: pressed ? 0.7 : 1,
      })}
    >
      {image.uri ? (
        <Image source={{ uri: image.uri }} style={{ flex: 1 }} contentFit="cover" />
      ) : null}
      <View
        style={{
          position: 'absolute',
          left: 0,
          right: 0,
          bottom: 0,
          paddingVertical: u(2),
          backgroundColor: 'rgba(0,0,0,0.45)',
        }}
      >
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          numberOfLines={1}
          style={{ textAlign: 'center', fontSize: u(10), fontWeight: '600', color: '#fff' }}
        >
          {name}
        </Text>
      </View>
      {ai ? (
        <View
          pointerEvents="none"
          style={{
            position: 'absolute',
            top: 0,
            left: 0,
            right: 0,
            bottom: 0,
            borderRadius: u(8),
            borderWidth: 2,
            borderColor: colors.brand,
          }}
        />
      ) : null}
    </Pressable>
  );
}

/** The photo whole on black (the skin set's own viewer), what the AI read on a close-up; only looked at. */
function Whole({
  shot,
  name,
  code,
  onClose,
}: {
  shot: Shot;
  name: string;
  code: string;
  onClose: () => void;
}) {
  const { t } = useLingui();
  const whole = useProtectedImage(urlOf(shot));
  const small = useProtectedImage(urlOf(shot, 160));
  // The AI's confidence is kept in percent.
  const pct = shot.confidence != null ? Math.round(shot.confidence) : null;
  const read =
    shot.label === 'LSD'
      ? t`Nghi viêm da nổi cục`
      : shot.label === 'HEALTHY'
        ? t`Không thấy nốt`
        : null;
  return (
    <ShotView
      open
      title={`${code} · ${name}`}
      uri={whole.uri ?? small.uri}
      verdict={
        read ? { text: pct != null ? `${read} · ${pct}%` : read, bad: shot.label === 'LSD' } : null
      }
      actions={[]}
      onClose={onClose}
    />
  );
}
