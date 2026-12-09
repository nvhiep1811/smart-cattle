import { useLingui } from '@lingui/react/macro';
import { Image } from 'expo-image';
import { Camera, MapPin, RotateCcw, Sparkles } from 'lucide-react-native';
import { ActivityIndicator, Pressable, Text, View } from 'react-native';
import { GroupTitle } from '@/components/ui';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import {
  CLOSE_UPS,
  SIDES,
  canCloseUp,
  suspected,
  type CloseShot,
  type Side,
  type SideShot,
  type SkinSetDraft,
} from '../utils/skinSet';

/**
 * BỘ ẢNH DA, the cow's skin set (Cập nhật thông số, Nhập bò): its four sides in a row, each a tile to photograph, then
 * its two close-ups, each pinned on a side. A tile shows its photo, a spinner while it goes up, a retry mark when it
 * failed; a close-up wears what the AI read and the side it is pinned on. A photo taken opens whole on a tap, even when
 * the set can no longer change; an empty tile then stays shut.
 */
export function SkinSetGroup({
  set,
  uriOf,
  disabled = false,
  onSide,
  onCloseUp,
  onNewCloseUp,
}: {
  set: SkinSetDraft;
  /** A photo to show: the one taken here, or the server's for a set taken before. */
  uriOf: (shot: SideShot | CloseShot) => string | null;
  disabled?: boolean;
  onSide: (side: Side) => void;
  onCloseUp: (shot: CloseShot) => void;
  onNewCloseUp: () => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const sideLabels: Record<Side, string> = {
    LEFT: t`Trái`,
    FRONT: t`Trước`,
    RIGHT: t`Phải`,
    REAR: t`Sau`,
  };
  const gap = u(8);
  const sides = set.sides.length;
  const closeUps = set.closeUps.filter((c) => !c.out).length;

  const status = (state: 'wait' | 'done' | 'error') =>
    state === 'done' ? null : (
      <View
        style={{
          position: 'absolute',
          inset: 0,
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: 'rgba(17,20,18,0.35)',
        }}
      >
        {state === 'wait' ? (
          <ActivityIndicator color="#fff" size="small" />
        ) : (
          <RotateCcw size={u(20)} color="#fff" strokeWidth={2.4} />
        )}
      </View>
    );

  const tile = (
    key: string,
    label: string,
    a11y: string,
    body: React.ReactNode,
    onPress: () => void,
    off = false,
    taken = false,
  ) => (
    <View key={key} style={{ flex: 1, gap: u(5) }}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={a11y}
        disabled={(disabled && !taken) || off}
        onPress={onPress}
        style={{
          aspectRatio: 1,
          borderRadius: u(12),
          overflow: 'hidden',
          backgroundColor: colors.surface,
          opacity: off ? 0.45 : 1,
        }}
      >
        {body}
      </Pressable>
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={[iosText(u, 'footnote'), { textAlign: 'center', color: colors.inkMuted }]}
      >
        {label}
      </Text>
    </View>
  );

  const empty = (icon: React.ReactNode) => (
    <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center' }}>{icon}</View>
  );

  return (
    <View>
      <GroupTitle
        right={
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'footnote'), { color: colors.inkMuted }]}
          >
            {`${sides}/4 · ${closeUps}/${CLOSE_UPS}`}
          </Text>
        }
      >
        {t`BỘ ẢNH DA`}
      </GroupTitle>
      <View
        style={{ borderRadius: u(14), backgroundColor: colors.fill, padding: u(10), gap: u(12) }}
      >
        <View style={{ flexDirection: 'row', gap }}>
          {SIDES.map((side) => {
            const shot = set.sides.find((s) => s.side === side) ?? null;
            const uri = shot ? uriOf(shot) : null;
            const sideLabel = sideLabels[side];
            return tile(
              side,
              sideLabel,
              shot ? t`Mặt ${sideLabel}, chạm để xem` : t`Chụp mặt ${sideLabel}`,
              shot ? (
                <View style={{ flex: 1 }}>
                  {uri && (
                    <Image key={uri} source={{ uri }} style={{ flex: 1 }} contentFit="cover" />
                  )}
                  {status(shot.state)}
                </View>
              ) : (
                empty(<Camera size={u(22)} color={colors.inkSoft} strokeWidth={2} />)
              ),
              () => onSide(side),
              false,
              shot != null,
            );
          })}
        </View>
        <View style={{ flexDirection: 'row', gap }}>
          {Array.from({ length: CLOSE_UPS }, (_, i) => {
            const shot = set.closeUps[i] ?? null;
            const number = i + 1;
            if (!shot)
              return tile(
                `close-${i}`,
                t`Cận da ${number}`,
                t`Ảnh cận da ${number}: chụp ảnh AI`,
                empty(<Sparkles size={u(22)} color={colors.brand} strokeWidth={2} />),
                onNewCloseUp,
                !canCloseUp(set),
              );
            const uri = uriOf(shot);
            const bad = shot.label === 'LSD';
            const sideLabel = shot.side ? sideLabels[shot.side] : null;
            const isSuspected = suspected(shot);
            const said = shot.out
              ? shot.out
              : shot.label
                ? `${bad ? 'LSD' : t`Khoẻ`} ${Math.round(shot.confidence ?? 0)}%`
                : null;
            return tile(
              shot.key,
              !isSuspected
                ? shot.label === 'HEALTHY'
                  ? t`Tín hiệu khoẻ`
                  : ''
                : sideLabel
                  ? t`Ở mặt ${sideLabel}`
                  : t`Chưa chọn vị trí`,
              !isSuspected
                ? shot.label === 'HEALTHY'
                  ? t`Ảnh cận da ${number}, tín hiệu khoẻ`
                  : t`Ảnh cận da ${number}`
                : sideLabel
                  ? t`Ảnh cận da ${number}, nghi bệnh, ở mặt ${sideLabel}`
                  : t`Ảnh cận da ${number}, nghi bệnh, chưa chọn vị trí`,
              <View style={{ flex: 1 }}>
                {uri && <Image key={uri} source={{ uri }} style={{ flex: 1 }} contentFit="cover" />}
                {said && (
                  <View
                    style={{
                      position: 'absolute',
                      left: 0,
                      right: 0,
                      bottom: 0,
                      paddingVertical: u(3),
                      backgroundColor: shot.out
                        ? 'rgba(17,20,18,0.62)'
                        : bad
                          ? colors.danger
                          : colors.brandDeep,
                    }}
                  >
                    <Text
                      maxFontSizeMultiplier={MAX_SCALE}
                      numberOfLines={1}
                      style={{
                        color: '#fff',
                        fontSize: u(11),
                        fontWeight: '600',
                        textAlign: 'center',
                      }}
                    >
                      {said}
                    </Text>
                  </View>
                )}
                {suspected(shot) && !shot.pin && (
                  <View
                    style={{
                      position: 'absolute',
                      top: u(6),
                      right: u(6),
                      width: u(22),
                      height: u(22),
                      borderRadius: u(11),
                      alignItems: 'center',
                      justifyContent: 'center',
                      backgroundColor: colors.warning,
                    }}
                  >
                    <MapPin size={u(13)} color="#fff" strokeWidth={2.4} />
                  </View>
                )}
                {status(shot.state)}
              </View>,
              () => onCloseUp(shot),
              false,
              true,
            );
          })}
          {/* The close-ups take half the row: two tiles the size of the sides above. */}
          <View style={{ flex: 2 }} />
        </View>
      </View>
    </View>
  );
}
